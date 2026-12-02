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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.test.core.app.ApplicationProvider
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
 * 逐屏视觉对照用的离线渲染。
 *
 * 只在 JVM 上画，不碰设备、不碰 /and。产物落在工程的构建目录，
 * 用来和 `approved-mockup.html` 同宽并排看——这是无 KVM 环境里唯一诚实的
 * 「看渲染」办法：Robolectric NATIVE 图形走真实 Skia，Compose 走真的
 * measure / layout / draw。
 *
 * 尺寸固定 390×880：样稿的电话框是 402×716 的内容区，390 是最接近的常见手机宽度。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h880dp-xxhdpi")
class ParityShots {

    private val out = File(
        System.getProperty("parity.out") ?: "build/shots-parity"
    ).apply { mkdirs() }

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun render(name: String, widthDp: Int = 390, heightDp: Int = 880, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        controller.get().setTheme(app.quandian.R.style.Theme_Quandian)
        controller.setup()
        val activity: Activity = controller.get()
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

        val density = activity.resources.displayMetrics.density
        val w = (widthDp * density).toInt()
        val h = (heightDp * density).toInt()

        val decor: View = activity.findViewById(android.R.id.content) ?: activity.window.decorView
        repeat(12) {
            decor.measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
            decor.layout(0, 0, w, h)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            ShadowLooper.idleMainLooper()
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        scope.cancel()
        controller.pause().stop().destroy()
    }

    @Composable
    private fun Host(content: @Composable () -> Unit) {
        app.quandian.ui.theme.QuandianTheme(mode = app.quandian.ui.theme.ThemeMode.LIGHT) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize().background(app.quandian.ui.theme.LocalPaper.current.paper)
            ) { content() }
        }
    }

    /**
     * 演示墨迹：直接在这份文档里找真实存在的句子做锚点。
     *
     * 不用 `Samples.marks()`——那份演示数据的引文是旧版本的文案，
     * 找不到时 `anchorIn` 会退到偏移 0，把标题整行染上色。
     * 截图要能当证据，就不能带这种「引文对不上」的噪音。
     */
    private fun realMarks(): List<app.quandian.core.model.Mark> {
        val d = app.quandian.ui.preview.Samples.reportDoc
        fun mark(quote: String, pen: app.quandian.core.model.Pen, note: String, seed: Int) =
            app.quandian.ui.preview.Samples.anchorIn(d.id, d.plainText, quote, pen, note, seed)
        return listOf(
            mark("收藏只能标整个文件", app.quandian.core.model.Pen.JU,
                "核对雨天安排", 11),
            mark("想回看某一段只能重新滚", app.quandian.core.model.Pen.DIAN,
                "这一句说的就是锚点要解决的问题。", 12),
            mark("光标还在上次那句话上吗", app.quandian.core.model.Pen.SONG, "", 13),
        )
    }

    private fun shelfDocs() = app.quandian.ui.preview.shelfFrom(
        app.quandian.ui.preview.Samples.docs,
        app.quandian.ui.preview.Samples.marks(),
    ).mapIndexed { i, d ->
        when (i) {
            // 第 0 份：读过、有批注 → 触发「继续阅读」与「最近批注」
            0 -> d.copy(
                lastOpenedAt = 1_800_000_000_000L,
                recentNote = app.quandian.ui.ports.ShelfNote(
                    markId = "m1",
                    text = "核对雨天安排",
                    quote = "遇到降雨，安排室内复核资料。",
                    penLabel = "重点",
                ),
            )
            1 -> d.copy(lastOpenedAt = 1_700_000_500_000L)
            else -> d
        }
    }

    @Test
    fun shelf() = render("01-shelf") {
        Host {
            app.quandian.ui.shelf.ShelfScreen(
                docs = shelfDocs(),
                loading = false,
                onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
            )
        }
    }

    @Test
    fun reader() = render("02-reader") {
        Host {
            app.quandian.ui.reader.ReaderScreen(
                doc = app.quandian.ui.preview.Samples.reportDoc,
                marks = realMarks(),
                settings = app.quandian.ui.ports.UiSettings(
                    textScale = app.quandian.ui.theme.TextScale.M,
                    fontSize = 17,
                    lineWidth = app.quandian.ui.ports.LineWidth.NORMAL,
                    theme = app.quandian.ui.theme.ThemeMode.LIGHT,
                    readerMode = app.quandian.ui.ports.ReaderMode.STATIC,
                ),
                loading = false,
                onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
                onOpenDossier = {},
            )
        }
    }

    @Test
    fun annotations() = render("03-annotations") {
        val doc = app.quandian.ui.preview.Samples.reportDoc
        val marks = realMarks()
        Host {
            app.quandian.ui.annotations.AnnotationsView(
                material = app.quandian.ui.reading.materialOf(doc, marks),
                inked = app.quandian.ui.reader.resolveMarks(marks, doc.plainText),
                onJump = {},
                onBackToReading = {},
            )
        }
    }
}
