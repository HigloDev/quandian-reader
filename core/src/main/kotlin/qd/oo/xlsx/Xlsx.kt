package qd.oo.xlsx

import qd.oo.OOZip
import qd.oo.Rels
import qd.oo.dirOf

/**
 * XLSX 只读解析：不执行公式、不请求任何外链，仅读取文件内缓存数据。
 * Cell 类型可区分：数值/文本/内联文本/布尔/错误/空串/公式·有缓存/公式·空缓存/缺失。
 */

enum class CellKind(val label: String) {
    NUMBER("数值"),
    TEXT("文本"),
    INLINE_TEXT("内联文本"),
    BOOL("布尔"),
    ERROR("错误"),
    EMPTY_STRING("空串"),
    FORMULA_CACHE("公式·有缓存"),
    FORMULA_NOCACHE("公式·空缓存"),
    MISSING("空单元格"),
}

class Cell(
    val col: Int,            // 1-based
    val row: Int,            // 1-based
    val kind: CellKind,
    val raw: String?,        // <v> 原文（空串/缺失为 null；布尔为 "0"/"1"）
    val formula: String?,    // <f> 原文（无等号，如 "C2*2"）
    val style: Int,          // cellXfs 索引，-1 无样式
    val hasFormula: Boolean = formula != null,
)

class MergedRange(val c1: Int, val r1: Int, val c2: Int, val r2: Int)

/** 原文件明示的表格（xl/tables/tableN.xml）：范围与列名，正式表头唯一来源。 */
class DeclaredTable(
    val name: String,
    val displayName: String,
    val c1: Int, val r1: Int,          // ref 左上（1-based）
    val c2: Int, val r2: Int,         // ref 右下
    val headerRowCount: Int,
    val columnNames: List<String>,    // 与 c1..c2 逐列对齐（缺失名为空串）
) {
    fun covers(row: Int, col: Int): Boolean =
        row in r1..r2 && col in c1..c2
    fun columnName(col: Int): String? = columnNames.getOrNull(col - c1)
}

enum class SheetVisibility { VISIBLE, HIDDEN, VERY_HIDDEN }

class Sheet(
    val name: String,
    val cells: Map<Long, Cell>,
    val colWidths: Map<Int, Double>,       // 1-based 列 -> 字符宽
    val merges: List<MergedRange>,
    val coveredByAnchor: Map<Long, Long>,  // 被覆盖格 key -> 锚点格 key
    val anchorSpan: Map<Long, Pair<Int, Int>>, // 锚点 key -> (列跨度, 行跨度)
    /** 原文件明示的表格元数据（无则空）。 */
    val tables: List<DeclaredTable> = emptyList(),
    val visibility: SheetVisibility = SheetVisibility.VISIBLE,
    val hiddenRows: Set<Int> = emptySet(),
    val hiddenColumns: Set<Int> = emptySet(),
    val savedFilterActive: Boolean = false,
) {
    val maxRow: Int = maxOf(cells.keys.maxOfOrNull { (it shr 20).toInt() } ?: 0, merges.maxOfOrNull { it.r2 } ?: 0)
    val maxCol: Int = maxOf(cells.keys.maxOfOrNull { ((it and 0xFFFFF).toInt() + 1) } ?: 0, merges.maxOfOrNull { it.c2 } ?: 0)

    companion object {
        fun key(row: Int, col: Int): Long = (row.toLong() shl 20) or (col - 1).toLong()
    }
    val hasHiddenItems: Boolean
        get() = visibility != SheetVisibility.VISIBLE || hiddenRows.isNotEmpty() || hiddenColumns.isNotEmpty()

    fun canShow(row: Int, col: Int, includeHidden: Boolean): Boolean =
        includeHidden || visibility == SheetVisibility.VISIBLE && row !in hiddenRows && col !in hiddenColumns

    fun cell(row: Int, col: Int): Cell? = cells[key(row, col)]

    fun sourceCell(col: Int, row: Int): Pair<Int, Int> {
        val anchor = coveredByAnchor[key(row, col)] ?: return col to row
        return ((anchor and 0xFFFFF).toInt() + 1) to (anchor shr 20).toInt()
    }
    private val rows by lazy { cells.keys.mapTo(HashSet()) { (it shr 20).toInt() } }
    /** 行内是否存在任何单元格（供数据区启发式使用）。 */
    fun rowPresent(row: Int): Boolean = row in rows
}

