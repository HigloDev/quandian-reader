package app.quandian

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.View.MeasureSpec
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

/**
 * 在 JVM 上把 Compose 真的画出来，落成 PNG。
 *
 * 无设备、无 KVM 的环境里，这是唯一诚实的「看渲染」办法：Robolectric 的 NATIVE
 * 图形模式跑真实 Skia，Compose 走真的 measure / layout / draw。
 *
 * 这里不用 createComposeRule（它需要一个在测试清单里声明的宿主 Activity，
 * Robolectric 下解析不到）；改成直接把 ComposeView 挂上一套手写的
 * lifecycle / savedstate / viewmodel owner，再手动 measure-layout-draw 到 Bitmap。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotHarness {

    private val out = File(System.getProperty("quandian.shots") ?: "build/shots").apply { mkdirs() }
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun render(name: String, widthDp: Int = 411, heightDp: Int = 891, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        controller.get().setTheme(app.quandian.R.style.Theme_Quandian)
        controller.setup()
        val activity: Activity = controller.get()
        // 用 ComposeView 挂进真实窗口：decorView 有 window，Compose 才拿得到 WindowRecomposer。
        // 但为了不吃 activity-compose 的依赖，这里自己起 Recomposer 挂上去，效果等价且更可控。
        val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        val recomposer = Recomposer(AndroidUiDispatcher.Main)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val composeView = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent(content)
        }
        activity.setContentView(composeView)
        ShadowLooper.idleMainLooper()
        repeat(4) { ShadowLooper.runUiThreadTasksIncludingDelayedTasks() }
        ShadowLooper.idleMainLooper()
        repeat(4) { ShadowLooper.runUiThreadTasksIncludingDelayedTasks() }

        val density = activity.resources.displayMetrics.density
        val w = (widthDp * density).toInt()
        val h = (heightDp * density).toInt()

        val decor: View = activity.findViewById(android.R.id.content) ?: activity.window.decorView
        decor.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
        )
        decor.layout(0, 0, w, h)
        // 真机上要好几帧 onGloballyPositioned 才有值（页边按锚点落座依赖它）。
        // 这里手动把帧推够，否则截的是「首帧」——那会看起来像排版没对齐。
        repeat(10) {
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            ShadowLooper.idleMainLooper()
            decor.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, w, h)
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        decor.draw(canvas)
        File(out, "$name.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        scope.cancel()
        controller.pause().stop().destroy()
    }

    /** 预览壳：主题 + 内存依赖，与 Previews.kt 的 PreviewShell 等价。 */
    @Composable
    private fun Host(dark: Boolean, content: @Composable () -> Unit) {
        app.quandian.ui.theme.QuandianTheme(
            mode = if (dark) app.quandian.ui.theme.ThemeMode.DARK else app.quandian.ui.theme.ThemeMode.LIGHT
        ) {
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier
                    .fillMaxSize()
                    .background(app.quandian.ui.theme.LocalPaper.current.paper)
            ) { content() }
        }
    }

    @Test
    fun smoke() = render("00-smoke") { SmokeBox() }

    // ── 真实屏幕 ────────────────────────────────────────────────────

    @Test
    fun shelfPhone() = render("01-shelf-phone", 390, 880) {
        Host(dark = false) {
            app.quandian.ui.shelf.ShelfScreen(
                docs = app.quandian.ui.preview.shelfFrom(app.quandian.ui.preview.Samples.docs, app.quandian.ui.preview.Samples.marks()),
                loading = false,
                onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
            )
        }
    }

    @Test
    fun shelfTablet() = render("02-shelf-tablet", 834, 900) {
        Host(dark = false) {
            app.quandian.ui.shelf.ShelfScreen(
                docs = app.quandian.ui.preview.shelfFrom(app.quandian.ui.preview.Samples.docs, app.quandian.ui.preview.Samples.marks()),
                loading = false,
                onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
            )
        }
    }

    @Test
    fun shelfEmpty() = render("03-shelf-empty", 390, 760) {
        Host(dark = false) {
            app.quandian.ui.shelf.ShelfScreen(
                docs = emptyList(), loading = false,
                onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
            )
        }
    }

    @Test
    fun shelfDark() = render("04-shelf-dark", 390, 880) {
        Host(dark = true) {
            app.quandian.ui.shelf.ShelfScreen(
                docs = app.quandian.ui.preview.shelfFrom(app.quandian.ui.preview.Samples.docs, app.quandian.ui.preview.Samples.marks()),
                loading = false,
                onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
            )
        }
    }

    @Test
    fun readerTablet() = render("05-reader-tablet", 834, 900) {
        Host(dark = false) {
            app.quandian.ui.reader.ReaderScreen(
                doc = app.quandian.ui.preview.Samples.reportDoc,
                marks = app.quandian.ui.preview.Samples.marks().filter { it.docId == app.quandian.ui.preview.Samples.reportDoc.id },
                settings = app.quandian.ui.ports.UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = app.quandian.ui.ports.LineWidth.NORMAL, theme = app.quandian.ui.theme.ThemeMode.LIGHT, readerMode = app.quandian.ui.ports.ReaderMode.STATIC),
                loading = false,
                onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
                onOpenDossier = {},
            )
        }
    }

    @Test
    fun readerPhoneDark() = render("06-reader-phone-dark", 390, 900) {
        Host(dark = true) {
            app.quandian.ui.reader.ReaderScreen(
                doc = app.quandian.ui.preview.Samples.reportDoc,
                marks = app.quandian.ui.preview.Samples.marks().filter { it.docId == app.quandian.ui.preview.Samples.reportDoc.id },
                settings = app.quandian.ui.ports.UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = app.quandian.ui.ports.LineWidth.NORMAL, theme = app.quandian.ui.theme.ThemeMode.DARK, readerMode = app.quandian.ui.ports.ReaderMode.STATIC),
                loading = false,
                onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
                onOpenDossier = {},
            )
        }
    }

    @Test
    fun readerTabletDark() = render("05b-reader-tablet-dark", 834, 900) {
        Host(dark = true) {
            app.quandian.ui.reader.ReaderScreen(
                doc = app.quandian.ui.preview.Samples.reportDoc,
                marks = app.quandian.ui.preview.Samples.marks().filter { it.docId == app.quandian.ui.preview.Samples.reportDoc.id },
                settings = app.quandian.ui.ports.UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = app.quandian.ui.ports.LineWidth.NORMAL, theme = app.quandian.ui.theme.ThemeMode.DARK, readerMode = app.quandian.ui.ports.ReaderMode.STATIC),
                loading = false,
                onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
                onOpenDossier = {},
            )
        }
    }

    @Test
    fun settingsScreen() = render("07-settings", 390, 900) {
        Host(dark = false) {
            app.quandian.ui.settings.SettingsScreen(
                settings = app.quandian.ui.ports.UiSettings(textScale = app.quandian.ui.theme.TextScale.M, fontSize = 17, lineWidth = app.quandian.ui.ports.LineWidth.NORMAL, theme = app.quandian.ui.theme.ThemeMode.LIGHT, readerMode = app.quandian.ui.ports.ReaderMode.STATIC),
                onChange = {},
                onBack = {},
            )
        }
    }
}
