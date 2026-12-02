package app.quandian.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import app.quandian.core.model.Pen
import app.quandian.ui.theme.LocalPaper

/**
 * 笔色到纸面的映射。
 *
 * 只有三支笔，每支笔在纸上有三种浓度：字色（页边序号、墨条图标）、
 * 划线底色（wash）、界行（line）。全部从 [app.quandian.ui.theme.PaperColors] 取，
 * 深色模式下自动换成提亮的那一组。不新增任何色值。
 */
@Composable
@ReadOnlyComposable
fun Pen.ink(): Color = when (this) {
    Pen.JU -> LocalPaper.current.ju
    Pen.DIAN -> LocalPaper.current.dian
    Pen.SONG -> LocalPaper.current.song
}

@Composable
@ReadOnlyComposable
fun Pen.wash(): Color = when (this) {
    Pen.JU -> LocalPaper.current.juWash
    Pen.DIAN -> LocalPaper.current.dianWash
    Pen.SONG -> LocalPaper.current.songWash
}

/** 页边卡片左侧那条界行。朱有专用线色，另外两支按 0.36 透明取本笔色。 */
@Composable
@ReadOnlyComposable
fun Pen.line(): Color = when (this) {
    Pen.JU -> LocalPaper.current.juLine
    Pen.DIAN -> LocalPaper.current.dian.copy(alpha = 0.42f)
    Pen.SONG -> LocalPaper.current.song.copy(alpha = 0.42f)
}

/** 与画面对应的语义标签，给 TalkBack 用。 */
fun Pen.talk(): String = when (this) {
    Pen.JU -> "重点，要记住的"
    Pen.DIAN -> "疑问，没看懂要确认"
    Pen.SONG -> "摘录，要引用的"
}

/**
 * 不依赖 CompositionLocal 的笔色（纯函数、`remember` 里可用）。
 *
 * 界面上的笔色一律走 [wash] 等 @Composable 版本；这里只给「在
 * `remember` 块里提前算好样式」的场景用，值与 `LightPaper` 一致。
 * 底色是半透明的，落在两种纸上都读得清，所以暗色下不必换一套。
 */
fun Pen.staticWash(): Color = when (this) {
    Pen.JU -> Color(0x17B5342A)
    Pen.DIAN -> Color(0x172B4A6F)
    Pen.SONG -> Color(0x172F5D4E)
}
