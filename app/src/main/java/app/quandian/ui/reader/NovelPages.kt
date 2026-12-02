package app.quandian.ui.reader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextPaint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.OverScroller
import android.widget.TextView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

internal enum class NovelTurn { COVER, SCROLL, CURL }
internal data class NovelJump(val offset: Int, val serial: Int)

@Composable
internal fun NovelPages(
    text: String, initialOffset: Int, jump: NovelJump?, turn: NovelTurn, fontSizeSp: Int,
    lineHeight: Float, letterSpacingEm: Float, typeface: Typeface, ink: Color, paper: Color,
    onOffset: (Int) -> Unit, onMenu: () -> Unit, modifier: Modifier = Modifier,
    onEndVisible: (Boolean) -> Unit = {},
) {
    val density = LocalDensity.current
    val style = with(density) {
        NovelTypesetting(fontSizeSp.sp.toPx(), lineHeight, letterSpacingEm, typeface,
            ink.toArgb(), paper.toArgb(), 20.dp.roundToPx())
    }
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { NovelPageView(it) },
        update = {
            it.onOffset = onOffset
            it.onMenu = onMenu
            it.onEndVisible = onEndVisible
            it.configure(text, initialOffset, jump, turn, style)
        },
    )
}

internal data class NovelTypesetting(val size: Float, val lineHeight: Float, val spacing: Float,
                                     val face: Typeface, val ink: Int, val paper: Int, val gutter: Int)

internal class NovelPageView(context: Context) : View(context) {
    var onOffset: (Int) -> Unit = {}
    var onEndVisible: (Boolean) -> Unit = {}
    var onMenu: () -> Unit = {}
    private var text = ""
    private var chunks: NovelChunks? = null
    private var style: NovelTypesetting? = null
    private var book: NovelLineBook? = null
    private var turn = NovelTurn.COVER
    private var current = BookLine(0, 0)
    private var position = 0
    private var subRow = 0f
    private var priorJump: NovelJump? = null
    private var announced = -1
    private var announcedEnd: Boolean? = null
    private var queued = false
    private var travel = 0f
    private var target: BookLine? = null
    private var animation: ValueAnimator? = null
    private var committedTurn = false
    private val fold = NovelFold()
    private val scroll = OverScroller(context)
    private var scrollYLast = 0
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragged = false
    private var axisMatched = false
    private var velocity: VelocityTracker? = null
    private val touch = ViewConfiguration.get(context)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 1f, 0f, 0x36000000, AndroidColor.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    // TextView exposes letter spacing on every supported Android version. A copy of its
    // TextPaint preserves that setting when shaping and drawing each StaticLayout.
    private val typeProbe = TextView(context)
    private val rows: Int get() = maxOf(1, height / (book?.rowHeight ?: 1))

    init {
        isFocusable = true
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = "小说正文"
    }

