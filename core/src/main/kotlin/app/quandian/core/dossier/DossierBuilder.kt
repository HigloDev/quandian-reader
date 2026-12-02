package app.quandian.core.dossier

import app.quandian.core.model.Mark
import app.quandian.core.model.Pen

/**
 * 一条「证物」：引文 + 批注 + 出处。
 */
data class Exhibit(
    val no: Int,
    val quote: String,
    val note: String,
    val pen: Pen,
    val docName: String,
    val whenText: String,
    val sourceLocation: String? = null,
)

/**
 * 圈点本。
 *
 * 这一步是这个产品真正的出口——读者拿走的不是文件，是被自己筛过一遍的文件。
 * 输出是单文件、无外链，可以直接发出去或存进任何笔记工具。
 */
object DossierBuilder {

    fun titleOf(docTitle: String?, single: Boolean): String =
        if (single && !docTitle.isNullOrBlank()) "$docTitle · 圈点本" else "圈点本"

    fun toMarkdown(title: String, exhibits: List<Exhibit>, dateText: String): String {
        val sb = StringBuilder()
        sb.append("# ").append(title).append("\n\n")
        sb.append("> ").append(exhibits.size).append(" 处圈点 · ").append(dateText).append("\n\n")
        exhibits.forEach { e ->
            sb.append("## 第 ").append(two(e.no)).append(" 处\n\n")
            if (e.quote.isNotBlank()) sb.append("> ").append(oneLine(e.quote)).append("\n\n")
            if (e.note.isNotBlank()) sb.append(e.note.trim()).append("\n\n")
            sb.append("*").append(e.docName).append(" · ").append(e.pen.label)
            e.sourceLocation?.let { sb.append(" · ").append(it) }
            sb.append(" · ").append(e.whenText).append("*\n\n")
        }
        return sb.toString().trimEnd() + "\n"
    }

    fun toHtml(title: String, exhibits: List<Exhibit>, dateText: String): String {
        val css = """
            :root{--paper:#FBF9F5;--ink:#1A1815;--soft:#57514A;--faint:#6E675C;
                  --rule:#E4DED2;--ju:#B5342A}
            *{box-sizing:border-box}
            body{margin:0;background:var(--paper);color:var(--ink);
              font:16px/1.75 Georgia,"Songti SC",STSong,"Noto Serif CJK SC",serif;
              -webkit-font-smoothing:antialiased}
            .wrap{max-width:680px;margin:0 auto;padding:56px 26px 96px}
            h1{font-size:31px;line-height:1.24;margin:0 0 6px;letter-spacing:.01em}
            .sub{color:var(--faint);font-size:13px;margin:0 0 34px;
              font-family:-apple-system,"PingFang SC",sans-serif}
            .toc{border-top:1px solid var(--rule);border-bottom:1px solid var(--rule);
              padding:16px 0;margin:0 0 40px}
            .toc p{font-size:11px;letter-spacing:.12em;color:var(--faint);margin:0 0 8px;
              font-family:-apple-system,"PingFang SC",sans-serif}
            .toc ol{list-style:none;margin:0;padding:0;font-size:13.5px}
            .toc li{margin:0 0 5px}
            .toc a{color:var(--soft);text-decoration:none;border-bottom:1px solid transparent}
            .toc a:hover{color:var(--ju);border-bottom-color:var(--ju)}
            .ev{margin:0 0 38px;scroll-margin-top:20px}
            .no{font-size:11.5px;letter-spacing:.1em;color:var(--ju);margin:0 0 8px;
              font-family:-apple-system,"PingFang SC",sans-serif}
            blockquote{margin:0 0 10px;padding:2px 0 2px 16px;
              border-left:1px solid rgba(181,52,42,.42);color:var(--soft);
              font-size:15.5px;line-height:1.7}
            .note{margin:0 0 8px;font-size:15px;line-height:1.75;white-space:pre-wrap}
            .src{margin:0;font-size:11.5px;color:var(--faint);
              font-family:-apple-system,"PingFang SC",sans-serif}
            footer{margin-top:56px;padding-top:16px;border-top:1px solid var(--rule);
              font-size:11.5px;color:var(--faint);
              font-family:-apple-system,"PingFang SC",sans-serif}
            @media print{body{background:#fff}.wrap{padding:0}}
            @media (prefers-color-scheme:dark){
              :root{--paper:#16140F;--ink:#EDE6D8;--soft:#B0A694;--faint:#8E8474;
                    --rule:#322D24;--ju:#E8776A}
              blockquote{border-left-color:rgba(232,119,106,.5)}
            }
        """.trimIndent()

        val items = exhibits.joinToString("\n") { e ->
            buildString {
                append("""<section class="ev" id="ev${e.no}">""")
                append("""<p class="no">第 ${two(e.no)} 处</p>""")
                if (e.quote.isNotBlank()) append("<blockquote>").append(esc(oneLine(e.quote))).append("</blockquote>")
                if (e.note.isNotBlank()) append("""<p class="note">""").append(esc(e.note)).append("</p>")
                append("""<p class="src">""")
                append(esc(e.docName)).append(" · ").append(esc(e.pen.label))
                e.sourceLocation?.let { append(" · ").append(esc(it)) }
                append(" · ").append(esc(e.whenText))
                append("</p></section>")
            }
        }

        val toc = exhibits.joinToString("") { e ->
            val summary = e.quote.ifBlank { e.note }.ifBlank {
                listOfNotNull(e.docName, e.sourceLocation).joinToString(" · ")
            }
            """<li><a href="#ev${e.no}">${two(e.no)}　${esc(oneLine(summary).take(30))}</a></li>"""
        }

        return buildString {
            append("<!doctype html>\n<html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<meta name=\"color-scheme\" content=\"light dark\">")
            append("<title>").append(esc(title)).append("</title>")
            append("<style>").append(css).append("</style></head><body><div class=\"wrap\">")
            append("<h1>").append(esc(title)).append("</h1>")
            append("<p class=\"sub\">").append(exhibits.size).append(" 处圈点 · ")
            append(esc(dateText)).append("</p>")
            append("<div class=\"toc\"><p>目录</p><ol>").append(toc).append("</ol></div>")
            append(items)
            append("<footer>由圈点生成 · 墨迹只来自本机，没有经过任何服务器</footer>")
            append("</div></body></html>\n")
        }
    }

    fun fromMarks(
        marks: List<Mark>,
        docNames: Map<String, String>,
        dateText: String = "",
        textLocations: Map<String, String> = emptyMap(),
    ): List<Exhibit> = marks
        .filter { it.note.isNotBlank() || it.anchor.quote.isNotBlank() || it.format != null }
        .mapIndexed { i, m ->
            Exhibit(
                no = i + 1,
                quote = m.anchor.quote.ifBlank { m.format?.value.orEmpty() },
                note = m.note,
                pen = m.pen,
                docName = docNames[m.docId] ?: "已删除的文件",
                whenText = dateText,
                sourceLocation = m.format?.where()?.ifBlank { "位置待确认" } ?: listOfNotNull(m.reviewScope?.let { it.label + "修改意见" }, textLocations[m.id])
                    .joinToString(" · ").ifBlank { null },
            )
        }

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private fun esc(s: String) = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