class Workbook(
    val sheets: List<Sheet>,
    val date1904: Boolean,
    /** numFmtId -> formatCode（含内置表合并后的视图）。 */
    val numFmts: Map<Int, String>,
    /** cellXfs 索引 -> numFmtId。 */
    val xfNumFmt: List<Int>,
    val sharedCount: Int,
) {
    fun fmtCodeOf(cell: Cell): String? {
        val id = xfNumFmt.getOrNull(cell.style) ?: return null
        return numFmts[id]
    }
}

object ColRef {
    const val MAX_COLUMNS = 16384
    const val MAX_ROWS = 1048576

    fun letters(col: Int): String {
        var n = col
        val sb = StringBuilder()
        while (n > 0) {
            val r = (n - 1) % 26
            sb.insert(0, ('A' + r))
            n = (n - 1) / 26
        }
        return sb.toString()
    }

    fun parse(ref: String): Pair<Int, Int>? { // (col, row)
        var i = 0
        var col = 0
        while (i < ref.length && ref[i] in 'A'..'Z') {
            col = col * 26 + (ref[i] - 'A' + 1)
            if (col > MAX_COLUMNS) return null
            i++
        }
        if (i == 0 || i == ref.length || ref[i] !in '0'..'9') return null
        val row = ref.substring(i).toIntOrNull()?.takeIf { it in 1..MAX_ROWS } ?: return null
        return col to row
    }
}

/** 内置数字格式（部分常用项；未知格式回退为原值 + 注明格式码）。 */
internal val BUILTIN_FMT: Map<Int, String> = mapOf(
    0 to "General", 1 to "0", 2 to "0.00", 3 to "#,##0", 4 to "#,##0.00",
    9 to "0%", 10 to "0.00%", 11 to "0.00E+00",
    14 to "m/d/yyyy", 15 to "d-mmm-yy", 16 to "d-mmm", 17 to "mmm-yy",
    18 to "h:mm AM/PM", 19 to "h:mm:ss AM/PM", 20 to "h:mm", 21 to "h:mm:ss",
    22 to "m/d/yyyy h:mm", 37 to "#,##0 ;(#,##0)", 39 to "#,##0.00 ;(#,##0.00)",
    45 to "mm:ss", 46 to "[h]:mm:ss", 47 to "mmss.0", 49 to "@",
)

object XlsxParser {

    fun parse(bytes: ByteArray): Workbook {
        val zip = OOZip(bytes)
        val rootRelsNode = qd.xml.Xml.parse(zip.part("_rels/.rels")!!)
        val rootRels = Rels.parse(rootRelsNode, "")
        val wbPath = rootRels.byType("officeDocument")?.let { rootRels.resolve(it) } ?: "xl/workbook.xml"
        val wbDir = dirOf(wbPath)
        val wbNode = qd.xml.Xml.parse(zip.part(wbPath)!!)
        val wbRels = Rels.parse(qd.xml.Xml.parse(zip.part(Rels.relsPathOf(wbPath))!!), wbDir)

        val stylesPath = wbRels.byType("styles")?.let { wbRels.resolve(it) }
        val sstPath = wbRels.byType("sharedStrings")?.let { wbRels.resolve(it) }
        val styles: Pair<Map<Int, String>, List<Int>> =
            stylesPath?.let { loadStyles(zip, it) } ?: (emptyMap<Int, String>() to listOf(0))
        val sst: List<String> = sstPath?.let { loadShared(zip, it) } ?: emptyList()

        val date1904 = wbNode["workbookPr"]?.attr("date1904").isOpenXmlTrue()

        val numFmtsCustom = styles.first
        val xfNumFmt = styles.second
        val numFmts = BUILTIN_FMT + numFmtsCustom

        val sheets = ArrayList<Sheet>()
        for (s in wbNode.deepAll("sheet")) {
            val rid = s.attr("r:id") ?: continue
            val rel = wbRels.byId[rid] ?: continue
            val path = wbRels.resolve(rel)
            val part = zip.part(path) ?: continue
            val sheetDir = dirOf(path)
            val sheetRels = zip.part(Rels.relsPathOf(path))
                ?.let { Rels.parse(qd.xml.Xml.parse(it), sheetDir) }
            val tables = sheetRels?.let { rels ->
                rels.byTypes("table").mapNotNull { trel ->
                    zip.part(rels.resolve(trel))?.let { parseTablePart(qd.xml.Xml.parse(it)) }
                }
            }.orEmpty()
            val visibility = when (s.attr("state")) {
                "hidden" -> SheetVisibility.HIDDEN
                "veryHidden" -> SheetVisibility.VERY_HIDDEN
                else -> SheetVisibility.VISIBLE
            }
            sheets.add(parseSheet(qd.xml.Xml.parse(part), s.attr("name") ?: path, sst, tables, visibility))
        }
        require(sheets.any { it.visibility == SheetVisibility.VISIBLE }) { "工作簿没有可见工作表。" }
        return Workbook(sheets, date1904, numFmts, xfNumFmt, sst.size)
    }

