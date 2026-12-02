package app.quandian.data.exports

import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.model.Anchor
import app.quandian.core.model.BlockKind
import app.quandian.data.codec.BlocksCodec
import app.quandian.data.db.DocEntity

internal class ReadingNoteSource(private val document: DocEntity) {
    val name: String get() = document.name

    private val headings by lazy {
        BlocksCodec.decode(document.blocksJson)
            .filter { it.kind == BlockKind.HEADING && it.plain.isNotBlank() }
    }

    fun sectionAt(anchor: Anchor): String? {
        val plain = document.plainText
        val offset = anchor.atChar
        if (anchor.quote.isBlank() || offset !in plain.indices || !plain.startsWith(anchor.quote, offset)) return null

        // 只为原偏移与引文上下文都吻合的锚点显示章节，不在列表里对每条批注扫描全文。
        val end = offset + anchor.quote.length
        val prefix = plain.substring((offset - ANCHOR_CONTEXT).coerceAtLeast(0), offset)
        val suffix = plain.substring(end, (end + ANCHOR_CONTEXT).coerceAtMost(plain.length))
        if (AnchorResolver.squash(prefix) != anchor.prefix || AnchorResolver.squash(suffix) != anchor.suffix) return null

        val index = headings.binarySearchBy(offset) { it.startInDoc }
        return headings.getOrNull(if (index >= 0) index else -index - 2)?.plain?.trim()
    }

    companion object {
        private const val ANCHOR_CONTEXT = 32
    }
}
