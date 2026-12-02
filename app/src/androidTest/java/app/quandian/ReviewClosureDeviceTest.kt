package app.quandian

import android.content.ClipboardManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.quandian.core.model.Pen
import app.quandian.data.repo.ImportOutcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReviewClosureDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun copyAllAndOpenBodySearchAtTheSource() {
        val app = ui.activity.quandian
        val files = mutableListOf<String>()
        val token = System.nanoTime().toString()
        val anchor = "验收独有原句$token"
        val one = "验收甲-$token.md"
        val two = "验收乙-$token.md"
        fun await(text: String) = ui.waitUntil(18_000) {
            ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }

        try {
            runBlocking {
                val longText = buildString {
                    append("# 流程甲\n\n保留第一条。\n\n")
                    repeat(28) {
                        append("第 ${it + 1} 段合成资料。该段用于验证检索落点滚动。\n\n")
                    }
                    append(anchor)
                }
                val testDocs = listOf(one to longText, two to "# 流程乙\n\n保留第二条。")
                for ((index, document) in testDocs.withIndex()) {
                    val (name, sourceText) = document
                    val imported = app.documents.importBytes(name, sourceText.toByteArray()) as ImportOutcome.Added
                    files += imported.docId
                    val plain = checkNotNull(app.documents.plainText(imported.docId))
                    val start = plain.indexOf("保留")
                    app.marks.ink(imported.docId, Pen.JU, plain, start, start + 5, "联合评审留样 ${index + 1} $token")
                }
            }

            await("书架")
            ui.onNodeWithText("书架").performClick()
            await("我的批注")
            ui.onNodeWithText("我的批注").performClick()
            await("导出全部")
            ui.onNodeWithText("导出全部").performClick()
            ui.waitUntil(18_000) { ui.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("联合评审留样 1 $token"))
            ui.onNodeWithText("联合评审留样 1 $token").assertIsDisplayed()
            ui.onNodeWithText("复制 Markdown").performClick()
            await("已复制到剪贴板")
            var copied = ""
            var focused = false
            ui.waitUntil(12_000) {
                ui.runOnIdle {
                    focused = ui.activity.window.decorView.hasWindowFocus()
                    if (focused) {
                        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
                        copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    }
                }
                focused && copied.isNotEmpty()
            }
            assertTrue(
                "实际读取 ${copied.length} 字。包含文件 ${one in copied}/${two in copied}，章节 ${"流程甲" in copied}/${"流程乙" in copied}",
                one in copied && two in copied && "流程甲" in copied && "流程乙" in copied,
            )

            ui.onNodeWithContentDescription("返回").performClick()
            await("导出全部")
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithContentDescription("搜索文件名").performClick()
            ui.onNodeWithContentDescription("搜索文件名和标题").performTextInput(anchor)
            ui.onNodeWithContentDescription("改搜全库").performClick()
            await("全库检索")
            val hit = hasContentDescription("正文命中：", substring = true)
            ui.waitUntil(18_000) { ui.onAllNodes(hit).fetchSemanticsNodes().size == 1 }
            ui.onNode(hit).performClick()
            await("流程甲")
            val sourceLine = ui.onNodeWithText(anchor)
            ui.waitUntil(12_000) { sourceLine.isDisplayed() }
            sourceLine.assertIsDisplayed()
        } finally {
            runBlocking { files.forEach { app.documents.delete(it) } }
        }
    }
}
