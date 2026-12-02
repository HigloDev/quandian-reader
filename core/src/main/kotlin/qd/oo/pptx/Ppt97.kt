package qd.oo.pptx

import app.quandian.core.legacy.CompoundFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the active slide list and text saved on slides in a PowerPoint 97–2003 file. */
object Ppt97 {
    private const val DOCUMENT = 1000
    private const val SLIDE = 1006
    private const val SLIDE_PERSIST = 1011
    private const val DRAWING = 1036
    private const val SLIDE_LIST = 4080
    private const val CURRENT_USER = 4086
    private const val USER_EDIT = 4085
    private const val PERSIST_DIRECTORY = 6002
    private const val OUTLINE_REF = 3998
    private const val TEXT_HEADER = 3999
    private const val TEXT_CHARS = 4000
    private const val TEXT_BYTES = 4008
    private const val CLIENT_TEXT_BOX = 0xF00D
    private val drawingContainers = setOf(0xF002, 0xF003, 0xF004)

    fun parse(bytes: ByteArray): PptxDoc {
        val compound = CompoundFile(bytes)
        val current = Stream(compound.stream("Current User") ?: error("旧版 PowerPoint 缺少 Current User 流。"))
        val user = current.record(0)
        require(user.type == CURRENT_USER && user.length >= 20) { "旧版 PowerPoint 的当前编辑记录不完整。" }
        val token = current.int(user.body + 4)
        require(token != 0xF3D1C4DF.toInt() && !compound.hasStream("EncryptedSummary")) {
            "这份旧版 PowerPoint 使用加密，无法本地试读。"
        }
        require(token == 0xE391C05F.toInt()) { "旧版 PowerPoint 文件标记无法识别。" }

        val stream = Stream(compound.stream("PowerPoint Document") ?: error("复合文件缺少 PowerPoint 文档流。"))
        val directory = loadDirectory(stream, current.int(user.body + 8))
        val doc = stream.record(directory.offsets[directory.documentId] ?: error("找不到当前 PowerPoint 文档。"))
        require(doc.type == DOCUMENT && doc.container) { "当前 PowerPoint 文档结构不完整。" }
        val lists = stream.children(doc).filter { it.type == SLIDE_LIST && it.instance == 0 }.toList()
        require(lists.size == 1 && lists.single().container) { "无法确认旧版 PowerPoint 的幻灯片顺序。" }
        val slides = ArrayList<PptxSlide>()
        val stableIds = HashSet<Long>()
        val outline = ArrayList<String>()
        var slideId = 0L
        var persistId = 0
        var characters = 0

        fun finishSlide() {
            if (persistId == 0) return
            val target = directory.offsets[persistId] ?: error("旧版 PowerPoint 有无法定位的源页。")
            val slide = stream.record(target)
            require(slide.type == SLIDE && slide.container && stableIds.add(slideId)) {
                "旧版 PowerPoint 的源页记录不一致。"
            }
            val texts = extractText(stream, slide, outline)
            characters += texts.sumOf { it.length }
            require(slides.size < 2000 && characters <= 4_000_000) { "幻灯片或正文超过旧版 PowerPoint 试读上限。" }
            val paragraphs = texts.flatMap { value ->
                value.lineSequence().filter { it.isNotBlank() }.map { PPara(0, it, null, false, null) }.toList()
            }
            val textShape = TextBox(0, 0, 0, 0, "", "body", null, paragraphs)
            slides.add(PptxSlide(slides.size + 1, slideId,
                if (paragraphs.isEmpty()) emptyList() else listOf(textShape), null))
        }

        for (atom in stream.children(lists.single())) {
            when (atom.type) {
                SLIDE_PERSIST -> {
                    finishSlide()
                    require(atom.length >= 20) { "旧版 PowerPoint 的源页信息不完整。" }
                    persistId = stream.int(atom.body)
                    slideId = stream.int(atom.body + 12).toLong() and 0xFFFFFFFFL
                    require(persistId > 0 && slideId >= 256) { "旧版 PowerPoint 的源页 ID 不完整。" }
                    outline.clear()
                }
                TEXT_HEADER -> {
                    require(persistId != 0 && outline.size < 64) { "旧版 PowerPoint 的页内文字结构异常。" }
                    outline.add("")
                }
                TEXT_CHARS, TEXT_BYTES -> {
                    require(outline.isNotEmpty() && outline.last().isEmpty()) { "旧版 PowerPoint 的页内文字缺少类型。" }
                    outline[outline.lastIndex] = stream.text(atom)
                }
            }
        }
        finishSlide()
        require(slides.any { it.shapes.isNotEmpty() }) {
            "这份旧版 PowerPoint 没有可提取的文字。请用 .pptx 或 PDF 查看原稿。"
        }
        return PptxDoc(0, 0, slides, emptyMap(), legacyTextOnly = true)
    }

    private data class Directory(val documentId: Int, val offsets: Map<Int, Int>)

