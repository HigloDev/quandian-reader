package app.quandian.ui.formats

import qd.oo.fmt.Fmt
import qd.oo.xlsx.ColRef
import qd.oo.xlsx.SheetVisibility
import qd.oo.xlsx.Workbook

internal data class GridSearchHit(val sheet: Int, val col: Int, val row: Int, val label: String)

internal fun Workbook.searchGrid(query: String, includeHidden: Boolean, limit: Int = 60): List<GridSearchHit> {
    val needle = query.trim()
    if (needle.isEmpty() || limit <= 0) return emptyList()
    val address = ColRef.parse(needle.uppercase())
    val hits = LinkedHashMap<Triple<Int, Int, Int>, GridSearchHit>()
    for ((index, sheet) in sheets.withIndex()) {
        if (hits.size >= limit) break
        if (!includeHidden && sheet.visibility != SheetVisibility.VISIBLE) continue
        fun add(col: Int, row: Int, value: String) {
            if (hits.size >= limit) return
            val name = if (col == 0) sheet.name else "${sheet.name}!${ColRef.letters(col)}$row"
            hits.putIfAbsent(Triple(index, col, row), GridSearchHit(index, col, row, "$name · ${value.take(90)}"))
        }
        if (address != null) {
            val (col, row) = address
            val (sourceCol, sourceRow) = sheet.sourceCell(col, row)
            if (row in 1..sheet.maxRow && col in 1..sheet.maxCol && sheet.canShow(row, col, includeHidden) &&
                sheet.canShow(sourceRow, sourceCol, includeHidden)
            ) {
                add(sourceCol, sourceRow, Fmt.display(sheet.cell(sourceRow, sourceCol), this))
            }
        }
        if (sheet.name.contains(needle, ignoreCase = true)) add(0, 0, "工作表")
        for (cell in sheet.cells.values) {
            if (hits.size >= limit) break
            if (!sheet.canShow(cell.row, cell.col, includeHidden)) continue
            val value = Fmt.display(cell, this)
            if (!value.contains(needle, ignoreCase = true)) continue
            val (col, row) = sheet.sourceCell(cell.col, cell.row)
            if (sheet.canShow(row, col, includeHidden)) add(col, row, value)
        }
    }
    return hits.values.toList()
}
