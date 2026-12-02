package app.quandian.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 字：界面走系统无衬线（中文即思源黑/苹方），阅读正文走系统衬线（宋体系）。
 *
 * 不自带字体：CJK 字动辄十几 MB，为了一个阅读器不值得。
 */
object Fonts {
    /** 界面 */
    val ui = FontFamily.Default

    /** 阅读正文：中文 Android 的 serif 就是宋体系 */
    val reading = FontFamily.Serif
}

fun Typography.paper(): Typography = Typography(
    displayLarge = TextStyle(fontFamily = Fonts.reading, fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 42.sp),
    displayMedium = TextStyle(fontFamily = Fonts.reading, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = Fonts.reading, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleLarge = TextStyle(fontFamily = Fonts.ui, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 24.sp),
    titleMedium = TextStyle(fontFamily = Fonts.ui, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 21.sp),
    titleSmall = TextStyle(fontFamily = Fonts.ui, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = Fonts.reading, fontSize = 17.sp, lineHeight = 31.sp),
    bodyMedium = TextStyle(fontFamily = Fonts.ui, fontSize = 15.sp, lineHeight = 23.sp),
    bodySmall = TextStyle(fontFamily = Fonts.ui, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = Fonts.ui, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Fonts.ui, fontSize = 13.sp, lineHeight = 18.sp),
    labelSmall = TextStyle(fontFamily = Fonts.ui, fontSize = 12.sp, lineHeight = 16.sp),
)

/** 圆角：几乎没有。纸不做圆角。 */
object Shapes {
    val hair = RoundedCornerShape(2.dp)
    val small = RoundedCornerShape(4.dp)
    val medium = RoundedCornerShape(6.dp)
    val sheet = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
}

@Composable
fun readingStyle(size: Int, lineHeight: Int) = TextStyle(
    fontFamily = Fonts.reading,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
)
