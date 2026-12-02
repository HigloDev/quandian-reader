package app.quandian.ui.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntSize
import app.quandian.core.model.Block

/**
 * 正文的坐标账本。
 *
 * 三层坐标，一次换算：
 *
 * ```
 * 内容坐标     滚动容器内部，滚动不改变它              ← 页边卡片在这一层对齐
 *   块坐标    TextLayoutResult 的 local 坐标
 *     字符     全文偏移 = block.startInDoc + 块内偏移   ← 锚点、墨迹、选区共用
 * ```
 *
 * 这是 App 里唯一知道「文字画在哪」的地方。别处不许自己算偏移。
 *
 * ## 为什么不用 SelectionContainer
 *
 * `SelectionContainer` 的 `Selection` 只暴露不透明的 `selectableId` 与块内 offset。
 * 要拿全文偏移，得去读 `subselections`（`@InternalFoundationTextApi`）反查 selectableId
 * 属于哪一块，再自己加 `startInDoc`——绕一圈回到同一次加法，还多了一份内部 API 依赖。
 * 而页边对齐需要的是同一份 `TextLayoutResult`，两套账必然对不齐。
 *
 * 所以这里只记一本账：块自己交出 `TextLayoutResult` 与 `LayoutCoordinates`，
 * 「手指」→「第几块、块内第几字」是两次坐标变换，「全文偏移」是一次加法。
 * 跨块选区因此天然成立：两端各算一个全文偏移，取 min/max，不需要切片或拼文本。
 *
 * 排版结果放在普通 HashMap 里（不是 snapshot state）：`onTextLayout` 每次布局都会
 * 调用，写 state 会触发重组→重排版→再写，形成环。用一个版本号告诉外界「账本变了」，
 * 需要对齐的地方读版本号即可。
 */
@Stable
class ProseState {

    private val layoutMap = HashMap<Int, TextLayoutResult>(64)
    private val coordMap = HashMap<Int, LayoutCoordinates>(64)
    private val textCoords = HashMap<Int, LayoutCoordinates>(64)

    private var scrollContent: LayoutCoordinates? = null
    private var scrollContentSize = IntSize.Zero

    private var content: LayoutCoordinates? = null

    var blocks: List<Block> = emptyList()
        private set

    /** 账本版本。排版真的变了才 +1，页边据此重算 y。 */
    var version by mutableIntStateOf(0)
        private set

    /** 当前选区（全文偏移）。 */
    var selection by mutableStateOf<DocSelection?>(null)
        private set

    var contentWidth by mutableStateOf(0f)
        private set

    private var anchorChar = 0
    private var sentenceEnd = 0
    private var dragging = false

    val hasSelection: Boolean get() = selection?.let { !it.collapsed } == true

    // ── 登记 ─────────────────────────────────────────────

    fun bind(blocks: List<Block>) {
        if (this.blocks !== blocks) {
            this.blocks = blocks
            version++
        }
    }

    fun attachScrollContent(coordinates: LayoutCoordinates) {
        if (scrollContent !== coordinates || scrollContentSize != coordinates.size) {
            scrollContent = coordinates
            scrollContentSize = coordinates.size
            version++
        }
    }

    fun attachText(index: Int, coordinates: LayoutCoordinates) {
        if (textCoords.put(index, coordinates) !== coordinates) version++
    }

    fun attachContent(c: LayoutCoordinates) {
        val previous = content
        content = c
        contentWidth = c.size.width.toFloat()
        if (previous !== c) version++
    }

    fun attachBlock(index: Int, c: LayoutCoordinates) {
        if (coordMap.put(index, c) !== c) version++
    }

    /**
     * 登记排版结果。
     *
     * 只在「行数或尺寸真的变了」时抬版本号：`TextLayoutResult` 每次布局可能是新实例，
     * 但内容一样；用实例比较会让「写状态 → 重组 → 再布局 → 再写状态」转成死循环。
     */
    fun attachLayout(index: Int, layout: TextLayoutResult) {
        val old = layoutMap.put(index, layout)
        if (old == null || old.lineCount != layout.lineCount || old.size != layout.size) version++
    }

