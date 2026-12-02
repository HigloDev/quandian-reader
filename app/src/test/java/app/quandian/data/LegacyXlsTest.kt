package app.quandian.data

import app.quandian.core.model.DocKind
import app.quandian.data.imports.ImportAttempt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import qd.oo.fmt.Fmt
import qd.oo.xlsx.Biff8
import qd.oo.xlsx.CellKind

/**
 * .xls 走完整导入链路。
 *
 * 仓库样本包含独立 xlwt 生成的工作簿和三个专项夹具。专项夹具
 * 由 `core` 侧测试专用的 `XlsWriter` **逐字节另写**而成（不复用解析代码），
 * 生成器与支持边界见 `XlsWriter.Limits` 和同目录 `README.md`。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyXlsTest {

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/legacy-xls/$name")!!.use { it.readBytes() }

    @Test
    fun `xls 导入后成为可网格阅读的表格`() = runTest {
        val rig = Fx.rig()
        try {
            val attempt = rig.imports.importBytes("旧表.xls", fixture("biff8-sample.xls"))
            val ready = attempt as ImportAttempt.Ready
            assertEquals(DocKind.XLSX, ready.prepared.kind)
            // 索引只列工作表名；格子内容是打开网格时读的
            assertTrue(ready.prepared.parsed.plainText.contains("数据表"))
            // 同一份样本直接解析一次，确认资源文件就是那份合规 BIFF8
            val wb = Biff8.parse(fixture("biff8-sample.xls"))
            assertEquals("007", wb.sheets[0].cell(1, 1)!!.raw)
            assertEquals("中文串", wb.sheets[0].cell(1, 2)!!.raw)
        } finally {
            rig.close()
        }
    }

    @Test
    fun independentlyWrittenWorkbookKeepsOneBasedAddressesFormatsAndVisibility() = runTest {
        val bytes = fixture("XLS-Legacy-Proof.xls")
        val workbook = Biff8.parse(bytes)
        assertEquals(listOf("合同", "付款"), workbook.sheets.map { it.name })
        val sheet = workbook.sheets.first()
        assertEquals("000012", Fmt.display(sheet.cell(271, 2), workbook))
        assertEquals("2024-01-01", Fmt.display(sheet.cell(271, 3), workbook))
        assertEquals("12,850.25 元", Fmt.display(sheet.cell(271, 24), workbook))
        assertEquals("-125.75", sheet.cell(272, 2)?.raw)
        val formula = sheet.cell(271, 25)!!
        assertEquals(CellKind.EMPTY_STRING, formula.kind)
        assertTrue(formula.hasFormula)
        assertEquals("", formula.raw)
        val rig = Fx.rig()
        try {
            val ready = rig.imports.importBytes("unknown.bin", bytes) as ImportAttempt.Ready
            assertEquals(DocKind.XLSX, ready.prepared.kind)
            assertEquals(listOf("合同", "付款"), ready.prepared.parsed.blocks.map { it.plain })
            rig.imports.discard(ready.prepared)
        } finally {
            rig.close()
        }
    }

    @Test
    fun `加密的 xls 导入时被明确拒绝`() = runTest {
        val rig = Fx.rig()
        try {
            val attempt = rig.imports.importBytes("加密.xls", fixture("encrypted.xls"))
            assertTrue("必须是失败而不是半份数据", attempt is ImportAttempt.Failed)
            val failed = attempt as ImportAttempt.Failed
            assertTrue("原因要说明是加密：${failed.detail}", failed.detail.contains("加密"))
        } finally {
            rig.close()
        }
    }

    @Test
    fun `多块 SST 的 xls 也能导入`() = runTest {
        val rig = Fx.rig()
        try {
            val attempt = rig.imports.importBytes("跨段.xls", fixture("split-sst.xls"))
            assertTrue(attempt is ImportAttempt.Ready)
            val ready = attempt as ImportAttempt.Ready
            assertTrue(ready.prepared.parsed.plainText.contains("多块"))
            // 跨段字符串没有在 CONTINUE 边界上被截断
            val wb = Biff8.parse(fixture("split-sst.xls"))
            assertTrue(wb.sheets[0].cell(1, 1)!!.raw!!.startsWith("跨段"))
        } finally {
            rig.close()
        }
    }

    @Test
    fun `xlsx 与 csv 的老路径不受影响`() = runTest {
        val rig = Fx.rig()
        try {
            val csv = "名称,数量\n甲,1\n".toByteArray()
            val attempt = rig.imports.importBytes("表.csv", csv)
            assertTrue("CSV 仍按 CSV 走", attempt is ImportAttempt.Ready)
            assertEquals(DocKind.CSV, (attempt as ImportAttempt.Ready).prepared.kind)
        } finally {
            rig.close()
        }
    }
}
