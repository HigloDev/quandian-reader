package app.quandian.core

import app.quandian.core.model.*
import app.quandian.core.reading.*
import org.junit.Assert.*
import org.junit.Test

class ArticleReviewTest {
    @Test fun outlineScansEveryLineAndKeepsSourceOffsets() {
        val lines = "序言\n第一章 春\n甲。\n第二章 夏\n乙。"
        val structure = ArticleStructure.extract(listOf(Block(BlockKind.PARAGRAPH, lines)), DocKind.TEXT)
        assertEquals(listOf("第一章 春", "第二章 夏"), structure.outline.map { it.title })
        assertEquals(lines.indexOf("第二章"), structure.outline.last().offset)
        assertEquals(listOf("序言", "甲。", "乙。"), structure.paragraphs.map { lines.substring(it.start, it.end) })
        val plain = ArticleStructure.extract(listOf(Block(BlockKind.PARAGRAPH, "苹果。\n香蕉。")), DocKind.TEXT)
        assertTrue(plain.paragraphIndex)
        assertEquals(2, plain.outline.size)
        assertTrue(plain.outlineText().contains("第 2 段　香蕉。"))
    }

    @Test fun completeMaterialsKeepHeadingAndBroadInstructionsExactlyOnce() {
        val source = listOf(Block(BlockKind.HEADING, "标题", startInDoc = 0),
            Block(BlockKind.PARAGRAPH, "段落", startInDoc = 3), Block(BlockKind.PARAGRAPH, "保留的正文", startInDoc = 6))
        val marks = listOf(MaterialMarkInput("h", "选中文字修改意见", 0, 2, "标题", "重新命名", ReviewScope.SELECTION),
            MaterialMarkInput("p", "整段修改意见", 3, 5, "段落", "保留数据", ReviewScope.PARAGRAPH)) +
            listOf(ReviewScope.ARTICLE, ReviewScope.OPENING, ReviewScope.ENDING).map {
                MaterialMarkInput(it.name, it.label + "修改意见", -1, -1, "", "要求-" + it.name, it)
            }
        val material = MaterialFactory.from("报告", "报告.md", source, marks)
        for (scope in MaterialScope.entries) for (text in listOf(MaterialWriter.markdown(material, scope), MaterialWriter.html(material, scope))) {
            marks.forEach { assertEquals(it.note, 1, text.windowed(it.note.length).count { hit -> hit == it.note }) }
            assertFalse(text.contains("未定位"))
            assertEquals(scope == MaterialScope.FULL_TEXT, text.contains("保留的正文"))
        }
    }
}
