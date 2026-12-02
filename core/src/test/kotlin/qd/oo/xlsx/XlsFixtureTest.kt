package qd.oo.xlsx

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 生成提交进仓库的 .xls 样本。
 *
 * 样本由测试里另写的 [XlsWriter] 逐字节产生，
 * 放在 `app/src/test/resources/legacy-xls/`，供 app 侧导入用例直接读。
 * 生成器与支持边界见 [XlsWriter.Limits]；这里同时把边界写进旁边的 README。
 *
 * 测试核对重新生成的字节与仓库夹具一致。
 */
class XlsFixtureTest {

    private val dir = File("../app/src/test/resources/legacy-xls")

    private fun sample(sheet: String, cells: List<XlsWriter.CellSpec>, strings: List<String>) =
        XlsWriter.build(
            sheets = listOf(XlsWriter.SheetSpec(name = sheet, cells = cells)),
            sharedStrings = strings,
            customFormats = mapOf(164 to "yyyy-mm-dd"),
            xfNumFmt = listOf(0, 164),
        )

    @Test
    fun `写出 biff8 样本并读回`() {
        val bytes = sample(
            sheet = "数据表",
            cells = listOf(
                XlsWriter.CellSpec(row = 1, col = 1, kind = "text", sstIndex = 0),   // 007
                XlsWriter.CellSpec(row = 1, col = 2, kind = "text", sstIndex = 1),   // 中文
                XlsWriter.CellSpec(row = 2, col = 1, kind = "number", number = 12.5),
                XlsWriter.CellSpec(row = 3, col = 1, kind = "number", number = 45000.0, xf = 1),
                XlsWriter.CellSpec(row = 4, col = 1, kind = "rk", int = 42),
                XlsWriter.CellSpec(row = 4, col = 2, kind = "mulrk", int = 7),
                XlsWriter.CellSpec(row = 5, col = 1, kind = "bool", int = 1),
                XlsWriter.CellSpec(row = 6, col = 1, kind = "error", error = 0x07),
                XlsWriter.CellSpec(row = 7, col = 1, kind = "formula", formulaCache = 3.25),
                XlsWriter.CellSpec(row = 8, col = 1, kind = "formula", formulaString = "合并后的文字"),
            ),
            strings = listOf("007", "中文串"),
        )
        assertArrayEquals(File(dir, "biff8-sample.xls").readBytes(), bytes)
        // 读回：落盘的就是能被解析的那一份
        val wb = Biff8.parse(bytes)
        assertTrue(wb.sheets[0].cell(1, 1)!!.raw == "007")
    }

    @Test
    fun `写出加密样本`() {
        val enc = XlsWriter.build(
            sheets = listOf(
                XlsWriter.SheetSpec(
                    name = "数据表",
                    cells = listOf(XlsWriter.CellSpec(row = 1, col = 1, kind = "number", number = 1.0)),
                )
            ),
            sharedStrings = emptyList(),
            encrypted = true,
        )
        assertArrayEquals(File(dir, "encrypted.xls").readBytes(), enc)
        assertTrue(Biff8.looksLike(enc))
    }

    @Test
    fun `写出多块 SST 样本`() {
        val split = XlsWriter.build(
            sheets = listOf(
                XlsWriter.SheetSpec(
                    name = "多块",
                    cells = listOf(XlsWriter.CellSpec(row = 1, col = 1, kind = "text", sstIndex = 0)),
                )
            ),
            sharedStrings = listOf("跨段的字符串" + "x".repeat(300)),
            forceSplitSst = true,
        )
        assertArrayEquals(File(dir, "split-sst.xls").readBytes(), split)
        assertTrue(Biff8.parse(split).sheets[0].cell(1, 1)!!.raw!!.startsWith("跨段"))
    }
}
