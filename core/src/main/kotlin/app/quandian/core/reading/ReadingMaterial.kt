package app.quandian.core.reading

/**
 * 阅读材料：把一份文档整理成「章节 + 段落 + 批注」这一层纯数据。
 *
 * 导出与「交给 AI」都吃这一份模型。两件事共用同一套来源、段落、引文、批注，
 * 就不会出现「导出的段号和界面上看到的段号不一致」这类只能靠肉眼发现的问题。
 *
 * 这一层不碰文件、不碰 Android、不碰 Compose：可以在 JVM 上直接测。
 */

/** 一条批注在材料里的样子。段落与章节必须是**定位后的**，不是猜的。 */
data class MaterialAnnotation(
    /** 稳定的批注 id，导出里用来区分重复项。 */
    val id: String,
    /** 笔的名字，例如「重点」。 */
    val penLabel: String,
    /** 圈中的原句。可能为空（只划线没写批注时不留空引文，见 [quote]）。 */
    val quote: String,
    /** 批注内容。可能为空字符串——只划线不写字也是有效的一条。 */
    val note: String,
    /** 章节序号，0-based，**同名章节也不会互串**。未定位时为 -1。 */
    val chapterIndex: Int,
    /** 章节标题。取不到时为空串。 */
    val chapterTitle: String,
    /** 段号，1-based，按该章内的段落顺序。未定位时为 0。 */
    val paragraphNumber: Int,
    /** 这条批注划在**章标题**上（不是正文段）。 */
    val onHeading: Boolean,
    /** 带批注的整个原文段。未定位时为空串。 */
    val paragraphText: String,
    val markStartInParagraph: Int = -1,
    val markEndInParagraph: Int = -1,
    val reviewScope: app.quandian.core.model.ReviewScope? = null,
) {
    /**
     * 是否已经定位到某个段落。
     *
     * 没定位到的批注**不丢**：保留原引文和批注，在导出里单列一节，
     * 不挂到任何段落上——挂错地方比不挂更糟。
     */
    val located: Boolean get() = chapterIndex >= 0 && (paragraphNumber > 0 || onHeading)
}

/** 一章：标题 + 若干段。 */
data class MaterialChapter(
    val title: String,
    val paragraphs: List<String>,
)

/**
 * 一份材料。
 *
 * [annotations] 已经按「章 → 段 → 段内出现位置」排好序；不在这里再排序，
 * 排序规则写在构造它的地方，这样导出与界面用的是同一个顺序。
 */
data class ReadingMaterial(
    val docTitle: String,
    val fileName: String,
    val chapters: List<MaterialChapter>,
    val annotations: List<MaterialAnnotation>,
    val contentDigest: String? = null,
) {
    val sourceLabel: String get() = contentDigest?.let { "$fileName　·　修订 " + it.take(12) } ?: fileName

    val hasAnnotations: Boolean get() = annotations.isNotEmpty()

    val paragraphCount: Int get() = chapters.sumOf { it.paragraphs.size }
}

/** 导出与分享的范围。 */
enum class MaterialScope {
    /** 只要带批注的段落 + 批注。默认。 */
    ANNOTATED_PARAGRAPHS,

    /** 全文，批注嵌在对应段落下面。 */
    FULL_TEXT,
}

/** 输出格式。 */
enum class MaterialFormat { HTML, MARKDOWN }

/**
 * 把材料写成 Markdown / HTML。
 *
 * 两条硬规矩：
 *  1. **范围就是当前文档**。不隐式附别的文件、不附「顺便看看这些」。
 *  2. **HTML 必须转义**。正文里出现 `<`、`&` 时不能把导出文件弄坏，
 *     也不能让一段引文变成能被执行的标签。
 */
object MaterialWriter {

    /** 默认任务名。用户在「交给 AI」里可以改。 */
    const val DEFAULT_TASK = "请逐条落实修改意见，保留其余内容，输出完整新稿。"

    fun markdown(
        material: ReadingMaterial,
        scope: MaterialScope,
        task: String? = null,
    ): String {
        val sb = StringBuilder()
        if (!task.isNullOrBlank()) {
            sb.append("# 任务\n\n").append(task.trim()).append("\n\n")
        }
        sb.append("# ").append(material.docTitle.trim().ifBlank { material.fileName }).append("\n\n")
        sb.append("> ").append(material.sourceLabel).append("　·　")
            .append(material.annotations.size).append(" 处批注\n\n")

        when (scope) {
            MaterialScope.ANNOTATED_PARAGRAPHS -> writeMarkdownAnnotated(sb, material)
            MaterialScope.FULL_TEXT -> writeMarkdownFull(sb, material)
        }
        return sb.toString().trimEnd() + "\n"
    }

