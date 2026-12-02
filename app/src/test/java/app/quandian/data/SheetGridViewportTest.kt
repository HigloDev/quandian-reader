package app.quandian.data

import androidx.test.core.app.ApplicationProvider
import app.quandian.ui.formats.SheetGridView
import app.quandian.ui.theme.LightPaper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import qd.oo.xlsx.Cell
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.MergedRange
import qd.oo.xlsx.Sheet
import qd.oo.xlsx.Workbook

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SheetGridViewportTest {
    @Test
    fun rotationKeepsPreviouslyVisibleMergedSourceInTheViewport() {
        val source = Sheet.key(8, 6)
        val sheet = Sheet(
            "台账",
            mapOf(source to Cell(6, 8, CellKind.TEXT, "合并格", null, -1),
                Sheet.key(40, 18) to Cell(18, 40, CellKind.TEXT, "尾行", null, -1)),
            emptyMap(), listOf(MergedRange(6, 8, 8, 9)),
            mapOf(Sheet.key(9, 7) to source), mapOf(source to (3 to 2)),
        )
        val workbook = Workbook(listOf(sheet), false, emptyMap(), emptyList(), 0)
        val grid = SheetGridView(ApplicationProvider.getApplicationContext(), LightPaper)
        grid.zoom = 1.25f
        grid.layout(0, 0, 390, 630)
        grid.bind(sheet, workbook, includeHidden = false)
        assertTrue(grid.scrollToCell(7, 9))
        assertTrue(grid.selectionVisible())
        val (left, top) = grid.viewport()

        grid.layout(0, 0, 840, 190)
        grid.restoreViewport(left, top, 6, 8, keepSelectionVisible = false)
        assertFalse(grid.selectionVisible())
        grid.restoreViewport(left, top, 6, 8, keepSelectionVisible = true)
        assertTrue(grid.selectionVisible())
        assertEquals(6 to 8, grid.selected)
        assertEquals(1.25f, grid.zoom, 0f)
    }
}
