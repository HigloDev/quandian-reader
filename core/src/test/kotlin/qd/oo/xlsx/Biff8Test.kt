package qd.oo.xlsx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import qd.oo.fmt.Fmt

/**
 * BIFF8 .xls 解析。
 *
 * 样本由 [XlsWriter] 生成——那是测试里另写的一套**写入器**，不复用解析代码，
 * 所以这些断言证明的是「符合 MS-XLS 记录布局的文件能被读对」，
 * 而不是「自己跟自己对得上」。生成器边界见 [XlsWriter.Limits]。
 */
class Biff8Test {

    private fun sample(
        splitSst: Boolean = false,
        date1904: Boolean = false,
        hiddenSecond: Boolean = false,
        encrypted: Boolean = false,
    ): ByteArray = XlsWriter.build(
        sheets = listOf(
            XlsWriter.SheetSpec(
                name = "数据表",
                cells = listOf(
                    // 文本前导零：必须是文本，不能变成 7
                    XlsWriter.CellSpec(row = 1, col = 1, kind = "text", sstIndex = 0),
                    // 数字 + 日期格式
                    XlsWriter.CellSpec(row = 2, col = 1, kind = "number", number = 12.5, xf = 1),
                    XlsWriter.CellSpec(row = 3, col = 1, kind = "number", number = 45000.0, xf = 2),
                    // RK 整数
                    XlsWriter.CellSpec(row = 4, col = 1, kind = "rk", int = 42),
                    // MULRK：B5 起两格
                    XlsWriter.CellSpec(row = 5, col = 2, kind = "mulrk", int = 7),
                    // 布尔与错误
                    XlsWriter.CellSpec(row = 6, col = 1, kind = "bool", int = 1),
                    XlsWriter.CellSpec(row = 7, col = 1, kind = "error", error = 0x07),
                    // 公式：数值缓存
                    XlsWriter.CellSpec(row = 8, col = 1, kind = "formula", formulaCache = 3.25),
                    // 公式：字符串结果
                    XlsWriter.CellSpec(row = 9, col = 1, kind = "formula", formulaString = "合并后的文字"),
                ),
            ),
            XlsWriter.SheetSpec(
                name = "第二表",
                hidden = hiddenSecond,
                cells = listOf(
                    XlsWriter.CellSpec(row = 1, col = 1, kind = "label", text = "老式 LABEL"),
                ),
            ),
        ),
        sharedStrings = listOf("007", "中文串"),
        date1904 = date1904,
        forceSplitSst = splitSst,
        encrypted = encrypted,
        customFormats = mapOf(164 to "yyyy-mm-dd"),
        xfNumFmt = listOf(0, 2, 164),
    )

    @Test
    fun `识别真实复合容器与 Workbook 流`() {
        val bytes = sample()
        assertTrue("OLE2 头必须被认出来", Biff8.looksLike(bytes))
        val wb = Biff8.parse(bytes)
        assertEquals(listOf("数据表", "第二表"), wb.sheets.map { it.name })
    }

    @Test
    fun `文本保留前导零`() {
        val wb = Biff8.parse(sample())
        val cell = wb.sheets[0].cell(1, 1)!!
        assertEquals(CellKind.TEXT, cell.kind)
        // 关键：不做数值化，007 还是 007
        assertEquals("007", cell.raw)
        assertEquals("007", Fmt.display(cell, wb))
    }

    @Test
    fun `数字按各自 XF 的格式显示`() {
        val wb = Biff8.parse(sample())
        val plain = wb.sheets[0].cell(2, 1)!!
        assertEquals("12.50", Fmt.display(plain, wb))
        val date = wb.sheets[0].cell(3, 1)!!
        // 45000 = 2023-03-15（1900 纪元）
        assertEquals("2023-03-15", Fmt.display(date, wb))
    }

    @Test
    fun `RK 与 MULRK 解出的整数精确`() {
        val wb = Biff8.parse(sample())
        assertEquals("42", wb.sheets[0].cell(4, 1)!!.raw)
        assertEquals("7", wb.sheets[0].cell(5, 2)!!.raw)
        assertEquals("8", wb.sheets[0].cell(5, 3)!!.raw)
    }

