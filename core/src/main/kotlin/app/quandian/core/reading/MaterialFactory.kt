package app.quandian.core.reading

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind

/**
 * 一条已经定位好的批注输入。
 *
 * 界面层用 `AnchorResolver` 解出来的 `[start, end)` 全文偏移填进来，
 * 这一层只负责「把它挂到正确的章和段上」，不再做定位。
 * 定位与排版必须分开——定位错了要能在定位那一层查，不该淹在导出逻辑里。
 */
data class MaterialMarkInput(
    val id: String,
    val penLabel: String,
    /** 全文偏移，锚点解析后的结果。负数或越界一律视为未定位。 */
    val start: Int,
    val end: Int,
    /** 引文：圈中的原句。 */
    val quote: String,
    /** 批注内容，可为空。 */
    val note: String,
    val reviewScope: app.quandian.core.model.ReviewScope? = null,
)

/**
 * 把「块 + 批注」组装成 [ReadingMaterial]。
 *
 * 三条规矩：
 *
 *  1. **章标题不是正文段**。标题单独成章名，不占段号。划在标题上的批注，
 *     标成「标题」，而不是假装它是第 1 段——否则第一章的第 1 段永远是一句标题，
 *     读者对着导出文件数段号会一直差一。
 *  2. **对不上就是没对上**。偏移为负、超过全文字数、或落在任何块之外时，
 *     这条批注判为「未定位」，保留原引文与批注，不借用旁边任何段落。
 *     挂错地方比不挂更糟：读者会以为那句话在这儿。
 *  3. **章序号稳定**。两章同名时靠序号区分，不靠标题字符串。
 */
object MaterialFactory {

    /** 块在材料里的位置。段号为 0 表示「这就是本章标题」。 */
    private data class Slot(
        val chapterIndex: Int,
        val chapterTitle: String,
        val paragraph: Int,
    ) {
        val onHeading: Boolean get() = paragraph == 0
    }

    fun from(
        docTitle: String,
        fileName: String,
        blocks: List<Block>,
        marks: List<MaterialMarkInput>,
        contentDigest: String? = null,
    ): ReadingMaterial {
        // ① 切章：标题开新章并单独作为章名，正文块入段
        val chapters = ArrayList<Pair<String, MutableList<String>>>()
        val slots = HashMap<Int, Slot>()   // blocks 下标 → 位置

        var currentTitle = ""
        var currentParagraphs = ArrayList<String>()

        blocks.forEachIndexed { index, b ->
            if (b.plain.isBlank()) return@forEachIndexed
            val text = b.plain.trim()
            if (b.kind == BlockKind.HEADING) {
                if (currentParagraphs.isNotEmpty() || currentTitle.isNotEmpty()) {
                    chapters.add(currentTitle to currentParagraphs)
                }
                currentTitle = text
                currentParagraphs = ArrayList()
                slots[index] = Slot(chapters.size, currentTitle, 0)
            } else {
                currentParagraphs.add(text)
                slots[index] = Slot(chapters.size, currentTitle, currentParagraphs.size)
            }
        }
        if (currentParagraphs.isNotEmpty() || currentTitle.isNotEmpty()) {
            chapters.add(currentTitle to currentParagraphs)
        }
        if (chapters.isEmpty()) chapters.add("" to ArrayList())

        // ② 批注挂到段上；挂不上就明确「未定位」
        val annotations = marks.map { m ->
            val blockIndex = if (m.reviewScope?.broad == true) null else blockIndexAt(blocks, m.start, m.end)
            val slot = blockIndex?.let { slots[it] }
            val block = blockIndex?.let { blocks[it] }
            val paragraph = block?.plain?.trim().orEmpty()
            val start = block?.let { it.startInDoc + it.plain.indexOfFirst { ch -> !ch.isWhitespace() }.coerceAtLeast(0) }
            MaterialAnnotation(
                id = m.id,
                penLabel = m.penLabel,
                quote = m.quote,
                note = m.note,
                reviewScope = m.reviewScope,
                // 未定位：chapterIndex = -1、段号 0、段落空。三项一起表达「没找到」。
                chapterIndex = slot?.chapterIndex ?: -1,
                chapterTitle = slot?.chapterTitle ?: "",
                paragraphNumber = slot?.paragraph ?: 0,
                onHeading = slot?.onHeading ?: false,
                paragraphText = paragraph,
                markStartInParagraph = start?.let { (m.start - it).coerceIn(0, paragraph.length) } ?: -1,
                markEndInParagraph = start?.let { (m.end - it).coerceIn(0, paragraph.length) } ?: -1,
            )
        }.sortedWith(compareBy({ it.chapterIndex }, { it.paragraphNumber }, { it.id }))

        return ReadingMaterial(
            docTitle = docTitle,
            fileName = fileName,
            chapters = chapters.map { (t, ps) -> MaterialChapter(t, ps.toList()) },
            annotations = annotations,
            contentDigest = contentDigest,
        )
    }

    /**
     * 偏移 → 块下标。**不做善意猜测**。
     *
     * 只有在偏移落在 `[0, 全文字数]` 之内、且能被某个块覆盖（或恰好落在两块之间的
     * 换行缝里）时才返回下标。负数、超出、块列表为空一律 null。
     */
    private fun blockIndexAt(blocks: List<Block>, start: Int, end: Int): Int? {
        if (blocks.isEmpty()) return null
        if (start < 0) return null
        val last = blocks.last()
        val docEnd = last.startInDoc + last.plain.length
        if (start > docEnd) return null
        // 区间完全落在文末之后（end 更小说明锚点坏了）也判未定位
        if (end in 0..start) return null

        var lo = 0
        var hi = blocks.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val b = blocks[mid]
            val bEnd = b.startInDoc + b.plain.length
            when {
                start < b.startInDoc -> hi = mid - 1
                start >= bEnd -> lo = mid + 1
                else -> return mid
            }
        }
        // 落在两块之间的换行缝：取前一块，但只在前一块确实紧邻时才算数
        val prev = lo - 1
        if (prev < 0) return null
        val gap = start - (blocks[prev].startInDoc + blocks[prev].plain.length)
        return if (gap <= 2) prev else null
    }
}
