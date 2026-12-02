package app.quandian

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.ui.ports.LineWidth
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.reader.ReaderScreen
import app.quandian.ui.reader.ReaderEntryMode
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.TextScale
import app.quandian.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 写批注时底部浮栏与书写格的关系（R04）。
 *
 * 这一组钉四件可观察的事：
 *
 *  1. 打开书写格后**阅读浮栏收起**——「保存批注／取消编辑」不会再被它压住。
 *  2. 「保存批注」「取消编辑」在编辑态里存在、显示得出来、点得到。
 *  3. 保存**只提交一次**，回到正文后浮栏与批注数照常。
 *  4. 取消不写库，原有内容保持不变。
 *
 * 360dp 与 1.3 倍字号是最容易挤坏的组合，单独跑一条。
 *
 * 交互走**语义动作**而不是坐标点击：这些用例证的是「动作在、动作生效」，
 * 不该因为某个像素恰好被别的图层盖住就红。等待一律用 `waitUntil`，
 * 阅读页有常驻的 snapshotFlow，`waitForIdle` 有时会在重组落位前就返回。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi", application = SliderTestApplication::class)
class ReaderEditorSemanticsTest {

    @get:Rule
    val rule = createComposeRule()

    /** 短文档：气泡、卡片、书写格都在首屏，断言不依赖滚动位置。 */
    private val blocks = listOf(
        Block(kind = BlockKind.HEADING, plain = "二、值班调整", startInDoc = 0, ordinal = 0, level = 2),
        Block(kind = BlockKind.PARAGRAPH, plain = "遇到降雨，安排室内复核资料。", startInDoc = 7, ordinal = 1),
        Block(kind = BlockKind.PARAGRAPH, plain = "当班人员先复核交接记录。", startInDoc = 22, ordinal = 2),
    )
    private val plainText = blocks.joinToString("\n") { it.plain }

    private val doc = ReaderDoc(
        id = "doc-r04",
        name = "值班.docx",
        title = "值班交接",
        kind = DocKind.DOCX,
        blocks = blocks,
        plainText = plainText,
    )

    private fun note(): Mark {
        val at = plainText.indexOf("遇到降雨")
        return Mark(
            id = "mk-1",
            docId = doc.id,
            pen = Pen.JU,
            note = "核对雨天安排",
            anchor = AnchorResolver.makeAnchor(plainText, at, at + 4),
            createdAt = 1_700_000_000_000L,
        )
    }

    private var commits = 0
    private var lastText: String? = null
    private var inkWrites = 0
    private var inkText: String? = null

    private fun awaitText(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitDesc(desc: String) = rule.waitUntil(5_000) {
        rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().isNotEmpty()
    }

    private fun awaitGoneText(text: String) = rule.waitUntil(5_000) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
    }

    private fun showReader(
        scale: TextScale = TextScale.S,
        document: ReaderDoc = doc,
        enableReview: Boolean = false,
        entryMode: ReaderEntryMode? = null,
        preferredLayout: ReaderMode = ReaderMode.STATIC,
    ) {
        var marks by mutableStateOf(listOf(note()))
        commits = 0
        lastText = null
        inkWrites = 0
        inkText = null
        rule.setContent {
            QuandianTheme(mode = ThemeMode.LIGHT, textScale = scale) {
                ReaderScreen(
                    doc = document,
                    entryMode = entryMode,
                    marks = marks,
                    onSaveReview = if (enableReview) { _, _ -> } else null,
                    settings = UiSettings(
                        textScale = scale,
                        fontSize = 17,
                        lineWidth = LineWidth.NORMAL,
                        theme = ThemeMode.LIGHT,
                        readerMode = preferredLayout,
                    ),
                    loading = false,
                    onBack = {},
                    onInk = { pen, start, end, text ->
                        inkWrites++
                        inkText = text
                        marks = marks + Mark(
                            id = "generated-$inkWrites",
                            docId = doc.id,
                            pen = pen,
                            note = text,
                            anchor = AnchorResolver.makeAnchor(plainText, start, end),
                            createdAt = 1_700_000_000_000L + inkWrites,
                        )
                    },
                    onNote = { id, text, pen ->
                        commits++
                        lastText = text
                        // 仓库会把新内容写回并回流；这里同样让状态变一变，
                        // 好看出「提交之后界面有没有回到正文」。
                        marks = marks.map { m ->
                            if (m.id == id) {
                                Mark(
                                    id = m.id, docId = m.docId, pen = pen, note = text,
                                    anchor = m.anchor, createdAt = m.createdAt,
                                )
                            } else {
                                m
                            }
                        }
                    },
                    onErase = {},
                    onOpenDossier = {},
                )
            }
        }
        awaitDesc("正文，共 ${document.blocks.size} 段")
    }