    private fun String?.isOpenXmlTrue() = this == "1" || this == "true"

    private fun loadStyles(zip: OOZip, path: String): Pair<Map<Int, String>, List<Int>> {
        val n = qd.xml.Xml.parse(zip.part(path)!!)
        val custom = HashMap<Int, String>()
        n["numFmts"]?.all("numFmt")?.forEach {
            val id = it.intAttr("numFmtId") ?: return@forEach
            custom[id] = it.attr("formatCode") ?: ""
        }
        val xfFmt = ArrayList<Int>()
        n["cellXfs"]?.all("xf")?.forEach { xfFmt.add(it.intAttr("numFmtId") ?: 0) }
        return custom to xfFmt
    }

    private fun loadShared(zip: OOZip, path: String): List<String> {
        val n = qd.xml.Xml.parse(zip.part(path)!!)
        return n.all("si").map { si -> si.deepAll("t").joinToString("") { it.text } }
    }

    /** xl/tables/tableN.xml -> DeclaredTable（范围 + 列名）。 */
    private fun parseTablePart(node: qd.xml.XNode): DeclaredTable? {
        val t = if (node.name == "table") node else node.deepFirst("table") ?: return null
        val ref = t.attr("ref") ?: return null
        val parts = ref.split(':')
        val a = ColRef.parse(parts[0]) ?: return null
        val b = if (parts.size > 1) ColRef.parse(parts[1]) ?: a else a
        val name = t.attr("name") ?: ""
        return DeclaredTable(
            name = name,
            displayName = t.attr("displayName") ?: name,
            c1 = minOf(a.first, b.first), r1 = minOf(a.second, b.second),
            c2 = maxOf(a.first, b.first), r2 = maxOf(a.second, b.second),
            headerRowCount = t.intAttr("headerRowCount") ?: 1,
            columnNames = t["tableColumns"]?.all("tableColumn")?.map { it.attr("name") ?: "" } ?: emptyList(),
        )
    }

