package app.quandian.core.html

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.ParsedDoc

/**
 * HTML → List<Block>。
 *
 * 只抽「可读正文」：标题、段落、列表、引用、代码、表格、图注。
 * 脚本、样式、导航、表单、iframe、媒体一律丢掉——这是「静读」档的地基，
 * 也是为什么静读档能保证零网络：它根本不认识那些标签。
 *
 * 不引第三方 HTML 解析器：需要精确的纯文本偏移，且只要一个子集。
 */
object HtmlToBlocks {

    private val DROP = setOf(
        "script", "style", "noscript", "nav", "iframe", "form", "input", "button",
        "select", "textarea", "svg", "canvas", "video", "audio", "object", "embed",
        "link", "meta", "head",
    )

    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    fun parse(source: String, fallbackTitle: String = "未命名"): ParsedDoc {
        val cleaned = source
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .replace(Regex("<(script|style|noscript)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE), "")

        val docTitle = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
            .find(cleaned)?.groupValues?.get(1)?.let { decode(Strip.tags(it)).trim() }

        val blocks = ArrayList<Block>()
        var ordinal = 0

        fun emit(kind: BlockKind, plain: String, level: Int = 0, href: String? = null, rows: List<List<String>> = emptyList(), calloutKind: String? = null) {
            if (kind != BlockKind.DIVIDER && plain.isBlank()) return
            blocks.add(
                Block(
                    kind = kind, plain = plain.trim(), level = level, ordinal = ordinal++,
                    href = href, rows = rows, calloutKind = calloutKind,
                )
            )
        }

        // 逐标签扫描
        var i = 0
        val sb = StringBuilder()
        val tagRe = Regex("<(/?)([a-zA-Z][\\w:-]*)((?:\\s+[^>]*)?)/?>")
        var pendingListDepth = 0

        while (i < cleaned.length) {
            val m = tagRe.find(cleaned, i)
            if (m == null) {
                sb.append(cleaned, i, cleaned.length)
                break
            }
            sb.append(cleaned, i, m.range.first)
            val closing = m.groupValues[1] == "/"
            val name = m.groupValues[2].lowercase()

            if (!closing && sb.isNotBlank()) {
                // 遇到块级开标签，先把之前的文本冲出去
                if (name in BLOCKISH) {
                    flushText(sb, ::emit, pendingListDepth)
                }
            }

            when {
                name in DROP -> {
                    // 跳过整段内容
                    val endRe = Regex("</$name\\s*>", RegexOption.IGNORE_CASE)
                    val close = endRe.find(cleaned, m.range.last + 1)
                    i = if (close != null) close.range.last + 1 else m.range.last + 1
                    continue
                }
                !closing && name in HEADINGS -> { sb.setLength(0) }
                !closing && name == "li" -> { flushText(sb, ::emit, pendingListDepth); pendingListDepth++ }
                closing && name == "li" -> {
                    flushText(sb, ::emit, pendingListDepth)
                    pendingListDepth = maxOf(0, pendingListDepth - 1)
                }
                !closing && (name == "p" || name == "div" || name == "section" || name == "article" || name == "header" || name == "footer" || name == "main") -> Unit
                closing && (name == "p" || name == "div" || name == "section" || name == "article" || name == "header" || name == "footer" || name == "main") -> flushText(sb, ::emit, pendingListDepth)
                closing && name in HEADINGS -> {
                    val level = name.last().digitToIntOrNull() ?: 2
                    emit(BlockKind.HEADING, Strip.tags(sb.toString()).trim(), level)
                    sb.setLength(0)
                }
                !closing && name == "blockquote" -> { flushText(sb, ::emit, 0); sb.setLength(0) }
                closing && name == "blockquote" -> { emit(BlockKind.QUOTE, Strip.tags(sb.toString()).trim()); sb.setLength(0) }
                !closing && name == "pre" -> {
                    val endRe = Regex("</pre\\s*>", RegexOption.IGNORE_CASE)
                    val close = endRe.find(cleaned, m.range.last + 1)
                    val body = if (close != null) cleaned.substring(m.range.last + 1, close.range.first) else ""
                    emit(BlockKind.CODE, Strip.tags(body).trimEnd())
                    i = if (close != null) close.range.last + 1 else cleaned.length
                    sb.setLength(0)
                    continue
                }
                !closing && name == "table" -> {
                    val endRe = Regex("</table\\s*>", RegexOption.IGNORE_CASE)
                    val close = endRe.find(cleaned, m.range.last + 1)
                    val body = if (close != null) cleaned.substring(m.range.last + 1, close.range.first) else ""
                    val rows = Regex("<tr[^>]*>([\\s\\S]*?)</tr>", RegexOption.IGNORE_CASE)
                        .findAll(body).map { tr ->
                            Regex("<t[hd][^>]*>([\\s\\S]*?)</t[hd]>", RegexOption.IGNORE_CASE)
                                .findAll(tr.groupValues[1])
                                .map { decode(Strip.tags(it.groupValues[1])).trim() }
                                .toList()
                        }.filter { it.isNotEmpty() }.toList()
                    if (rows.isNotEmpty()) emit(BlockKind.TABLE, rows.joinToString("\n") { it.joinToString(" ") }, rows = rows)
                    i = if (close != null) close.range.last + 1 else cleaned.length
                    sb.setLength(0)
                    continue
                }
                closing && name == "figcaption" -> {
                    emit(BlockKind.FIGCAPTION, Strip.tags(sb.toString()).trim())
                    sb.setLength(0)
                }
                closing && name == "br" -> sb.append('\n')
                name == "hr" -> { flushText(sb, ::emit, 0); emit(BlockKind.DIVIDER, "") }
            }
            i = m.range.last + 1
        }
        flushText(sb, ::emit, 0)

        val sb2 = StringBuilder()
        val fixed = blocks.mapIndexed { idx, b ->
            if (idx > 0) sb2.append('\n')
            val nb = b.copy(startInDoc = sb2.length)
            sb2.append(nb.plain)
            nb
        }

        val firstH1 = fixed.firstOrNull { it.kind == BlockKind.HEADING && it.level == 1 }?.plain
        return ParsedDoc(
            title = (docTitle ?: firstH1 ?: fallbackTitle).ifBlank { fallbackTitle },
            blocks = fixed,
            plainText = sb2.toString(),
        )
    }

    private val BLOCKISH = setOf(
        "p", "div", "section", "article", "header", "footer", "main", "li", "ul", "ol",
        "blockquote", "pre", "table", "h1", "h2", "h3", "h4", "h5", "h6", "figure", "br", "hr",
    )

    private fun flushText(
        sb: StringBuilder,
        emit: (BlockKind, String, Int, String?, List<List<String>>, String?) -> Unit,
        listDepth: Int,
    ) {
        val raw = sb.toString()
        sb.setLength(0)
        val text = decode(Strip.tags(raw)).replace(Regex("[ \\t\\u00A0]+"), " ").trim()
        if (text.isEmpty()) return
        if (listDepth > 0) emit(BlockKind.LIST_ITEM, text, listDepth - 1, null, emptyList(), null)
        else emit(BlockKind.PARAGRAPH, text, 0, null, emptyList(), null)
    }

    fun decode(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&mdash;", "—")
        .replace("&ndash;", "–")
        .replace("&hellip;", "…")
}

/** 剥标签。 */
object Strip {
    fun tags(s: String): String = s.replace(Regex("<[^>]*>"), " ")
}
