package app.quandian.ui.reader

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin

/** Fold the top sheet around the perpendicular bisector between its stationary and dragged corner.
 * The clipped front, reflected back and shadow all share the same crease throughout the gesture. */
internal class NovelFold {
    private data class P(val x: Float, val y: Float)
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val path = Path()

    fun draw(canvas: Canvas, width: Int, height: Int, progress: Float, touchY: Float, paper: Int,
             front: () -> Unit, beneath: () -> Unit) {
        if (progress <= 0f) { front(); return }
        if (progress >= 1f) { beneath(); return }
        val w = width.toFloat()
        val h = height.toFloat()
        val corner = P(w, if (touchY < h / 2f) 0f else h)
        val lift = (0.09f * h + 0.28f * abs(touchY - corner.y)) * sin(Math.PI * progress).toFloat()
        val dragged = P(w - 2f * w * progress, corner.y + if (corner.y == 0f) lift else -lift)
        val dx = corner.x - dragged.x
        val dy = corner.y - dragged.y
        val len = hypot(dx, dy)
        if (len < 0.01f) { front(); return }
        val nx = dx / len
        val ny = dy / len
        val mid = P((corner.x + dragged.x) / 2f, (corner.y + dragged.y) / 2f)
        fun distance(p: P) = (p.x - mid.x) * nx + (p.y - mid.y) * ny
        fun reflect(p: P): P {
            val d = 2f * distance(p)
            return P(p.x - nx * d, p.y - ny * d)
        }
        val corners = listOf(P(0f, 0f), P(w, 0f), P(w, h), P(0f, h))
        fun side(cornerSide: Boolean): List<P> {
            val points = ArrayList<P>(5)
            var before = corners.last()
            var a = distance(before)
            for (point in corners) {
                val b = distance(point)
                if ((a > 0f) != (b > 0f)) {
                    val t = a / (a - b)
                    points += P(before.x + (point.x - before.x) * t, before.y + (point.y - before.y) * t)
                }
                if ((b > 0f) == cornerSide) points += point
                before = point
                a = b
            }
            return points
        }
        fun outline(points: List<P>): Path {
            path.rewind()
            if (points.isNotEmpty()) {
                path.moveTo(points.first().x, points.first().y)
                for (i in 1 until points.size) path.lineTo(points[i].x, points[i].y)
                path.close()
            }
            return path
        }
        beneath()
        canvas.save()
        canvas.clipPath(outline(side(false)))
        front()
        canvas.restore()

        val shade = (len * 0.24f).coerceIn(1f, w * 0.15f + 1f)
        canvas.save()
        canvas.clipPath(outline(side(true)))
        brush.color = Color.WHITE
        brush.shader = LinearGradient(mid.x, mid.y, mid.x + nx * shade, mid.y + ny * shade,
            0x58000000, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, brush)
        canvas.restore()
        brush.shader = null

        canvas.save()
        canvas.clipPath(outline(side(true).map(::reflect)))
        val k = 2f * (mid.x * nx + mid.y * ny)
        matrix.setValues(floatArrayOf(1f - 2f * nx * nx, -2f * nx * ny, k * nx,
            -2f * nx * ny, 1f - 2f * ny * ny, k * ny, 0f, 0f, 1f))
        canvas.save()
        canvas.concat(matrix)
        front()
        canvas.restore()
        brush.color = Color.argb(235, Color.red(paper), Color.green(paper), Color.blue(paper))
        canvas.drawRect(0f, 0f, w, h, brush)
        brush.color = Color.WHITE
        brush.shader = LinearGradient(mid.x, mid.y, mid.x - nx * shade, mid.y - ny * shade,
            intArrayOf(0x55000000, 0x25ffffff, 0x15000000), floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, brush)
        brush.shader = null
        canvas.restore()
    }
}
