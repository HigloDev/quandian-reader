package app.quandian.core.md

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.ParsedDoc
import app.quandian.core.model.Span
import app.quandian.core.model.SpanStyle

/**
 * Markdown → List<Block>。
 *
 * 自己写而不是上库，唯一原因：锚点要用「全文字符偏移」。第三方的
 * markdown → HTML → WebView 那条链路，偏移丢在渲染层里拿不回来。
 *
 * 支持：ATX 标题、段落（含懒续行）、粗斜体删除线高亮、行内码、链接、图片、
 * 围栏代码、引用与 Obsidian callout、有序无序与任务列表、表格、分割线。
 * 不支持（明确）：脚注、数学公式、HTML 直通。
 */
object MarkdownParser {

    private val CALLOUT_MARK = mapOf(
        "note" to "记", "info" to "记", "tip" to "诀", "hint" to "诀",
        "important" to "要", "warning" to "警", "caution" to "警", "danger" to "危",
        "error" to "误", "bug" to "虫", "example" to "例", "quote" to "引",
        "cite" to "引", "abstract" to "摘", "summary" to "摘", "todo" to "办",
        "success" to "成", "done" to "成", "question" to "问", "help" to "问",
        "faq" to "问", "failure" to "败", "fail" to "败", "missing" to "缺",
    )

