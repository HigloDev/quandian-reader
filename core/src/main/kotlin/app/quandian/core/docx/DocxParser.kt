package app.quandian.core.docx

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.ParsedDoc
import app.quandian.core.model.Span
import app.quandian.core.model.SpanStyle
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * .docx → List<Block>。
 *
 * docx 就是一个 zip：`word/document.xml` 是正文，`word/styles.xml` 与
 * `word/numbering.xml` 提供样式名与编号定义。这里只做「读文档」需要的子集：
 *
 *  - 段落 `w:p`：样式名判标题（Heading1–6 / 标题 1–6 / outlineLvl），
 *    对齐、缩进、段前段后间距读出来但只用于「是不是引用块」
 *  - 行内 `w:r`：粗体、斜体、下划线、删除线、上标下标、等宽
 *  - 列表 `w:numPr`：ilvl 层级 → LIST_ITEM 的 level
 *  - 表格 `w:tbl` → TABLE，单元格里的段落拍平成文本
 *  - 图片关系映射到包内资源；脚注作为可读的附注区
 *
 * 不做：修订痕迹、批注、页眉页脚、域代码求值、样式继承链的完整解算。
 * 这些的代价远大于「在手机上一段一段读」的收益。
 *
 * 纯 JVM：只用 java.util.zip 与自己写的 XML 扫描，不依赖 Android。
 */
object DocxParser {