    /** The latest UserEditAtom takes precedence over earlier saves. */
    private fun loadDirectory(stream: Stream, latest: Int): Directory {
        val offsets = HashMap<Int, Int>()
        var current = latest
        var docId = 0
        var edits = 0
        do {
            val edit = stream.record(current)
            require(edit.type == USER_EDIT && edit.length >= 28 && edits++ < 512) {
                "旧版 PowerPoint 的保存链不完整。"
            }
            require(edit.length < 32 || stream.int(edit.body + 28) == 0) {
                "这份旧版 PowerPoint 使用加密，无法本地试读。"
            }
            if (docId == 0) {
                docId = stream.int(edit.body + 16)
                require(docId > 0) { "无法定位最新的 PowerPoint 文档。" }
            }
            val olderEdit = stream.int(edit.body + 8)
            val index = stream.int(edit.body + 12)
            require(index in 0 until current && (olderEdit == 0 || olderEdit in 1 until index)) {
                "旧版 PowerPoint 保存链中的记录偏移无效。"
            }
            val table = stream.record(index, current)
            require(table.type == PERSIST_DIRECTORY) { "旧版 PowerPoint 缺少持久对象目录。" }
            var p = table.body
            while (p < table.end) {
                require(p <= table.end - 4) { "旧版 PowerPoint 的持久目录不完整。" }
                val entry = stream.int(p)
                val count = entry ushr 20
                val first = entry and 0xFFFFF
                p += 4
                require(first > 0 && count > 0 && first + count <= 0x100000 && count <= (table.end - p) / 4) {
                    "旧版 PowerPoint 的持久目录记录越界。"
                }
                repeat(count) { i ->
                    val target = stream.int(p + i * 4)
                    require(target in 0 until index) { "旧版 PowerPoint 的持久对象指向无效位置。" }
                    offsets.putIfAbsent(first + i, target)
                }
                require(offsets.size <= 150_000) { "旧版 PowerPoint 的持久对象过多。" }
                p += count * 4
            }
            current = olderEdit
        } while (current != 0)
        return Directory(docId, offsets)
    }

    /** PowerPoint often stores visible text in OfficeArt ClientTextbox records. */
    private fun extractText(stream: Stream, slide: Record, outline: List<String>): List<String> {
        val found = ArrayList<String>()
        val referenced = HashSet<Int>()
        var length = 0
        fun add(text: String) {
            require(found.size < 5000 && length <= 262144 - text.length) { "单张旧版幻灯片的文字超过试读上限。" }
            found.add(text)
            length += text.length
        }
        fun walk(container: Record, depth: Int) {
            require(depth <= 32) { "旧版幻灯片的图形嵌套过深。" }
            for (record in stream.children(container)) {
                if (record.type in drawingContainers && record.container) {
                    walk(record, depth + 1)
                } else if (record.type == CLIENT_TEXT_BOX) {
                    for (atom in stream.children(record)) {
                        when (atom.type) {
                            OUTLINE_REF -> {
                                require(atom.length >= 4) { "旧版幻灯片的文字引用不完整。" }
                                val index = stream.int(atom.body)
                                val text = outline.getOrNull(index) ?: error("旧版幻灯片引用了不存在的文字。")
                                referenced.add(index)
                                add(text)
                            }
                            TEXT_CHARS, TEXT_BYTES -> add(stream.text(atom))
                        }
                    }
                }
            }
        }
        for (drawing in stream.children(slide).filter { it.type == DRAWING && it.container }) walk(drawing, 0)
        for ((index, text) in outline.withIndex()) if (index !in referenced) add(text)
        return found
    }

    private data class Record(val type: Int, val instance: Int, val container: Boolean, val body: Int, val end: Int) {
        val length: Int get() = end - body
    }

    private class Stream(private val bytes: ByteArray) {
        private val view = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        fun int(p: Int): Int {
            require(p in 0..bytes.size - 4) { "旧版 PowerPoint 记录被截断。" }
            return view.getInt(p)
        }

        fun record(p: Int, limit: Int = bytes.size): Record {
            require(p in 0..limit - 8) { "旧版 PowerPoint 记录被截断。" }
            val versionAndInstance = view.getShort(p).toInt() and 0xFFFF
            val type = view.getShort(p + 2).toInt() and 0xFFFF
            val length = int(p + 4)
            val body = p + 8
            require(length in 0..limit - body) { "旧版 PowerPoint 记录长度超出源文件。" }
            return Record(type, versionAndInstance ushr 4, versionAndInstance and 15 == 15, body, body + length)
        }

        fun children(parent: Record): Sequence<Record> = sequence {
            var p = parent.body
            while (p < parent.end) {
                val child = record(p, parent.end)
                yield(child)
                p = child.end
            }
        }

        fun text(record: Record): String {
            val wide = record.type == TEXT_CHARS
            require(record.length <= 262144 && (!wide || record.length % 2 == 0)) {
                "旧版幻灯片的文字长度无法读取。"
            }
            val cs = if (wide) Charsets.UTF_16LE else Charsets.ISO_8859_1
            return String(bytes, record.body, record.length, cs).trimEnd('\u0000')
                .replace("\r\n", "\n").replace('\r', '\n').replace('\u000B', '\n')
        }
    }
}
