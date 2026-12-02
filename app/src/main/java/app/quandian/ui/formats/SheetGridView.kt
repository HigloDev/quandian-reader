package app.quandian.ui.formats

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import androidx.compose.ui.graphics.toArgb
import app.quandian.ui.theme.PaperColors
import qd.oo.fmt.Fmt
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.ColRef
import qd.oo.xlsx.Sheet
import qd.oo.xlsx.SheetAxis
import qd.oo.xlsx.Workbook

/** Draws a viewport of the source grid, retaining original A1 coordinates. */
internal class SheetGridView(ctx: Context, paper: PaperColors, appScale: Float = 1f) : View(ctx) {
    private val ground = paper.paper.toArgb()
    private val alternateRow = paper.chrome.toArgb()
    private val gridLine = paper.rule.toArgb()
    private val labelColor = paper.ink.toArgb()
    private val secondary = paper.inkSoft.toArgb()
    private val formulaError = paper.ju.toArgb()
    private val formulaCache = paper.song.toArgb()
    private val selectionColor = paper.amber.toArgb()
    private val axisFill = paper.sunken.toArgb()

    init {
        setBackgroundColor(ground)
        isFocusable = true
    }

    private var sheet: Sheet? = null
    private var workbook: Workbook? = null
    private var rows = SheetAxis(0, emptySet())
    private var columns = SheetAxis(0, emptySet())
    private var offsets = FloatArray(1)

    var onCellTap: ((col: Int, row: Int) -> Unit)? = null
    var onZoom: ((zoom: Float) -> Unit)? = null
    var zoom = 1f
    var selected: Pair<Int, Int>? = null
        private set

