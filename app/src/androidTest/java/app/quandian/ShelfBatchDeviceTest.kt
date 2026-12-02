package app.quandian

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.quandian.core.model.DocKind
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.shelf.ShelfScreen
import app.quandian.ui.theme.QuandianTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShelfBatchDeviceTest {
    @get:Rule val ui = createComposeRule()

    private val original = ShelfDoc(
        id = "original", title = "共同标题", name = "田野纪要.txt", kind = DocKind.TEXT,
        addedAt = 1, inkCount = 2, noteCount = 1, excerpt = emptyList(),
    )
    private val copy = original.copy(id = "copy", name = "田野纪要（恢复 2）.txt", inkCount = 0, noteCount = 0)
    private val report = original.copy(id = "report", title = "报告", name = "例会报告.pdf", kind = DocKind.PDF)
    private val busy = mutableStateOf(false)
    private val completed = mutableStateOf(0)
    private val deleted = mutableListOf<Set<String>>()
    private val backedUp = mutableListOf<Set<String>>()
    private val moved = mutableListOf<Pair<Set<String>, String>>()
    private val opened = mutableListOf<String>()

    private fun openShelf(docs: List<ShelfDoc> = listOf(original, copy, report)) {
        val shelf = mutableStateOf(docs)
        ui.setContent {
            QuandianTheme {
                ShelfScreen(
                    docs = shelf.value, loading = false,
                    onOpen = { opened.add(it) }, onSearch = {}, onSettings = {}, onImport = {},
                    onDelete = { error("Production shelf must use the batch callback") },
                    onDeleteSelected = { deleted.add(it); busy.value = true },
                    onBackupSelected = { backedUp.add(it); busy.value = true },
                    batchBusy = busy.value, batchCompleted = completed.value,
                    onGroupSelected = { ids, group ->
                        moved.add(ids to group)
                        shelf.value = shelf.value.map { if (it.id in ids) it.copy(shelfGroup = group) else it }
                        completed.value++
                    },
                )
            }
        }
    }

    private fun text(label: String) = ui.onNodeWithText(label)
    private fun row(doc: ShelfDoc) = ui.onNodeWithContentDescription("${doc.title}，${doc.name} ·", substring = true)
    private fun filters() = ui.onNodeWithContentDescription("筛选文件，当前", substring = true)

    @Test fun groupFilterDropsHiddenCopiesAndNewGroupReceivesOnlyVisibleIds() {
        openShelf(listOf(original, copy.copy(shelfGroup = "归档"), report))
        text("批量管理").performClick()
        text("全选当前").performClick()
        filters().performClick()
        text("书架分组").performClick()
        text("未分组").performClick()
        text("已选 2 份").assertExists()
        row(copy).assertDoesNotExist()
        text("移入分组").performClick()
        text("取消").performClick()
        row(original).assertIsOn()
        text("移入分组").performClick()
        val field = ui.onNodeWithContentDescription("输入分组名称")
        field.performTextInput(" ")
        text("应用分组").assertIsNotEnabled()
        field.performTextReplacement("甲".repeat(33))
        text("应用分组").assertIsNotEnabled()
        field.performTextReplacement("  稿件  ")
        text("应用分组").performClick()
        ui.runOnIdle { assertEquals(listOf(setOf(original.id, report.id) to "稿件"), moved) }
        text("删除所选").assertDoesNotExist()
        filters().performClick()
        ui.onNodeWithContentDescription("分组 · 稿件").performClick()
        text("批量管理").performClick()
        row(original).assertIsOff()
        row(report).assertIsOff()
        row(copy).assertDoesNotExist()
    }

    @Test fun existingDestinationAndRemovalAreIndependentForSameTitleCopies() {
        openShelf(listOf(original, copy.copy(shelfGroup = "归档"), report))
        text("批量管理").performClick()
        row(original).performClick()
        text("移入分组").performClick()
        ui.onNodeWithContentDescription("分组 · 归档").performClick()
        text("应用分组").performClick()
        text("批量管理").performClick()
        row(copy).performClick()
        text("移入分组").performClick()
        text("移出分组").performClick()
        text("应用分组").performClick()
        ui.runOnIdle { assertEquals(listOf(setOf(original.id) to "归档", setOf(copy.id) to ""), moved) }
        filters().performClick()
        text("书架分组").performClick()
        ui.onNodeWithContentDescription("分组 · 归档").performClick()
        text("批量管理").performClick()
        row(original).assertIsOff()
        row(copy).assertDoesNotExist()
    }

    @Test fun longPressAndSingleDeleteDistinguishSameTitleCopies() {
        openShelf()
        val first = ui.onNodeWithContentDescription("共同标题，纯文本 · 2 处标记")
        first.performClick()
        first.performSemanticsAction(SemanticsActions.OnLongClick)
        ui.runOnIdle { assertEquals(listOf(original.id), opened) }
        row(original).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).assertIsOn()
        row(copy).assertIsOff().performClick()
        text("已选 2 份").assertExists()
        row(original).performClick()
        text("删除所选").performClick()
        text("删除选中的 1 份文件？").assertExists()
        text(copy.name).assertExists()
        ui.onNodeWithText("删除后只能从备份恢复。", substring = true).assertExists()
        text("删除").performClick()
        ui.runOnIdle { assertEquals(listOf(setOf(copy.id)), deleted) }
    }

    @Test fun cancelDeletionKeepsSelectionAndConfirmedBatchHasExactIds() {
        openShelf()
        text("批量管理").performClick()
        text("删除所选").assertIsNotEnabled()
        row(original).performClick()
        row(copy).performClick()
        text("删除所选").performClick()
        text("删除选中的 2 份文件？").assertExists()
        ui.onNodeWithText("2 处标记（含 1 条批注）", substring = true).assertExists()
        text("不删").performClick()
        row(original).assertIsOn()
        row(copy).assertIsOn()
        row(report).assertIsOff()
        ui.runOnIdle { assertEquals(0, deleted.size) }
        text("删除所选").performClick()
        text("删除").performClick()
        text("删除所选").assertIsNotEnabled()
        ui.runOnIdle {
            assertEquals(listOf(setOf(original.id, copy.id)), deleted)
            busy.value = false
            completed.value++
        }
        text("批量管理").assertExists()
    }

    @Test fun filteringAndSearchRestrictBackupAndPickerCancellationPreservesSelection() {
        openShelf()
        text("批量管理").performClick()
        row(copy).performClick()
        ui.onNodeWithContentDescription("筛选文件，当前 全部文件").performClick()
        text("有划线或批注").performClick()
        text("已选 0 份").assertExists()
        text("全选当前").performClick()
        text("已选 2 份").assertExists()
        text("搜索").performClick()
        ui.onNodeWithContentDescription("搜索文件名和标题").performTextInput("田野")
        text("已选 1 份").assertExists()
        text("取消全选").performClick()
        text("全选当前").performClick()
        text("备份所选").performClick()
        text("备份所选").assertIsNotEnabled()
        ui.runOnIdle {
            assertEquals(listOf(setOf(original.id)), backedUp)
            busy.value = false
        }
        row(original).assertIsOn()
        text("备份所选").performClick()
        ui.runOnIdle {
            assertEquals(listOf(setOf(original.id), setOf(original.id)), backedUp)
            busy.value = false
            completed.value++
        }
        text("删除所选").assertDoesNotExist()
        text("批量管理").assertExists()
    }
}
