package app.quandian.ui.formats

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import qd.oo.pptx.ChartShape
import qd.oo.pptx.Connector
import qd.oo.pptx.GroupShape
import qd.oo.pptx.Picture
import qd.oo.pptx.PShape
import qd.oo.pptx.PptxDoc
import qd.oo.pptx.PptxSlide
import qd.oo.pptx.TableShape
import qd.oo.pptx.TextBox
import qd.oo.pptx.Unresolved

/**
 * 版式（原稿）渲染：全部几何来自文件内 xfrm（EMU），文本大小来自 rPr sz（百分点）。
 * 图表柱形与类别/系列标签来自 chart part 缓存值 —— 端侧真实读取，无预置图。
 */
class SlideCanvasView(
    ctx: Context,
    private val doc: PptxDoc,
    private val slide: PptxSlide,
    private val bitmaps: Map<String, Bitmap>,
    private var selectedObject: PShape? = null,
    private val onObjectSelected: ((PShape) -> Unit)? = null,
) : View(ctx) {

    private val emuPerPt = 12700.0

    private var viewW = 0
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var scaling = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun scale(): Double = viewW.toDouble() / doc.slideW

    private fun emuToPx(v: Long): Float = (v * scale()).toFloat()

    private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val old = zoom
            zoom = (zoom * detector.scaleFactor).coerceIn(1f, 3f)
            panX = detector.focusX - (detector.focusX - panX) * zoom / old
            panY = detector.focusY - (detector.focusY - panY) * zoom / old
            constrainPan()
            return true
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (zoom <= 1f) return false
            panX -= distanceX
            panY -= distanceY
            constrainPan()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val x = (e.x - panX) / zoom
            val y = (e.y - panY) / zoom
            val picked = slide.sourceObjects.lastOrNull { rectOf(it.x, it.y, it.cx, it.cy).contains(x, y) }
                ?: return true
            selectedObject = picked
            onObjectSelected?.invoke(picked)
            invalidate()
            performClick()
            return true
        }
    })

    private fun constrainPan() {
        panX = panX.coerceIn(width * (1f - zoom), 0f)
        panY = panY.coerceIn(height * (1f - zoom), 0f)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) scaling = false
        if (event.pointerCount > 1) scaling = true
        parent?.requestDisallowInterceptTouchEvent(scaling || zoom > 1f)
        pinch.onTouchEvent(event)
        if (!scaling) gestures.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        viewW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(200)
        val h = (viewW.toDouble() * doc.slideH / doc.slideW).toInt() + 2
        setMeasuredDimension(viewW, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.WHITE)
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(zoom, zoom)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFFBBBBBB.toInt()
        paint.strokeWidth = 2f
        canvas.drawRect(1f, 1f, (viewW - 1).toFloat(), (height - 1).toFloat(), paint)

        for (sh in slide.shapes) drawShape(canvas, sh)
        selectedObject?.let { shape ->
            val selected = rectOf(shape.x, shape.y, shape.cx, shape.cy)
            selected.inset(-3f, -3f)
            paint.style = Paint.Style.STROKE
            paint.color = 0xFF934300.toInt()
            paint.strokeWidth = 5f
            canvas.drawRect(selected, paint)
        }
        canvas.restore()
    }

    private fun rectOf(x: Long, y: Long, cx: Long, cy: Long): RectF =
        RectF(emuToPx(x), emuToPx(y), emuToPx(x + cx), emuToPx(y + cy))

    private fun drawShape(canvas: Canvas, sh: qd.oo.pptx.PShape) {
        when (sh) {
            is TextBox -> {
                val r = rectOf(sh.x, sh.y, sh.cx, sh.cy)
                paint.style = Paint.Style.FILL
                paint.color = sh.fill?.let { parseColor(it, 0xFFEEF3FB.toInt()) } ?: Color.WHITE
                canvas.drawRect(r, paint)
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF999999.toInt()
                paint.strokeWidth = 1f
                canvas.drawRect(r, paint)

                var ty = r.top + emuToPx(45720L)
                val clipB = r.bottom
                canvas.save()
                canvas.clipRect(r)
                for (p in sh.paras) {
                    val sizePx = ((p.szHpt ?: 1800).toDouble() / 100.0 * emuPerPt * scale()).toFloat().coerceAtLeast(7f)
                    textPaint.textSize = sizePx
                    textPaint.isFakeBoldText = p.bold
                    textPaint.color = p.color?.let { parseColor(it, 0xFF222222.toInt()) } ?: 0xFF222222.toInt()
                    val indent = (p.lvl * 0.02 * viewW).toFloat()
                    val widthAvail = (r.width() - 16f - indent).coerceAtLeast(20f)
                    val sl = StaticLayout(p.text, textPaint, widthAvail.toInt(),
                        Layout.Alignment.ALIGN_NORMAL, 1.15f, 0f, true)
                    canvas.translate(r.left + 8f + indent, ty)
                    sl.draw(canvas)
                    canvas.translate(-(r.left + 8f + indent), -ty)
                    ty += sl.height.toFloat() + 2f
                    if (ty > clipB) break
                }
                canvas.restore()
            }
            is TableShape -> drawTable(canvas, sh)
            is ChartShape -> drawChart(canvas, sh)
            is Picture -> {
                val r = rectOf(sh.x, sh.y, sh.cx, sh.cy)
                val bmp = bitmaps[sh.mediaPath]
                if (bmp != null) {
                    paint.style = Paint.Style.FILL_AND_STROKE
                    canvas.drawBitmap(bmp, null, r, paint)
                } else {
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFFDDDDDD.toInt()
                    canvas.drawRect(r, paint)
                }
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF888888.toInt()
                canvas.drawRect(r, paint)
            }
            is GroupShape -> for (c in sh.children) drawShape(canvas, c)
            is Connector -> drawConnector(canvas, sh)
            is Unresolved -> {
                val r = rectOf(sh.x, sh.y, sh.cx, sh.cy)
                paint.style = Paint.Style.FILL
                paint.color = 0xFFF5F5F5.toInt()
                canvas.drawRect(r, paint)
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF9E9E9E.toInt()
                paint.strokeWidth = 2f
                paint.pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
                canvas.drawRect(r, paint)
                paint.pathEffect = null
                textPaint.textSize = (14 * emuPerPt * scale()).toFloat().coerceAtLeast(7f)
                textPaint.isFakeBoldText = true
                textPaint.color = 0xFFB00020.toInt()
                canvas.drawText("未还原：${sh.kind}", r.left + 10f, r.top + 30f, textPaint)
                textPaint.isFakeBoldText = false
                textPaint.textSize = (10 * emuPerPt * scale()).toFloat().coerceAtLeast(5f)
                canvas.drawText(sh.detail, r.left + 10f, r.top + 52f, textPaint)
            }
        }
    }

    private fun drawTable(canvas: Canvas, sh: TableShape) {
        val r = rectOf(sh.x, sh.y, sh.cx, sh.cy)
        paint.style = Paint.Style.STROKE
        paint.color = 0xFF555555.toInt()
        paint.strokeWidth = 1f
        val colPx = sh.colWidths.map { emuToPx(it) }
        val rowPx = sh.rowHeights.map { emuToPx(it) }
        var y = r.top
        for ((ri, row) in sh.rows.withIndex()) {
            if (row.isEmpty()) continue
            val rowHeight = rowPx.getOrElse(ri) { r.height() / sh.rows.size }
            var x = r.left
            for ((ci, cell) in row.withIndex()) {
                val w = colPx.getOrElse(ci) { r.width() / row.size }
                if (ri == 0) {
                    paint.style = Paint.Style.FILL
                    paint.color = 0xFFDDDDDD.toInt()
                    canvas.drawRect(x, y, x + w, y + rowHeight, paint)
                }
                textPaint.textSize = ((12.0 * emuPerPt * scale()).toFloat()).coerceAtLeast(8f)
                textPaint.isFakeBoldText = ri == 0
                textPaint.color = 0xFF222222.toInt()
                val inset = emuToPx(28_000).coerceAtLeast(1f)
                canvas.save()
                canvas.clipRect(x, y, x + w, y + rowHeight)
                canvas.translate(x + inset, y + inset)
                StaticLayout.Builder.obtain(cell, 0, cell.length, textPaint, (w - inset * 2).toInt().coerceAtLeast(1))
                    .setIncludePad(false)
                    .setMaxLines((rowHeight / textPaint.textSize).toInt().coerceAtLeast(1))
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .build().draw(canvas)
                canvas.restore()
                textPaint.isFakeBoldText = false
                paint.style = Paint.Style.STROKE
                paint.color = 0xFF666666.toInt()
                canvas.drawRect(x, y, x + w, y + rowHeight, paint)
                x += w
            }
            y += rowHeight
        }
    }

    private fun drawChart(canvas: Canvas, shape: ChartShape) {
        val chart = shape.chart
        val rect = rectOf(shape.x, shape.y, shape.cx, shape.cy)
        val unit = (emuPerPt * scale()).toFloat().coerceAtLeast(0.25f)
        canvas.save()
        try {
            canvas.clipRect(rect)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawRect(rect, paint)
            textPaint.color = 0xFF333333.toInt()
            textPaint.textSize = 12 * unit
            val title = chart.title.orEmpty()
            val heading = if (title.isBlank()) "" else TextUtils.ellipsize(title, textPaint, (rect.width() - 16 * unit).coerceAtLeast(1f), TextUtils.TruncateAt.END)
            canvas.drawText(heading.toString(), rect.left + 8 * unit, rect.top + 14 * unit, textPaint)

            val top = rect.top + if (title.isBlank()) 7 * unit else 20 * unit
            val plot = RectF(rect.left + 28 * unit, top + 10 * unit, rect.right - 8 * unit, rect.bottom - 28 * unit)
            val categories = chart.series.firstOrNull()?.cats.orEmpty()
            val values = chart.series.flatMap { it.vals }.filter { it.isFinite() }
            if (categories.isEmpty() || values.isEmpty() || plot.width() <= 0 || plot.height() <= 0) return
            val palette = intArrayOf(0xFF376298.toInt(), 0xFFA65740.toInt(), 0xFF58815B.toInt(), 0xFF837447.toInt(), 0xFF7B5B8D.toInt())

            if (chart.chartType == "pie") {
                val sectors = chart.series.first().vals.map { if (it.isFinite() && it > 0) it else 0.0 }
                val total = sectors.sum()
                if (total > 0.0 && total.isFinite()) {
                    val radius = minOf(plot.width() * 0.27f, plot.height() / 2)
                    val cx = plot.left + radius
                    val cy = plot.centerY()
                    val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
                    var angle = -90f
                    for ((i, value) in sectors.withIndex()) {
                        if (value <= 0) continue
                        val sweep = (value / total * 360).toFloat()
                        paint.color = palette[i % palette.size]
                        canvas.drawArc(oval, angle, sweep, true, paint)
                        angle += sweep
                        val y = plot.top + (i + 1) * 12 * unit
                        if (y <= plot.bottom) {
                            textPaint.textSize = 10 * unit
                            textPaint.color = paint.color
                            val category = categories.getOrNull(i).orEmpty()
                            canvas.drawText("$category · $value", oval.right + 8 * unit, y, textPaint)
                        }
                    }
                }
                return
            }
            if (chart.chartType != "bar" && chart.chartType != "line") {
                canvas.drawText("此图表请在阅读态核对数据", rect.left + 8 * unit, plot.centerY(), textPaint)
                return
            }

            val high = values.max().coerceAtLeast(0.0)
            val low = values.min().coerceAtMost(0.0)
            val range = (high - low).takeIf { it.isFinite() && it > 0 } ?: 1.0
            fun atY(value: Double) = plot.bottom - ((value - low) / range * plot.height()).toFloat()
            val zero = atY(0.0)
            val slot = plot.width() / categories.size
            val labelSize = 9 * unit
            for (step in 0..4) {
                val value = low + range * step / 4
                val y = atY(value)
                paint.color = 0xFFE2E2E2.toInt()
                paint.strokeWidth = unit.coerceAtLeast(1f)
                canvas.drawLine(plot.left, y, plot.right, y, paint)
                textPaint.textSize = labelSize
                textPaint.color = 0xFF777777.toInt()
                val tick = if (value == value.toLong().toDouble()) value.toLong().toString()
                    else java.lang.String.format(java.util.Locale.ROOT, "%.2f", value)
                canvas.drawText(tick, plot.left - 2 * unit - textPaint.measureText(tick), y, textPaint)
            }
            val barWidth = slot * 0.7f / chart.series.size
            chart.series.forEachIndexed { index, series ->
                paint.color = series.color?.let { parseColor(it, palette[index % palette.size]) } ?: palette[index % palette.size]
                paint.strokeWidth = 2 * unit
                paint.style = Paint.Style.FILL
                var previousY: Float? = null
                series.vals.take(categories.size).forEachIndexed { i, value ->
                    if (!value.isFinite()) {
                        previousY = null
                        return@forEachIndexed
                    }
                    val x = plot.left + slot * (i + 0.5f)
                    val y = atY(value)
                    if (chart.chartType == "line") {
                        previousY?.let { canvas.drawLine(x - slot, it, x, y, paint) }
                        canvas.drawCircle(x, y, 2.5f * unit, paint)
                    } else {
                        val left = x - slot * 0.35f + barWidth * index
                        canvas.drawRect(left, minOf(y, zero), left + barWidth, maxOf(y, zero), paint)
                    }
                    previousY = y
                }
            }
            textPaint.color = 0xFF333333.toInt()
            textPaint.textSize = labelSize
            categories.forEachIndexed { i, label ->
                val fitting = TextUtils.ellipsize(label, textPaint, (slot - unit).coerceAtLeast(1f), TextUtils.TruncateAt.END).toString()
                val x = plot.left + slot * (i + 0.5f) - textPaint.measureText(fitting) / 2
                canvas.drawText(fitting, x, plot.bottom + 12 * unit, textPaint)
            }
            chart.valAxisTitle?.let { canvas.drawText(it, rect.left + 3 * unit, plot.top - 4 * unit, textPaint) }
            chart.catAxisTitle?.let { canvas.drawText(it, plot.centerX() - textPaint.measureText(it) / 2, rect.bottom - 3 * unit, textPaint) }
            var legendX = plot.left
            chart.series.forEachIndexed { index, series ->
                paint.color = series.color?.let { parseColor(it, palette[index % palette.size]) } ?: palette[index % palette.size]
                canvas.drawCircle(legendX, top, 2.5f * unit, paint)
                canvas.drawText(series.name, legendX + 5 * unit, top + 3 * unit, textPaint)
                legendX += textPaint.measureText(series.name) + 14 * unit
            }
        } finally {
            canvas.restore()
        }
    }


    /** 连接线：直线 + 首端/尾端箭头（方向 = 应用 flipH/flipV 后的 start -> end）。 */
    private fun drawConnector(canvas: Canvas, sh: Connector) {
        val x1 = emuToPx(sh.start.first); val y1 = emuToPx(sh.start.second)
        val x2 = emuToPx(sh.end.first); val y2 = emuToPx(sh.end.second)
        val lineW = (sh.widthEmu ?: 9525L).let { emuToPx(it).coerceAtLeast(1.5f) }
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = parseColor(sh.color ?: "4472C4", 0xFF4472C4.toInt())
        paint.strokeWidth = lineW
        canvas.drawLine(x1, y1, x2, y2, paint)
        paint.strokeCap = Paint.Cap.BUTT
        if (sh.tailArrow != null) drawArrowHead(canvas, x1, y1, x2, y2, lineW)
        if (sh.headArrow != null) drawArrowHead(canvas, x2, y2, x1, y1, lineW)
    }

    private fun drawArrowHead(canvas: Canvas, fromX: Float, fromY: Float, tipX: Float, tipY: Float, lineW: Float) {
        val ang = kotlin.math.atan2(tipY - fromY, tipX - fromX)
        val len = (lineW * 4f).coerceAtLeast(10f)
        val rev = ang + Math.PI.toFloat()
        val a1 = rev - 0.45f
        val a2 = rev + 0.45f
        paint.style = Paint.Style.STROKE
        canvas.drawLine(tipX, tipY, tipX + len * kotlin.math.cos(a1), tipY + len * kotlin.math.sin(a1), paint)
        canvas.drawLine(tipX, tipY, tipX + len * kotlin.math.cos(a2), tipY + len * kotlin.math.sin(a2), paint)
    }

    private fun parseColor(hex: String, fallback: Int): Int =
        try { Color.parseColor("#$hex") } catch (_: Exception) { fallback }
}
