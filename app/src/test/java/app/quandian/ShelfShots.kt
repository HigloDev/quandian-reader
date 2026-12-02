package app.quandian

import android.app.Activity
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
 * 书架浮动按钮的离线渲染。
 *
 * 只画，不改；产物落本工程 `build/shots-shelf/`，不写任何源码目录。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h880dp-xxhdpi")
class ShelfShots {

    private val out = File(System.getProperty("quandian.shelfshots") ?: "build/shots-shelf").apply { mkdirs() }

    private fun render(name: String, w: Int = 390, h: Int = 880, dark: Boolean = false, chip: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java)
        controller.get().setTheme(app.quandian.R.style.Theme_Quandian)
        controller.setup()
        val activity: Activity = controller.get()
        val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        val recomposer = Recomposer(AndroidUiDispatcher.Main)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        activity.setContentView(ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent {
                app.quandian.ui.theme.QuandianTheme(
                    mode = if (dark) app.quandian.ui.theme.ThemeMode.DARK else app.quandian.ui.theme.ThemeMode.LIGHT
                ) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.fillMaxSize().background(app.quandian.ui.theme.LocalPaper.current.paper)
                    ) { chip() }
                }
            }
        })
        ShadowLooper.idleMainLooper()
        repeat(4) { ShadowLooper.runUiThreadTasksIncludingDelayedTasks() }
        val d = activity.resources.displayMetrics.density
        val pw = (w * d).toInt(); val ph = (h * d).toInt()
        val decor: View = activity.findViewById(android.R.id.content) ?: activity.window.decorView
        repeat(12) {
            decor.measure(MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY))
            decor.layout(0, 0, pw, ph)
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks(); ShadowLooper.idleMainLooper()
        }
        val bmp = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        decor.draw(Canvas(bmp))
        File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        scope.cancel(); controller.pause().stop().destroy()
    }

    private fun docs() = app.quandian.ui.preview.shelfFrom(
        app.quandian.ui.preview.Samples.docs,
        app.quandian.ui.preview.Samples.marks(),
    ).mapIndexed { i, doc ->
        when (i) {
            0 -> doc.copy(
                lastOpenedAt = 1_800_000_000_000L,
                recentNote = app.quandian.ui.ports.ShelfNote(
                    markId = "m1", text = "核对雨天安排",
                    quote = "遇到降雨，安排室内复核资料。", penLabel = "重点",
                ),
            )
            1 -> doc.copy(lastOpenedAt = 1_700_000_500_000L)
            else -> doc
        }
    }

    @Test
    fun shelf() = render("01-shelf") {
        app.quandian.ui.shelf.ShelfScreen(
            docs = docs(), loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }

    @Test
    fun shelfDark() = render("02-shelf-dark", dark = true) {
        app.quandian.ui.shelf.ShelfScreen(
            docs = docs(), loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }

    @Test
    fun shelfEmpty() = render("03-shelf-empty") {
        app.quandian.ui.shelf.ShelfScreen(
            docs = emptyList(), loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }
}
