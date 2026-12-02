package app.quandian.core.reading

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind

data class ArticleParagraph(val start: Int, val end: Int)
data class OutlineEntry(val title: String, val offset: Int, val level: Int)

data class ArticleStructure(
    val paragraphs: List<ArticleParagraph>,
    val outline: List<OutlineEntry>,
    val paragraphIndex: Boolean,
) {
    fun outlineText(markdown: Boolean = false): String = outline.joinToString("\n") {
        "  ".repeat((it.level - 1).coerceIn(0, 5)) + (if (markdown) "- " else "") + it.title
    }

    fun paragraphAt(offset: Int): Int {
        val hit = paragraphs.binarySearchBy(offset) { it.start }
        return if (hit >= 0) hit else (-hit - 2).coerceAtLeast(0)
    }

    companion object {
        private val chapter = Regex("""^(?:第[零〇一二两三四五六七八九十百千万0-9０-９]+[卷编部篇章节回]|[卷篇章][零〇一二三四五六七八九十0-9]+|(?:chapter|part|section)\s+(?:\d+|[ivxlcdm]+\b))""", RegexOption.IGNORE_CASE)
        private val major = Regex("""^[一二三四五六七八九十百]+[、．.]""")
        private val minor = Regex("""^(?:[（(][一二三四五六七八九十百\d]+[）)]|\d+(?:\.\d+)+[、.．\s]|\d+[、．]|\d+\.\s+)""")

        fun extract(blocks: List<Block>, kind: DocKind): ArticleStructure {
            val paragraphs = ArrayList<ArticleParagraph>()
            val headings = ArrayList<OutlineEntry>()
            val excerpts = ArrayList<OutlineEntry>()
            for (block in blocks) {
                if (block.plain.isBlank() || block.kind in setOf(BlockKind.DIVIDER, BlockKind.IMAGE)) continue
                if (block.kind == BlockKind.HEADING) {
                    headings += OutlineEntry(block.plain.trim(), block.startInDoc, block.level.coerceIn(1, 6))
                    continue
                }
                var position = block.startInDoc
                val lines = if (kind == DocKind.TEXT || kind == DocKind.DOC) block.plain.lineSequence() else sequenceOf(block.plain)
                for (line in lines) {
                    val title = line.trim()
                    val start = position + line.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    position += line.length + 1
                    if (title.isEmpty()) continue
                    val level = if (block.kind != BlockKind.PARAGRAPH || title.length > 72 || '\n' in title ||
                        title.last() in "。！？；") 0 else when {
                        chapter.containsMatchIn(title) || major.containsMatchIn(title) -> 1
                        minor.containsMatchIn(title) -> 2
                        else -> 0
                    }
                    if (level > 0) headings += OutlineEntry(title, start, level)
                    else {
                        paragraphs += ArticleParagraph(start, start + title.length)
                        val excerpt = title.take(32).lineSequence().first()
                        excerpts += OutlineEntry("第 " + paragraphs.size + " 段　" + excerpt +
                            (if (excerpt.length < title.length) "…" else ""), start, 1)
                    }
                }
            }
            if (headings.size == 1 && paragraphs.size > 1 && headings.first().offset < paragraphs.first().start) {
                val root = headings.single()
                return ArticleStructure(paragraphs, listOf(root) + excerpts.map { it.copy(level = (root.level + 1).coerceAtMost(6)) }, true)
            }
            return ArticleStructure(paragraphs, headings.ifEmpty { excerpts }, headings.isEmpty())
        }
    }
}