    @Test
    fun feedReviewOpensSelectableTextWithoutReplacingSavedReadingPreferences() {
        val html = doc.copy(id = "feed-review-test", kind = DocKind.HTML, sourceHtml = "<p>原稿</p>")
        val preferences = org.robolectric.RuntimeEnvironment.getApplication()
            .getSharedPreferences("reader_modes", android.content.Context.MODE_PRIVATE)
        preferences.edit().putBoolean(html.id, true).commit()
        try {
            showReader(document = html, enableReview = true, entryMode = ReaderEntryMode.REVIEW,
                preferredLayout = ReaderMode.SEALED)
            awaitText("批改")
            assertTrue(preferences.getBoolean(html.id, false))
        } finally {
            preferences.edit().remove(html.id).commit()
        }
    }

    /** 点气泡后点现有批注卡，沿用用户看到的编辑入口。 */
    private fun openComposer(scale: TextScale = TextScale.S) {
        showReader(scale)
        awaitDesc("这段有 1 条批注，点开查看")
        rule.onNodeWithContentDescription("这段有 1 条批注，点开查看")
            .performSemanticsAction(SemanticsActions.OnClick)
        awaitDesc("批注：核对雨天安排")
        rule.onNodeWithContentDescription("批注：核对雨天安排")
            .performSemanticsAction(SemanticsActions.OnClick)
        awaitText("保存批注")
    }

    @Test
    fun floatingDockOverlaysTheViewportButLeavesTheLastLineReachable() {
        val expandedBlocks = blocks.toMutableList()
        val expandedText = StringBuilder(plainText)
        repeat(30) { index ->
            val line = "第 ${index + 1} 段，核对正文最后的位置。"
            expandedText.append('\n')
            expandedBlocks += Block(kind = BlockKind.PARAGRAPH, plain = line,
                startInDoc = expandedText.length, ordinal = expandedBlocks.size)
            expandedText.append(line)
        }
        val end = expandedBlocks.last().plain
        showReader(TextScale.XL, doc.copy(blocks = expandedBlocks, plainText = expandedText.toString()), true)
        val dock = rule.onNodeWithTag("reader-dock").fetchSemanticsNode().boundsInRoot
        val viewport = rule.onNode(hasScrollAction() and hasAnyDescendant(hasText(end)))
        val window = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(dock.left > window.left && dock.right < window.right && dock.bottom < window.bottom)
        assertTrue("正文可以从悬浮 Dock 后方滚过", viewport.fetchSemanticsNode().boundsInRoot.bottom > dock.bottom)
        for (action in listOf("批改", "小说模式", "目录", "查找", "批注 1")) {
            rule.onNodeWithContentDescription(action).assertIsDisplayed()
        }
        viewport.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        rule.waitForIdle()
        rule.onNodeWithText(end).assertIsDisplayed()
        assertTrue("最后一行可滚到 Dock 上方", rule.onNodeWithText(end).fetchSemanticsNode().boundsInRoot.bottom <= dock.top)
    }

    @Test
    fun composerHidesReadingDockSoActionsStayReachable() {
        openComposer()

        rule.onNodeWithText("保存批注").assertIsDisplayed()
        rule.onNodeWithText("取消编辑").assertIsDisplayed()

        // 浮栏整条收起：这三个入口都不该还在
        rule.onNodeWithText("目录").assertDoesNotExist()
        rule.onNodeWithText("批注 1").assertDoesNotExist()
        rule.onNodeWithText("交给 AI").assertDoesNotExist()
    }

