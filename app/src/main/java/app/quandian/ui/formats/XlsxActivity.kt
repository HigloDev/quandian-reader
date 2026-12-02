package app.quandian.ui.formats

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.data.imports.Delimited
import app.quandian.data.imports.ImportService
import app.quandian.data.imports.readExcelWorkbook
import qd.oo.fmt.Fmt
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.ColRef
import qd.oo.xlsx.HeaderRule
import qd.oo.xlsx.SheetAxis
import qd.oo.xlsx.SheetVisibility
import qd.oo.xlsx.Workbook

class XlsxActivity : Activity() {

    private val shell by lazy { FormatReaderShell(this) }
    private val displayName get() = intent.getStringExtra(LocalReader.DISPLAY_NAME) ?: "表格"
    private fun dp(v: Int) = shell.dp(v)

    private var wb: Workbook? = null
    private var sheetIdx = 0
    private var showHidden = false
    private var searchSerial = 0
    private var lastQuery = ""
    private val position by lazy { OfficePosition(this, "table") }
    private lateinit var grid: SheetGridView
    private lateinit var sheetSelector: Button
    private lateinit var statusTv: TextView
    private lateinit var rowView: Button
    private lateinit var tools: Button
    private lateinit var annotations: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        annotations = shell.button("批注", ::annotate).apply { isEnabled = false }
        tools = shell.button("工具", ::showTools).apply {
            contentDescription = "表格工具"
            isEnabled = false
        }
        shell.header(displayName, annotations, tools)

        grid = SheetGridView(this, shell.paper, shell.textScale)
        grid.zoom = (savedInstanceState?.getFloat("zoom") ?: (position.number("zoomPercent", 100) / 100f))
            .coerceIn(0.45f, 2.5f)
        lastQuery = savedInstanceState?.getString("query").orEmpty()
        grid.onCellTap = { col, row ->
            if (grid.selected == (col to row)) onCellSelect(col, row) else openSourceCell(sheetIdx, col, row)
        }
        grid.onZoom = { refreshStatus() }
        shell.document(grid)

        statusTv = shell.status()
        shell.root.addView(statusTv)
        sheetSelector = shell.button("工作表", ::selectWorksheet).apply { isEnabled = false }
        rowView = shell.button("逐行看", ::openRowView).apply { isEnabled = false }
        shell.controls(sheetSelector, rowView)
        shell.install()
        refreshStatus()

