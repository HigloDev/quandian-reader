package app.quandian.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.max
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

/** 稿件工作页与批注的语义色。小说纸色由阅读器单独管理。 */
@Immutable
data class PaperColors(
    val paper: Color,
    val sunken: Color,
    val raised: Color,
    val rule: Color,
    val ruleSoft: Color,
    val ink: Color,
    val inkSoft: Color,
    val inkFaint: Color,
    val ju: Color,
    val juWash: Color,
    val juLine: Color,
    val dian: Color,
    val dianWash: Color,
    val song: Color,
    val songWash: Color,
    val scrim: Color,

    // ── 品牌与轻阅读层 ────────────────────────────────
    /** 工作区品牌色。 */
    val brand: Color,
    /** 琥珀：圈线、批注落点、批注纸上的标记。 */
    val amber: Color,
    /** 批注文字色（在琥珀纸上）。 */
    val amberInk: Color,
    /** 琥珀浅底：选中的档位、批注纸。 */
    val amberSoft: Color,
    /** 段内编辑与作者意见区底。 */
    val noteFill: Color,
    /** 顶栏与工具栏的底：比纸略浅，浮起不靠阴影。 */
    val chrome: Color,
    /** 模式切换（手机版式/原稿版式）的选中底与字。 */
    val modeFill: Color,
    val modeInk: Color,
    /** 焦点环。 */
    val focus: Color,
    /** 原稿模式的底色（衬在版面外面）。 */
    val originalMat: Color,
    /** 已保存标记的高亮底，与当前操作选区分开。 */
    val mark: Color,

    // ── 浮动底座────────
    /** 主操作底；前景配合 actionInk。 */
    val action: Color,
    /** 主操作上的符号色。 */
    val actionInk: Color,
)

val LightPaper = PaperColors(
    paper = Color(0xFFF8FAF9),
    sunken = Color(0xFFEDF2F1),
    raised = Color(0xFFFFFFFF),
    rule = Color(0xFFCAD6D3),
    ruleSoft = Color(0xFFE3EAE8),
    ink = Color(0xFF172724),
    inkSoft = Color(0xFF364945),
    inkFaint = Color(0xFF51645F),
    ju = Color(0xFFB5342A),
    juWash = Color(0x17B5342A),
    juLine = Color(0x6BB5342A),
    dian = Color(0xFF2B4A6F),
    dianWash = Color(0x172B4A6F),
    song = Color(0xFF2F5D4E),
    songWash = Color(0x172F5D4E),
    scrim = Color(0x571A1815),
    brand = Color(0xFF195D50),
    amber = Color(0xFFA46127),
    amberInk = Color(0xFF62400F),
    amberSoft = Color(0xFFF8EAD4),
    noteFill = Color(0xFFE0F1E9),
    chrome = Color(0xFFF2F7F5),
    modeFill = Color(0xFFD7EAE2),
    modeInk = Color(0xFF234B43),
    focus = Color(0xFF19715C),
    originalMat = Color(0xFFE3EAE8),
    mark = Color(0xFFF9DFA9),
    action = Color(0xFF1C5E50),
    actionInk = Color(0xFFFFFFFF),
)

val DarkPaper = PaperColors(
    paper = Color(0xFF11191E),
    sunken = Color(0xFF182226),
    raised = Color(0xFF202B2F),
    rule = Color(0xFF435155),
    ruleSoft = Color(0xFF303D40),
    ink = Color(0xFFF3F5F3),
    inkSoft = Color(0xFFC5CFD0),
    inkFaint = Color(0xFFA6B6B5),
    ju = Color(0xFFE8776A),
    juWash = Color(0x33E8776A),
    juLine = Color(0x9EE8776A),
    dian = Color(0xFF93B6DC),
    dianWash = Color(0x3093B6DC),
    song = Color(0xFF84C4AB),
    songWash = Color(0x3084C4AB),
    scrim = Color(0x99000000),
    brand = Color(0xFF95D9C5),
    amber = Color(0xFFD9A15E),
    amberInk = Color(0xFFE8BC86),
    amberSoft = Color(0xFF3A2E1E),
    noteFill = Color(0xFF223935),
    chrome = Color(0xFF1A2428),
    modeFill = Color(0xFF29413C),
    modeInk = Color(0xFFC5EFDF),
    focus = Color(0xFF95D9C5),
    originalMat = Color(0xFF182225),
    mark = Color(0xFF4A3A1C),
    action = Color(0xFF95D9C5),
    actionInk = Color(0xFF102C25),
)

