package app.quandian

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.shelf.FeedScreen
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeedThemeDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun sameManuscriptUsesReadableLightAndDarkSurfaces() {
        val excerpt = "水流经过桥下的青石。"
        val doc = ShelfDoc(
            id = "theme-fixture", name = "山间行记.md", title = "山间行记",
            kind = DocKind.MARKDOWN, addedAt = 0, inkCount = 3, noteCount = 2,
            excerpt = listOf(Block(BlockKind.PARAGRAPH, excerpt)),
        )
        val mode = mutableStateOf(ThemeMode.LIGHT)
        var notesRequestedFor: String? = null
        ui.setContent {
            QuandianTheme(mode = mode.value) {
                FeedScreen(
                    docs = listOf(doc), loading = false, onLibrary = {}, onImport = {},
                    onOpen = {}, onRead = {}, onNotes = { notesRequestedFor = it },
                    onSearch = {}, onSettings = {},
                )
            }
        }

        for (theme in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            ui.runOnIdle { mode.value = theme; notesRequestedFor = null }
            for (label in listOf(doc.title, excerpt, "2 条意见")) {
                assertTextContrastsWithCanvas(label, theme)
            }
            ui.onNodeWithText("2 条意见").performClick()
            ui.runOnIdle { assertEquals(doc.id, notesRequestedFor) }
        }
    }

    private fun assertTextContrastsWithCanvas(label: String, mode: ThemeMode) {
        val node = ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        val pixels = node.captureToImage().toPixelMap()
        val luminances = FloatArray(pixels.width * pixels.height) { index ->
            pixels[index % pixels.width, index / pixels.width].luminance()
        }
        luminances.sort()
        // The median samples the local canvas; percentiles ignore isolated antialiasing pixels.
        val background = luminances[luminances.size / 2]
        val light = mode == ThemeMode.LIGHT
        val ink = luminances[if (light) luminances.lastIndex / 50 else luminances.lastIndex * 49 / 50]
        val contrast = (maxOf(ink, background) + 0.05f) / (minOf(ink, background) + 0.05f)
        assertTrue("$mode $label background=$background", if (light) background > 0.65f else background < 0.12f)
        assertTrue("$mode $label contrast=$contrast", contrast >= 4.5f)
    }
}