        Thread {
            try {
                val bytes = LocalReader.source(this, intent).readBytes()
                val separator = intent.getStringExtra(LocalReader.SEPARATOR)?.firstOrNull()
                val result = if (separator == null) readExcelWorkbook(bytes)
                else Delimited.parse(ImportService(this).decodeText(bytes), separator)
                require(result.sheets.isNotEmpty()) { "文件里没有可读工作表。" }
                runOnUiThread {
                    if (isDestroyed || isFinishing) return@runOnUiThread
                    wb = result
                    ProbeLog.log("XLSX_OPEN_DONE", "count" to result.sheets.size)
                    val firstVisible = result.sheets.indexOfFirst { it.visibility == SheetVisibility.VISIBLE }
                    showHidden = firstVisible < 0 || savedInstanceState?.getBoolean("hidden") == true
                    val saved = savedInstanceState?.getInt("sheet") ?: position.number("sheet")
                    val index = saved.takeIf { result.sheets.getOrNull(it)?.let { tab ->
                        showHidden || tab.visibility == SheetVisibility.VISIBLE
                    } == true }
                    bindSheet(index ?: firstVisible.coerceAtLeast(0), restore = savedInstanceState == null && index != null)
                    if (savedInstanceState != null && index != null) {
                        grid.post {
                            if (sheetIdx == index) {
                                grid.restoreViewport(savedInstanceState.getFloat("left"), savedInstanceState.getFloat("top"),
                                    savedInstanceState.getInt("col"), savedInstanceState.getInt("row"),
                                    keepSelectionVisible = savedInstanceState.getBoolean("selectionVisible"))
                                val selected = grid.selected
                                if (selected == null) refreshStatus() else onCellSelect(selected.first, selected.second)
                            }
                        }
                    } else if (savedInstanceState == null) {
                        val anchor = LocalReader.startingAnchor(intent, FormatKind.XLSX)
                        if (anchor != null) {
                            if (!jumpToAnnotation(anchor)) Toast.makeText(this, "找不到批注对应的源格。", Toast.LENGTH_SHORT).show()
                        } else {
                            val heading = intent.getStringExtra(LocalReader.SEARCH_HEADING)
                            val target = result.sheets.indexOfFirst { it.name == heading && (showHidden || it.visibility == SheetVisibility.VISIBLE) }
                            if (target >= 0 && target != sheetIdx) bindSheet(target)
                        }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { if (!isDestroyed) statusTv.text = e.message ?: "表格无法读取。" }
            }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        position.save("zoomPercent" to (grid.zoom * 100).toInt())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val (left, top) = grid.viewport()
        outState.putInt("sheet", sheetIdx)
        outState.putInt("col", grid.selected?.first ?: 0)
        outState.putInt("row", grid.selected?.second ?: 0)
        outState.putFloat("left", left)
        outState.putFloat("top", top)
        outState.putFloat("zoom", grid.zoom)
        outState.putBoolean("selectionVisible", grid.selectionVisible())
        outState.putBoolean("hidden", showHidden)
        outState.putString("query", lastQuery)
    }

    private fun annotate() {
        FormatAnnotations.open(
            shell = shell,
            docId = intent.getStringExtra(LocalReader.DOCUMENT_ID),
            fileName = displayName,
            kind = FormatKind.XLSX,
            current = {
                val workbook = wb
                val sheet = workbook?.sheets?.getOrNull(sheetIdx)
                val selection = grid.selected
                if (workbook == null || sheet == null || selection == null) {
                    FormatAnchor.xlsx("", "", "", confirmed = false)
                } else {
                    val (col, row) = selection
                    val inRange = row in 1..sheet.maxRow && col in 1..sheet.maxCol
                    FormatAnchor.xlsx(
                        sheet = sheet.name,
                        cell = if (inRange) "${ColRef.letters(col)}$row" else "",
                        value = if (inRange) Fmt.display(sheet.cell(row, col), workbook) else "",
                        confirmed = inRange,
                    )
                }
            },
            jump = ::jumpToAnnotation,
        )
    }

    private fun showTools() {
        val workbook = wb ?: return
        val tools = listOf<Pair<String, () -> Unit>>(
            "跳转" to { showGoto() },
            "查找" to { searchWorkbook() },
            "放大表格" to { grid.zoomBy(1.25f) },
            "缩小表格" to { grid.zoomBy(0.8f) },
            "按原文件显示" to { applyVisibility(workbook, false) },
            "显示隐藏行、列和工作表" to { applyVisibility(workbook, true) },
        )
        shell.dialog().setTitle("表格工具")
            .setItems(tools.map { it.first }.toTypedArray()) { _, item -> tools[item].second() }
            .setNegativeButton("关闭", null).show()
    }

    private fun applyVisibility(workbook: Workbook, includeHidden: Boolean) {
        if (showHidden == includeHidden) return
        val firstVisible = workbook.sheets.indexOfFirst { it.visibility == SheetVisibility.VISIBLE }
        if (!includeHidden && firstVisible < 0) {
            Toast.makeText(this, "原文件只有隐藏工作表", Toast.LENGTH_SHORT).show()
            return
        }
        val current = grid.selected
        showHidden = includeHidden
        val oldTab = sheetIdx
        val shown = oldTab.takeIf { includeHidden || workbook.sheets[it].visibility == SheetVisibility.VISIBLE }
            ?: firstVisible
        bindSheet(shown)
        if (oldTab == shown && current != null && workbook.sheets[shown].canShow(current.second, current.first, showHidden)) {
            selectCell(current.first, current.second)
        }
    }

    private fun searchWorkbook() {
        val workbook = wb ?: return
        val input = shell.input().apply {
            hint = "表名、单元格地址或显示值"
            setSingleLine()
            setText(lastQuery)
            setSelection(text.length)
        }
        shell.dialog().setTitle("跨工作表查找").setView(input)
            .setNegativeButton("取消", null).setPositiveButton("查找") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) {
                    lastQuery = query.take(2_000)
                    searchValues(workbook, lastQuery)
                }
            }.show()
    }