    private fun writeMarkdownAnnotated(sb: StringBuilder, m: ReadingMaterial) {
        if (m.annotations.isEmpty()) {
            sb.append("（这份文件还没有批注。）\n")
            return
        }
        m.annotations.forEachIndexed { i, a ->
            sb.append("## 第 ").append(two(i + 1)).append(" 处")
            sb.append("　·　").append(whereOf(a))
            sb.append("\n\n")
            // 先给整段原文，读者才知道这句在什么上下文里
            if (a.paragraphText.isNotBlank()) {
                sb.append("原文段落：\n\n> ")
                    .append(quoteLines(a.paragraphText)).append("\n\n")
            }
            if (a.quote.isNotBlank()) {
                sb.append("圈点原句：　").append(oneLine(a.quote)).append("\n\n")
            }
            if (a.note.isBlank()) {
                sb.append("批注：（只划线，未写字）\n\n")
            } else {
                sb.append("批注：\n\n")
                a.note.trim().lines().forEach { sb.append("> ").append(it).append("\n") }
                sb.append("\n")
            }
            sb.append("—— ").append(a.penLabel).append("\n\n")
        }
    }

    private fun writeMarkdownFull(sb: StringBuilder, m: ReadingMaterial) {
        // 按 (章序号, 段号) 分组。章序号是稳定的，两章同名也不会互串。
        val byParagraph = m.annotations
            .filter { it.located }
            .groupBy { it.chapterIndex to it.paragraphNumber }

        m.annotations.filter { it.reviewScope?.broad == true }.forEach { a ->
            sb.append("## ").append(a.penLabel).append("\n\n")
            a.note.trim().lines().forEach { sb.append("> ").append(it).append("\n") }
            sb.append("\n")
        }
        m.chapters.forEachIndexed { chapterIndex, ch ->
            if (ch.title.isNotBlank()) sb.append("## ").append(oneLine(ch.title)).append("\n\n")
            byParagraph[chapterIndex to 0]?.forEach { appendMarkdownBlock(sb, it) }
            ch.paragraphs.forEachIndexed { idx, p ->
                val no = idx + 1
                if (p.isBlank()) return@forEachIndexed
                // 原文也进引用块：原文里带 # 或多行，都不能冒成任务结构
                sb.append(quoteLines(p)).append("\n\n")
                byParagraph[chapterIndex to no]?.forEach { a -> appendMarkdownBlock(sb, a) }
            }
        }
        appendUnlocatedMarkdown(sb, m)
        if (m.annotations.isEmpty()) sb.append("（这份文件还没有批注。）\n")
    }

    /**
     * 一条批注在全文里的样子：整块都是引用，正文里出现 # / - / 换行都破坏不了结构。
     */
    private fun appendMarkdownBlock(sb: StringBuilder, a: MaterialAnnotation) {
        sb.append("> **批注**　").append(a.penLabel)
            .append("　·　圈点「").append(oneLine(a.quote).ifBlank { "整段" }).append("」\n")
        if (a.note.isNotBlank()) {
            sb.append(">\n")
            a.note.trim().lines().forEach { sb.append("> ").append(it).append("\n") }
        }
        sb.append("\n")
    }

    /**
     * 没定位到的批注：单独一节，保留原引文与批注文字。
     *
     * **不挂到任何段落上**。读者需要知道「这条对不上原文」，而不是看到它
     * 安静地出现在一个不相关段落下面。
     */
    private fun appendUnlocatedMarkdown(sb: StringBuilder, m: ReadingMaterial) {
        val orphans = m.annotations.filter { !it.located && it.reviewScope?.broad != true }
        if (orphans.isEmpty()) return
        sb.append("## 未定位的批注\n\n")
        sb.append("> 以下 ").append(orphans.size)
            .append(" 条批注在当前版本的原文里没有找到对应段落。原引文与批注已保留。\n\n")
        orphans.forEachIndexed { i, a ->
            sb.append("### 待定位 ").append(two(i + 1)).append("\n\n")
            sb.append("> **圈点原句**　").append(oneLine(a.quote).ifBlank { "（无引文）" }).append("\n")
            sb.append(">\n")
            if (a.note.isBlank()) {
                sb.append("> 批注：只划线，未写字\n")
            } else {
                sb.append("> **批注**　\n")
                a.note.trim().lines().forEach { sb.append("> ").append(it).append("\n") }
            }
            sb.append(">\n> —— ").append(a.penLabel).append("\n\n")
        }
    }

