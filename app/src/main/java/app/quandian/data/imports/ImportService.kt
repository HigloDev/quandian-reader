package app.quandian.data.imports

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.quandian.core.docx.DocxParser
import app.quandian.core.epub.Book
import app.quandian.core.epub.EpubParser
import app.quandian.core.legacy.BinaryWord
import app.quandian.core.legacy.CompoundFile
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.ui.formats.LocalReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CancellationException
import app.quandian.core.model.ParsedDoc
import app.quandian.data.codec.BlocksCodec
import app.quandian.data.codec.BundleCodec
import app.quandian.data.model.BundleEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 一次导入的原始读取结果。 */
data class RawFile(
    val name: String,
    val mime: String,
    val bytes: ByteArray,
) {
    val sizeBytes: Long get() = bytes.size.toLong()
}

/**
 * 解析完成、还没落库的一份文档。
 *
 * 它和 [app.quandian.data.db.DocEntity] 的区别是：这里没有 id、没有 addedAt。
 * id 与时间戳是「入库」这件事的属性，不是「解析」的属性——分开之后，
 * `ImportService` 可以在没有数据库的测试里跑，`DocumentRepository` 也能决定
 * 是复用相同原件、保留副本还是记录新版。
 */
data class PreparedImport(
    val name: String,
    val kind: DocKind,
    val source: String,
    val parsed: ParsedDoc,
    val blocksJson: String,
    /** 包内文件落盘的目录（空串 = 非 zip，或落盘失败退回了 JSON） */
    val bundleDir: String,
    val bundleJson: String,
    val bundle: List<BundleEntry>,
    val sizeBytes: Long,
    /** ZIP 的入口文件路径，非 ZIP 为 null。 */
    val entryPath: String? = null,
    val originalDir: String = "",
    val contentDigest: String = "",
)

/** 导入失败在哪一步。UI 要照着这个说清楚，而不是弹一句「导入失败」。 */
enum class ImportStep(val label: String) {
    READ("读取文件"),
    SAVE("保存文件"),
    UNSUPPORTED("识别格式"),
    UNZIP("解开网页包"),
    PARSE("解析正文"),
}

/**
 * 一次导入的结局。失败也带文件名与步骤，不许吞掉。
 *
 * [Raw] 是「读到了字节但还没解析」——SAF 那条路要先读一次拿到真实文件名
 * （`OpenableColumns.DISPLAY_NAME`），而 `ACTION_SEND` 那条路直接就带着名字来。
 * 两条路在 [ImportService.importBytes] 汇合，解析只有一份实现。
 */
sealed interface ImportAttempt {
    data class Raw(val file: RawFile) : ImportAttempt

    data class Ready(val prepared: PreparedImport) : ImportAttempt

    data class Failed(
        val fileName: String,
        val step: ImportStep,
        val detail: String,
    ) : ImportAttempt
}

/**
 * 导入。
 *
 * 三件事在这里完成：把 Uri 读成字节、按扩展名分派解析器、把 ZIP 摊平成
 * 一组内存文件（给 WebView 的虚拟站点用）。
 *
 * **不写数据库**。落库由 `DocumentRepository` 负责——这样「导入」这条路
 * 在单测里不需要 Room，也就不需要起了 Robolectric 才能测解析。
 */
class ImportService(private val context: Context) {

    internal val applicationContext: Context get() = context.applicationContext
    private val originals = LocalOriginals(context.applicationContext)

    internal fun originalFor(directory: String, legacyDir: String = ""): File? =
        originals.resolveOriginal(directory, legacyDir)

    internal fun removeOriginal(directory: String) = originals.remove(directory)

    internal fun removeBundle(directory: String) {
        bundleDirectory(directory)?.deleteRecursively()
    }

    internal fun bundleDirectory(directory: String): File? {
        if (directory.isBlank()) return null
        return try {
            val target = File(directory).canonicalFile
            target.takeIf { it.parentFile == bundlesRoot.canonicalFile && it.name.startsWith("zip-") }
        } catch (_: java.io.IOException) {
            null
        }
    }

    internal fun discard(prepared: PreparedImport) {
        removeOriginal(prepared.originalDir)
        if (prepared.kind == DocKind.ZIP) removeBundle(prepared.bundleDir)
    }