    private fun parseSheet(
        node: qd.xml.XNode, name: String,
        sst: List<String>, tables: List<DeclaredTable>, visibility: SheetVisibility,
    ): Sheet {
        val cells = HashMap<Long, Cell>()
        val colWidths = HashMap<Int, Double>()
        val hiddenColumns = HashSet<Int>()
        val hiddenRows = HashSet<Int>()
        var columnDeclarations = 0
        node["cols"]?.all("col")?.forEach { column ->
            val min = column.intAttr("min")?.takeIf { it in 1..ColRef.MAX_COLUMNS } ?: return@forEach
            val max = column.intAttr("max") ?: min
            require(max in min..ColRef.MAX_COLUMNS) { "工作表列范围超出 Excel 限制。" }
            columnDeclarations += max - min + 1
            require(columnDeclarations <= ColRef.MAX_COLUMNS * 4) { "工作表列定义重叠过多。" }
            val width = column.attr("width")?.toDoubleOrNull()?.takeIf { it in 0.0..255.0 }
            val hidden = column.attr("hidden")
            for (col in min..max) {
                if (width != null) colWidths[col] = width
                if (hidden != null) {
                    if (hidden.isOpenXmlTrue()) hiddenColumns.add(col) else hiddenColumns.remove(col)
                }
            }
        }

        node["sheetData"]?.all("row")?.forEach rowBlock@{ rowN ->
            val r = rowN.intAttr("r")?.takeIf { it in 1..ColRef.MAX_ROWS } ?: return@rowBlock
            if (rowN.attr("hidden").isOpenXmlTrue()) hiddenRows.add(r)
            rowN.all("c").forEach cellBlock@{ cN ->
                val ref = cN.attr("r") ?: return@cellBlock
                val (col, row) = ColRef.parse(ref) ?: return@cellBlock
                require(row == r) { "工作表中的单元格与源行号不一致。" }
                val t = cN.attr("t")
                val s = cN.intAttr("s") ?: -1
                val fNode = cN["f"]
                val vNode = cN["v"]
                val f = fNode?.text
                val v = vNode?.text
                val inline = cN["is"]?.deepFirst("t")?.text
                // 无 t/f/v/is 的空白源格（可带样式）：不落格，保持稀疏，与缺失格一致按空单元格呈现
                if (t == null && fNode == null && vNode == null && inline == null) return@cellBlock
                val kind: CellKind
                val raw: String?
                when (t) {
                    "s" -> {
                        val idx = v?.toIntOrNull()
                        val sval = idx?.let { sst.getOrNull(it) }
                        kind = if (sval != null && sval.isEmpty()) CellKind.EMPTY_STRING else CellKind.TEXT
                        raw = sval
                    }
                    "str" -> {
                        // 公式字符串缓存为空串时，须与普通文本和缺缓存区分（如 XLS-03 A3）
                        kind = if (v.isNullOrEmpty()) CellKind.EMPTY_STRING else CellKind.TEXT
                        raw = v
                    }
                    "inlineStr" -> {
                        val iv = inline ?: ""
                        kind = if (iv.isEmpty()) CellKind.EMPTY_STRING else CellKind.INLINE_TEXT
                        raw = iv
                    }
                    "b" -> { kind = CellKind.BOOL; raw = v }
                    "e" -> { kind = CellKind.ERROR; raw = v }
                    else -> {
                        if (f != null) {
                            kind = if (v.isNullOrEmpty()) CellKind.FORMULA_NOCACHE else CellKind.FORMULA_CACHE
                        } else {
                            kind = CellKind.NUMBER
                        }
                        raw = v
                    }
                }
                cells[Sheet.key(row, col)] = Cell(col, row, kind, raw, f, s)
            }
        }

        val merges = ArrayList<MergedRange>()
        val coveredByAnchor = HashMap<Long, Long>()
        val anchorSpan = HashMap<Long, Pair<Int, Int>>()
        var mergedCells = 0L
        node["mergeCells"]?.all("mergeCell")?.forEach { m ->
            val ref = m.attr("ref") ?: return@forEach
            val parts = ref.split(':')
            val a = ColRef.parse(parts[0]) ?: return@forEach
            val b = if (parts.size > 1) ColRef.parse(parts[1]) ?: a else a
            val mr = MergedRange(minOf(a.first, b.first), minOf(a.second, b.second),
                                  maxOf(a.first, b.first), maxOf(a.second, b.second))
            mergedCells += (mr.c2 - mr.c1 + 1L) * (mr.r2 - mr.r1 + 1L)
            require(mergedCells <= 500_000L) { "工作表的合并范围超过可读上限。" }
            merges.add(mr)
            val anchorKey = Sheet.key(mr.r1, mr.c1)
            anchorSpan[anchorKey] = (mr.c2 - mr.c1 + 1) to (mr.r2 - mr.r1 + 1)
            for (rr in mr.r1..mr.r2) for (cc in mr.c1..mr.c2) {
                val k = Sheet.key(rr, cc)
                if (k != anchorKey) coveredByAnchor[k] = anchorKey
            }
        }
        return Sheet(name, cells, colWidths, merges, coveredByAnchor, anchorSpan, tables,
            visibility, hiddenRows, hiddenColumns, node["sheetPr"]?.attr("filterMode").isOpenXmlTrue())
    }
}