    fun configure(value: String, initial: Int, jump: NovelJump?, mode: NovelTurn, setting: NovelTypesetting) {
        val changed = chunks == null || text != value
        val restyle = style != setting
        if (changed) {
            text = value
            chunks = NovelChunks(value)
            position = initial.coerceIn(0, value.length)
            announced = -1
            announcedEnd = null
            priorJump = null
        }
        style = setting
        if (mode != turn) {
            stopMotion()
            turn = mode
            subRow = 0f
            if (!changed && !restyle && mode == NovelTurn.SCROLL) book?.let(::clampScrollEnd)
            invalidate()
        }
        if (changed || restyle) rebuild()
        if (jump != null && jump != priorJump) {
            priorJump = jump
            seek(jump.offset)
        }
        notifyPosition()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) rebuild()
    }

    private fun rebuild() {
        val settings = style ?: return
        val segments = chunks ?: return
        if (width <= 0 || height <= 0) return
        stopMotion()
        typeProbe.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, settings.size)
        typeProbe.typeface = settings.face
        typeProbe.letterSpacing = settings.spacing
        val paint = TextPaint(typeProbe.paint).apply { color = settings.ink }
        val metrics = paint.fontMetricsInt
        val rowHeight = maxOf(1, metrics.bottom - metrics.top, ceil(settings.size * settings.lineHeight).toInt())
        book = NovelLineBook(text, segments, paint, (width - 2 * settings.gutter).coerceAtLeast(1), rowHeight)
        seek(position)
    }

    private fun seek(offset: Int) {
        stopMotion()
        position = offset.coerceIn(0, text.length)
        val b = book ?: return
        current = b.lineAt(position)
        subRow = 0f
        if (turn == NovelTurn.SCROLL) clampScrollEnd(b)
        // Retain the target's exact offset when a visible line straddles a chapter marker, word
        // or bookmark. Actual page turns publish their own first-visible line.
        invalidate()
        notifyPosition()
    }

    private fun moveTo(line: BookLine) {
        val b = book ?: return
        current = line
        position = b.offset(line)
        subRow = 0f
        invalidate()
        notifyPosition()
    }

    private fun remainingEnd(): Boolean {
        val b = book ?: return false
        val visible = if (turn == NovelTurn.SCROLL)
            floor((height + subRow) / b.rowHeight).toInt().coerceAtLeast(1) else rows
        return b.step(current, visible) == null
    }

    private fun notifyPosition() {
        if (queued || book == null) return
        queued = true
        post {
            queued = false
            if (book == null || !isAttachedToWindow) return@post
            if (position != announced) {
                announced = position
                onOffset(position)
                sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            }
            val end = remainingEnd()
            if (announcedEnd != end) {
                announcedEnd = end
                onEndVisible(end)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = style ?: return
        val checkpoint = canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.drawColor(s.paper)
        val next = target
        if (travel == 0f || next == null || turn == NovelTurn.SCROLL) {
            drawSheet(canvas, current)
        } else if (turn == NovelTurn.CURL) {
            val forward = travel > 0
            val front = if (forward) current else next
            val under = if (forward) next else current
            fold.draw(canvas, width, height, if (forward) travel else 1f + travel, downY,
                s.paper, { drawSheet(canvas, front) }, { drawSheet(canvas, under) })
        } else {
            val forward = travel > 0f
            val left = if (forward) -travel * width else -(1f + travel) * width
            drawSheet(canvas, if (forward) next else current)
            canvas.save()
            canvas.translate(left, 0f)
            drawSheet(canvas, if (forward) current else next)
            canvas.restore()
            val edge = left + width
            val shade = maxOf(1f, width * .035f)
            canvas.save()
            canvas.translate(edge, 0f)
            canvas.scale(shade, 1f)
            canvas.drawRect(0f, 0f, 1f, height.toFloat(), coverShadow)
            canvas.restore()
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun drawSheet(canvas: Canvas, line: BookLine) {
        val s = style ?: return
        val b = book ?: return
        brush.color = s.paper
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), brush)
        val scrolling = turn == NovelTurn.SCROLL
        canvas.save()
        canvas.translate(s.gutter.toFloat(), 0f)
        b.draw(canvas, line, if (scrolling) rows + 2 else rows, if (scrolling) -subRow else 0f)
        canvas.restore()
    }

    private fun pageTarget(forward: Boolean): BookLine? {
        val b = book ?: return null
        return if (forward) b.step(current, rows)
        else (b.step(current, -rows) ?: b.first).takeUnless { it == current }
    }

    private fun stopTurn() {
        animation?.apply { removeAllListeners(); cancel() }
        animation = null
        committedTurn = false
        travel = 0f
        target = null
    }

    private fun stopMotion() {
        scroll.forceFinished(true)
        stopTurn()
    }

    private fun turnPage(forward: Boolean): Boolean {
        val b = book ?: return false
        if (turn == NovelTurn.SCROLL) {
            if (forward && remainingEnd() || !forward && current == b.first && subRow <= 0f) return false
            scroll.forceFinished(true)
            scrollYLast = 0
            val pixels = (if (forward) 1 else -1) * rows * b.rowHeight
            if (ValueAnimator.areAnimatorsEnabled()) {
                scroll.startScroll(0, 0, 0, pixels, 230)
                postInvalidateOnAnimation()
            } else shift(pixels.toFloat())
            return true
        }
        if (animation != null) finishInterruptedTurn()
        target = pageTarget(forward) ?: return false
        animate(if (forward) 1f else -1f)
        return true
    }

    private fun animate(end: Float) {
        val destination = target
        fun settle() {
            stopTurn()
            if (end != 0f && destination != null) moveTo(destination) else invalidate()
        }
        if (end == travel || !ValueAnimator.areAnimatorsEnabled()) { settle(); return }
        animation?.apply { removeAllListeners(); cancel() }
        committedTurn = end != 0f
        animation = ValueAnimator.ofFloat(travel, end).apply {
            duration = (90 + abs(end - travel) * if (turn == NovelTurn.CURL) 260 else 155).toLong()
            interpolator = DecelerateInterpolator()
            addUpdateListener { travel = it.animatedValue as Float; invalidate() }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { settle() }
            })
            start()
        }
    }

    /** Return false at a scroll boundary to stop the fling without repeatedly scheduling draws. */
    private fun shift(delta: Float): Boolean {
        val b = book ?: return false
        val old = current
        val oldSub = subRow
        val total = subRow + delta
        val count = floor(total / b.rowHeight).toInt()
        val moved = b.step(current, count)
        if (moved == null && delta <= 0f) {
            current = b.first
            subRow = 0f
        } else {
            current = moved ?: b.last
            subRow = if (moved != null) total - count * b.rowHeight else 0f
            clampScrollEnd(b)
        }
        if (current == old && subRow == oldSub) return false
        position = b.offset(current)
        invalidate()
        notifyPosition()
        return true
    }

    private fun clampScrollEnd(b: NovelLineBook) {
        val required = ceil(height.toDouble() / b.rowHeight).toInt().coerceAtLeast(1)
        if (b.step(current, required) != null) return
        val finalTop = b.step(b.last, 1 - required)
        val finalInset = (required * b.rowHeight - height).coerceAtLeast(0).toFloat()
        if (finalTop == null) { current = b.first; subRow = 0f }
        else if (b.offset(current) > b.offset(finalTop) || current == finalTop && subRow > finalInset) {
            current = finalTop
            subRow = finalInset
        }
    }

    override fun computeScroll() {
        if (!scroll.computeScrollOffset()) return
        val y = scroll.currY
        val dy = y - scrollYLast
        scrollYLast = y
        if (dy != 0 && !shift(dy.toFloat())) scroll.forceFinished(true)
        if (!scroll.isFinished) postInvalidateOnAnimation()
    }

    private fun finishInterruptedTurn() {
        val destination = target.takeIf { committedTurn }
        stopTurn()
        destination?.let(::moveTo)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                finishInterruptedTurn()
                scroll.forceFinished(true)
                invalidate()
                downX = event.x
                downY = event.y
                lastY = event.y
                dragged = false
                axisMatched = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragged && maxOf(abs(dx), abs(dy)) >= touch.scaledTouchSlop) {
                    dragged = true
                    axisMatched = if (turn == NovelTurn.SCROLL) abs(dy) >= abs(dx) else abs(dx) >= abs(dy)
                    if (axisMatched) parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragged && axisMatched) {
                    if (turn == NovelTurn.SCROLL) shift(lastY - event.y) else {
                        val fraction = (-dx / width.coerceAtLeast(1)).coerceIn(-1f, 1f)
                        target = pageTarget(fraction > 0)
                        travel = if (target == null) 0f else fraction
                        invalidate()
                    }
                }
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val up = event.actionMasked == MotionEvent.ACTION_UP
                velocity?.addMovement(event)
                velocity?.computeCurrentVelocity(1000, touch.scaledMaximumFlingVelocity.toFloat())
                if (up && !dragged) {
                    when {
                        event.x < width / 3f -> turnPage(false)
                        event.x >= width * 2f / 3f -> turnPage(true)
                        else -> performClick()
                    }
                } else if (up && axisMatched && turn == NovelTurn.SCROLL) {
                    val speed = -(velocity?.yVelocity ?: 0f)
                    if (abs(speed) >= touch.scaledMinimumFlingVelocity) {
                        scrollYLast = 0
                        scroll.fling(0, 0, 0, speed.toInt(), 0, 0, -Int.MAX_VALUE / 2, Int.MAX_VALUE / 2)
                        postInvalidateOnAnimation()
                    }
                } else if (travel != 0f) {
                    val vx = -(velocity?.xVelocity ?: 0f)
                    val fling = abs(vx) > 4 * touch.scaledMinimumFlingVelocity && travel * vx > 0f
                    animate(if (up && (abs(travel) > .20f || fling)) (if (travel > 0) 1f else -1f) else 0f)
                }
                velocity?.recycle()
                velocity = null
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onMenu()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> turnPage(true)
        KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_LEFT -> turnPage(false)
        else -> super.onKeyDown(keyCode, event)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val b = book ?: return
        info.className = "android.widget.TextView"
        info.isScrollable = true
        val visibleRows = if (turn == NovelTurn.SCROLL) ceil((height + subRow).toDouble() / b.rowHeight).toInt() else rows
        val end = b.step(current, visibleRows)?.let(b::offset) ?: text.length
        info.text = text.substring(b.offset(current), end)
        if (!remainingEnd()) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (current != b.first || subRow > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> turnPage(true)
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> turnPage(false)
        else -> super.performAccessibilityAction(action, arguments)
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        velocity?.recycle()
        velocity = null
        super.onDetachedFromWindow()
    }
}