    private fun searchValues(workbook: Workbook, query: String) {
        val includeHidden = showHidden
        val request = ++searchSerial
        Thread {
            val results = workbook.searchGrid(query, includeHidden)
            runOnUiThread {
                if (isDestroyed || isFinishing || showHidden != includeHidden || request != searchSerial) return@runOnUiThread
                if (results.isEmpty()) {
                    Toast.makeText(this, "未找到匹配的工作表或单元格。", Toast.LENGTH_SHORT).show()
                } else {
                    shell.dialog().setTitle("匹配结果")
                        .setItems(results.map { it.label }.toTypedArray()) { _, idx ->
                            val hit = results[idx]
                            if (sheetIdx != hit.sheet) bindSheet(hit.sheet)
                            if (hit.col > 0 && hit.row > 0) selectCell(hit.col, hit.row)
                        }.setNegativeButton("关闭", null).show()
                }
            }
        }.start()
    }

    private fun selectWorksheet() {
        val workbook = wb ?: return
        val visible = workbook.sheets.indices.filter { showHidden || workbook.sheets[it].visibility == SheetVisibility.VISIBLE }
        val labels = visible.map { index ->
            val sheet = workbook.sheets[index]
            if (sheet.visibility == SheetVisibility.VISIBLE) sheet.name else sheet.name + "（隐藏）"
        }.toTypedArray()
        shell.dialog().setTitle("切换工作表")
            .setSingleChoiceItems(labels, visible.indexOf(sheetIdx)) { dialog, index ->
                dialog.dismiss()
                if (visible[index] != sheetIdx) bindSheet(visible[index])
            }.setNegativeButton("关闭", null).show()
    }

    private fun bindSheet(idx: Int, restore: Boolean = false) {
        val w = wb ?: return
        val sheet = w.sheets.getOrNull(idx) ?: return
        sheetIdx = idx
        sheetSelector.text = sheet.name
        sheetSelector.contentDescription = "切换工作表，当前 ${sheet.name}"
        sheetSelector.isEnabled = true
        tools.isEnabled = true
        annotations.isEnabled = true
        grid.bind(sheet, w, showHidden)
        if (restore) {
            val row = position.number("row")
            val col = position.number("col")
            if (row in 1..sheet.maxRow && col in 1..sheet.maxCol && sheet.canShow(row, col, showHidden)) {
                grid.post { if (sheetIdx == idx && grid.selected == null) selectCell(col, row) }
            }
        } else position.save("sheet" to idx, "col" to 0, "row" to 0)
        position.reading(sheet.name)
        refreshStatus()
        ProbeLog.log("XLSX_SHEET", "idx" to (idx + 1), "name" to sheet.name,
            "maxRow" to sheet.maxRow, "maxCol" to sheet.maxCol)
    }

    @SuppressLint("SetTextI18n")
    private fun refreshStatus(selRef: String? = null) {
        rowView.isEnabled = grid.selected != null
        val w = wb ?: run {
            statusTv.text = "解析中…"
            return
        }
        val sheet = w.sheets[sheetIdx]
        val cur = selRef ?: grid.selected?.let { "${ColRef.letters(it.first)}${it.second}" }
        statusTv.text = buildString {
            append("工作表「${sheet.name}」 · 当前源格：${cur ?: "（未选）"} · 缩放 ${(grid.zoom * 100).toInt()}%")
            if (showHidden && sheet.hasHiddenItems) append(" · 含隐藏项")
            else if (sheet.savedFilterActive) append(" · 原表筛选")
        }
    }