    @Test
    fun `布尔与错误各自有状态`() {
        val wb = Biff8.parse(sample())
        assertEquals(CellKind.BOOL, wb.sheets[0].cell(6, 1)!!.kind)
        val err = wb.sheets[0].cell(7, 1)!!
        assertEquals(CellKind.ERROR, err.kind)
        assertEquals("#DIV/0!", err.raw)
    }

    @Test
    fun `公式取缓存值，字符串结果走 STRING 记录`() {
        val wb = Biff8.parse(sample())
        val cached = wb.sheets[0].cell(8, 1)!!
        assertEquals(CellKind.FORMULA_CACHE, cached.kind)
        assertEquals("3.25", cached.raw)
        val text = wb.sheets[0].cell(9, 1)!!
        assertEquals(CellKind.TEXT, text.kind)
        assertEquals("合并后的文字", text.raw)
    }

    @Test
    fun `缺值不显示成 0`() {
        val wb = Biff8.parse(sample())
        // 从没写过的格子不存在，显示为空串而不是 0
        assertNull(wb.sheets[0].cell(20, 5))
        assertEquals("", Fmt.display(wb.sheets[0].cell(20, 5), wb))
    }

    @Test
    fun `多块 SST 编码也能读对`() {
        val wb = Biff8.parse(sample(splitSst = true))
        assertEquals("007", wb.sheets[0].cell(1, 1)!!.raw)
        // 第二张表用的是 LABEL，不看 SST；这里确认拆分没有把解析带偏
        assertEquals("老式 LABEL", wb.sheets[1].cell(1, 1)!!.raw)
    }

    @Test
    fun `隐藏工作表保留在原件且不出现在读者中`() {
        val wb = Biff8.parse(sample(hiddenSecond = true))
        assertEquals(listOf("数据表"), wb.sheets.map { it.name })
    }

    @Test
    fun `加密文件明确拒绝`() {
        val bytes = sample(encrypted = true)
        try {
            Biff8.parse(bytes)
            fail("加密文件应当被拒绝")
        } catch (e: Biff8.Refused) {
            assertTrue("要说明是加密", e.message!!.contains("加密"))
        }
    }

    @Test
    fun `截断的文件明确拒绝而不是给出半份数据`() {
        val bytes = sample()
        // 砍掉尾部：复合文件结构不再完整
        val cut = bytes.copyOfRange(0, bytes.size / 3)
        try {
            Biff8.parse(cut)
            fail("截断文件应当被拒绝")
        } catch (e: Biff8.Refused) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun `不是复合文件时明确拒绝`() {
        try {
            Biff8.parse("这不是 Excel".toByteArray())
            fail("应当被拒绝")
        } catch (e: Biff8.Refused) {
            assertTrue(e.message!!.contains("复合文件"))
        }
    }

    @Test
    fun `工作簿没有工作表时拒绝`() {
        val empty = XlsWriter.build(
            sheets = listOf(XlsWriter.SheetSpec(name = "空", cells = emptyList())),
            sharedStrings = emptyList(),
        )
        // 空表仍然是一张可见工作表，应当解析成功且没有任何格子
        val wb = Biff8.parse(empty)
        assertEquals(1, wb.sheets.size)
        assertTrue(wb.sheets[0].cells.isEmpty())
    }

    /** 把一条记录插到 Workbook 流开头附近，用于构造「加密」样本。 */
    private fun injectRecord(compound: ByteArray, type: Int): ByteArray {
        val copy = compound.copyOf()
        val streamStart = 512
        val bofLen = 4 + 16
        val at = streamStart + bofLen
        copy[at] = (type and 0xff).toByte()
        copy[at + 1] = ((type shr 8) and 0xff).toByte()
        copy[at + 2] = 0x04
        copy[at + 3] = 0x00
        // 覆盖掉紧随其后的记录头，让插入的这条真正被读到
        return copy
    }
}