    fun layoutOf(index: Int): TextLayoutResult? = layoutMap[index]

    // ── 手势 ─────────────────────────────────────────────

    /** Start at a word, with a grapheme as the minimum selection. Either boundary can subsequently move. */
    fun beginSelection(contentPos: Offset) {
        val (index, caret) = hit(contentPos) ?: return
        val block = blocks[index]
        val layout = layoutMap[index] ?: return
        if (block.plain.isEmpty()) return
        val local = contentPos - (positionInContent(index) ?: return)
        val char = when {
            caret >= block.plain.length -> block.plain.lastIndex
            caret > 0 && layout.getBoundingBox(caret - 1).contains(local) -> caret - 1
            else -> caret
        }
        val word = layout.getWordBoundary(char)
        val left = characterBoundary(block.plain, minOf(char, word.min), false)
        val right = characterBoundary(block.plain, maxOf(char + 1, word.max), true)
        anchorChar = block.startInDoc + left
        sentenceEnd = block.startInDoc + right
        dragging = true
        commit(sentenceEnd)
    }

    fun extendSelection(contentPos: Offset) {
        if (!dragging) return
        val (index, caret) = hit(contentPos) ?: return
        val block = blocks[index]
        val target = block.startInDoc + characterBoundary(block.plain, caret, block.startInDoc + caret >= anchorChar)
        selection = DocSelection(minOf(anchorChar, target), maxOf(sentenceEnd, target))
    }

    fun handleInWindow(start: Boolean): Offset? {
        val range = selection ?: return null
        val index = indexOfBlock(if (start) range.start else range.end - 1) ?: return null
        val layout = layoutMap[index] ?: return null
        val position = ((if (start) range.start else range.end) - blocks[index].startInDoc)
            .coerceIn(0, blocks[index].plain.length)
        val line = layout.getLineForOffset(if (start) position else (position - 1).coerceAtLeast(0))
        val x = if (!start && position == layout.getLineEnd(line) && position > 0) {
            val last = layout.getBoundingBox(position - 1)
            if (layout.getBidiRunDirection(position - 1) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl)
                last.left else last.right
        } else layout.getHorizontalPosition(position, usePrimaryDirection = true)
        return textCoords[index]?.takeIf { it.isAttached }?.localToWindow(Offset(x, layout.getLineBottom(line)))
    }

    fun moveHandle(start: Boolean, pointInWindow: Offset) {
        val range = selection ?: return
        val column = content?.takeIf { it.isAttached } ?: return
        val (index, caret) = hit(column.windowToLocal(pointInWindow)) ?: return
        val block = blocks[index]
        val next = block.startInDoc + characterBoundary(block.plain, caret, !start)
        when {
            start && next < range.end -> select(next, range.end)
            !start && next > range.start -> select(range.start, next)
        }
    }

    private fun characterBoundary(text: String, offset: Int, forward: Boolean): Int {
        val iterator = android.icu.text.BreakIterator.getCharacterInstance()
        iterator.setText(text)
        if (iterator.isBoundary(offset)) return offset
        return if (forward) iterator.following(offset) else iterator.preceding(offset)
    }

    fun select(startDoc: Int, endDoc: Int) {
        anchorChar = startDoc
        dragging = false
        commit(endDoc)
    }

    fun nudge(text: String, start: Boolean, forward: Boolean): Boolean {
        val range = selection ?: return false
        val edge = if (start) range.start else range.end
        val chars = android.icu.text.BreakIterator.getCharacterInstance().apply { setText(text) }
        val next = if (forward) chars.following(edge) else chars.preceding(edge)
        if (next < 0 || (start && next >= range.end) || (!start && next <= range.start)) return false
        if (start) select(next, range.end) else select(range.start, next)
        return true
    }

