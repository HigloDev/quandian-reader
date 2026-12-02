package app.quandian

import app.quandian.ui.ports.LineWidth
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.theme.TextScale
import app.quandian.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 五档缩放的实际算术。
 *
 * 渲染图只能证明「看起来变大了」；这条用例证明「具体是多少、按什么比例」。
 * 两者都要，否则回归时说不清是档位没生效还是像素测量误差。
 */
class ScaleMathTest {

    private fun s(scale: TextScale, font: Int = 17) = UiSettings(
        textScale = scale, fontSize = font, lineWidth = LineWidth.NORMAL,
        theme = ThemeMode.LIGHT, readerMode = ReaderMode.STATIC,
    )

    @Test
    fun `五档正文磅值单调递增`() {
        val sizes = TextScale.entries.map { s(it).scaledFontSize }
        assertEquals("五档", 5, sizes.size)
        sizes.zipWithNext().forEach { (a, b) ->
            assertTrue("应递增：$sizes", b > a)
        }
        println("SCALE 正文磅值 ${TextScale.entries.zip(sizes)}")
    }

    /**
     * 行高由字号派生，比例固定。
     *
     * 1.78 是样稿 `.reader-document { line-height: 1.78 }` 的值。这条用例钉的是
     * 「比例只有一处」，不是「比例必须是某个数」——数值跟着样稿走，派生关系不能散。
     */
    @Test
    fun `行高始终是字号的 1_78 倍`() {
        TextScale.entries.forEach { sc ->
            val u = s(sc)
            assertEquals(
                "${sc.key}: 行高应由 ${u.scaledFontSize} 派生",
                (u.scaledFontSize * 1.78f).toInt(), u.scaledLineHeightSp,
            )
        }
    }

    @Test
    fun `改档位不动用户存的基础字号`() {
        // 19 是用户自己调的；换档位后基础值仍是 19，只是实际渲染按档位放大
        TextScale.entries.forEach { sc ->
            val u = s(sc, font = 19)
            assertEquals("基础字号不该被档位改写", 19, u.fontSize)
        }
        assertEquals(19, s(TextScale.S, 19).scaledFontSize)
        assertTrue(s(TextScale.XL, 19).scaledFontSize > 19)
    }

    @Test
    fun `特小档仍大于等于系统最小可读`() {
        val min = s(TextScale.XS).scaledFontSize
        assertTrue("特小档 $min sp 不该低于 14", min >= 14)
    }

    @Test
    fun `key 与 label 稳定`() {
        assertEquals(listOf("xs", "s", "m", "l", "xl"), TextScale.entries.map { it.key })
        assertEquals("缺值应落 100%（S）", TextScale.DEFAULT, TextScale.of(null))
        assertEquals(TextScale.XL, TextScale.of("xl"))
        assertEquals(TextScale.DEFAULT, TextScale.of("乱写的"))
    }
}
