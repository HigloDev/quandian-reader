package app.quandian

import app.quandian.core.docx.DocxParser
import app.quandian.core.model.BlockKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 用主仓库里那份真实 .docx 跑一遍，确认端到端读得出来。 */
class DocxE2ETest {
    @Test
    fun readsRealFile() {
        val bytes = checkNotNull(javaClass.getResourceAsStream("/fixtures/quarterly-review.docx"))
            .use { it.readBytes() }
        val doc = DocxParser.parse(bytes)
        println("DOCX title=${doc.title} blocks=${doc.blocks.size}")
        doc.blocks.forEach { b -> println("  [${b.kind}${if (b.level>0) " L"+b.level else ""}] ${b.plain.take(50)}") }
        assertEquals("季度复盘：三个数字", doc.title)
        assertTrue(doc.blocks.count { it.kind == BlockKind.HEADING } == 3)
        assertTrue(doc.blocks.any { it.kind == BlockKind.TABLE })
        assertTrue(doc.blocks.any { it.kind == BlockKind.LIST_ITEM && it.plain.startsWith("1.") })
    }
}