    fun clear() {
        selection = null
        dragging = false
    }

    private fun commit(endDoc: Int) {
        val start = minOf(anchorChar, endDoc)
        val end = maxOf(anchorChar, endDoc)
        selection = DocSelection(start, end).takeUnless { it.collapsed }
    }

    /** 内容坐标 → (块序号, 块内偏移)。落在块外时取纵向最近的块。 */
    fun hit(contentPos: Offset): Pair<Int, Int>? {
        if (blocks.isEmpty()) return null
        var best = -1
        var bestDist = Float.MAX_VALUE
        for (i in blocks.indices) {
            if (blocks[i].plain.isEmpty() || layoutMap[i] == null || textCoords[i]?.isAttached != true) continue
            val top = topOf(i) ?: continue
            val c = blockCoordinate(i) ?: continue
            val bottom = top + c.size.height
            val d = when {
                contentPos.y < top -> top - contentPos.y
                contentPos.y > bottom -> contentPos.y - bottom
                else -> 0f
            }
            if (d == 0f) { best = i; break }
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        if (best < 0) return null
        val block = blocks[best]
        val layout = layoutMap[best] ?: return best to 0
        val local = Offset(
            contentPos.x - (leftOf(best) ?: 0f),
            contentPos.y - (topOf(best) ?: 0f),
        )
        val off = layout.getOffsetForPosition(local).coerceIn(0, block.plain.length)
        return best to off
    }

    // ── 几何 ─────────────────────────────────────────────

    fun indexOfBlock(charOffset: Int): Int? = indexIn(blocks, charOffset)

    fun topOf(index: Int): Float? = positionInContent(index)?.y

    fun leftOf(index: Int): Float? = positionInContent(index)?.x

    private fun blockCoordinate(index: Int): LayoutCoordinates? =
        textCoords[index]?.takeIf { it.isAttached } ?: coordMap[index]?.takeIf { it.isAttached }

    private fun positionInContent(index: Int): Offset? =
        positionOf(content, blockCoordinate(index))

    private fun positionOf(root: LayoutCoordinates?, child: LayoutCoordinates?): Offset? {
        if (root?.isAttached != true || child?.isAttached != true) return null
        return try {
            root.localPositionOf(child, Offset.Zero)
        } catch (_: IllegalArgumentException) {
            // The new text can attach before its parent when returning from the notes list.
            null
        }
    }

    /** The scroll origin includes document padding. Reading geometry otherwise shares the prose origin. */
    fun yInScrollContent(charOffset: Int): Float? {
        val top = positionOf(scrollContent, content)?.y ?: return null
        return yInContent(charOffset)?.plus(top)
    }

    fun topInScroll(coordinates: LayoutCoordinates): Float? = positionOf(scrollContent, coordinates)?.y

    fun charAtScrollHeight(y: Float): Int? {
        val top = positionOf(scrollContent, content)?.y ?: return null
        return charAtHeight(y - top)
    }

    fun charAtHeight(y: Float): Int? {
        var low = 0
        var high = blocks.lastIndex
        var found = 0
        while (low <= high) {
            val middle = (low + high) / 2
            val top = topOf(middle) ?: return null
            if (top <= y) {
                found = middle
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        val block = blocks.getOrNull(found) ?: return null
        val layout = layoutMap[found] ?: return block.startInDoc
        val blockTop = topOf(found) ?: return block.startInDoc
        val line = layout.getLineForVerticalPosition((y - blockTop).coerceAtLeast(0f))
        return block.startInDoc + layout.getLineStart(line)
    }

    /** 某个字符在内容坐标里的顶边。页边卡片用它落座。 */
    fun yInContent(charOffset: Int): Float? {
        val i = indexOfBlock(charOffset) ?: return null
        return yInContentOfBlock(i, charOffset)
    }

    fun yInContentOfBlock(index: Int, charOffset: Int): Float? {
        val top = topOf(index) ?: return null
        val layout = layoutMap[index] ?: return top
        val block = blocks.getOrNull(index) ?: return top
        val local = (charOffset - block.startInDoc).coerceIn(0, block.plain.length)
        val box = runCatching { layout.getBoundingBox(local) }.getOrNull() ?: return top
        return top + box.top
    }

    /** Bounds of all selected lines in the unscrolled reading area, including text insets. */
    fun selectionBoundsInScrollContent(selection: DocSelection): Rect? {
        val first = indexOfBlock(selection.start) ?: return null
        val last = indexOfBlock(selection.end - 1) ?: return null
        var bounds: Rect? = null
        for (index in first..last) {
            val block = blocks[index]
            val layout = layoutMap[index] ?: continue
            val origin = positionOf(scrollContent, textCoords[index]) ?: continue
            val start = (selection.start - block.startInDoc).coerceIn(0, block.plain.length)
            val end = (selection.end - block.startInDoc).coerceIn(start, block.plain.length)
            if (start == end) continue
            val part = layout.getPathForRange(start, end).getBounds().translate(origin)
            bounds = bounds?.let {
                Rect(
                    left = minOf(it.left, part.left),
                    top = minOf(it.top, part.top),
                    right = maxOf(it.right, part.right),
                    bottom = maxOf(it.bottom, part.bottom),
                )
            } ?: part
        }
        return bounds
    }

    /**
     * 一段全区间在**某块**里折成的行框（块坐标，因为画在那一块上）。
     * 落笔动画按行铺墨，需要行框而不是一个包围盒。
     */
    fun lineRectsIn(block: Block, startDoc: Int, endDoc: Int): List<Rect> {
        val index = blocks.indexOfFirst { it === block }
        if (index < 0) return emptyList()
        val layout = layoutMap[index] ?: return emptyList()
        val a = (maxOf(startDoc, block.startInDoc) - block.startInDoc).coerceIn(0, block.plain.length)
        val b = (minOf(endDoc, block.endInDoc) - block.startInDoc).coerceIn(0, block.plain.length)
        if (b <= a) return emptyList()
        val out = ArrayList<Rect>(2)
        val first = layout.getLineForOffset(a)
        val last = layout.getLineForOffset((b - 1).coerceAtLeast(a))
        for (line in first..last) {
            val ls = maxOf(a, layout.getLineStart(line))
            val le = minOf(b, layout.getLineEnd(line, visibleEnd = true))
            if (le <= ls) continue
            val x1 = layout.getHorizontalPosition(ls, usePrimaryDirection = false)
            val x2 = layout.getHorizontalPosition(le, usePrimaryDirection = true)
            out.add(
                Rect(
                    left = minOf(x1, x2),
                    top = layout.getLineTop(line),
                    right = maxOf(x1, x2),
                    bottom = layout.getLineBottom(line),
                )
            )
        }
        return out
    }

    companion object {
        val Saver = androidx.compose.runtime.saveable.listSaver<ProseState, Int>(
            save = { state -> state.selection?.let { listOf(it.start, it.end) }.orEmpty() },
            restore = { saved -> ProseState().apply { if (saved.size == 2) select(saved[0], saved[1]) } },
        )

        /** 二分找覆盖某全文偏移的块。落在块间换行上时归前一块。 */
        fun indexIn(blocks: List<Block>, charOffset: Int): Int? {
            if (blocks.isEmpty()) return null
            var lo = 0
            var hi = blocks.lastIndex
            while (lo <= hi) {
                val mid = (lo + hi) / 2
                val b = blocks[mid]
                when {
                    charOffset < b.startInDoc -> hi = mid - 1
                    charOffset >= b.endInDoc -> lo = mid + 1
                    else -> return mid
                }
            }
            return (lo - 1).coerceIn(0, blocks.lastIndex)
        }
    }
}