    fun parse(src: String, fallbackTitle: String = "未命名"): ParsedDoc {
        val lines = src.replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ").split('\n')
        val out = ArrayList<Block>()
        var i = 0
        var title: String? = null
        var blockOrdinal = 0

        fun emit(
            kind: BlockKind,
            plain: String,
            spans: List<Span> = emptyList(),
            level: Int = 0,
            href: String? = null,
            lang: String? = null,
            rows: List<List<String>> = emptyList(),
            calloutKind: String? = null,
            calloutTitle: String? = null,
        ) {
            out.add(
                Block(
                    kind = kind, plain = plain, spans = spans, level = level,
                    startInDoc = 0, ordinal = blockOrdinal++,
                    href = href, lang = lang, rows = rows,
                    calloutKind = calloutKind, calloutTitle = calloutTitle,
                )
            )
        }

        while (i < lines.size) {
            val line = lines[i]

            if (line.isBlank()) { i++; continue }

            // 围栏代码
            val fence = Regex("^\\s{0,3}(`{3,}|~{3,})\\s*([\\w+-]*)\\s*$").find(line)
            if (fence != null) {
                val mark = fence.groupValues[1][0]
                val len = fence.groupValues[1].length
                val lang = fence.groupValues[2].ifBlank { null }
                val buf = StringBuilder()
                i++
                val closer = Regex("^\\s{0,3}${Regex.escape(mark.toString())}{$len,}\\s*$")
                while (i < lines.size && !closer.matches(lines[i])) {
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(lines[i]); i++
                }
                i++ // 跳过收尾围栏
                emit(BlockKind.CODE, buf.toString(), lang = lang)
                continue
            }

            // 分割线
            if (Regex("^\\s{0,3}(?:(?:\\*\\s*){3,}|(?:-\\s*){3,}|(?:_\\s*){3,})$").matches(line)) {
                emit(BlockKind.DIVIDER, ""); i++; continue
            }

            // 标题
            val h = Regex("^\\s{0,3}(#{1,6})\\s+(.+?)\\s*#*\\s*$").find(line)
            if (h != null) {
                val level = h.groupValues[1].length
                val raw = h.groupValues[2]
                val inl = Inline.parse(raw)
                if (level == 1 && title == null) title = inl.plain
                emit(BlockKind.HEADING, inl.plain, inl.spans, level)
                i++; continue
            }

            // 表格：本行含 | 且下一行是分隔行
            if (line.contains('|') && i + 1 < lines.size &&
                Regex("^\\s*\\|?[\\s:|-]*-[\\s:|-]*\\|?\\s*$").matches(lines[i + 1])
            ) {
                val head = splitRow(line)
                i += 2
                val rows = ArrayList<List<String>>()
                rows.add(head.map { Inline.parse(it).plain })
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                    rows.add(splitRow(lines[i]).map { Inline.parse(it).plain })
                    i++
                }
                emit(BlockKind.TABLE, rows.joinToString("\n") { it.joinToString(" ") }, rows = rows)
                continue
            }

            // 引用 / callout
            if (Regex("^\\s{0,3}>").containsMatchIn(line)) {
                val buf = ArrayList<String>()
                while (i < lines.size && Regex("^\\s{0,3}>").containsMatchIn(lines[i])) {
                    buf.add(lines[i].replaceFirst(Regex("^\\s{0,3}>\\s?"), ""))
                    i++
                }
                val co = Regex("^\\[!(\\w+)]\\[?[+-]?]?\\s*(.*)$").find(buf.firstOrNull().orEmpty())
                if (co != null) {
                    val kind = co.groupValues[1].lowercase()
                    val label = co.groupValues[2].ifBlank { CALLOUT_MARK[kind] ?: "记" }
                    val body = buf.drop(1).joinToString("\n").trim()
                    val inl = Inline.parse(body)
                    emit(
                        BlockKind.CALLOUT, inl.plain, inl.spans,
                        calloutKind = kind, calloutTitle = label.trim(),
                    )
                } else {
                    val body = buf.joinToString("\n").trim()
                    val inl = Inline.parse(body)
                    emit(BlockKind.QUOTE, inl.plain, inl.spans)
                }
                continue
            }

            // 列表
            val ulRe = Regex("^(\\s*)([-*+])\\s+(.*)$")
            val olRe = Regex("^(\\s*)(\\d{1,9})[.)]\\s+(.*)$")
            val m = ulRe.find(line) ?: olRe.find(line)
            if (m != null) {
                val baseIndent = m.groupValues[1].length
                while (i < lines.size) {
                    val cur = lines[i]
                    val mm = ulRe.find(cur) ?: olRe.find(cur) ?: break
                    if (mm.groupValues[1].length < baseIndent) break
                    if (mm.groupValues[1].length > baseIndent) {
                        // 子列表：吞进上一项，简单当续行处理
                        i++
                        continue
                    }
                    var text = mm.groupValues[3]
                    i++
                    while (i < lines.size && lines[i].isNotBlank() &&
                        ulRe.find(lines[i]) == null && olRe.find(lines[i]) == null &&
                        !Regex("^\\s{0,3}#{1,6}\\s").containsMatchIn(lines[i]) &&
                        !Regex("^\\s{0,3}>").containsMatchIn(lines[i])
                    ) {
                        text += " " + lines[i].trim(); i++
                    }
                    // 有序列表保留序号：不然「第 3 条」这个顺序信息就丢了。
                    // 序号来自源文本（md 里本来就写着），不是自己数的——用户可能从 5 开始。
                    val isOrdered = olRe.find(cur) != null
                    val number = if (isOrdered) mm.groupValues[2] else ""
                    val task = Regex("^\\[([ xX])]\\s*(.*)$").find(text)
                    val bodyText = when {
                        task != null -> {
                            val done = task.groupValues[1].equals("x", true)
                            (if (done) "☑ " else "☐ ") + task.groupValues[2]
                        }
                        isOrdered -> "$number. $text"
                        else -> text
                    }
                    val inl = Inline.parse(bodyText)
                    emit(BlockKind.LIST_ITEM, inl.plain, inl.spans, level = baseIndent / 2)
                }
                continue
            }

            // 段落（含懒续行）
            val buf = StringBuilder(line.trim())
            i++
            while (i < lines.size && lines[i].isNotBlank() &&
                !Regex("^\\s{0,3}#{1,6}\\s").containsMatchIn(lines[i]) &&
                !Regex("^\\s{0,3}(`{3,}|~{3,})").containsMatchIn(lines[i]) &&
                !Regex("^\\s{0,3}>").containsMatchIn(lines[i]) &&
                ulRe.find(lines[i]) == null && olRe.find(lines[i]) == null &&
                !Regex("^\\s{0,3}(?:(?:\\*\\s*){3,}|(?:-\\s*){3,}|(?:_\\s*){3,})$").matches(lines[i])
            ) {
                buf.append(' ').append(lines[i].trim()); i++
            }
            val inl = Inline.parse(buf.toString())
            emit(BlockKind.PARAGRAPH, inl.plain, inl.spans)
        }

        // 计算每一块在全文里的起始偏移
        val sb = StringBuilder()
        val fixed = ArrayList<Block>(out.size)
        out.forEachIndexed { idx, b ->
            if (idx > 0) sb.append('\n')
            fixed.add(b.copy(startInDoc = sb.length))
            sb.append(b.plain)
        }