    fun html(material: ReadingMaterial, scope: MaterialScope): String {
        val title = escape(material.docTitle.trim().ifBlank { material.fileName })
        val body = StringBuilder()
        when (scope) {
            MaterialScope.ANNOTATED_PARAGRAPHS -> body.append(htmlAnnotated(material))
            MaterialScope.FULL_TEXT -> body.append(htmlFull(material))
        }
        return """<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title>
<style>
:root{--paper:#fffefa;--ink:#202d3a;--soft:#3a4753;--faint:#505f6e;--line:#dce4ea;
 --brand:#263b53;--accent:#835320;--note:#fff4e2;--note-sign:#8b5726}
*{box-sizing:border-box}
body{margin:0;background:var(--paper);color:var(--ink);
 font:16px/1.78 "Noto Serif SC",Songti SC,STSong,Georgia,serif;
 -webkit-font-smoothing:antialiased}
.wrap{max-width:660px;margin:0 auto;padding:52px 22px 96px}
h1{font-size:29px;line-height:1.25;margin:0 0 8px;letter-spacing:.01em;color:var(--brand)}
.sub{color:var(--faint);font-size:13px;margin:0 0 34px;
 font-family:-apple-system,"PingFang SC",system-ui,sans-serif}
h2{font-size:19px;line-height:1.35;margin:38px 0 12px;color:var(--brand)}
.rec{border-top:1px solid var(--line);padding:20px 0 6px;margin:0 0 4px}
.rec h3{font-size:13px;font-weight:600;color:var(--faint);margin:0 0 10px;letter-spacing:.02em;
 font-family:-apple-system,"PingFang SC",system-ui,sans-serif}
.src{color:var(--soft);margin:0 0 12px}
q{color:var(--ink);background:var(--note);padding:1px 2px;border-radius:2px}
.note{background:var(--note);border-left:3px solid var(--note-sign);
 padding:10px 14px;margin:0 0 10px;border-radius:0 6px 6px 0;color:#4a3520}
.note b{color:var(--note-sign);font-weight:600;font-size:12.5px;display:block;margin-bottom:3px;
 font-family:-apple-system,"PingFang SC",system-ui,sans-serif}
.pen{color:var(--faint);font-size:12.5px;
 font-family:-apple-system,"PingFang SC",system-ui,sans-serif}
p{margin:0 0 14px;white-space:pre-wrap}
.empty{color:var(--faint);padding:24px 0}
@media (prefers-color-scheme:dark){
 :root{--paper:#14181d;--ink:#e7edf3;--soft:#c2ccd6;--faint:#93a2b1;--line:#2a3238;
  --brand:#a8c4de;--accent:#d9a15e;--note:#2a2318;--note-sign:#d9a15e}
 .note{color:#e8d6bd}
}
</style>
</head>
<body><div class="wrap">
<h1>$title</h1>
<p class="sub">${escape(material.sourceLabel)}　·　${material.annotations.size} 处批注</p>
$body
</div></body>
</html>
"""
    }

    private fun htmlAnnotated(m: ReadingMaterial): String {
        if (m.annotations.isEmpty()) return "<p class=\"empty\">这份文件还没有批注。</p>"
        val sb = StringBuilder()
        m.annotations.forEachIndexed { i, a ->
            val where = buildString {
                append("第 ").append(two(i + 1)).append(" 处")
                append("　·　").append(whereOf(a))
            }
            sb.append("<article class=\"rec\">\n<h3>").append(escape(where)).append("</h3>\n")
            if (a.paragraphText.isNotBlank()) {
                sb.append("<p class=\"src\">").append(escape(a.paragraphText.trim())).append("</p>\n")
            }
            if (a.quote.isNotBlank()) {
                sb.append("<p class=\"src\"><q>").append(escape(a.quote)).append("</q></p>\n")
            }
            sb.append("<div class=\"note\"><b>批注</b>")
                .append(if (a.note.isBlank()) "（只划线，未写字）" else escape(a.note.trim()))
                .append("</div>\n")
            sb.append("<p class=\"pen\">").append(escape(a.penLabel)).append("</p>\n</article>\n")
        }
        return sb.toString()
    }

