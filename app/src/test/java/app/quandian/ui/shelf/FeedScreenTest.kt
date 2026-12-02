package app.quandian.ui.shelf

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.ui.ports.ShelfDoc
import org.junit.Assert.assertEquals
import org.junit.Test

class FeedScreenTest {
    private fun manuscript(vararg blocks: Block) = ShelfDoc(
        id = "doc-a", name = "山间行记.md", title = "山间行记", kind = DocKind.MARKDOWN,
        addedAt = 0, inkCount = 0, excerpt = blocks.toList(),
    )

    @Test fun anchorFollowsDocumentAfterReorderingAndClampsAfterDeletion() {
        val reordered = listOf("c", "a", "b")
        assertEquals(1, feedIndex(reordered, "a", 0))
        assertEquals(1, feedIndex(listOf("c", "b"), "a", 3))
        assertEquals(0, feedIndex(emptyList(), "a", 3))
    }

    @Test fun excerptUsesSourceTextAndKeepsTheChapterSeparate() {
        val copy = feedCopy(manuscript(
            Block(BlockKind.HEADING, "山间行记"), Block(BlockKind.HEADING, "第一章 出发"),
            Block(BlockKind.PARAGRAPH, "山间行记.md"), Block(BlockKind.PARAGRAPH, " 天亮了。 "),
            Block(BlockKind.IMAGE, "不可见图像说明"), Block(BlockKind.QUOTE, "桥下有水声。"),
        ))
        assertEquals("山间行记", copy.title)
        assertEquals("第一章 出发", copy.heading)
        assertEquals("天亮了。\n桥下有水声。", copy.excerpt)
    }

    @Test fun headingsAndImagesAloneDoNotInventAQuotation() {
        val copy = feedCopy(manuscript(Block(BlockKind.HEADING, "山间行记"), Block(BlockKind.IMAGE, "封面")))
        assertEquals("", copy.excerpt)
    }
}