    @Test
    fun commitRunsOnceAndDockComesBack() {
        openComposer()
        rule.onNodeWithText("保存批注").performSemanticsAction(SemanticsActions.OnClick)
        awaitGoneText("保存批注")

        assertEquals("保存只能提交一次", 1, commits)
        assertEquals("提交的是输入框里的内容", "核对雨天安排", lastText)
        // 回到正文：浮栏回来，批注数照旧
        rule.onNodeWithText("批注 1").assertIsDisplayed()
        rule.onNodeWithText("目录").assertIsDisplayed()
        rule.onNodeWithText("交给 AI").assertDoesNotExist()
    }

    @Test
    fun cancelKeepsCommittedContent() {
        openComposer()
        rule.onNodeWithText("取消编辑").performSemanticsAction(SemanticsActions.OnClick)
        awaitGoneText("取消编辑")

        assertEquals("取消不该写库", 0, commits)
        rule.onNodeWithText("批注 1").assertIsDisplayed()
        // 原来那条批注的文字还在
        rule.onNodeWithContentDescription("批注：核对雨天安排").assertExists()
    }

    /** 360dp + 1.3 倍字号：两个动作仍在屏幕里、仍可点。 */
    @Test
    fun actionsSurvive360dpAtOnePointThreeScale() {
        openComposer(scale = TextScale.L)

        rule.onNodeWithText("保存批注").assertIsDisplayed()
        rule.onNodeWithText("取消编辑").assertIsDisplayed()

        rule.onNodeWithText("保存批注").performSemanticsAction(SemanticsActions.OnClick)
        awaitGoneText("保存批注")
        assertEquals(1, commits)
    }

    private fun selectSentence() {
        rule.onNodeWithText("当班人员先复核交接记录。").performTouchInput { longClick() }
        awaitText("标记")
    }

    @Test
    fun penStoresOneMarkAndLeavesTheEditorClosed() {
        showReader()
        selectSentence()

        val sentence = rule.onNodeWithText("当班人员先复核交接记录。").fetchSemanticsNode().boundsInRoot
        val actions = rule.onNodeWithText("标记").fetchSemanticsNode().boundsInRoot
        assertTrue("选字操作应避开原句", actions.bottom <= sentence.top || actions.top >= sentence.bottom)
        rule.onNodeWithText("标记").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("疑问").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("批注 2")

        assertEquals(1, inkWrites)
        assertEquals("", inkText)
        assertEquals(0, commits)
        rule.onNodeWithText("保存批注").assertDoesNotExist()
    }

    @Test
    fun newNoteIsStoredWithItsMarkOnlyOnSave() {
        showReader(TextScale.L)
        selectSentence()
        rule.onNodeWithText("标记").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("写批注").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("取消编辑")
        rule.onNodeWithContentDescription("写在这一段旁边").performTextInput("未保存的草稿")
        rule.onNodeWithText("取消编辑").performSemanticsAction(SemanticsActions.OnClick)
        awaitGoneText("取消编辑")
        assertEquals(0, inkWrites)
        assertEquals(0, commits)
        rule.onNodeWithText("批注 1").assertIsDisplayed()

        selectSentence()
        rule.onNodeWithText("标记").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("写批注").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("保存批注")
        rule.onNodeWithContentDescription("写在这一段旁边").performTextInput("保留这条批注")
        rule.onNodeWithText("保存批注").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("批注 2")

        assertEquals(1, inkWrites)
        assertEquals("保留这条批注", inkText)
        assertEquals(0, commits)
    }

    @Test
    fun composerAcceptsMultipleLinesAndSavesThemExplicitly() {
        openComposer()
        val input = rule.onNodeWithContentDescription("写在这一段旁边")
        input.performTextClearance()
        input.performTextInput("第 1 行\n第 2 行")
        assertEquals(0, commits)
        rule.onNodeWithText("保存批注").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals("第 1 行\n第 2 行", lastText)
    }
}