    private fun htmlFull(m: ReadingMaterial): String {
        val byParagraph = m.annotations
            .filter { it.located }
            .groupBy { it.chapterIndex to it.paragraphNumber }
        val sb = StringBuilder()
        fun note(a: MaterialAnnotation) {
            sb.append("<div class=\"note\"><b>").append(escape(a.penLabel))
            if (a.quote.isNotBlank()) sb.append("　·　圈点「").append(escape(oneLine(a.quote))).append("」")
            sb.append("</b>").append(if (a.note.isBlank()) "（只划线，未写字）" else escape(a.note.trim())).append("</div>\n")
        }
        m.annotations.filter { it.reviewScope?.broad == true }.forEach(::note)
        m.chapters.forEachIndexed { chapterIndex, ch ->
            if (ch.title.isNotBlank()) sb.append("<h2>").append(escape(ch.title)).append("</h2>\n")
            byParagraph[chapterIndex to 0]?.forEach(::note)
            ch.paragraphs.forEachIndexed { idx, p ->
                if (p.isBlank()) return@forEachIndexed
                sb.append("<p>").append(escape(p.trim())).append("</p>\n")
                byParagraph[chapterIndex to idx + 1]?.forEach(::note)
            }
        }
        val orphans = m.annotations.filter { !it.located && it.reviewScope?.broad != true }
        if (orphans.isNotEmpty()) {
            sb.append("<h2>未定位的批注</h2>\n")
            sb.append("<p class=\"empty\">以下 ").append(orphans.size)
                .append(" 条批注在当前版本的原文里没有找到对应段落。原引文与批注已保留。</p>\n")
            orphans.forEach { a ->
                sb.append("<div class=\"note\"><b>").append(escape(a.penLabel))
                    .append("　·　圈点「").append(escape(oneLine(a.quote).ifBlank { "无引文" }))
                    .append("」</b>")
                    .append(if (a.note.isBlank()) "（只划线，未写字）" else escape(a.note.trim()))
                    .append("</div>\n")
            }
        }
        if (m.annotations.isEmpty()) sb.append("<p class=\"empty\">这份文件还没有批注。</p>\n")
        return sb.toString()
    }

    /** 文件名，去掉路径里不能出现在文件名里的字符。 */
    fun fileNameFor(material: ReadingMaterial, format: MaterialFormat): String =
        fileNameFor(material.docTitle.trim().ifBlank { material.fileName.substringBeforeLast('.') }, format)

    fun fileNameFor(base: String, format: MaterialFormat): String {
        val safe = base.replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").replace(Regex("\\s+"), " ").trim()
        val stem = safe.ifBlank { "圈点材料" }.take(60)
        return when (format) {
            MaterialFormat.MARKDOWN -> "$stem · 圈点.md"
            MaterialFormat.HTML -> "$stem · 圈点.html"
        }
    }

    fun mimeOf(format: MaterialFormat): String = when (format) {
        MaterialFormat.MARKDOWN -> "text/markdown"
        MaterialFormat.HTML -> "text/html"
    }

    /**
     * 「这条批注在哪」的统一写法。界面与导出共用，避免两处各写一遍再对不上。
     */
    fun whereOf(a: MaterialAnnotation): String = when {
        a.reviewScope?.broad == true -> a.reviewScope.label
        !a.located -> "未定位"
        a.onHeading -> if (a.chapterTitle.isNotBlank()) "标题「${oneLine(a.chapterTitle)}」" else "标题"
        a.chapterTitle.isNotBlank() -> "${oneLine(a.chapterTitle)} · 第 ${a.paragraphNumber} 段"
        else -> "第 ${a.paragraphNumber} 段"
    }

    // ── 小工具 ────────────────────────────────────────────

    private fun two(n: Int) = n.toString().padStart(2, '0')

    private fun oneLine(s: String) = s.replace(Regex("\\s+"), " ").trim()

    /** 多行原文放进 Markdown 引用里，每行都要带 `> `。 */
    private fun quoteLines(s: String): String =
        s.trim().lines().joinToString("\n> ") { it.trim() }

    /**
     * HTML 转义。
     *
     * 顺序要紧：`&` 必须先转，否则 `&lt;` 会被二次转义成 `&amp;lt;`。
     */
    fun escape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}
