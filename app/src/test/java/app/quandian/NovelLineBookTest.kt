package app.quandian

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.quandian.ui.reader.NovelFold
import app.quandian.ui.reader.NovelJump
import app.quandian.ui.reader.NovelPageView
import app.quandian.ui.reader.NovelTurn
import app.quandian.ui.reader.NovelTypesetting
import android.text.TextPaint
import app.quandian.ui.reader.NovelChunks
import app.quandian.ui.reader.NovelLineBook
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NovelLineBookTest {
    private fun book(text: String, width: Int) = NovelLineBook(text, NovelChunks(text),
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f }, width, rowHeight = 38)

    @Test fun pageTurnsCoverEveryCharacterAndReverseAcrossChunks() {
        val text = (1..180).joinToString("\n\n") { "第 ${it} 段。风吹过窗台，日光落在蓝色封面上。" }
        val book = book(text, 215)
        var page = book.first
        val pages = StringBuilder()
        while (true) {
            val next = book.step(page, 7) ?: break
            assertEquals(page, book.step(next, -7))
            val start = book.offset(page)
            val end = book.offset(next)
            assertTrue(end > start)
            assertEquals(next, book.lineAt(end))
            pages.append(text.substring(start, end))
            page = next
        }
        pages.append(text.substring(book.offset(page)))
        assertEquals(text, pages.toString())
    }

    @Test fun foldExposesTheNextSheetAndReflectsTheCornerOnTheTouchedSide() {
        fun frame(progress: Float, y: Float): Bitmap {
            val result = Bitmap.createBitmap(220, 340, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(result)
            val paint = Paint()
            fun fill(color: Int) {
                paint.color = color
                canvas.drawRect(0f, 0f, 220f, 340f, paint)
            }
            NovelFold().draw(canvas, 220, 340, progress, y, Color.WHITE,
                { fill(Color.RED) }, { fill(Color.BLUE) })
            return result
        }
        val front = frame(0f, 0f)
        val back = frame(1f, 0f)
        assertEquals(Color.RED, front.getPixel(150, 120))
        assertEquals(Color.BLUE, back.getPixel(150, 120))
        val top = frame(.37f, 50f)
        val bottom = frame(.37f, 290f)
        assertFalse(top.sameAs(bottom))
        val pixels = IntArray(top.width * top.height)
        top.getPixels(pixels, 0, top.width, 0, 0, top.width, top.height)
        assertTrue(pixels.count { it == Color.RED } > 100)
        assertTrue(pixels.count { it == Color.BLUE } > 100)
        assertTrue(pixels.count { it != Color.RED && it != Color.BLUE && Color.alpha(it) > 0 } > 100)
    }

    @Test fun paperNeverPaintsOverTheChapterOrFooter() {
        val page = NovelPageView(ApplicationProvider.getApplicationContext())
        page.layout(0, 0, 240, 100)
        page.configure("第一章 初遇\n溪水绕过石桥。", 0, null, NovelTurn.COVER,
            NovelTypesetting(20f, 1.5f, .02f, Typeface.SERIF, Color.BLACK, Color.WHITE, 12))
        val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLUE)
        canvas.translate(0f, 40f)
        page.draw(canvas)
        assertEquals(Color.BLUE, bitmap.getPixel(5, 20))
        assertEquals(Color.WHITE, bitmap.getPixel(5, 58))
        assertEquals(Color.BLUE, bitmap.getPixel(5, 155))
    }

    @Test fun scrollStopsAtBookEdgesAndSizeChangesKeepTheRequestedText() {
        val text = (1..70).joinToString("\n") { "第 ${it} 段，沿河的树叶落在石阶上。" } + "\nΩ 阅读到这里。"
        val page = NovelPageView(ApplicationProvider.getApplicationContext())
        val standard = NovelTypesetting(22f, 1.5f, .04f, Typeface.SERIF, Color.BLACK, Color.WHITE, 15)
        page.layout(0, 0, 300, 210)
        fun visible() = page.createAccessibilityNodeInfo().text.toString()
        page.configure(text, 0, null, NovelTurn.SCROLL, standard)
        val first = visible()
        fun drag(down: Float, to: Float) {
            fun dispatch(whenMs: Long, action: Int, y: Float) {
                val event = MotionEvent.obtain(100, whenMs, action, 150f, y, 0)
                page.onTouchEvent(event)
                event.recycle()
            }
            dispatch(100, MotionEvent.ACTION_DOWN, down)
            dispatch(300, MotionEvent.ACTION_MOVE, to)
            dispatch(350, MotionEvent.ACTION_CANCEL, to)
        }
        drag(35f, 190f)
        assertEquals(first, visible())
        drag(190f, 30f)
        assertNotEquals(first, visible())
        val marker = text.indexOf('Ω')
        val jump = NovelJump(marker, 1)
        page.configure(text, 0, jump, NovelTurn.SCROLL, standard)
        val last = visible()
        assertTrue(last.contains("Ω"))
        assertTrue(last.startsWith("第") || last.length > "Ω 阅读到这里。".length)
        drag(190f, 30f)
        assertEquals(last, visible())
        page.configure(text, 0, jump, NovelTurn.CURL, standard.copy(size = 42f))
        page.layout(0, 0, 230, 175)
        assertTrue(visible().contains("Ω"))
    }

    @Test fun relayoutRetainsAnchorAndNeverSplitsSurrogatesOrLongGraphemes() {
        val emoji = "👩🏽‍🚀"
        val text = "起".repeat(2046) + emoji.repeat(350) + "\n\n第十五章 意外相遇\n" + "结尾".repeat(90)
        val chunks = NovelChunks(text)
        val chars = android.icu.text.BreakIterator.getCharacterInstance().apply { setText(text) }
        assertTrue(chunks.starts.all { chars.isBoundary(it) })
        val target = text.indexOf("第十五章")
        for (width in listOf(190, 620)) {
            val book = book(text, width)
            val line = book.lineAt(target)
            assertEquals(target, book.offset(line))
        }
        val cluster = "a" + "\u0301".repeat(5020) + "b"
        assertArrayEquals(intArrayOf(0, 5021), NovelChunks(cluster).starts)
    }
}