    private fun onCellSelect(col: Int, row: Int) {
        val w = wb ?: return
        val ref = "${ColRef.letters(col)}$row"
        refreshStatus(ref)
        position.save("sheet" to sheetIdx, "col" to col, "row" to row)
        position.reading("${w.sheets[sheetIdx].name} · $ref")
        ProbeLog.log("XLSX_CELL_SELECT", "ref" to ref, "sheet" to w.sheets[sheetIdx].name)
    }

    private fun jumpToAnnotation(anchor: FormatAnchor): Boolean {
        val workbook = wb ?: return false
        val target = workbook.sheets.indexOfFirst { it.name == anchor.sheet }
        val sheet = workbook.sheets.getOrNull(target) ?: return false
        val (col, row) = ColRef.parse(anchor.cell) ?: return false
        if (col !in 1..sheet.maxCol || row !in 1..sheet.maxRow) return false
        return openSourceCell(target, col, row)
    }

    private fun openSourceCell(index: Int, col: Int, row: Int): Boolean {
        val workbook = wb ?: return false
        val sheet = workbook.sheets[index]
        val (sourceCol, sourceRow) = sheet.sourceCell(col, row)
        if (sheet.canShow(sourceRow, sourceCol, showHidden)) {
            if (sheetIdx != index) bindSheet(index)
            return selectCell(sourceCol, sourceRow)
        }
        val ref = "${ColRef.letters(sourceCol)}$sourceRow"
        shell.dialog().setTitle("源格处于隐藏范围")
            .setMessage("「${sheet.name}」的 $ref 在原文件中被隐藏。")
            .setNegativeButton("返回", null)
            .setPositiveButton("显示并定位") { _, _ ->
                applyVisibility(workbook, true)
                if (sheetIdx != index) bindSheet(index)
                selectCell(sourceCol, sourceRow)
            }.show()
        return true
    }

    private fun selectCell(col: Int, row: Int): Boolean {
        if (!grid.scrollToCell(col, row)) return false
        grid.selected?.let { onCellSelect(it.first, it.second) }
        return true
    }

    private fun openRowView() {
        val sel = grid.selected ?: run {
            Toast.makeText(this, "请先点选一个单元格（当前源格为空）", Toast.LENGTH_SHORT).show()
            return
        }
        openRowDetail(sel.first, sel.second)
    }

