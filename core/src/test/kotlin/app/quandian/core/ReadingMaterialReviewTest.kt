package app.quandian.core

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.reading.MaterialFactory
import app.quandian.core.reading.MaterialMarkInput
import app.quandian.core.reading.MaterialScope
import app.quandian.core.reading.MaterialWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingMaterialReviewTest {
    private val blocks = listOf(
        Block(kind = BlockKind.HEADING, plain = "相同标题", startInDoc = 0),
        Block(kind = BlockKind.PARAGRAPH, plain = "不应放进默认分享", startInDoc = 6),
        Block(kind = BlockKind.PARAGRAPH, plain = "重复原句。第一处上下文", startInDoc = 17),
        Block(kind = BlockKind.HEADING, plain = "相同标题", startInDoc = 31),
        Block(kind = BlockKind.PARAGRAPH, plain = "其他内容", startInDoc = 38),
        Block(kind = BlockKind.PARAGRAPH, plain = "重复原句。第二处上下文", startInDoc = 46),
    )

    private fun anchored(id: String, start: Int, note: String) =
        MaterialMarkInput(id = id, penLabel = "重点", start = start, end = start + 5, quote = "重复原句。", note = note)

    @Test
    fun annotatedScopePreservesBothContextsAndExcludesOtherParagraphs() {
        val material = MaterialFactory.from("复验", "复验.docx", blocks,
            listOf(anchored("a", 17, "第一条"), anchored("b", 46, "第二条")))
        assertEquals(listOf("重复原句。第一处上下文", "重复原句。第二处上下文"),
            material.annotations.map { it.paragraphText })
        val share = MaterialWriter.markdown(material, MaterialScope.ANNOTATED_PARAGRAPHS, "核对")
        assertTrue(share.contains("复验.docx"))
        assertTrue(share.contains("第一条"))
        assertTrue(share.contains("第二条"))
        assertFalse(share.contains("不应放进默认分享"))
        assertFalse(share.contains("其他内容"))
    }

    @Test
    fun fullScopeDoesNotDuplicateNotesAcrossSameTitledChapters() {
        val material = MaterialFactory.from("复验", "复验.docx", blocks,
            listOf(anchored("a", 17, "一号校验值"), anchored("b", 46, "二号校验值")))
        val fullMarkdown = MaterialWriter.markdown(material, MaterialScope.FULL_TEXT)
        val fullHtml = MaterialWriter.html(material, MaterialScope.FULL_TEXT)
        for (output in listOf(fullMarkdown, fullHtml)) {
            assertEquals(1, Regex("一号校验值").findAll(output).count())
            assertEquals(1, Regex("二号校验值").findAll(output).count())
            assertTrue(output.indexOf("一号校验值") < output.indexOf("第二处上下文"))
            assertTrue(output.indexOf("二号校验值") > output.indexOf("第二处上下文"))
        }
    }

    @Test
    fun unlocatedMarkDoesNotBorrowUnrelatedSourceAndSurvivesFullExport() {
        val material = MaterialFactory.from("复验", "复验.docx", blocks, listOf(anchored("orphan", -1, "保留这条")))
        val share = MaterialWriter.markdown(material, MaterialScope.ANNOTATED_PARAGRAPHS)
        assertFalse(share.contains("相同标题"))
        assertFalse(share.contains("不应放进默认分享"))
        assertTrue(share.contains("重复原句。"))
        assertTrue(share.contains("保留这条"))
        val full = MaterialWriter.html(material, MaterialScope.FULL_TEXT)
        assertTrue(full.contains("未定位"))
        assertTrue(full.contains("保留这条"))
    }
}
