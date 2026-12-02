package app.quandian

import android.content.ClipboardManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.quandian.core.model.ReviewScope
import app.quandian.data.repo.ImportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArticleRevisionDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun capture(name: String) {
        if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("captureArticleReview") != "true") return
        ui.waitForIdle()
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val snapshot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            val folder = java.io.File(instrumentation.targetContext.getExternalFilesDir(null), "article-review")
            check(folder.isDirectory || folder.mkdirs())
            java.io.File(folder, "$name.png").outputStream().use { out ->
                check(snapshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally { snapshot.recycle() }
    }

    private fun tap(text: String) {
        ui.waitUntil(12_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(text).performClick()
    }

    private fun textPosition(text: String, offset: Int): Offset {
        val node = ui.onNodeWithText(text)
        val layouts = ArrayList<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val x = layout.getHorizontalPosition(offset, true)
        val line = layout.getLineForOffset(offset)
        return node.fetchSemanticsNode().positionInRoot + Offset(x, layout.getLineBottom(line))
    }

    private fun dragBoundary(start: Boolean, to: Offset) {
        val h = ui.onNodeWithContentDescription(if (start) "选区起点" else "选区终点").fetchSemanticsNode().boundsInRoot
        val from = Offset(if (start) h.right else h.left, h.top)
        val grip = from + Offset(if (start) -9f else 9f, 10f)
        ui.onRoot().performTouchInput { down(grip); moveTo(grip + to - from, 120); up() }
        ui.waitForIdle()
    }

    @Test fun reviseExactTextAndArticleScopes() {
        val store = ui.activity.quandian
        val id = System.nanoTime().toString().takeLast(7)
        val title = "精确批改$id"
        val first = "本段原有甲乙丙丁戊己庚辛壬癸。"
        val second = "附表按原计划执行。"
        val source = "# $title\n\n$first\n\n$second\n\n## 验收依据\n\n数据另附。"
        val doc = runBlocking {
            (store.documents.importBytes("$title.md", source.toByteArray()) as ImportOutcome.Added).docId
        }
        fun marks() = runBlocking { store.marks.forDoc(doc) }
        fun type(value: String) = ui.onNodeWithContentDescription("写下修改意见").performTextInput(value)
        try {
            tap("书架")
            val card = hasContentDescription("$title，", substring = true)
            ui.waitUntil(12_000) { ui.onAllNodes(card).fetchSemanticsNodes().isNotEmpty() }
            ui.onAllNodes(card).onFirst().performClick()
            ui.waitUntil(12_000) { ui.onAllNodesWithText(first).fetchSemanticsNodes().isNotEmpty() }
            val center = textPosition(first, 6) - Offset(0f, 12f)
            ui.onRoot().performTouchInput { longClick(center) }
            ui.onNodeWithText("修改").assertIsDisplayed()
            dragBoundary(true, textPosition(first, 3))
            dragBoundary(false, textPosition(first, 11))
            // Shrink both ends, then extend the trailing handle into the following paragraph.
            dragBoundary(true, textPosition(first, 4))
            dragBoundary(false, textPosition(first, 9))
            dragBoundary(false, textPosition(second, 2))
            capture("01-selection")
            tap("修改")
            type("把这两处安排改到八月。")
            capture("02-inline-editor")
            val gap = ui.onNodeWithTag("review-gap").fetchSemanticsNode().boundsInRoot
            assertTrue(gap.height > 0)
            tap("保存意见")
            ui.waitUntil(10_000) { marks().any { it.note == "把这两处安排改到八月。" } }
            val exact = marks().single()
            assertEquals(ReviewScope.SELECTION, exact.reviewScope)
            assertEquals(first.substring(4) + "\n" + second.take(2), exact.anchor.quote)

            ui.waitUntil(8_000) { ui.onAllNodesWithTag("review-gap").fetchSemanticsNodes().isEmpty() }
            val previousMark = textPosition(first, 6) - Offset(0f, 12f)
            ui.onRoot().performTouchInput { longClick(previousMark) }
            tap("整段")
            tap("微调")
            ui.onNodeWithContentDescription("起点后移一字").performClick()
            ui.onNodeWithContentDescription("终点前移一字").performClick()
            tap("修改")
            ui.onNode(hasText(first.substring(1, first.lastIndex)) and hasAnyAncestor(hasTestTag("review-gap"))).assertExists()
            type("旋屏后保留的草稿")
            ui.activityRule.scenario.recreate()
            ui.waitUntil(12_000) { ui.onAllNodesWithText("旋屏后保留的草稿").fetchSemanticsNodes().isNotEmpty() }
            tap("取消")
            assertEquals(1, marks().size)

            tap("批改")
            capture("03-article-tools")
            tap("提取全文目录")
            capture("04-outline")
            tap("复制目录")
            val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
            val toc = ui.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }
            assertTrue(title in toc && "验收依据" in toc)
            tap("关闭")
            for (scope in listOf(ReviewScope.ARTICLE, ReviewScope.OPENING, ReviewScope.ENDING)) {
                tap("批改")
                tap(scope.label + "意见")
                type("请调整" + scope.label)
                tap("保存意见")
                ui.waitUntil(8_000) { marks().any { it.reviewScope == scope && it.anchor.quote.isEmpty() } }
            }

            tap("批改")
            tap("逐段批改")
            type("逐段第一条")
            tap("保存并下一段")
            ui.onNodeWithText("逐段批改 · 第 2 / 3 段").assertExists()
            type("逐段第二条")
            tap("保存意见")
            ui.waitUntil(8_000) { marks().count { it.reviewScope == ReviewScope.PARAGRAPH } == 2 }
            assertEquals(second, marks().single { it.note == "逐段第二条" }.anchor.quote)
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onAllNodes(card).onFirst().performClick()
            tap("批注 6")
            tap("交给 AI")
            tap("复制")
            val payload = ui.runOnIdle { clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty() }
            for (expected in listOf("数据另附。", "把这两处安排改到八月。", "请调整全文", "请调整开头", "请调整结尾", "逐段第一条", "逐段第二条"))
                assertTrue("missing $expected", expected in payload)
        } finally {
            runBlocking { store.documents.delete(doc) }
        }
    }
}