val LocalPaper = staticCompositionLocalOf { LightPaper }

/** 字号阶：13 / 14 / 15 / 17 / 20 / 26 / 34 / 46 */
/**
 * 字号阶。**基准值**，实际用 [ScaledType] 按用户在设置里选的档位乘。
 *
 * 一个乘数管全部：正文、标签、按钮、标题同时缩放。分开调会立刻失配——
 * 正文调到 24 而按钮还是 14，界面就散架了。
 */
object TypeScale {
    val micro = 14
    val small = 16
    val body = 17
    val read = 19
    val lead = 22
    val title = 28
    val display = 36
}

/** 字号档位。5 档，每档给出乘数与给用户看的名字。 */
enum class TextScale(val key: String, val label: String, val factor: Float) {
    XS("xs", "特小", 0.88f),
    S("s", "标准", 1.00f),
    M("m", "大", 1.15f),
    L("l", "特大", 1.30f),
    XL("xl", "超大", 1.45f);

    companion object {
        /**
         * 默认档位：**100%**。
         *
         * 老版本（1.3.0）没有 textScale 键，读回时必须落在 100%，
         * 否则「升级即改字号」——用户什么都没点，正文就变大了。
         * 新装用户也落这里，行为与 1.3.0 一致。
         */
        val DEFAULT = S

        /** 缺值 / 空串 / 不认识的值一律按 100% 读回。 */
        fun of(raw: String?): TextScale = entries.firstOrNull { it.key == raw } ?: DEFAULT
    }
}

/**
 * 缩放后的字号阶。
 *
 * 界面里所有 `TypeScale.x.sp` 都换成 `ScaledType.x.sp`。乘数由 [LocalTextScale]
 * 提供，用户在设置里改档位，整页立刻跟着变——不需要改任何一处调用的写法。
 */
object ScaledType {
    val micro: Int @Composable get() = (TypeScale.micro * LocalTextScale.current.factor).roundToInt()
    val small: Int @Composable get() = (TypeScale.small * LocalTextScale.current.factor).roundToInt()
    val body: Int @Composable get() = (TypeScale.body * LocalTextScale.current.factor).roundToInt()
    val read: Int @Composable get() = (TypeScale.read * LocalTextScale.current.factor).roundToInt()
    val lead: Int @Composable get() = (TypeScale.lead * LocalTextScale.current.factor).roundToInt()
    val title: Int @Composable get() = (TypeScale.title * LocalTextScale.current.factor).roundToInt()
    val display: Int @Composable get() = (TypeScale.display * LocalTextScale.current.factor).roundToInt()
}

val LocalTextScale = staticCompositionLocalOf { TextScale.S }

/** 触控目标也跟着放大：字大了而按钮不变，点起来会更难。 */
/**
 * 触控命中区的边长（dp）。
 *
 * **下限 48dp，永不回落**——特小档字变小了，手指没变小。放大档位仍然继续放大
 * 命中区（48 × factor），只有向下有地板。
 *
 * 与它分开的是 [scaledIcon]：图标这种**可见尺寸**该跟着档位真的缩小，
 * 否则特小档的图标会显得笨重。命中区管够，视觉管比例。
 */
val scaledTouch: Int
    @Composable get() = maxOf(Metrics.touch, (Metrics.touch * LocalTextScale.current.factor).roundToInt())

/**
 * 按档位缩放的 sp 值。
 *
 * 样式稿给的是像素（12 / 13 / 14 / 15 / 17），`TypeScale` 那套阶是给正文排版的。
 * 界面上的小字要照着稿子的数值走，又必须跟着用户选的档位放大——所以用这个，
 * 而不是硬编码 dp 或硬套 TypeScale。
 */
@Composable
fun scaledSp(base: Int): androidx.compose.ui.unit.TextUnit =
    (base * LocalTextScale.current.factor).sp

/** 图标这类可见尺寸：纯按比例，不设地板。 */
val scaledIcon: Float
    @Composable get() = LocalTextScale.current.factor

/** 版心宽度（dp）。正文栏与页边栏的比例来自设计稿 600 : 240。 */
object Metrics {
    val bodyColumn = 600
    val marginColumn = 240
    val gutter = 56
    val topbar = 52
    val readerBar = 48
    val touch = 48
}