    fun parse(bytes: ByteArray, fallbackTitle: String = "未命名"): ParsedDoc {
        val entries = unzip(bytes)
        val doc = entries["word/document.xml"]
            ?: throw IllegalArgumentException("这个 .docx 里找不到 word/document.xml")
        val styles = entries["word/styles.xml"]?.let { parseStyles(it) } ?: emptyMap()
        val numbering = entries["word/numbering.xml"]?.let { parseNumbering(it) } ?: emptyMap()
        val images = imageTargets(entries["word/_rels/document.xml.rels"].orEmpty())

        val blocks = ArrayList<Block>()
        val bulletCounter = HashMap<String, Int>()
        var ordinal = 0
        var title: String? = null

        fun emit(
            kind: BlockKind, plain: String, spans: List<Span> = emptyList(),
            level: Int = 0, rows: List<List<String>> = emptyList(), href: String? = null,
        ) {
            if (kind != BlockKind.DIVIDER && plain.isBlank()) return
            blocks.add(
                Block(
                    kind = kind, plain = plain, spans = spans, level = level,
                    startInDoc = 0, ordinal = ordinal++, rows = rows, href = href,
                )
            )
        }

        val body = doc.substringAfter("<w:body", doc).let { if (it === doc) doc else "<w:body$it" }

        // 逐个 w:p / w:tbl 扫。用一层简单状态机，不建 DOM——docx 正文动辄几十万字符，
        // 建树在手机上毫无必要。
        var i = 0
        while (i < body.length) {
            val p = body.indexOf("<w:p ", i).let { a ->
                val b = body.indexOf("<w:p>", i)
                when {
                    a == -1 -> b
                    b == -1 -> a
                    else -> minOf(a, b)
                }
            }
            val t = body.indexOf("<w:tbl>", i).let { a ->
                val b = body.indexOf("<w:tbl ", i)
                when {
                    a == -1 -> b
                    b == -1 -> a
                    else -> minOf(a, b)
                }
            }
            val next = when {
                p == -1 && t == -1 -> -1
                p == -1 -> t
                t == -1 -> p
                else -> minOf(p, t)
            }
            if (next == -1) break

            if (next == t) {
                val end = body.indexOf("</w:tbl>", t)
                if (end == -1) break
                val xml = body.substring(t, end)
                val rows = readTable(xml)
                if (rows.isNotEmpty()) {
                    emit(BlockKind.TABLE, rows.joinToString("\n") { it.joinToString(" ") }, rows = rows)
                }
                i = end + 8
                continue
            }

            val end = body.indexOf("</w:p>", p)
            if (end == -1) break
            val xml = body.substring(p, end)
            val para = readParagraph(xml, styles, numbering, bulletCounter)
            val pictures = Regex("""<(?:a:blip|v:imagedata)\b[^>]*?\br:(?:embed|id)="([^"]+)"""")
                .findAll(xml).mapNotNull { images[it.groupValues[1]] }.distinct().toList()
            if (para != null && para.plain.isNotBlank() && (pictures.isEmpty() || para.plain != "［图片］")) {
                if (para.kind == BlockKind.HEADING && para.level == 1 && title == null) {
                    title = para.plain
                }
                emit(para.kind, para.plain, para.spans, para.level, para.rows)
            }
            pictures.forEach { emit(BlockKind.IMAGE, it.substringAfterLast('/'), href = it) }
            i = end + 6
        }

        val footnotes = entries["word/footnotes.xml"]?.let { source ->
            Regex("""<w:footnote\b[^>]*w:id="(\d+)"[^>]*>(.*?)</w:footnote>""", RegexOption.DOT_MATCHES_ALL)
                .findAll(source).mapNotNull { m ->
                    val text = readRuns(m.groupValues[2]).first
                    if (text.isBlank()) null else "［${m.groupValues[1]}］$text"
                }.toList()
        }.orEmpty()
        if (footnotes.isNotEmpty()) {
            emit(BlockKind.HEADING, "脚注", level = 2)
            footnotes.forEach { emit(BlockKind.PARAGRAPH, it) }
        }

        // 计算全文偏移
        val sb = StringBuilder()
        val fixed = blocks.mapIndexed { idx, b ->
            if (idx > 0) sb.append('\n')
            val nb = b.copy(startInDoc = sb.length)
            sb.append(nb.plain)
            nb
        }

        return ParsedDoc(
            title = (title ?: fallbackTitle).ifBlank { fallbackTitle },
            blocks = fixed,
            plainText = sb.toString(),
        )
    }

    // ── 段落 ──────────────────────────────────────────────

    private class Para(
        val kind: BlockKind,
        val plain: String,
        val spans: List<Span>,
        val level: Int,
        val rows: List<List<String>> = emptyList(),
    )

    private fun readParagraph(
        xml: String,
        styles: Map<String, String>,
        numbering: Map<String, Int>,
        bulletCounter: MutableMap<String, Int>,
    ): Para? {
        val pPr = slice(xml, "<w:pPr>", "</w:pPr>") ?: sliceSelfClosing(xml, "<w:pPr")
        val styleId = pPr?.let { regexAttr(it, "w:pStyle", "w:val") }
        val outline = pPr?.let { regexAttr(it, "w:outlineLvl", "w:val") }?.toIntOrNull()
        val numId = pPr?.let { regexAttr(it, "w:numPr", "w:numId") }
            ?: pPr?.let { slice(it, "<w:numPr>", "</w:numPr>")?.let { n -> regexAttr(n, "w:numId", "w:val") } }
        val ilvl = pPr?.let { slice(it, "<w:numPr>", "</w:numPr>")?.let { n -> regexAttr(n, "w:ilvl", "w:val") } }?.toIntOrNull() ?: 0

        // 标题层级：先看样式名，再看 outlineLvl
        val headingLevel = headingLevelOf(styleId, styles) ?: outline?.let { it + 1 }?.takeIf { it in 1..6 }
        val isQuote = styleId != null && (
            styleId.equals("Quote", true) || styleId.equals("IntenseQuote", true) ||
                styleId.equals("BlockText", true) || styleId.startsWith("Quote", true)
            )

        val (plain, spans, hasImage) = readRuns(xml)

        if (plain.isBlank()) {
            // 只画了图的段落：给一行占位，别让读者以为漏了内容
            return if (hasImage) Para(BlockKind.PARAGRAPH, "［图片］", emptyList(), 0) else null
        }

        return when {
            headingLevel != null -> Para(BlockKind.HEADING, plain, spans, headingLevel)
            numId != null && numId != "0" && numbering.containsKey(numId) -> {
                // 无序列表不加符号：渲染层会画自己的圆点。
                // 有序列表把序号写进文本——不然「第 3 条」这个顺序信息就丢了。
                val ordered = numbering[numId] == 1
                val text = if (ordered) {
                    val idx = (bulletCounter[numId] ?: 0) + 1
                    bulletCounter[numId] = idx
                    "$idx. $plain"
                } else plain
                Para(BlockKind.LIST_ITEM, text, spans, ilvl)
            }
            isQuote -> Para(BlockKind.QUOTE, plain, spans, 0)
            else -> Para(BlockKind.PARAGRAPH, plain, spans, 0)
        }
    }

    /** 样式 id 或样式名里能不能读出标题层级。 */
    private fun headingLevelOf(styleId: String?, styles: Map<String, String>): Int? {
        if (styleId == null) return null
        val name = styles[styleId] ?: styleId
        val n = name.lowercase()
        // Heading1 / heading 1 / 标题 1 / Title
        for (k in 1..6) {
            if (n == "heading$k" || n == "heading $k" || n == "标题 $k" || n == "标题$k") return k
        }
        if (n == "title" || n == "标题") return 1
        if (n == "subtitle" || n == "副标题") return 2
        return null
    }

    private fun readRuns(xml: String): Triple<String, List<Span>, Boolean> {
        val sb = StringBuilder()
        val spans = ArrayList<Span>()
        var hasImage = false
        var i = 0

        while (i < xml.length) {
            val r = xml.indexOf("<w:r>", i).let { a ->
                val b = xml.indexOf("<w:r ", i)
                when {
                    a == -1 -> b
                    b == -1 -> a
                    else -> minOf(a, b)
                }
            }
            if (r == -1) break
            val rEnd = xml.indexOf("</w:r>", r)
            if (rEnd == -1) break
            val run = xml.substring(r, rEnd)

            if (run.contains("<w:drawing") || run.contains("<w:pict")) hasImage = true

            val rPr = slice(run, "<w:rPr>", "</w:rPr>")
            val style = HashSet<SpanStyle>(4)
            if (rPr != null) {
                if (hasOn(rPr, "w:b")) style.add(SpanStyle.BOLD)
                if (hasOn(rPr, "w:i")) style.add(SpanStyle.ITALIC)
                if (hasOn(rPr, "w:strike") || hasOn(rPr, "w:dstrike")) style.add(SpanStyle.STRIKE)
                val mono = regexAttr(rPr, "w:rFonts", "w:ascii")?.let { it.equals("Consolas", true) || it.equals("Courier New", true) } ?: false
                if (mono) style.add(SpanStyle.CODE)
            }

            // 文本节点：w:t（可能多个）+ w:tab + w:br。
            // j 是 run 内部的相对偏移——run 已经是 substring，不能再用 xml 的绝对偏移。
            var j = 0
            while (j < run.length) {
                val tOpen = run.indexOf("<w:t", j)
                val tabAt = run.indexOf("<w:tab/>", j)
                val brAt = run.indexOf("<w:br/>", j)
                val cand = listOf(tOpen, tabAt, brAt).filter { it >= 0 }
                if (cand.isEmpty()) break
                val at = cand.min()
                when (at) {
                    tOpen -> {
                        val gt = run.indexOf('>', tOpen)
                        if (gt == -1) break
                        val selfClosing = run[gt - 1] == '/'
                        if (selfClosing) { j = gt + 1; continue }
                        val close = run.indexOf("</w:t>", gt)
                        if (close == -1) break
                        val text = decodeXml(run.substring(gt + 1, close))
                        if (text.isNotEmpty()) {
                            val s = sb.length
                            sb.append(text)
                            if (style.isNotEmpty()) spans.add(Span(s, sb.length, style.toSet()))
                        }
                        j = close + 6
                    }
                    tabAt -> { sb.append('\t'); j = tabAt + 8 }
                    else -> { sb.append(' '); j = brAt + 7 }
                }
            }
            i = rEnd + 6
        }
        return Triple(sb.toString().trim(), spans, hasImage)
    }

    /** `<w:b/>` 或 `<w:b w:val="1"/>` 算开；`w:val="0"|"false"` 算关。 */
    private fun hasOn(rPr: String, tag: String): Boolean {
        val at = rPr.indexOf("<$tag")
        if (at == -1) return false
        val gt = rPr.indexOf('>', at)
        if (gt == -1) return false
        val head = rPr.substring(at, gt + 1)
        if (head.endsWith("/>")) return true
        val v = Regex("""w:val="([^"]*)"""").find(head)?.groupValues?.get(1)
        return v == null || (v != "0" && !v.equals("false", true))
    }

    // ── 表格 ──────────────────────────────────────────────

    private fun readTable(xml: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var i = 0
        while (true) {
            val tr = xml.indexOf("<w:tr", i)
            if (tr == -1) break
            val trEnd = xml.indexOf("</w:tr>", tr)
            if (trEnd == -1) break
            val row = xml.substring(tr, trEnd)
            val cells = ArrayList<String>()
            var j = 0
            while (true) {
                val tc = row.indexOf("<w:tc", j)
                if (tc == -1) break
                val tcEnd = row.indexOf("</w:tc>", tc)
                if (tcEnd == -1) break
                val cell = row.substring(tc, tcEnd)
                val (text, _, _) = readRuns(cell)
                cells.add(text)
                j = tcEnd + 7
            }
            if (cells.isNotEmpty()) rows.add(cells)
            i = trEnd + 7
        }
        return rows
    }

    // ── 样式与编号 ────────────────────────────────────────

    /** styleId → 样式名（Heading1 → "heading 1" 之类，随生成器不同）。 */
    private fun parseStyles(xml: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("""<w:style\b[^>]*w:styleId="([^"]+)"[^>]*>(.*?)</w:style>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).forEach { m ->
                val id = m.groupValues[1]
                val name = Regex("""<w:name w:val="([^"]*)"""").find(m.groupValues[2])?.groupValues?.get(1)
                if (name != null) out[id] = name
            }
        return out
    }

    /** numId → 是否有序（1 有序 / 0 无序）。 */
    private fun parseNumbering(xml: String): Map<String, Int> {
        val numToAbstract = HashMap<String, String>()
        Regex("""<w:num w:numId="([^"]+)"[^>]*>\s*<w:abstractNumId w:val="([^"]+)"\s*/>""")
            .findAll(xml).forEach { numToAbstract[it.groupValues[1]] = it.groupValues[2] }

        val abstractOrdered = HashMap<String, Int>()
        Regex("""<w:abstractNum w:abstractNumId="([^"]+)"[^>]*>(.*?)</w:abstractNum>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).forEach { m ->
                val id = m.groupValues[1]
                val fmt = Regex("""<w:numFmt w:val="([^"]*)"""").find(m.groupValues[2])?.groupValues?.get(1) ?: "bullet"
                abstractOrdered[id] = if (fmt == "bullet" || fmt == "none") 0 else 1
            }