    private fun showGoto() {
        val w = wb ?: return
        val edit = shell.input().apply {
            hint = "如 B271 或 X271"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        shell.dialog()
            .setTitle("跳转到单元格（工作表：${w.sheets[sheetIdx].name}）")
            .setView(edit)
            .setPositiveButton("跳转") { _, _ ->
                val parsed = ColRef.parse(edit.text.toString().trim().uppercase())
                val sheet = w.sheets[sheetIdx]
                if (parsed == null || parsed.first !in 1..sheet.maxCol || parsed.second !in 1..sheet.maxRow) {
                    Toast.makeText(this, "这个地址超出当前工作表的已用范围。", Toast.LENGTH_SHORT).show()
                } else {
                    openSourceCell(sheetIdx, parsed.first, parsed.second)
                    val ref = "${ColRef.letters(parsed.first)}${parsed.second}"
                    ProbeLog.log("XLSX_GOTO", "ref" to ref)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------- 行详情：点选字段 -> 可回该字段源格（R02-P1#4） ----------

    @SuppressLint("SetTextI18n")
    private fun openRowDetail(entryCol: Int, row: Int) {
        val w = wb ?: return
        val sheet = w.sheets[sheetIdx]
        val entryRef = "${ColRef.letters(entryCol)}$row"
        var target: Pair<Int, Int> = entryCol to row

        ProbeLog.log("XLSX_ROW_DETAIL_OPEN", "srcRef" to entryRef, "row" to row, "sheet" to sheet.name)

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val titleTv = shell.text("工作表「${sheet.name}」 · 第 $row 行", 18f, bold = true).apply {
            setPadding(dp(14), dp(14), dp(14), dp(2))
        }
        box.addView(titleTv)

        val stateTv = shell.text("", 13f, shell.paper.inkSoft).apply {
            setPadding(dp(14), 0, dp(14), dp(8))
        }
        box.addView(stateTv)

        fun headerLabel(c: Int): String {
            val h = HeaderRule.headerFor(sheet, row, c) { r, cc ->
                sheet.cell(r, cc)?.takeIf { sheet.canShow(r, cc, showHidden) && it.kind != CellKind.EMPTY_STRING }
                    ?.let { Fmt.display(it, w) }
            }
            return h.label ?: "（表头未确认）"
        }

        val columns = SheetAxis(sheet.maxCol, if (showHidden) emptySet() else sheet.hiddenColumns)
        val labels = HashMap<Int, String>()
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = columns.count
            override fun getItem(position: Int): Int = columns.source(position)
            override fun getItemId(position: Int): Long = getItem(position).toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = (convertView as? LinearLayout) ?: LinearLayout(this@XlsxActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = dp(48)
                    addView(shell.text("", 15f).apply {
                        setPadding(dp(14), dp(6), dp(14), 0)
                    })
                    addView(shell.text("", 12f, shell.paper.inkSoft).apply {
                        setPadding(dp(14), 0, dp(14), dp(6))
                    })
                }
                val col = getItem(position)
                val cell = sheet.cell(row, col)
                val header = labels.getOrPut(col) { headerLabel(col) }
                val display = when (cell?.kind) {
                    null -> "（空单元格）"
                    CellKind.FORMULA_NOCACHE -> "（空缓存，未执行公式）"
                    CellKind.FORMULA_CACHE -> Fmt.display(cell, w) + "（公式缓存，未执行）"
                    CellKind.EMPTY_STRING -> "（空串）"
                    else -> Fmt.display(cell, w)
                }
                (item.getChildAt(0) as TextView).text = "${ColRef.letters(col)} · $header = $display"
                (item.getChildAt(1) as TextView).text = buildString {
                    append("［${Fmt.typeTag(cell)}")
                    cell?.raw?.let { append("｜原始 $it") }
                    cell?.formula?.let { append("｜公式 $it") }
                    if (cell?.hasFormula == true && cell.formula == null) append("｜公式缓存状态（未执行）")
                    cell?.let { w.fmtCodeOf(it)?.let { fmt -> append("｜格式 $fmt") } }
                    append("］")
                }
                item.setBackgroundColor((if (col == target.first) shell.paper.noteFill else shell.paper.paper).toArgb())
                return item
            }
        }
        val fields = ListView(this).apply { this.adapter = adapter }

        val dialog = Dialog(shell.dialogContext)
        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnBack = shell.button("回到源格") {
            val tRef = "${ColRef.letters(target.first)}${target.second}"
            selectCell(target.first, target.second)
            ProbeLog.log("XLSX_BACK", "ref" to tRef, "row" to target.second, "sheet" to sheet.name,
                "zoom" to grid.zoom)
            dialog.dismiss()
        }
        val btnClose = shell.button("关闭", dialog::dismiss)
        btnRow.addView(btnBack, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f))
        btnRow.addView(btnClose, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        fun refreshDetailState() {
            val tRef = "${ColRef.letters(target.first)}${target.second}"
            val header = headerLabel(target.first)
            stateTv.text = "当前源格：$tRef · 字段 $header${if (tRef == entryRef) "（进入详情时）" else "（已点选字段）"}"
            btnBack.text = "回到该格 $tRef"
            adapter.notifyDataSetChanged()
        }

        fields.setOnItemClickListener { _, _, index, _ ->
            val col = columns.source(index)
            target = col to row
            refreshDetailState()
            ProbeLog.log("XLSX_FIELD_SELECT", "from" to entryRef, "to" to "${ColRef.letters(col)}$row", "row" to row)
        }
        fields.setSelection(columns.index(entryCol) ?: 0)

        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(shell.paper.paper.toArgb())
        }
        wrap.addView(box)
        wrap.addView(fields, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        wrap.addView(btnRow)

        dialog.setContentView(wrap, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog.window?.let { shell.prepareWindow(it, wrap) }
        refreshDetailState()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}
