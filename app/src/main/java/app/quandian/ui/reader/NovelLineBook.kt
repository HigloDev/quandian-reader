package app.quandian.ui.reader

import android.graphics.Canvas
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache

internal data class BookLine(val chunk: Int, val line: Int)

/** Document offsets always refer to the imported plain text, including its paragraph separators. */
internal class NovelChunks(private val text: String) {
    val starts: IntArray

    init {
        val offsets = ArrayList<Int>()
        val graphemes by lazy { android.icu.text.BreakIterator.getCharacterInstance().apply { setText(this@NovelChunks.text) } }
        fun lastInWindow(value: Char, from: Int, until: Int): Int {
            for (index in until - 1 downTo from) if (text[index] == value) return index
            return -1
        }
        var start = 0
        do {
            offsets += start
            val limit = minOf(start + 2048, text.length)
            if (limit == text.length) break
            val newline = lastInWindow('\n', start, limit)
            start = when {
                newline >= start -> newline + 1
                // Very long unbroken paragraphs must also have a bounded shaping cost. Prefer a word boundary.
                else -> {
                    val space = lastInWindow(' ', maxOf(start, limit - 128), limit)
                    val candidate = if (space < 0) limit else space + 1
                    if (graphemes.isBoundary(candidate)) candidate else {
                        val previous = graphemes.preceding(candidate)
                        if (previous > start) previous else graphemes.following(candidate).let {
                            if (it <= start) text.length else it
                        }
                    }
                }
            }
        } while (start < text.length)
        starts = offsets.toIntArray()
    }

    fun end(chunk: Int): Int = starts.getOrElse(chunk + 1) { text.length }

    fun chunkAt(offset: Int): Int {
        val index = starts.binarySearch(offset.coerceIn(0, text.length))
        return if (index >= 0) index else -index - 2
    }
}

/** Only nearby chunks of a long book are shaped. Seeking to another chapter has no dependency
 * on the layouts of earlier chapters. A common baseline grid makes forward/backward turns reversible. */
internal class NovelLineBook(
    private val text: String,
    private val chunks: NovelChunks,
    private val paint: TextPaint,
    private val width: Int,
    val rowHeight: Int,
) {
    private val layouts = LruCache<Int, StaticLayout>(10)
    val first = BookLine(0, 0)
    val last: BookLine get() = BookLine(chunks.starts.lastIndex, layout(chunks.starts.lastIndex).lineCount - 1)

    private fun layout(chunk: Int): StaticLayout {
        layouts.get(chunk)?.let { return it }
        val start = chunks.starts[chunk]
        var end = chunks.end(chunk)
        // The following chunk already provides the new line. Embedded blank paragraphs remain visible.
        if (chunk < chunks.starts.lastIndex && text[end - 1] == '\n') end--
        if (end > start && text[end - 1] == '\r') end--
        val part = text.substring(start, end)
        return StaticLayout.Builder.obtain(part, 0, part.length, paint, width)
            .setIncludePad(false)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .build().also { layouts.put(chunk, it) }
    }

    fun lineAt(offset: Int): BookLine {
        val chunk = chunks.chunkAt(offset)
        val block = layout(chunk)
        return BookLine(chunk, block.getLineForOffset((offset - chunks.starts[chunk]).coerceIn(0, block.text.length)))
    }

    fun offset(line: BookLine): Int = chunks.starts[line.chunk] + layout(line.chunk).getLineStart(line.line)

    fun step(from: BookLine, distance: Int): BookLine? {
        var chunk = from.chunk
        var row = from.line + distance
        while (row < 0 && chunk > 0) row += layout(--chunk).lineCount
        while (row >= layout(chunk).lineCount && chunk < chunks.starts.lastIndex)
            row -= layout(chunk++).lineCount
        return if (row in 0 until layout(chunk).lineCount) BookLine(chunk, row) else null
    }

    fun draw(canvas: Canvas, firstLine: BookLine, rows: Int, top: Float) {
        var chunk = firstLine.chunk
        var line = firstLine.line
        var y = top
        var remaining = rows
        while (remaining > 0 && chunk < chunks.starts.size) {
            val block = layout(chunk)
            while (line < block.lineCount && remaining > 0) {
                val lineTop = block.getLineTop(line)
                val lineBottom = block.getLineBottom(line)
                // Use the measured glyph line, vertically centred within the user's line spacing.
                val inset = ((rowHeight - (lineBottom - lineTop)) * 0.5f).coerceAtLeast(0f)
                canvas.save()
                canvas.clipRect(0f, y + inset, width.toFloat(), minOf(y + rowHeight, y + inset + lineBottom - lineTop))
                canvas.translate(0f, y + inset - lineTop)
                block.draw(canvas)
                canvas.restore()
                remaining--
                line++
                y += rowHeight
            }
            chunk++
            line = 0
        }
    }
}