        val out = HashMap<String, Int>()
        numToAbstract.forEach { (numId, abs) ->
            out[numId] = abstractOrdered[abs] ?: 0
        }
        return out
    }

    // ── zip 与 xml 小工具 ─────────────────────────────────

    private fun imageTargets(source: String): Map<String, String> = buildMap {
        val tags = Regex("""<Relationship\b[^>]+>""")
        val attr = Regex("""([\w:]+)="([^"]*)"""")
        tags.findAll(source).forEach { m ->
            val values = attr.findAll(m.value).associate { it.groupValues[1] to decodeXml(it.groupValues[2]) }
            val id = values["Id"] ?: return@forEach
            val target = values["Target"] ?: return@forEach
            if (values["TargetMode"] == "External" || values["Type"]?.endsWith("/image") != true) return@forEach
            if (target.startsWith("media/") && target.split('/').none { it == ".." } && ':' !in target && '\\' !in target) {
                put(id, "word/$target")
            }
        }
    }

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = HashMap<String, String>(8)
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            var guard = 0
            while (entry != null && guard++ < 4096) {
                val name = entry.name
                if (name in XML_PARTS) {
                    out[name] = zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return out
    }

    private val XML_PARTS = setOf("word/document.xml", "word/styles.xml", "word/numbering.xml",
        "word/footnotes.xml", "word/_rels/document.xml.rels")

    private fun slice(xml: String, open: String, close: String): String? {
        val a = xml.indexOf(open)
        if (a == -1) return null
        val b = xml.indexOf(close, a + open.length)
        if (b == -1) return null
        return xml.substring(a + open.length, b)
    }

    private fun sliceSelfClosing(xml: String, prefix: String): String? {
        val a = xml.indexOf(prefix)
        if (a == -1) return null
        val b = xml.indexOf('>', a)
        if (b == -1) return null
        return xml.substring(a, b + 1)
    }

    /** 从一段 xml 里取某个标签的属性值。 */
    private fun regexAttr(xml: String, tag: String, attr: String): String? {
        val re = Regex("""<$tag\b[^>]*\b${Regex.escape(attr)}="([^"]*)"""")
        return re.find(xml)?.groupValues?.get(1)
    }

    private fun decodeXml(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    /** 不信扩展名：docx 一定是 zip，且里面有 word/document.xml。 */
    fun looksLikeDocx(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return false
        return try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var e = zis.nextEntry
                var guard = 0
                while (e != null && guard++ < 512) {
                    if (e.name == "word/document.xml") return true
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
