package app.quandian

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import app.quandian.core.search.Hit
import app.quandian.core.search.Where
import app.quandian.ui.dossier.DossierScreen
import app.quandian.ui.preview.Samples
import app.quandian.ui.preview.shelfFrom
import app.quandian.ui.ports.DossierEntry
import app.quandian.ui.ports.LineWidth
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.reader.ReaderScreen
import app.quandian.ui.search.SearchScreen
import app.quandian.ui.settings.SettingsScreen
import app.quandian.ui.shelf.ShelfScreen
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * 穷举所有页面 × 状态的渲染图。
 *
 * 产品介绍的图必须来自真实运行，不能摆拍。这里按「屏 × 明暗 × 状态」穷举，
 * 缺一张就在文档里少一个证据——所以宁可多跑一会儿。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class AllScreensHarness {

    private val out = File(System.getProperty("quandian.tour") ?: "build/tour").apply { mkdirs() }
    private lateinit var scope: CoroutineScope
    private lateinit var recomposer: Recomposer
    private lateinit var activity: Activity

    private fun boot() {
        if (::activity.isInitialized) return
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        recomposer = Recomposer(AndroidUiDispatcher.Main)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
    }

    private fun shot(
        name: String,
        wDp: Int,
        hDp: Int,
        dark: Boolean,
        scale: app.quandian.ui.theme.TextScale = app.quandian.ui.theme.TextScale.M,
        content: @Composable () -> Unit,
    ) {
        boot()
        val d = activity.resources.displayMetrics.density
        val w = (wDp * d).toInt()
        val h = (hDp * d).toInt()
        val view = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent {
                QuandianTheme(
                    mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
                    textScale = scale,
                ) { content() }
            }
        }
        activity.setContentView(view)
        repeat(10) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            ShadowLooper.idleMainLooper()
            view.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
            view.layout(0, 0, w, h)
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 只提供字号档位，主题由 shot() 的 QuandianTheme 负责。 */
    @androidx.compose.runtime.Composable
    private fun ScaleHost(scale: app.quandian.ui.theme.TextScale, content: @androidx.compose.runtime.Composable () -> Unit) {
        androidx.compose.runtime.CompositionLocalProvider(
            app.quandian.ui.theme.LocalTextScale provides scale,
        ) { content() }
    }

    private val light = UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = LineWidth.NORMAL, theme = ThemeMode.LIGHT, readerMode = ReaderMode.STATIC)
    private val dark = UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = LineWidth.NORMAL, theme = ThemeMode.DARK, readerMode = ReaderMode.STATIC)

    private fun shelfDocs() = shelfFrom(Samples.docs, Samples.marks())

    // ── 书架 ────────────────────────────────────────────────
    @Test fun shelfPhone() = shot("01-shelf-phone", 390, 880, false) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun shelfPhoneDark() = shot("02-shelf-phone-dark", 390, 880, true) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun shelfTablet() = shot("03-shelf-tablet", 834, 900, false) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun shelfEmpty() = shot("04-shelf-empty", 390, 760, false) {
        ShelfScreen(emptyList(), false, {}, {}, {}, {}, {})
    }
    @Test fun shelfLoading() = shot("05-shelf-loading", 390, 880, false) {
        ShelfScreen(emptyList(), true, {}, {}, {}, {}, {})
    }

    // ── 阅读台 ──────────────────────────────────────────────
    private fun reportMarks() = Samples.marks().filter { it.docId == Samples.reportDoc.id }

    @Test fun readerTablet() = shot("06-reader-tablet", 834, 900, false) {
        ReaderScreen(Samples.reportDoc, reportMarks(), light, false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerTabletDark() = shot("07-reader-tablet-dark", 834, 900, true) {
        ReaderScreen(Samples.reportDoc, reportMarks(), dark, false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerPhone() = shot("08-reader-phone", 390, 900, false) {
        ReaderScreen(Samples.reportDoc, reportMarks(), light, false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerLive() = shot("09-reader-live-raw", 834, 780, false) {
        ReaderScreen(Samples.weeklyDoc, emptyList(), light.copy(readerMode = ReaderMode.LIVE),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerSealed() = shot("10-reader-sealed-raw", 390, 780, true) {
        ReaderScreen(Samples.weeklyDoc, emptyList(), dark.copy(readerMode = ReaderMode.SEALED),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }

    // ── Word 文档 ────────────────────────────────────────────
    @Test fun readerDocxPhone() = shot("18-reader-docx-phone", 390, 900, false) {
        ReaderScreen(Samples.docxDoc, emptyList(), light, false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerDocxTablet() = shot("19-reader-docx-tablet", 834, 900, false) {
        ReaderScreen(Samples.docxDoc, emptyList(), light, false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }

    // ── 检索 ────────────────────────────────────────────────
    private val hits = listOf(
        Hit("d1", "二〇二六年的本地阅读.md", Where.MARK, "这一句是对的场描述，不是功能描述。", "m1"),
        Hit("d1", "二〇二六年的本地阅读.md", Where.TITLE, "二〇二六年的本地阅读"),
        Hit("d1", "二〇二六年的本地阅读.md", Where.BODY, "…读完一份四十页的报告，你带不走任何东西…"),
        Hit("d2", "圈点的方法.md", Where.MARK, "圈点是一个动作，不是结果。", "m2"),
    )

    @Test fun searchEmpty() = shot("11-search-blank", 390, 760, false) {
        SearchScreen(emptyList(), false, {}, {}, {})
    }
    @Test fun searchHits() = shot("12-search-hits", 390, 760, false) {
        SearchScreen(hits, false, {}, {}, {}, initialQuery = "圈点")
    }
    @Test fun searchNoResult() = shot("13-search-none", 390, 620, false) {
        SearchScreen(emptyList(), false, {}, {}, {})
    }

    // ── 圈点本 ──────────────────────────────────────────────
    private fun entries(): List<DossierEntry> {
        val marks = Samples.marks()
        return marks.mapIndexed { i, m ->
            DossierEntry(
                no = i + 1, mark = m,
                docName = Samples.docs.firstOrNull { it.id == m.docId }?.name ?: "已删除的文件",
            )
        }
    }

    @Test fun dossierTablet() = shot("14-dossier-tablet", 834, 900, false) {
        DossierScreen(entries(), "二〇二六年的本地阅读", false, {}, {}, {}, {}, {}, {})
    }
    @Test fun dossierEmpty() = shot("15-dossier-empty", 390, 700, false) {
        DossierScreen(emptyList(), "全部圈点", false, {}, {}, {}, {}, {}, {})
    }

    // ── 设置 ────────────────────────────────────────────────
    @Test fun settingsPhone() = shot("16-settings-phone", 390, 900, false) {
        SettingsScreen(light, {}, {})
    }
    // 五档字号：同一屏，X1 到 X5，验证界面整体跟着缩放
    @Test fun scaleXS() = shot("20-scale-xs", 390, 900, false, app.quandian.ui.theme.TextScale.XS) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun scaleS() = shot("21-scale-s", 390, 900, false, app.quandian.ui.theme.TextScale.S) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun scaleM() = shot("22-scale-m", 390, 900, false, app.quandian.ui.theme.TextScale.M) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun scaleL() = shot("23-scale-l", 390, 900, false, app.quandian.ui.theme.TextScale.L) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun scaleXL() = shot("24-scale-xl", 390, 900, false, app.quandian.ui.theme.TextScale.XL) {
        ShelfScreen(shelfDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun settingsScaleXL() = shot("25-settings-xl", 390, 1000, false, app.quandian.ui.theme.TextScale.XL) {
        SettingsScreen(light.copy(textScale = app.quandian.ui.theme.TextScale.XL), {}, {})
    }

    // 五档 × 阅读正文：验证正文随档位变化
    private fun readerAt(scale: app.quandian.ui.theme.TextScale) =
        light.copy(textScale = scale)

    @Test fun readerScaleXS() = shot("26-reader-xs", 390, 900, false, app.quandian.ui.theme.TextScale.XS) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.XS),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerScaleS() = shot("27-reader-s", 390, 900, false, app.quandian.ui.theme.TextScale.S) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.S),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerScaleM() = shot("28-reader-m", 390, 900, false, app.quandian.ui.theme.TextScale.M) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.M),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerScaleL() = shot("29-reader-l", 390, 900, false, app.quandian.ui.theme.TextScale.L) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.L),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    @Test fun readerScaleXL() = shot("30-reader-xl", 390, 900, false, app.quandian.ui.theme.TextScale.XL) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.XL),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }
    // 特大档 + 长文件名 + 窄屏
    @Test fun readerXLWide() = shot("31-reader-xl-tablet", 834, 900, false, app.quandian.ui.theme.TextScale.XL) {
        ReaderScreen(Samples.reportDoc, reportMarks(), readerAt(app.quandian.ui.theme.TextScale.XL),
            false, {}, { _, _, _, _ -> }, { _, _, _ -> }, {}, {})
    }

    // 长文件名 + 窄屏 + 两端档位
    private fun longNameDocs(): List<app.quandian.ui.ports.ShelfDoc> {
        val base = shelfDocs()
        return base.mapIndexed { i, d ->
            d.copy(
                title = if (i == 0) "关于二〇二六年第三季度全市基层应急能力提升体系建设工作推进情况的总结报告"
                        else d.title,
                name = if (i == 0) "20261119_全市基层应急能力提升体系建设工作推进情况总结报告_最终定稿版_v7.docx"
                       else d.name,
            )
        }
    }

    @Test fun longNameXS() = shot("32-longname-xs", 360, 800, false, app.quandian.ui.theme.TextScale.XS) {
        ShelfScreen(longNameDocs(), false, {}, {}, {}, {}, {})
    }
    @Test fun longNameXL() = shot("33-longname-xl", 360, 800, false, app.quandian.ui.theme.TextScale.XL) {
        ShelfScreen(longNameDocs(), false, {}, {}, {}, {}, {})
    }
    // 特小档下的墨条（划线工具栏）：命中区是否够 48dp
    @Test fun inkBarXS() = shot("34-inkbar-xs", 390, 700, false, app.quandian.ui.theme.TextScale.XS) {
        app.quandian.ui.components.InkBar(
            onPen = {}, onWrite = {}, charCount = 12,
        )
    }
    @Test fun inkBarXL() = shot("35-inkbar-xl", 390, 700, false, app.quandian.ui.theme.TextScale.XL) {
        app.quandian.ui.components.InkBar(
            onPen = {}, onWrite = {}, charCount = 12,
        )
    }

    @Test fun settingsTabletDark() = shot("17-settings-tablet-dark", 834, 900, true) {
        SettingsScreen(dark, {}, {})
    }
}
