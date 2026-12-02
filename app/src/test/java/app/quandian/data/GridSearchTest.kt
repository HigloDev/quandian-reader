package app.quandian.data

import app.quandian.ui.formats.searchGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import qd.oo.xlsx.Cell
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.MergedRange
import qd.oo.xlsx.Sheet
import qd.oo.xlsx.Workbook

class GridSearchTest {
    @Test
    fun queryMatchesAddressAndDisplayedTextAndMergedCellsResolveToTheirSource() {
        val anchor = Sheet.key(4, 3)
        val address = Sheet.key(1, 17)
        val sheet = Sheet(
            "台账",
            mapOf(anchor to Cell(3, 4, CellKind.TEXT, "Q1 营收", null, -1),
                address to Cell(17, 1, CellKind.TEXT, "季度地址", null, -1)),
            emptyMap(), listOf(MergedRange(3, 4, 4, 4)),
            mapOf(Sheet.key(4, 4) to anchor), mapOf(anchor to (2 to 1)),
        )
        val workbook = Workbook(listOf(sheet), false, emptyMap(), emptyList(), 0)
        val results = workbook.searchGrid("Q1", includeHidden = false)
        assertEquals(setOf(17 to 1, 3 to 4), results.map { it.col to it.row }.toSet())
        assertTrue(results.any { "Q1 营收" in it.label })
        val merged = workbook.searchGrid("D4", includeHidden = false).single()
        assertEquals(3 to 4, merged.col to merged.row)
        assertEquals(3 to 4, sheet.sourceCell(4, 4))
    }
}
