package app.quandian.core.search

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen

/**
 * 检索命中。
 *
 * 这是与样本产品最重要的差异之一：它只搜文件名，这里搜正文、标题和每一条批注。
 */
data class Hit(
    val docId: String,
    val docName: String,
    val where: Where,
    val snippet: String,
    val markId: String? = null,
    val charOffset: Int = -1,
    val pen: Pen? = null,
    val score: Int = 0,
    val charEnd: Int = -1,
)

enum class Where(val label: String) {
    TITLE("标题"), BODY("正文"), MARK("圈点"), FILE_NAME("文件名");

    fun zh(): String = label
}

/**
 * 纯 Kotlin 检索。Android 层用 FTS 做同样的查询，这个实现留给
 * 单测与「导入后立即搜」的即时场景（房间里的 FTS 有索引延迟）。
 */
object Searcher {

    private val whitespace = Regex("\\s+")

    /** Match literal words against the source while allowing whitespace to span lines. */
    fun textPattern(query: String): Regex? = query.trim().takeIf { it.isNotEmpty() }
        ?.split(whitespace)?.joinToString("\\s+") { Regex.escape(it) }
        ?.toRegex(RegexOption.IGNORE_CASE)

    fun search(
        query: String,
        docs: List<DocIndex>,
        marks: List<Mark>,
        limit: Int = 60,
    ): List<Hit> {
        val pattern = textPattern(query) ?: return emptyList()
        val out = ArrayList<Hit>()

        docs.forEach { d ->
            if (pattern.containsMatchIn(d.name)) {
                out.add(Hit(d.id, d.name, Where.FILE_NAME, d.name, score = 60))
            }
            val head = d.blocks.firstOrNull { it.kind == BlockKind.HEADING && pattern.containsMatchIn(it.plain) }
            if (pattern.containsMatchIn(d.title) && !d.title.equals(d.name, true)) {
                val start = head?.startInDoc ?: 0
                out.add(Hit(d.id, d.name, Where.TITLE, d.title, charOffset = start, score = 80,
                    charEnd = head?.let { start + it.plain.length } ?: -1))
            } else if (head != null) {
                out.add(Hit(d.id, d.name, Where.TITLE, head.plain, charOffset = head.startInDoc,
                    score = 70, charEnd = head.startInDoc + head.plain.length))
            }
            pattern.findAll(d.plain).take(3).forEachIndexed { index, match ->
                val start = match.range.first
                val end = match.range.last + 1
                out.add(
                    Hit(
                        docId = d.id, docName = d.name, where = Where.BODY,
                        snippet = clip(d.plain, start, end - start).replace(whitespace, " "),
                        charOffset = start, score = 50 - index, charEnd = end,
                    )
                )
            }
        }

        marks.forEach { m ->
            val inNote = pattern.containsMatchIn(m.note)
            val inQuote = pattern.containsMatchIn(m.anchor.quote)
            if (!inNote && !inQuote) return@forEach
            val doc = docs.firstOrNull { it.id == m.docId }
            out.add(
                Hit(
                    docId = m.docId,
                    docName = doc?.name ?: "已删除的文件",
                    where = Where.MARK,
                    snippet = if (inNote) m.note else m.anchor.quote,
                    markId = m.id,
                    charOffset = m.anchor.atChar,
                    pen = m.pen,
                    score = 90,
                )
            )
        }

        return out.sortedByDescending { it.score }.take(limit)
    }

    fun clip(text: String, at: Int, len: Int): String {
        val s = maxOf(0, at - 24)
        val e = minOf(text.length, at + len + 40)
        return (if (s > 0) "…" else "") + text.substring(s, e) + (if (e < text.length) "…" else "")
    }
}

/** 检索用的轻量文档视图。 */
data class DocIndex(
    val id: String,
    val name: String,
    val title: String,
    val plain: String,
    val blocks: List<Block> = emptyList(),
)