        return ParsedDoc(
            title = title ?: fallbackTitle,
            blocks = fixed,
            plainText = sb.toString(),
        )
    }

    private fun splitRow(line: String): List<String> =
        line.trim().trim('|').split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
}

/** 行内解析：产出纯文本 + 强调片段。 */
object Inline {

    data class Result(val plain: String, val spans: List<Span>)

    fun parse(src: String): Result {
        val plain = StringBuilder()
        val spans = ArrayList<Span>()
        var i = 0

        fun pushStyle(start: Int, end: Int, style: SpanStyle) {
            if (end > start) spans.add(Span(start, end, setOf(style)))
        }

        while (i < src.length) {
            val c = src[i]

            // 行内码
            if (c == '`') {
                val close = src.indexOf('`', i + 1)
                if (close > i) {
                    val start = plain.length
                    plain.append(src, i + 1, close)
                    pushStyle(start, plain.length, SpanStyle.CODE)
                    i = close + 1
                    continue
                }
            }

            // 加粗 / 斜体 / 删除 / 高亮
            if (src.startsWith("**", i) || src.startsWith("__", i)) {
                val tok = src.substring(i, i + 2)
                val close = src.indexOf(tok, i + 2)
                if (close > i + 2) {
                    val start = plain.length
                    plain.append(src, i + 2, close)
                    pushStyle(start, plain.length, SpanStyle.BOLD)
                    i = close + 2
                    continue
                }
            }
            if (src.startsWith("~~", i)) {
                val close = src.indexOf("~~", i + 2)
                if (close > i + 2) {
                    val start = plain.length
                    plain.append(src, i + 2, close)
                    pushStyle(start, plain.length, SpanStyle.STRIKE)
                    i = close + 2
                    continue
                }
            }
            if (src.startsWith("==", i)) {
                val close = src.indexOf("==", i + 2)
                if (close > i + 2) {
                    val start = plain.length
                    plain.append(src, i + 2, close)
                    pushStyle(start, plain.length, SpanStyle.MARK)
                    i = close + 2
                    continue
                }
            }
            if (c == '*' || c == '_') {
                // 下划线不做词中强调：report_final_v3.html 不是斜体
                val prevIsWord = i > 0 && src[i - 1].isLetterOrDigit()
                val usable = c != '_' || !prevIsWord
                if (usable) {
                    val close = src.indexOf(c, i + 1)
                    val nextIsWord = close >= 0 && close + 1 < src.length && src[close + 1].isLetterOrDigit()
                    if (close > i + 1 && src.getOrNull(close + 1) != c &&
                        (c != '_' || !nextIsWord)) {
                        val start = plain.length
                        plain.append(src, i + 1, close)
                        pushStyle(start, plain.length, SpanStyle.ITALIC)
                        i = close + 1
                        continue
                    }
                }
            }

            // 链接 / 图片：只取可见文字，href 记下来
            if (c == '[') {
                val closeBracket = src.indexOf(']', i + 1)
                if (closeBracket > i && src.getOrNull(closeBracket + 1) == '(') {
                    val closeParen = src.indexOf(')', closeBracket + 2)
                    if (closeParen > closeBracket) {
                        val text = src.substring(i + 1, closeBracket)
                        val href = src.substring(closeBracket + 2, closeParen).substringBefore(' ')
                        val start = plain.length
                        plain.append(text)
                        spans.add(Span(start, plain.length, emptySet(), href))
                        i = closeParen + 1
                        continue
                    }
                }
            }
            if (c == '!' && src.getOrNull(i + 1) == '[') {
                // 图片语法在行内时只保留 alt
                val closeBracket = src.indexOf(']', i + 2)
                if (closeBracket > i) {
                    val alt = src.substring(i + 2, closeBracket)
                    val start = plain.length
                    plain.append("［图：").append(alt).append("］")
                    pushStyle(start, plain.length, SpanStyle.ITALIC)
                    val closeParen = src.indexOf(')', closeBracket + 1)
                    i = if (closeParen > closeBracket) closeParen + 1 else closeBracket + 1
                    continue
                }
            }
            if (c == '\\' && i + 1 < src.length) {
                plain.append(src[i + 1]); i += 2; continue
            }

            plain.append(c)
            i++
        }

        return Result(plain.toString(), spans.sortedBy { it.start })
    }
}
