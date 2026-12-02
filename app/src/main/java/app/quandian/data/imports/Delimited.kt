package app.quandian.data.imports

import qd.oo.xlsx.Cell
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.Sheet
import qd.oo.xlsx.Workbook

/** Delimited data is read as text so that IDs, dates and literal formulas retain their value. */
internal object Delimited {
    fun parse(data: String, separator: Char): Workbook {
        val cells = LinkedHashMap<Long, Cell>()
        val value = StringBuilder()
        var row = 1
        var col = 1
        var quoted = false
        var afterQuote = false
        var i = 0
        fun endCell() {
            require(col <= 1024 && row <= 100_000 && cells.size < 300_000) { "文本表格超过可读行列范围。" }
            val text = value.toString()
            val kind = if (text.isEmpty()) CellKind.EMPTY_STRING else CellKind.TEXT
            cells[Sheet.key(row, col)] = Cell(col, row, kind, text, null, -1)
            value.clear()
            col++
            afterQuote = false
        }
        while (i < data.length) {
            val c = data[i++]
            if (quoted) {
                if (c != '"') {
                    value.append(c)
                } else if (i < data.length && data[i] == '"') {
                    value.append('"')
                    i++
                } else {
                    quoted = false
                    afterQuote = true
                }
                continue
            }
            when (c) {
                separator -> endCell()
                '\r', '\n' -> {
                    if (c == '\r' && data.getOrNull(i) == '\n') i++
                    endCell()
                    row++
                    col = 1
                }
                '"' -> {
                    require(value.isEmpty() && !afterQuote) { "文本表格的引号格式不正确。" }
                    quoted = true
                }
                else -> {
                    require(!afterQuote) { "引号后应是分隔符或换行。" }
                    value.append(c)
                }
            }
        }
        require(!quoted) { "文本表格包含未闭合的引号。" }
        if (value.isNotEmpty() || col > 1 || afterQuote) endCell()
        require(cells.isNotEmpty()) { "表格没有可读的单元格。" }
        return Workbook(
            sheets = listOf(Sheet("数据", cells, emptyMap(), emptyList(), emptyMap(), emptyMap())),
            date1904 = false, numFmts = emptyMap(), xfNumFmt = emptyList(), sharedCount = 0,
        )
    }
}
