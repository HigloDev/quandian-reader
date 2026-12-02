package app.quandian.data

import app.quandian.data.imports.ImportAttempt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import qd.oo.xlsx.SheetAxis
import qd.oo.xlsx.SheetVisibility
import qd.oo.xlsx.XlsxParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkbookVisibilityTest {
    @Test
    fun independentWorkbookKeepsHiddenItemsOutOfDefaultViewAndShelfIndex() = runTest {
        val bytes = javaClass.getResourceAsStream("/fixtures/Visibility-Proof.xlsx")!!.use { it.readBytes() }
        val workbook = XlsxParser.parse(bytes)
        assertEquals(listOf(SheetVisibility.VISIBLE, SheetVisibility.HIDDEN, SheetVisibility.VERY_HIDDEN,
            SheetVisibility.VISIBLE), workbook.sheets.map { it.visibility })
        val sheet = workbook.sheets.first()
        assertEquals(setOf(3), sheet.hiddenRows)
        assertEquals(setOf(3, 4), sheet.hiddenColumns)
        assertTrue(sheet.savedFilterActive)
        assertFalse(sheet.canShow(3, 1, includeHidden = false))
        assertFalse(sheet.canShow(2, 4, includeHidden = false))
        assertTrue(sheet.canShow(2, 5, includeHidden = false))
        assertTrue(sheet.canShow(2, 4, includeHidden = true))
        assertEquals("HIDDEN-COLUMN-2", sheet.cell(2, 4)?.raw)
        assertEquals("LAST-ROW-BOUNDARY", sheet.cell(1048576, 5)?.raw)

        val rig = Fx.rig()
        try {
            val result = rig.imports.importBytes("Visibility-Proof.xlsx", bytes) as ImportAttempt.Ready
            assertEquals(listOf("公开台账", "付款"), result.prepared.parsed.blocks.map { it.plain })
            rig.imports.discard(result.prepared)
        } finally {
            rig.close()
        }
    }

    @Test
    fun displayIndexesRoundTripAtBeginningMiddleEndAndSparseFarRows() {
        val cols = SheetAxis(6, setOf(1, 3, 4, 6))
        assertEquals(listOf(2, 5), (0 until cols.count).map(cols::source))
        assertEquals(null, cols.index(4))
        assertEquals(1, cols.index(5))
        assertEquals(2, cols.through(6))
        val rows = SheetAxis(1048576, setOf(3, 6, 1048575))
        for (source in listOf(1, 2, 4, 7, 524288, 1048576)) {
            assertEquals(source, rows.source(requireNotNull(rows.index(source))))
        }
        assertEquals(1048573, rows.count)
        assertEquals(0, SheetAxis(2, setOf(1, 2)).count)
    }
}