    /** 网页包落盘根目录。每个包一个子目录，删文档时整目录一起删。 */
    private val bundlesRoot: java.io.File
        get() = java.io.File(context.filesDir, "bundles").apply { mkdirs() }

    /**
     * 读 `content://` 或 `file://`。
     *
     * 文件名优先取 `OpenableColumns.DISPLAY_NAME`（微信、QQ 传过来的文件常常
     * 在 Uri 上只剩一串数字）；拿不到才退回 Uri 末段。
     */
    suspend fun readUri(uri: Uri): ImportAttempt = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.readLocalFile() }
        }.getOrElse { failure ->
            if (failure is CancellationException) throw failure
            if (failure is FileLimitException) {
                return@withContext ImportAttempt.Failed(name, ImportStep.READ, "文件超过 48 MB，无法在此版本导入。")
            }
            null
        }
        if (bytes == null) {
            return@withContext ImportAttempt.Failed(
                fileName = name.ifBlank { uri.toString() },
                step = ImportStep.READ,
                detail = "打不开这个文件：系统没有授予读取权限，或文件已被移动。",
            )
        }
        if (bytes.isEmpty()) {
            return@withContext ImportAttempt.Failed(
                fileName = name.ifBlank { uri.toString() },
                step = ImportStep.READ,
                detail = "文件是空的。",
            )
        }
        ImportAttempt.Raw(RawFile(name = name.ifBlank { fallbackName(mime) }, mime = mime, bytes = bytes))
    }

    /** 读 + 解析，一条龙。SAF / ACTION_VIEW 走这条。 */
    suspend fun importUri(uri: Uri): ImportAttempt = when (val read = readUri(uri)) {
        is ImportAttempt.Failed -> read
        is ImportAttempt.Raw -> importBytes(read.file.name, read.file.bytes, read.file.mime)
        is ImportAttempt.Ready -> read
    }

    /**
     * 字节 → 可落库的文档。ACTION_SEND 与测试走这条。
     *
     * 格式判定**先看魔数再看扩展名**：微信把 `.md` 改名成 `.txt`、把网页包
     * 改名成 `.zip.txt` 都发生过；反过来，一个真的 ZIP 无论叫什么名字都能解。
     */
    suspend fun importBytes(
        name: String,
        bytes: ByteArray,
        mime: String? = null,
        displayTitle: String? = null,
    ): ImportAttempt {
        var ready: PreparedImport? = null
        try {
            return withContext(Dispatchers.IO) {
                val fileName = name.substringAfterLast('/').ifBlank { "未命名" }
                if (bytes.isEmpty()) return@withContext ImportAttempt.Failed(fileName, ImportStep.READ, "文件是空的。")
                if (bytes.size > MAX_FILE_BYTES) {
                    return@withContext ImportAttempt.Failed(fileName, ImportStep.READ, "文件超过 48 MB，无法在此版本导入。")
                }
                val stored = try {
                    originals.store(bytes)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    return@withContext ImportAttempt.Failed(fileName, ImportStep.READ, "存不下原文件。请检查设备可用存储空间。")
                }
                try {
                    val parsed = prepare(fileName, bytes, mime, stored, displayTitle)
                    if (parsed !is ImportAttempt.Ready) return@withContext parsed
                    val fingerprint = originals.fingerprint(bytes)
                    val prepared = parsed.prepared.copy(
                        originalDir = checkNotNull(stored.parentFile).name,
                        contentDigest = fingerprint.removePrefix("sha256:"),
                        source = if (parsed.prepared.kind.retainsOriginal) fingerprint else parsed.prepared.source,
                    )
                    ready = prepared
                    ImportAttempt.Ready(prepared)
                } finally {
                    if (ready == null) originals.remove(stored.parent.orEmpty())
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { ready?.let(::discard) }
            throw e
        }
    }

    private fun prepare(fileName: String, bytes: ByteArray, mime: String?, stored: File, displayTitle: String?): ImportAttempt {
        val byName = BundleCodec.kindOf(fileName)
        val expected = byName ?: FormatInput.byMime(mime)
        if (BundleCodec.looksLikeZip(bytes)) return importPackage(fileName, bytes, expected, stored)
        if (FormatInput.isPdf(bytes)) return importOriginal(fileName, bytes, DocKind.PDF, stored)
        if (CompoundFile.looksLike(bytes)) {
            val suffix = fileName.substringAfterLast('.', "").lowercase()
            val compound = runCatching { CompoundFile(bytes) }.getOrNull()
            val workbook = compound?.hasStream("Workbook") == true || compound?.hasStream("Book") == true
            if (workbook || suffix == "xls" || expected == DocKind.XLSX) {
                return importOriginal(fileName, bytes, DocKind.XLSX, stored)
            }
            if (compound?.hasStream("PowerPoint Document") == true || suffix == "ppt" || expected == DocKind.PPTX) {
                return importOriginal(fileName, bytes, DocKind.PPTX, stored)
            }
            return importOriginal(fileName, bytes, DocKind.DOC, stored)
        }
        if (expected == DocKind.CSV && readableText(bytes)) {
            return importOriginal(fileName, bytes, DocKind.CSV, stored)
        }
        if (expected?.retainsOriginal == true || expected == DocKind.ZIP) {
            return ImportAttempt.Failed(fileName, ImportStep.PARSE, "文件内容与扩展名或类型不符，或原文件已损坏。")
        }
        val kind = byName ?: sniffKind(bytes, mime)
            ?: return ImportAttempt.Failed(
                fileName,
                ImportStep.UNSUPPORTED,
                "认不出这是哪种文件。可导入 Word、PDF、EPUB、PPTX、XLSX、CSV、TSV、Markdown、HTML、TXT 和网页包。",
            )

        if (!readableText(bytes)) {
            return ImportAttempt.Failed(
                fileName,
                ImportStep.UNSUPPORTED,
                "这是一个二进制文件，不是文本稿。",
            )
        }

        val text = decodeText(bytes)
        return try {
            val parsed = when (kind) {
                DocKind.MARKDOWN -> BundleCodec.parseMarkdown(text, fallbackTitle(fileName))
                DocKind.HTML -> BundleCodec.parseHtml(text, fallbackTitle(fileName))
                DocKind.TEXT -> {
                    val document = BundleCodec.parseText(text, fallbackTitle(fileName))
                    if (displayTitle.isNullOrBlank()) document else document.copy(title = displayTitle)
                }
                else -> error("该格式需要专用阅读器")
            }
            if (parsed.plainText.isBlank()) {
                return ImportAttempt.Failed(
                    fileName,
                    ImportStep.PARSE,
                    "文件打开了，但里面没有可读的正文。",
                )
            }
            ImportAttempt.Ready(
                PreparedImport(
                    name = fileName,
                    kind = kind,
                    source = text,
                    parsed = parsed,
                    blocksJson = BlocksCodec.encode(parsed.blocks),
                    bundleDir = "",
                    bundleJson = "",
                    bundle = emptyList(),
                    sizeBytes = bytes.size.toLong(),
                ),
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ImportAttempt.Failed(fileName, ImportStep.PARSE, "解析出错：${e.message ?: e::class.simpleName}")
        }
    }

    private fun importPackage(fileName: String, bytes: ByteArray, expected: DocKind?, stored: File): ImportAttempt =
        try {
            val actual = FormatInput.zipKind(stored)
            when {
                actual != DocKind.ZIP -> importOriginal(fileName, bytes, actual, stored)
                expected?.retainsOriginal == true ->
                    ImportAttempt.Failed(fileName, ImportStep.PARSE, "文件包缺少该格式必需的正文。")
                else -> importZip(fileName, bytes)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ImportAttempt.Failed(fileName, ImportStep.PARSE, e.message ?: "无法读取这个文件包。")
        }

    private fun importOriginal(fileName: String, bytes: ByteArray, kind: DocKind, file: File): ImportAttempt {
        val title = fallbackTitle(fileName)
        return try {
            var resolvedKind = kind
            val parsed = when (kind) {
                DocKind.DOCX -> DocxParser.parse(bytes, title)
                DocKind.DOC -> BundleCodec.parseText(BinaryWord.text(bytes), title)
                DocKind.EPUB, DocKind.EPUB_LAYOUT -> {
                    val book = EpubParser.parse(bytes)
                    if (book.hasFixedLayout) {
                        require(book.chapters.all { it.mediaType in EpubParser.pageTypes }) {
                            "这本混合版式 EPUB 包含不支持的章节格式。"
                        }
                        resolvedKind = DocKind.EPUB_LAYOUT
                    }
                    parseEpub(book, title)
                }
                DocKind.PDF -> LocalReader.openPdf(file).use { pdf ->
                    require(pdf.pageCount > 0) { "PDF 中没有可读页面。" }
                    withOffsets(title, listOf(Block(BlockKind.PARAGRAPH, "PDF · ${pdf.pageCount} 页")))
                }
                DocKind.PPTX -> presentationIndex(title, readPresentation(bytes))
                DocKind.XLSX -> workbookIndex(title, readExcelWorkbook(bytes))
                DocKind.CSV -> withOffsets(title, listOf(Block(BlockKind.PARAGRAPH,
                    "文本表格 · ${Delimited.parse(decodeText(bytes), if (fileName.endsWith(".tsv", true)) '\t' else ',').sheets.single().maxRow} 行")))
                else -> error("该格式不能保存为原件。")
            }
            require(parsed.plainText.isNotBlank() || parsed.blocks.isNotEmpty()) { "文件里没有可读内容。" }
            ImportAttempt.Ready(PreparedImport(
                name = fileName, kind = resolvedKind, source = "", parsed = parsed,
                blocksJson = BlocksCodec.encode(parsed.blocks), bundleDir = "",
                bundleJson = "", bundle = emptyList(), sizeBytes = bytes.size.toLong(),
            ))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val message = if (e is SecurityException && kind == DocKind.PDF) "这份 PDF 需要密码或使用不兼容的加密方式。"
                else e.message?.take(140) ?: "结构不完整或内容不兼容。"
            ImportAttempt.Failed(fileName, ImportStep.PARSE, message)
        }
    }

    private fun parseEpub(book: Book, fallback: String): ParsedDoc {
        val chapters = book.chapters.flatMapIndexed { index, chapter ->
            val label = chapter.title ?: "第 ${index + 1} 章"
            if (chapter.mediaType == "image/svg+xml") {
                return@flatMapIndexed listOf(Block(BlockKind.HEADING, label, level = 2))
            }
            val parsed = BundleCodec.parseHtml(chapter.html, label)
            val blocks = parsed.blocks.map { block ->
                if (block.kind == BlockKind.IMAGE) block.copy(href = epubPicturePath(chapter.path, block.href)) else block
            }
            if (blocks.firstOrNull()?.kind == BlockKind.HEADING) blocks
            else listOf(Block(BlockKind.HEADING, parsed.title, level = 2)) + blocks
        }
        require(book.hasFixedLayout || chapters.any { it.kind != BlockKind.HEADING && it.plain.isNotBlank() }) {
            "这本 EPUB 没有可重排的正文。"
        }
        return withOffsets(book.title?.takeIf { it.isNotBlank() } ?: fallback, chapters)
    }

    private fun epubPicturePath(chapter: String, relative: String?): String? = runCatching {
        if (relative.isNullOrBlank()) return null
        val target = java.net.URI(relative.replace(" ", "%20"))
        if (target.isAbsolute || target.rawAuthority != null || target.path.startsWith('/')) return null
        val base = java.net.URI(null, null, "/" + chapter, null)
        val path = base.resolve(target).normalize().path.removePrefix("/")
        path.takeUnless { '\\' in it || it.split('/').any { part -> part == ".." } }
    }.getOrNull()

    private suspend fun InputStream.readLocalFile(): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_FILE_BYTES) throw FileLimitException()
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }

    private class FileLimitException : java.io.IOException()

    private fun readableText(bytes: ByteArray): Boolean = utf16Bom(bytes) != null || BundleCodec.looksLikeText(bytes)

    private fun utf16Bom(bytes: ByteArray): java.nio.charset.Charset? {
        if (bytes.size < 2) return null
        return when (bytes[0].toInt() and 0xff to (bytes[1].toInt() and 0xff)) {
            0xff to 0xfe -> Charsets.UTF_16LE
            0xfe to 0xff -> Charsets.UTF_16BE
            else -> null
        }
    }

    /**
     * ZIP 网页包。
     *
     * 入口挑 `index.html`，没有就第一个 `.html`。整包所有文件都进 `bundleJson`——
     * 少存一个文件，打开时就会少一张图，而失败现场在用户手里，我们看不到。
     * 入口页的正文另外解析一份进 `blocksJson`，这样「静读」档不依赖 zip 也能划线。
     */
    private fun importZip(fileName: String, bytes: ByteArray): ImportAttempt {
        val entries = try {
            BundleCodec.unzip(bytes)
        } catch (e: Exception) {
            return ImportAttempt.Failed(fileName, ImportStep.UNZIP, "这个 zip 打不开：${e.message ?: "格式不完整"}")
        }
        if (entries.isEmpty()) {
            return ImportAttempt.Failed(fileName, ImportStep.UNZIP, "zip 里没有文件。")
        }
        val entry = BundleCodec.pickEntry(entries)
            ?: return ImportAttempt.Failed(fileName, ImportStep.UNZIP, "zip 里没有 HTML 页面，不知道打开哪一个。")

        val html = BundleCodec.absolutize(entry.text())
        val parsed = try {
            BundleCodec.parseHtml(html, fallbackTitle(fileName))
        } catch (e: Exception) {
            return ImportAttempt.Failed(fileName, ImportStep.PARSE, "入口页解析出错：${e.message ?: "未知"}")
        }
        if (parsed.plainText.isBlank()) {
            return ImportAttempt.Failed(
                fileName,
                ImportStep.PARSE,
                "入口页 ${entry.path} 里没有可读正文（可能整页由脚本渲染）。切到「演算」档仍可查看。",
            )
        }
        // 落盘优先：600 MB 的包不该变成一个 800 MB 的 TEXT 单元格。
        // 落盘失败（存储满、权限）才退回 JSON，宁可慢也不能丢内容。
        val bundleDir = BundleCodec.writeTo(
            java.io.File(bundlesRoot, "zip-" + System.nanoTime().toString(36)),
            entries,
        )
        return ImportAttempt.Ready(
            PreparedImport(
                name = fileName,
                kind = DocKind.ZIP,
                source = html,
                parsed = parsed,
                blocksJson = BlocksCodec.encode(parsed.blocks),
                bundleDir = bundleDir ?: "",
                bundleJson = if (bundleDir == null) BundleCodec.encode(entries) else "",
                bundle = entries,
                sizeBytes = bytes.size.toLong(),
                entryPath = entry.path,
            )
        )
    }

    /**
     * 首次启动的两份示例。
     *
     * 真实可读、可划线的东西，不是占位符——空态截图好看不解决问题，
     * 用户第一眼要看见「这里能划线」。
     */
    suspend fun seedSamples() {
        val app = context.applicationContext as? app.quandian.QuandianApp ?: return
        if (app.db.docs().count() > 0) return
        SAMPLES.forEach { (name, text) ->
            runCatching { app.documents.importBytes(name, text.toByteArray()) }
        }
    }

    // ── 内部 ──────────────────────────────────────────────

    private fun displayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** Uri 没有名字又没有 mime 时的兜底名。 */
    private fun fallbackName(mime: String): String = when {
        FormatInput.byMime(mime) != null -> "未命名." + FormatInput.defaultExtension(FormatInput.byMime(mime)!!, mime)
        mime.contains("markdown") -> "未命名.md"
        mime.contains("html") -> "未命名.html"
        mime.contains("zip") -> "未命名.zip"
        else -> "未命名.txt"
    }

    private fun fallbackTitle(fileName: String): String =
        fileName.substringBeforeLast('.').ifBlank { "未命名" }

    /**
     * 没有扩展名时靠内容猜。
     *
     * 只做保守判断：看清有没有 `<html` / `<body` 这类标记。猜错成 HTML 的代价是
     * 正文被剥光，比猜成纯文本更糟，所以宁可选 TEXT。
     */
    private fun sniffKind(bytes: ByteArray, mime: String?): DocKind? {
        if (mime != null) {
            when {
                mime.contains("markdown") -> return DocKind.MARKDOWN
                mime.contains("html") -> return DocKind.HTML
                mime == "text/plain" -> return DocKind.TEXT
            }
        }
        val head = runCatching { bytes.toString(Charsets.UTF_8).take(2048).lowercase() }.getOrNull() ?: return null
        if (head.contains("<html") || head.contains("<!doctype html") || head.contains("<body")) return DocKind.HTML
        return DocKind.TEXT
    }

    /**
     * 文本解码：UTF-8 优先，失败退 GB18030。
     *
     * 国内导出的 txt 有相当一部分是 GBK。用 UTF-8 硬读会得到满地方块，
     * 而 `CharsetDecoder` 的 REPORT 模式能干净地判定「这不是 UTF-8」。
     */
    internal fun decodeText(bytes: ByteArray): String {
        utf16Bom(bytes)?.let { return stripBom(bytes.toString(it)) }
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        if (utf8 != null) return stripBom(utf8)
        val gbk = runCatching {
            java.nio.charset.Charset.forName("GB18030")
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        }.getOrNull()
        return stripBom(gbk ?: bytes.toString(Charsets.UTF_8))
    }

    private fun stripBom(s: String): String =
        if (s.startsWith('\uFEFF')) s.substring(1) else s

    companion object {
        /** 示例稿。内容真实可读，且足够长到能测出锚点与滚动的行为。 */
        val SAMPLES: List<Pair<String, String>> = listOf(
            "示例·怎么用.md" to """
                # 怎么用

                这个 App 干一件事：**你在手机上读文件，可以随时划线、写批注，读完导出带走。**

                支持 Markdown、HTML、Word（.docx）、纯文本、网页压缩包。

                ## 三步

                1. **导入**：点右下角 + 号，或者在微信里选「用其他应用打开」。
                2. **划线**：长按正文一段话，会浮出三个按钮——重点、疑问、摘录。点一个。
                3. **写批注**：右边会出现一条卡片，点它就能写字。

                读完点右上角「导出」，所有划线会带编号排成一份文件，可以复制或分享。

                ## 三个按钮是什么意思

                - **重点**：这段话有用，我要记住。红色。
                - **疑问**：这段话我没看懂，或者不同意。蓝色。
                - **摘录**：这段话我要引用。绿色。

                就这么三个。不需要记别的。

                ## 划错了怎么办

                右边卡片上有「删除」。删掉就没了，原文还在。

                ## 文件会传到网上吗

                导入的文件保存在手机里。用「局域网传书」时，在同一网络的电脑上输入手机显示的网址和接收码，就能把材料直接发到手机。
                离开接收页面，手机会关闭接收。卸载前可以先到设置中备份书架。

                ---

                下面这段可以拿来试手：

                一份四十页的报告，在手机上打开，读完你带不走任何东西。
                收藏只能标整个文件，搜索只搜文件名，想回看某一段只能重新滚。

                长按上面这句，选「重点」，右边就会出现一张卡片。
            """.trimIndent(),

            "示例·一篇被批注过的文章.html" to """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                  <meta charset="utf-8">
                  <title>周报：这一周做了什么</title>
                </head>
                <body>
                  <h1>周报：这一周做了什么</h1>
                  <p>这周只做了一件事：把划线的定位方式从「存坐标」改成「存引文」。</p>
                  <h2>为什么要改</h2>
                  <p>原来的做法是记住这段话在第几百个字符。用户一换字号，字符位置就全变了，划线跑到别的地方去。</p>
                  <p>现在改成记住「这句话本身」，加上前后各三十来个字。文件被改过、段落前移，都还能找回来。</p>
                  <h2>下周</h2>
                  <ul>
                    <li>把批注卡片对齐到原文那一行</li>
                    <li>导出时给每条划线编号</li>
                    <li>处理「原文被改动、找不到原句」的情况</li>
                  </ul>
                  <p>凡是能用排版解释的增长，都不要记在产品头上。</p>
                </body>
                </html>
            """.trimIndent(),
        )
    }
}