    private var scrollLeft = 0f
    private var scrollTop = 0f
    private val density = resources.displayMetrics.density
    private val cellText = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13 * appScale, resources.displayMetrics)
    private val axisText = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12 * appScale, resources.displayMetrics)
    private val headerW = maxOf(52 * density, axisText * 4.8f)
    private val headerH = maxOf(30 * density, axisText * 1.5f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val rowHeight get() = maxOf(34 * density, cellText * 1.55f) * zoom
    private val contentWidth get() = offsets.last() * zoom
    private val contentHeight get() = rows.count * rowHeight
    private val viewportWidth get() = (width - headerW).coerceAtLeast(1f)
    private val viewportHeight get() = (height - headerH).coerceAtLeast(1f)

    private val tap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val hit = hitCell(e.x, e.y) ?: return true
            if (columns.index(hit.first) != null && rows.index(hit.second) != null) updateSelection(hit)
            onCellTap?.invoke(hit.first, hit.second)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrollLeft += dx
            scrollTop += dy
            clampScroll()
            invalidate()
            return true
        }
    })

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomBy(detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })

    fun zoomBy(factor: Float, focusX: Float = headerW + viewportWidth / 2, focusY: Float = headerH + viewportHeight / 2) {
        val old = zoom
        zoom = (old * factor).coerceIn(0.45f, 2.5f)
        val scale = zoom / old
        val x = (focusX - headerW).coerceIn(0f, viewportWidth)
        val y = (focusY - headerH).coerceIn(0f, viewportHeight)
        scrollLeft = (scrollLeft + x) * scale - x
        scrollTop = (scrollTop + y) * scale - y
        clampScroll()
        onZoom?.invoke(zoom)
        invalidate()
    }

    fun viewport(): Pair<Float, Float> = scrollLeft to scrollTop

    fun restoreViewport(left: Float, top: Float, col: Int, row: Int, keepSelectionVisible: Boolean) {
        scrollLeft = left
        scrollTop = top
        clampScroll()
        updateSelection(if (columns.index(col) != null && rows.index(row) != null) col to row else null)
        if (keepSelectionVisible && selected != null && !selectionVisible()) scrollToCell(col, row)
    }

    fun selectionVisible(): Boolean {
        val (col, row) = selected ?: return false
        val source = sheet ?: return false
        val ci = columns.index(col) ?: return false
        val ri = rows.index(row) ?: return false
        cellRect(source, row, col, ri, ci)
        return rect.left >= headerW && rect.left < width && rect.centerY() >= headerH && rect.centerY() < height
    }

    fun bind(sheet: Sheet, workbook: Workbook, includeHidden: Boolean) {
        this.sheet = sheet
        this.workbook = workbook
        rows = SheetAxis(sheet.maxRow.coerceAtLeast(1), if (includeHidden) emptySet() else sheet.hiddenRows)
        columns = SheetAxis(sheet.maxCol.coerceAtLeast(1), if (includeHidden) emptySet() else sheet.hiddenColumns)
        offsets = FloatArray(columns.count + 1)
        for (i in 0 until columns.count) {
            val width = sheet.colWidths[columns.source(i)] ?: 8.43
            offsets[i + 1] = offsets[i] + (width * 7 + 6).toFloat() * maxOf(density, cellText / 13f)
        }
        scrollLeft = 0f
        scrollTop = 0f
        updateSelection(null)
    }

    private fun updateSelection(cell: Pair<Int, Int>?) {
        selected = cell
        contentDescription = if (cell == null) {
            "表格，可用跳转按源地址选格"
        } else {
            val (col, row) = cell
            val value = workbook?.let { Fmt.display(sheet?.cell(row, col), it) }.orEmpty().take(120)
            "源格 ${ColRef.letters(col)}$row $value"
        }
        invalidate()
    }

    private fun clampScroll() {
        scrollLeft = scrollLeft.coerceIn(0f, (contentWidth - viewportWidth).coerceAtLeast(0f))
        scrollTop = scrollTop.coerceIn(0f, (contentHeight - viewportHeight).coerceAtLeast(0f))
    }

    fun scrollToCell(col: Int, row: Int): Boolean {
        val cell = sheet?.sourceCell(col, row) ?: return false
        val colIndex = columns.index(cell.first) ?: return false
        val rowIndex = rows.index(cell.second) ?: return false
        scrollLeft = offsets[colIndex] * zoom - viewportWidth * 0.4f
        scrollTop = rowIndex * rowHeight - viewportHeight * 0.35f
        clampScroll()
        updateSelection(cell)
        return true
    }

    private fun columnAt(x: Float): Int {
        val match = offsets.binarySearch(x / zoom)
        return if (match >= 0) match else -match - 2
    }

    private fun hitCell(x: Float, y: Float): Pair<Int, Int>? {
        if (x < headerW || y < headerH) return null
        val col = columnAt(x - headerW + scrollLeft)
        val row = ((y - headerH + scrollTop) / rowHeight).toInt()
        if (col !in 0 until columns.count || row !in 0 until rows.count) return null
        return sheet?.sourceCell(columns.source(col), rows.source(row))
    }

    private var scalingGesture = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) scalingGesture = false
        if (event.pointerCount > 1 && !scalingGesture) {
            scalingGesture = true
            MotionEvent.obtain(event).also {
                it.action = MotionEvent.ACTION_CANCEL
                tap.onTouchEvent(it)
                it.recycle()
            }
        }
        pinch.onTouchEvent(event)
        if (!scalingGesture) tap.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sheet = sheet ?: return
        val workbook = workbook ?: return
        canvas.drawColor(ground)
        if (rows.count == 0 || columns.count == 0) {
            textPaint.textSize = cellText
            textPaint.color = secondary
            canvas.drawText("已用行或列均被原表隐藏", 12 * density, 30 * density, textPaint)
            return
        }
        clampScroll()
        val firstRow = (scrollTop / rowHeight).toInt()
        val lastRow = ((scrollTop + viewportHeight) / rowHeight).toInt().coerceAtMost(rows.count - 1)
        val firstCol = columnAt(scrollLeft).coerceAtLeast(0)
        val lastCol = columnAt(scrollLeft + viewportWidth).coerceAtMost(columns.count - 1)
        val drawnMerges = HashSet<Long>()
        val inset = 4 * density * zoom.coerceAtMost(1f)
        canvas.save()
        canvas.clipRect(headerW, headerH, width.toFloat(), height.toFloat())
        for (ri in firstRow..lastRow) {
            val row = rows.source(ri)
            for (ci in firstCol..lastCol) {
                val col = columns.source(ci)
                val covered = sheet.coveredByAnchor[Sheet.key(row, col)]
                val (sourceCol, sourceRow) = if (covered == null) col to row else sheet.sourceCell(col, row)
                val sourceKey = covered ?: Sheet.key(row, col)
                if (sourceKey in sheet.anchorSpan && !drawnMerges.add(sourceKey)) continue
                val sourceRi = if (covered == null) ri else rows.index(sourceRow) ?: continue
                val sourceCi = if (covered == null) ci else columns.index(sourceCol) ?: continue
                cellRect(sheet, sourceRow, sourceCol, sourceRi, sourceCi)
                val cell = sheet.cell(sourceRow, sourceCol)
                paint.style = Paint.Style.FILL
                paint.color = if (row % 2 == 1) ground else alternateRow
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = density
                paint.color = gridLine
                canvas.drawRect(rect, paint)
                val label = Fmt.display(cell, workbook)
                if (label.isEmpty()) continue
                textPaint.textSize = cellText * zoom
                textPaint.color = when (cell?.kind) {
                    CellKind.ERROR -> formulaError
                    CellKind.FORMULA_NOCACHE -> secondary
                    CellKind.FORMULA_CACHE -> formulaCache
                    else -> labelColor
                }
                val shown = fitText(label, rect.width() - inset * 2)
                val baseline = rect.centerY() - (textPaint.ascent() + textPaint.descent()) / 2
                canvas.drawText(shown, rect.left + inset, baseline, textPaint)
            }
        }

        val cell = selected
        val selCol = cell?.let { columns.index(it.first) }
        val selRow = cell?.let { rows.index(it.second) }
        if (cell != null && selCol != null && selRow != null) {
            cellRect(sheet, cell.second, cell.first, selRow, selCol)
            paint.style = Paint.Style.STROKE
            paint.color = selectionColor
            paint.strokeWidth = 2 * density
            canvas.drawRect(rect, paint)
        }
        canvas.restore()

        paint.style = Paint.Style.FILL
        paint.color = axisFill
        canvas.drawRect(0f, 0f, width.toFloat(), headerH, paint)
        canvas.drawRect(0f, 0f, headerW, height.toFloat(), paint)
        textPaint.textSize = axisText * zoom.coerceIn(0.7f, 1f)
        textPaint.color = secondary
        canvas.save()
        canvas.clipRect(headerW, 0f, width.toFloat(), headerH)
        for (ci in firstCol..lastCol) {
            val letters = fitText(ColRef.letters(columns.source(ci)), cellX(ci + 1) - cellX(ci) - inset)
            val center = (cellX(ci) + cellX(ci + 1)) / 2
            canvas.drawText(letters, center - textPaint.measureText(letters) / 2, headerH * 0.7f, textPaint)
        }
        canvas.restore()
        canvas.save()
        canvas.clipRect(0f, headerH, headerW, height.toFloat())
        for (ri in firstRow..lastRow) {
            val number = rows.source(ri).toString()
            val baseline = cellY(ri) + rowHeight / 2 - (textPaint.ascent() + textPaint.descent()) / 2
            canvas.drawText(number, (headerW - textPaint.measureText(number)) / 2, baseline, textPaint)
        }
        canvas.restore()
    }

    private fun cellX(index: Int): Float = headerW + offsets[index] * zoom - scrollLeft
    private fun cellY(index: Int): Float = headerH + index * rowHeight - scrollTop

    private fun cellRect(sheet: Sheet, row: Int, col: Int, ri: Int, ci: Int) {
        val span = sheet.anchorSpan[Sheet.key(row, col)]
        val endCol = if (span == null) ci + 1 else columns.through(col + span.first - 1)
        val endRow = if (span == null) ri + 1 else rows.through(row + span.second - 1)
        rect.set(cellX(ci), cellY(ri), cellX(endCol), cellY(endRow))
    }

    private fun fitText(text: String, maxWidth: Float): String {
        if (maxWidth <= 0) return ""
        val first = textPaint.breakText(text, true, maxWidth, null)
        if (first == text.length) return text
        val available = maxWidth - textPaint.measureText("…")
        if (available <= 0) return ""
        var end = textPaint.breakText(text, true, available, null)
        if (end > 0 && text[end - 1].isHighSurrogate()) end--
        return text.take(end) + "…"
    }
}
