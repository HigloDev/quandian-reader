package qd.oo.xlsx

/**
 * 表头规则（M0，规则如实声明）：
 * 1) 正式标签：仅当原文件明示表格（xl/tables，含范围与列名）且单元格落在其范围内时确认，
 *    label = 表格列名，headerRow = 表头行。这是唯一“已确认”的来源。
 * 2) 其余一律不确认：label = null（UI 默认回列字母）。启发式候选（所在连续段段首行同列文本）
 *    单独放入 candidate 字段，仅供“待确认候选”展示，不冒充表头。
 * 3) 段首即自身（如大标题行）或候选格缺失/空串时，candidate 也为 null。
 * 局限：候选启发式不识别多级表头、不区分标题段与数据段（靠空行分隔）。
 */
object HeaderRule {

    data class HeaderResult(
        val label: String?,            // null = 未确认（无正式表格元数据）
        val headerRow: Int?,           // 正式标签来源行；未确认为 null
        val runFirst: Int,
        val runLast: Int,
        /** 待确认候选（段首行同列文本），label 已确认时为 null。 */
        val candidate: String? = null,
    )

    fun headerFor(sheet: Sheet, row: Int, col: Int, display: (Int, Int) -> String?): HeaderResult {
        // 1) 原文件明示表格：正式标签（含表头行自身——其正式列名即自身文本）
        for (t in sheet.tables) {
            if (!t.covers(row, col)) continue
            val label = t.columnName(col)
            if (!label.isNullOrEmpty()) {
                return HeaderResult(label, t.r1, t.r1, t.r2)
            }
        }

        // 2) 无正式表格元数据：不确认表头，仅给出候选
        val presentRows = java.util.TreeSet<Int>()
        sheet.cells.keys.forEach { presentRows.add((it shr 20).toInt()) }

        if (!presentRows.contains(row)) return HeaderResult(null, null, row, row)
        var lo = row
        var hi = row
        while (presentRows.contains(lo - 1)) lo--
        while (presentRows.contains(hi + 1)) hi++
        if (lo >= row) return HeaderResult(null, null, lo, hi)   // 段首即自身 → 连候选也没有
        val headerCell = sheet.cell(lo, col)
        val candidateText = display(lo, col)
        val candidate =
            if (headerCell == null || headerCell.kind == CellKind.EMPTY_STRING || candidateText.isNullOrEmpty()) null
            else candidateText
        return HeaderResult(null, null, lo, hi, candidate)
    }
}
