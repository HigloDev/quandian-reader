package app.quandian.core

import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 专用格式批注的坐标与导出（PDF / PPTX / XLSX）。 */
class FormatAnchorTest {

    @Test
    fun `PDF 坐标只说页码`() {
        assertEquals("第 3 页", FormatAnchor.pdf(3).where())
        assertTrue(FormatAnchor.pdf(3).jumps)
        // 页号为 0 表示还不知道：不给位置，也不给跳转
        assertEquals("", FormatAnchor.pdf(0).where())
        assertFalse(FormatAnchor.pdf(0).jumps)
    }

    @Test
    fun `PPTX 优先报 slideId`() {
        val a = FormatAnchor.pptx(page = 2, slideId = 256)
        assertEquals("第 2 页 · sldId 256", a.where())
        assertTrue(a.jumps)
        // 只有 sldId、没有页序：仍然可跳——sldId 才是稳定的那个
        assertTrue(FormatAnchor.pptx(page = 0, slideId = 256).jumps)
    }

    @Test
    fun `XLSX 必须同时有工作表与 A1 才算可跳`() {
        val full = FormatAnchor.xlsx(sheet = "数据", cell = "B7")
        assertEquals("工作表「数据」· B7", full.where())
        assertTrue(full.jumps)

        // 只有一半坐标：说得出来，但跳不过去
        assertFalse(FormatAnchor.xlsx(sheet = "数据", cell = "").jumps)
        assertFalse(FormatAnchor.xlsx(sheet = "", cell = "B7").jumps)
    }

    @Test
    fun `坐标不确定时不写位置`() {
        val shaky = FormatAnchor.xlsx(sheet = "数据", cell = "B7", confirmed = false)
        assertEquals("", shaky.where())
        assertFalse(shaky.jumps)
    }

    @Test
    fun `导出带文件名与坐标，不可信时不编坐标`() {
        val md = FormatExport.markdown(
            fileName = "巡查表.xlsx",
            entries = listOf(
                FormatAnchor.xlsx("数据", "B7", value = "42") to "这里偏高了",
                FormatAnchor.xlsx("", "", confirmed = false) to "换文件前的旧批注",
            ),
            title = "巡查表",
            dateText = "2026年11月22日",
        )
        assertTrue("文件名要出现", md.contains("巡查表.xlsx"))
        assertTrue("可信坐标要写出来", md.contains("工作表「数据」· B7"))
        assertTrue("原值要保留", md.contains("原文：42"))
        assertTrue("批注正文要在", md.contains("这里偏高了"))
        // 不可信的那条：不出现任何坐标，但要明确说明为什么
        assertTrue(md.contains("位置不明"))
        assertTrue(md.contains("无法确认坐标"))
        assertFalse("不能凭空造一个 A1", md.contains("工作表「」"))
    }

    @Test
    fun `空批注列表也产出可读的导出`() {
        val md = FormatExport.markdown("a.pdf", emptyList())
        assertTrue(md.contains("a.pdf"))
        assertTrue(md.contains("还没有批注"))
    }
}
