package app.quandian.ui.shelf

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.stringResource
import app.quandian.R
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.DocKind
import app.quandian.data.db.normalizedShelfGroup
import app.quandian.ui.components.BrandSign
import app.quandian.ui.components.ChoiceRow
import app.quandian.ui.components.EmptyState
import app.quandian.ui.components.IconAction
import app.quandian.ui.components.Label
import app.quandian.ui.components.PaperField
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.Rule
import app.quandian.ui.components.RuleSoft
import app.quandian.ui.components.Seal
import app.quandian.ui.components.SegmentRow
import app.quandian.ui.components.SkeletonLines
import app.quandian.ui.components.TextAction
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.theme.DarkPaper
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.Metrics
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledSp
import app.quandian.ui.theme.scaledTouch
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import app.quandian.ui.reader.rememberReducedMotion

enum class ShelfFilter(val label: String) {
    ALL("全部文件"),
    INKED("有划线或批注"),
    DOC("文档与电子书"),
    HTML("HTML"),
    BUNDLE("网页包"),
    PDF("PDF"),
    SHEET("表格"),
    SLIDES("幻灯片"),
    BOOK("电子书"),
}

/** 续读、批注和整个文件库使用同一书架。 */
@Composable
fun ShelfScreen(
    docs: List<ShelfDoc>,
    loading: Boolean,
    onOpen: (String) -> Unit,
    onSearch: (String) -> Unit,
    onSettings: () -> Unit,
    onImport: () -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** 「最近批注」：打开这份文件并**直接落到那条批注**，不是只打开文件。 */
    onOpenNote: (docId: String, markId: String) -> Unit = { _, _ -> },
    onMyNotes: (() -> Unit)? = null,
    onDeleteSelected: ((Set<String>) -> Unit)? = null,
    onBackupSelected: ((Set<String>) -> Unit)? = null,
    batchBusy: Boolean = false,
    batchCompleted: Int = 0,
    onGroupSelected: ((Set<String>, String) -> Unit)? = null,
) {
    val paper = LocalPaper.current
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(ShelfFilter.ALL) }
    // null shows the entire shelf; an empty string selects only manuscripts without a group.
    var groupFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var filterByGroup by rememberSaveable { mutableStateOf(false) }
    var choosingGroup by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    var lastCompletion by rememberSaveable { mutableIntStateOf(batchCompleted) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val shelfGrid = rememberLazyGridState()
    val searchGrid = rememberLazyGridState()
    val grid = if (searching) searchGrid else shelfGrid
    val focusManager = LocalFocusManager.current

    val updateQuery: (String) -> Unit = { next ->
        query = next
        searchGrid.requestScrollToItem(0)
    }
    val exitSearch: () -> Unit = {
        searching = false
        showFilters = false
        updateQuery("")
    }

    val groups = remember(docs) { docs.map { it.shelfGroup }.filter { it.isNotBlank() }.distinct().sorted() }
    val shown = remember(docs, query, filter, groupFilter) {
        val q = query.trim().lowercase()
        docs
            .filter { groupFilter == null || it.shelfGroup == groupFilter }
            .filter { d ->
                when (filter) {
                    ShelfFilter.ALL -> true
                    ShelfFilter.INKED -> d.inkCount > 0
                    ShelfFilter.DOC -> d.kind != DocKind.HTML && d.kind != DocKind.ZIP
                    ShelfFilter.HTML -> d.kind == DocKind.HTML
                    ShelfFilter.BUNDLE -> d.kind == DocKind.ZIP
                    ShelfFilter.PDF -> d.kind == DocKind.PDF
                    ShelfFilter.SHEET -> d.kind == DocKind.XLSX || d.kind == DocKind.CSV
                    ShelfFilter.SLIDES -> d.kind == DocKind.PPTX
                    ShelfFilter.BOOK -> d.kind == DocKind.EPUB || d.kind == DocKind.EPUB_LAYOUT
                }
            }
            .filter { d ->
                q.isEmpty() || d.title.lowercase().contains(q) || d.name.lowercase().contains(q)
            }
    }
    val visibleIds = remember(shown) { shown.mapTo(linkedSetOf()) { it.id } }
    val selected = remember(selection, visibleIds) { selection.intersect(visibleIds) }
    val finishManaging: () -> Unit = {
        confirmingDelete = false
        choosingGroup = false
        managing = false
        selection = arrayListOf()
        showFilters = false
    }
    val beginManaging: (String?) -> Unit = { id ->
        focusManager.clearFocus()
        managing = true
        showFilters = false
        selection = if (id == null) arrayListOf() else arrayListOf(id)
    }
    LaunchedEffect(selected, loading, visibleIds) {
        if (!loading && selection.size != selected.size) {
            selection = ArrayList(selected)
            confirmingDelete = false
            choosingGroup = false
        }
    }
    LaunchedEffect(batchCompleted) {
        if (lastCompletion != batchCompleted) {
            if (batchCompleted != 0) finishManaging()
            lastCompletion = batchCompleted
        }
    }
    androidx.activity.compose.BackHandler(enabled = managing || searching) {
        when {
            batchBusy -> Unit
            managing -> finishManaging()
            else -> exitSearch()
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(paper.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .imePadding(),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (managing) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "已选 ${selected.size} 份", Modifier.weight(1f),
                        color = paper.ink, fontSize = scaledSp(17), fontFamily = Fonts.ui,
                        fontWeight = FontWeight.Bold,
                    )
                    val allSelected = selected.isNotEmpty() && selected.size == visibleIds.size
                    TextAction(
                        if (allSelected) "取消全选" else "全选当前",
                        { selection = if (allSelected) arrayListOf() else ArrayList(visibleIds) },
                        enabled = visibleIds.isNotEmpty() && !batchBusy,
                    )
                    TextAction("完成", finishManaging, enabled = !batchBusy, emphasis = true)
                }
            }
            if (searching) {
                ShelfSearchRow(
                    value = query,
                    onValueChange = updateQuery,
                    onCancel = exitSearch,
                    onFullText = if (managing) null else ({ onSearch(query) }),
                    enabled = !batchBusy,
                )
            } else if (!managing) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandSign(size = 34.dp)
                    Spacer(Modifier.width(4.dp))
                    // 产品名只有一处来源：@string/app_name。改名时这里跟着变，
                    // 不会出现「桌面叫圈点阅读、书架上还写着圈点」。
                    Text(
                        text = stringResource(R.string.app_name),
                        modifier = Modifier.weight(1f),
                        color = paper.brand,
                        fontSize = 24.sp,
                        fontFamily = Fonts.ui,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.032f * 24).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (docs.isNotEmpty()) TextAction("批量管理", { beginManaging(null) }, emphasis = true)
                    IconAction(Icons.Filled.Settings, "设置", onSettings)
                }
            }

            val dockSpace = if (searching || managing) 0.dp else DockHeight + ShelfMargin + DockGap
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val columns = when {
                    maxWidth < 480.dp -> 1
                    maxWidth < 840.dp -> 2
                    maxWidth < 1200.dp -> 3
                    else -> 4
                }

                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = grid,
                    contentPadding = PaddingValues(
                        start = ShelfMargin,
                        end = ShelfMargin,
                        bottom = ShelfMargin + dockSpace,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val resume = if (searching || managing || groupFilter != null || filter != ShelfFilter.ALL) null else docs.maxByOrNull { it.lastOpenedAt }
                        ?.takeIf { it.lastOpenedAt > 0L }
                    if (resume != null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            ResumeBlock(
                                doc = resume,
                                onOpen = { onOpen(resume.id) },
                                onOpenNote = { markId -> onOpenNote(resume.id, markId) },
                            )
                        }
                    }

                    if (onMyNotes != null && !searching && !managing) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(
                                    role = Role.Button, onClick = onMyNotes,
                                ).padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "我的批注",
                                    Modifier.weight(1f),
                                    color = paper.ink,
                                    fontFamily = Fonts.ui,
                                    fontSize = ScaledType.body.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Chevron()
                            }
                        }
                    }

                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SectionLine(
                            title = if (managing) "当前 ${shown.size} 份" else if (query.isBlank()) "文件" else "匹配文件",
                            filter = filter,
                            group = groupFilter,
                            onFilter = { showFilters = !showFilters },
                            expanded = showFilters,
                            enabled = !batchBusy,
                            onManage = if (searching && !managing && shown.isNotEmpty()) ({ beginManaging(null) }) else null,
                            onSearch = if (managing && !searching) ({
                                searching = true
                                showFilters = false
                            }) else null,
                        )
                    }

                    if (showFilters && !batchBusy) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            SegmentRow(
                                options = listOf(false to "文件类型", true to "书架分组"),
                                selected = filterByGroup, onSelect = { filterByGroup = it },
                                label = "筛选条件",
                            )
                        }
                        if (filterByGroup) {
                            val choices = listOf(null, "") + groups
                            items(choices.size, span = { GridItemSpan(maxLineSpan) }) { index ->
                                val group = choices[index]
                                ChoiceRow(groupFilterLabel(group), null, group == groupFilter) {
                                    groupFilter = group
                                    showFilters = false
                                }
                            }
                        } else {
                            items(ShelfFilter.entries.size, span = { GridItemSpan(maxLineSpan) }) { index ->
                                val format = ShelfFilter.entries[index]
                                ChoiceRow(format.label, null, format == filter) {
                                    filter = format
                                    showFilters = false
                                }
                            }
                        }
                    }

                    if (loading && docs.isEmpty()) {
                        items(4) {
                            Box(Modifier.height(64.dp).fillMaxWidth()) {
                                SkeletonLines(2, Modifier.padding(vertical = 8.dp))
                            }
                        }
                    } else if (shown.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(Modifier.fillMaxWidth().padding(top = 22.dp, bottom = 8.dp)) {
                                Text(
                                    text = if (docs.isEmpty()) "架子上还没有文件。" else "没有匹配的文件。",
                                    color = paper.inkFaint,
                                    fontSize = scaledSp(13),
                                    fontFamily = Fonts.ui,
                                )
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = when {
                                        docs.isEmpty() && searching -> "取消搜索后，点加号打开文件。"
                                        docs.isEmpty() -> "点右下角的加号，或者在微信、文件管理器里选「用其他应用打开」。"
                                        query.isBlank() -> "试试更换筛选条件。"
                                        else -> "试试其他关键词或更换筛选条件。"
                                    },
                                    color = paper.inkFaint,
                                    fontSize = scaledSp(12),
                                    fontFamily = Fonts.ui,
                                    lineHeight = (ScaledType.micro * 1.6f).sp,
                                )
                                if (docs.isEmpty() && !searching && !managing) {
                                    TextAction("打开文件", onImport, emphasis = true)
                                }
                                if (docs.isNotEmpty() && (groupFilter != null || filter != ShelfFilter.ALL || query.isNotBlank())) {
                                    TextAction("查看全部文件", {
                                        groupFilter = null
                                        filter = ShelfFilter.ALL
                                        exitSearch()
                                    }, enabled = !batchBusy, emphasis = true)
                                }
                            }
                        }
                    } else {
                        items(shown, key = { it.id }) { doc ->
                            val checked = doc.id in selected
                            FileRowBody(
                                doc = doc,
                                meta = fileMeta(doc),
                                selected = if (managing) checked else null,
                                enabled = !batchBusy,
                                onClick = {
                                    if (!managing) onOpen(doc.id)
                                    else selection = ArrayList(
                                        if (doc.id in selection) selection - doc.id else selection + doc.id,
                                    )
                                },
                                onClickLabel = if (!managing) "打开 ${doc.title}" else if (checked) "取消选择" else "选择",
                                onLongClick = if (managing) null else ({ beginManaging(doc.id) }),
                                showRule = true,
                            )
                        }
                    }
                }
            }
            if (managing) {
                Rule()
                Row(Modifier.fillMaxWidth().background(paper.raised).padding(horizontal = 8.dp, vertical = 4.dp)) {
                    if (onGroupSelected != null) {
                        TextAction("移入分组", { choosingGroup = true; showFilters = false }, Modifier.weight(1f),
                            enabled = selected.isNotEmpty() && !batchBusy, emphasis = true)
                    }
                    if (onBackupSelected != null) {
                        TextAction("备份所选", { onBackupSelected(selected) }, Modifier.weight(1f),
                            enabled = selected.isNotEmpty() && !batchBusy, emphasis = true)
                    }
                    TextAction("删除所选", { confirmingDelete = true; showFilters = false }, Modifier.weight(1f),
                        enabled = selected.isNotEmpty() && !batchBusy, destructive = true)
                }
                if (batchBusy) {
                    androidx.compose.material3.LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "正在处理所选文件" },
                        color = paper.focus,
                        trackColor = paper.ruleSoft,
                    )
                }
            }
        }

        // ── 右下角共用底座 ──────────────────────────────────
        // 两个圆钮共用一层 2dp 边的竖置底座和一层阴影（改稿 .b）。
        // 滑动/惯性时只让**底座和阴影**淡到一半，符号与触控照常——
        // 所以底座背景与两个圆是两层，不能把 alpha 加在整块上。
        if (!searching && !managing) {
            ShelfDock(
                scrolling = grid.isScrollInProgress,
                onSearch = {
                    showFilters = false
                    searching = true
                },
                onImport = onImport,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }

        if (confirmingDelete && !batchBusy && selected.isNotEmpty()) {
            val doomed = shown.filter { it.id in selected }
            val marks = doomed.sumOf { it.inkCount }
            val notes = doomed.sumOf { it.noteCount }
            ConfirmSheet(
                title = "删除选中的 ${doomed.size} 份文件？",
                body = "将删除圈点内的文件副本、阅读记录和 ${marks} 处标记（含 ${notes} 条批注）。删除后只能从备份恢复。",
                fileNames = doomed.map { it.name },
                confirm = "删除",
                onConfirm = {
                    confirmingDelete = false
                    if (onDeleteSelected != null) onDeleteSelected(selected)
                    else {
                        selected.forEach(onDelete)
                        finishManaging()
                    }
                },
                onDismiss = { confirmingDelete = false },
            )
        }
        if (choosingGroup && !batchBusy && selected.isNotEmpty() && onGroupSelected != null) {
            GroupDestinationDialog(selected.size, groups, onDismiss = { choosingGroup = false }) { target ->
                choosingGroup = false
                onGroupSelected(selected, target)
            }
        }
    }
}

private fun groupFilterLabel(name: String?): String = when (name) {
    null -> "全部分组"
    "" -> "未分组"
    else -> "分组 · $name"
}

@Composable
private fun GroupDestinationDialog(
    count: Int,
    groups: List<String>,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit,
) {
    val paper = LocalPaper.current
    val keyboard = LocalSoftwareKeyboardController.current
    var draft by rememberSaveable { mutableStateOf("") }
    var removing by rememberSaveable { mutableStateOf(false) }
    val target = remember(draft) {
        try { normalizedShelfGroup(draft) } catch (_: IllegalArgumentException) { null }
    }
    val canApply = removing || !target.isNullOrEmpty()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = paper.raised,
        title = { Text("为 $count 份文件分组", color = paper.ink, fontFamily = Fonts.ui, fontSize = scaledSp(19)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                item {
                    PaperField(
                        value = draft,
                        onValueChange = { draft = it; removing = false },
                        placeholder = "输入分组名称",
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                        onAction = { keyboard?.hide() },
                    )
                    if (target == null) Text("组名限 32 个字，须写在一行内。", color = paper.ju, fontSize = scaledSp(12))
                }
                item {
                    ChoiceRow("移出分组", null, removing) {
                        draft = ""
                        removing = true
                        keyboard?.hide()
                    }
                }
                items(groups) { group ->
                    ChoiceRow(groupFilterLabel(group), null, !removing && target == group) {
                        draft = group
                        removing = false
                        keyboard?.hide()
                    }
                }
            }
        },
        confirmButton = {
            TextAction("应用分组", { if (removing) onApply("") else target?.let(onApply) }, enabled = canApply, emphasis = true)
        },
        dismissButton = { TextAction("取消", onDismiss) },
    )
}

@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    fileNames: List<String> = emptyList(),
) {
    val paper = LocalPaper.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        containerColor = paper.raised,
        title = {
            Text(
                text = title,
                color = paper.ink,
                fontSize = ScaledType.lead.sp,
                fontFamily = Fonts.reading,
                fontWeight = FontWeight.SemiBold,
                lineHeight = (ScaledType.lead * 1.25f).sp,
            )
        },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Text(body, color = paper.inkSoft, fontSize = scaledSp(13), fontFamily = Fonts.ui,
                        lineHeight = (scaledSp(13).value * 1.55f).sp)
                }
                items(fileNames) { name ->
                    Text(name, color = paper.ink, fontSize = scaledSp(13), fontFamily = Fonts.ui)
                }
            }
        },
        confirmButton = { TextAction(confirm, onConfirm, destructive = true) },
        dismissButton = { TextAction("不删", onDismiss) },
    )
}

private fun DocKind.zh(): String = when (this) {
    DocKind.DOCX, DocKind.DOC -> "Word"
    DocKind.PDF -> "PDF"
    DocKind.PPTX -> "PowerPoint"
    DocKind.XLSX -> "Excel"
    DocKind.EPUB, DocKind.EPUB_LAYOUT -> "EPUB"
    DocKind.CSV -> "文本表格"
    DocKind.MARKDOWN -> "Markdown"
    DocKind.HTML -> "HTML"
    DocKind.TEXT -> "纯文本"
    DocKind.ZIP -> "网页包"
}

private fun sizeText(bytes: Long): String = when {
    bytes <= 0L -> "示例"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "${bytes / (1024 * 1024)} MB"
}



/**
 * 继续阅读。
 *
 * 样稿 `.resume`：上方一个 12px 的灰标签「继续阅读」，下面一行文件行（格式牌 + 标题 +
 * 位置），再下面一行「最近批注」——浅琥珀方片里放批注图标，后面跟着批注原文。
 *
 * 两行都可以点，各自去自己的地方：上面那行回到上次读到的位置，下面那行回到那条批注。
 * 没有阅读记录就不渲染整块——「继续阅读」这四个字只能在真读过之后出现。
 */
@Composable
private fun ResumeBlock(
    doc: ShelfDoc,
    onOpen: () -> Unit,
    onOpenNote: (String) -> Unit,
) {
    val paper = LocalPaper.current
    Column(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 10.dp)) {
        Text(
            text = "继续阅读",
            color = paper.inkFaint,
            fontSize = 12.sp,
            fontFamily = Fonts.ui,
            lineHeight = (scaledSp(12).value * 1.35f).sp,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        // 一行放完：左格式牌 + 标题 + 「Word · 二、值班调整」。
        // 副标题不写文件名——标题就是文件名，重复一遍只是占地方。
        FileRowBody(
            doc = doc,
            meta = "${doc.kind.zh()} · ${resumeWhere(doc)}",
            onClick = onOpen,
            onClickLabel = "接着读 ${doc.title}",
            showRule = false,
        )

        val note = doc.recentNote
        if (note != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(
                        onClickLabel = "回到最近那条批注",
                        role = Role.Button,
                        onClick = { onOpenNote(note.markId) },
                    )
                    .semantics { contentDescription = "最近批注：${note.text}" }
                    .padding(top = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(25.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(paper.amberSoft),
                    contentAlignment = Alignment.Center,
                ) {
                    androidx.compose.foundation.Canvas(Modifier.size((13 * scaledIcon).dp)) {
                        val s = size.minDimension / 13f
                        val w = 1.5f * s
                        val c = paper.amberInk
                        val cap = androidx.compose.ui.graphics.StrokeCap.Round
                        fun l(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
                            c,
                            androidx.compose.ui.geometry.Offset(x1 * s, y1 * s),
                            androidx.compose.ui.geometry.Offset(x2 * s, y2 * s),
                            strokeWidth = w, cap = cap,
                        )
                        l(2f, 2f, 11f, 2f); l(2f, 2f, 2f, 11f); l(11f, 2f, 11f, 11f); l(2f, 11f, 11f, 11f)
                        l(4.5f, 5.5f, 8.5f, 5.5f); l(4.5f, 8f, 7f, 8f)
                    }
                }
                Spacer(Modifier.width(7.dp))
                Text(
                    text = "最近批注",
                    color = paper.amberInk,
                    fontSize = 12.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = note.text,
                    color = paper.inkFaint,
                    fontSize = 12.sp,
                    fontFamily = Fonts.ui,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Chevron()
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
    }
}

@Composable
private fun SectionLine(
    title: String,
    filter: ShelfFilter,
    group: String?,
    expanded: Boolean,
    onFilter: () -> Unit,
    enabled: Boolean,
    onManage: (() -> Unit)?,
    onSearch: (() -> Unit)?,
) {
    val paper = LocalPaper.current
    val filtered = filter != ShelfFilter.ALL || group != null
    val filterInk = if (filtered) paper.focus else paper.inkFaint
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            color = paper.ink,
            fontSize = scaledSp(15),
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Bold,
        )
        if (onManage != null) TextAction("批量管理", onManage, emphasis = true)
        if (onSearch != null) TextAction("搜索", onSearch, enabled = enabled)
        Row(
            Modifier
                .heightIn(min = scaledTouch.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (filtered) paper.modeFill else Color.Transparent)
                .clickable(enabled = enabled, onClickLabel = "筛选文件", role = Role.Button, onClick = onFilter)
                .semantics {
                    contentDescription = "筛选文件，当前 ${filter.label}" +
                        if (group == null) "" else "，${groupFilterLabel(group)}"
                    stateDescription = if (expanded) "已展开" else "已收起"
                }
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 漏斗：一个倒三角 + 一条短颈
            androidx.compose.foundation.Canvas(Modifier.size((13 * scaledIcon).dp)) {
                val s = size.minDimension / 13f
                val w = 1.5f * s
                val c = filterInk
                val cap = androidx.compose.ui.graphics.StrokeCap.Round
                drawLine(c, androidx.compose.ui.geometry.Offset(1.5f * s, 2.5f * s), androidx.compose.ui.geometry.Offset(11.5f * s, 2.5f * s), strokeWidth = w, cap = cap)
                drawLine(c, androidx.compose.ui.geometry.Offset(1.5f * s, 2.5f * s), androidx.compose.ui.geometry.Offset(5.5f * s, 7.5f * s), strokeWidth = w, cap = cap)
                drawLine(c, androidx.compose.ui.geometry.Offset(11.5f * s, 2.5f * s), androidx.compose.ui.geometry.Offset(7.5f * s, 7.5f * s), strokeWidth = w, cap = cap)
                drawLine(c, androidx.compose.ui.geometry.Offset(6.5f * s, 7.5f * s), androidx.compose.ui.geometry.Offset(6.5f * s, 11f * s), strokeWidth = w, cap = cap)
            }
            Spacer(Modifier.width(5.dp))
            Text(
                text = when {
                    group != null && filter != ShelfFilter.ALL -> "筛选 · 2"
                    group != null -> group.ifEmpty { "未分组" }
                    filter == ShelfFilter.ALL -> "筛选"
                    else -> filter.label
                },
                color = filterInk,
                fontSize = 12.sp,
                fontFamily = Fonts.ui,
                modifier = Modifier.widthIn(max = 88.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FileRowBody(
    doc: ShelfDoc,
    meta: String,
    onClick: () -> Unit,
    onClickLabel: String,
    onLongClick: (() -> Unit)? = null,
    showRule: Boolean,
    selected: Boolean? = null,
    enabled: Boolean = true,
) {
    val paper = LocalPaper.current
    val detail = if (selected != null && doc.name != doc.title) "${doc.name} · $meta" else meta
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected == true) paper.modeFill else Color.Transparent)
            .combinedClickable(
                enabled = enabled,
                role = if (selected == null) Role.Button else Role.Checkbox,
                onClickLabel = onClickLabel,
                onLongClickLabel = if (onLongClick != null) "选择并管理" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                contentDescription = "${doc.title}，$detail" + if (doc.shelfGroup.isEmpty()) "" else "，分组 · ${doc.shelfGroup}"
                if (selected != null) toggleableState = ToggleableState(selected)
            }
            .padding(horizontal = 2.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FormatTile(doc.kind)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = doc.title,
                color = paper.ink,
                fontSize = scaledSp(14),
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                color = paper.inkFaint,
                fontSize = scaledSp(11),
                fontFamily = Fonts.ui,
                maxLines = if (selected == null) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (doc.shelfGroup.isNotEmpty()) {
                Text("分组 · ${doc.shelfGroup}", color = paper.focus, fontSize = scaledSp(12),
                    fontFamily = Fonts.ui, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        if (selected == null) Chevron() else {
            Checkbox(
                checked = selected, onCheckedChange = null, enabled = enabled,
                modifier = Modifier.padding(horizontal = 6.dp),
                colors = CheckboxDefaults.colors(checkedColor = paper.action, checkmarkColor = paper.actionInk, uncheckedColor = paper.inkFaint),
            )
        }
    }
    if (showRule) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
    }
}

/** 列表行尾部的小箭头。17dp 见方，颜色取最淡的一档。 */
@Composable
private fun Chevron() {
    val paper = LocalPaper.current
    Box(Modifier.size(17.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.size((11 * scaledIcon).dp)) {
            val s = size.minDimension / 11f
            val w = 1.6f * s
            val c = paper.inkFaint
            val cap = androidx.compose.ui.graphics.StrokeCap.Round
            drawLine(c, androidx.compose.ui.geometry.Offset(3f * s, 1.5f * s), androidx.compose.ui.geometry.Offset(8f * s, 5.5f * s), strokeWidth = w, cap = cap)
            drawLine(c, androidx.compose.ui.geometry.Offset(3f * s, 9.5f * s), androidx.compose.ui.geometry.Offset(8f * s, 5.5f * s), strokeWidth = w, cap = cap)
        }
    }
}

/**
 * 格式牌。
 *
 * 样稿 `.format-tile`：32×37、右上角切一刀（clip-path 72% / 24%）、圆角 5、
 * 每个格式一组自己的底与字色（docx 蓝、pdf 砖红、pptx 橙、xlsx 绿、md 紫灰）。
 * 颜色不是装饰，是**扫读时的第一层线索**——用户在书架上找的常常是「那份 PDF」。
 */
@Composable
private fun FormatTile(kind: DocKind) {
    val paper = LocalPaper.current
    val (bg, fg, tag) = when (kind) {
        DocKind.DOCX, DocKind.DOC -> Triple(Color(0xFFE5EBFB), Color(0xFF374E8B), "W")
        DocKind.PDF -> Triple(Color(0xFFF6E8E6), Color(0xFF8C413B), "PDF")
        DocKind.PPTX -> Triple(Color(0xFFF7EADF), Color(0xFF864726), "P")
        DocKind.XLSX, DocKind.CSV -> Triple(Color(0xFFE3EFE7), Color(0xFF38614A), "X")
        DocKind.MARKDOWN -> Triple(Color(0xFFEEEBF1), Color(0xFF53465D), "MD")
        DocKind.HTML -> Triple(Color(0xFFEEEBF1), Color(0xFF53465D), "</>")
        DocKind.EPUB, DocKind.EPUB_LAYOUT -> Triple(Color(0xFFF6E8E6), Color(0xFF8C413B), "EPUB")
        DocKind.TEXT -> Triple(Color(0xFFEEEBF1), Color(0xFF53465D), "T")
        DocKind.ZIP -> Triple(Color(0xFFE5EBFB), Color(0xFF374E8B), "ZIP")
    }
    val dark = paper == DarkPaper
    val tileGround = if (dark) lerp(paper.raised, fg, 0.38f) else bg
    val tileInk = if (dark) lerp(fg, paper.ink, 0.72f) else fg
    // 右上角切角：用一个斜切遮罩画出来。切掉的那一块是「格式牌」而不是「方块」的
    // 唯一区别，比加图标省地方，也比加边框安静。
    Box(
        Modifier
            .size(width = 32.dp, height = 37.dp)
            .clip(CutCornerShape(cut = 9.dp))
            .background(tileGround),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = tag,
            color = tileInk,
            fontSize = if (tag.length >= 3) 9.sp else 12.sp,
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/** 右上角切一刀的圆角矩形。 */
private class CutCornerShape(private val cut: androidx.compose.ui.unit.Dp) :
    androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        val c = with(density) { cut.toPx() }
        val r = with(density) { 5.dp.toPx() }
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(r, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)
            lineTo(size.width, size.height - r)
            arcTo(
                androidx.compose.ui.geometry.Rect(size.width - 2 * r, size.height - 2 * r, size.width, size.height),
                0f, 90f, false,
            )
            lineTo(r, size.height)
            arcTo(
                androidx.compose.ui.geometry.Rect(0f, size.height - 2 * r, 2 * r, size.height),
                90f, 90f, false,
            )
            lineTo(0f, r)
            arcTo(androidx.compose.ui.geometry.Rect(0f, 0f, 2 * r, 2 * r), 180f, 90f, false)
            close()
        }
        return androidx.compose.ui.graphics.Outline.Generic(path)
    }
}

/** 文件行的第二行：格式 + 体量 + 墨数。 */
private fun fileMeta(doc: ShelfDoc): String {
    val parts = mutableListOf(doc.kind.zh())
    if (doc.sizeBytes > 0L) parts += sizeText(doc.sizeBytes)
    if (doc.inkCount > 0) parts += "${doc.inkCount} 处标记"
    return parts.joinToString(" · ")
}

/**
 * 继续阅读那一行的位置描述：进度偏移落在哪一章。
 *
 * 章节名由 `progress.charOffset` 反查出来（见 DocumentRepository.chapterAt）。
 * 没有标题层级就退到「上次读到的位置」——不编段号，也不重复文件名。
 */
private fun resumeWhere(doc: ShelfDoc): String =
    doc.progressChapter?.takeIf { it.isNotBlank() } ?: "上次读到的位置"



// ── 右下角共用底座 ────────────────────────────────────────

/** 底座的宽高与内部尺寸。数字取自改稿 .b：2dp 边 + 两个 48dp 触控位。 */
private val DockWidth = 52.dp
private val DockHeight = 100.dp
private val DockRim = 2.dp
private val DockTouchSize = 48.dp
private val DockDisc = 40.dp

private val ShelfMargin = 16.dp
private val DockGap = 12.dp

/**
 * 右下角的共用底座。
 *
 * 竖置圆角容器：2dp 边、圆角按 29dp 收成胶囊、一层浅阴影（改稿 `.b`）。
 * 里面两个 48dp 触控位，各画一个 40dp 圆——**触控 48、可视 40**，
 * 这是「看得见的小、点得到的大」。
 *
 * 滑动与惯性期间（`isScrollInProgress`）只把**底座与阴影**淡到一半：
 * 手指在滑，工具不该整块消失，也不该跟正文争注意力。符号与命中区不动，
 * 所以淡下去的时候仍然能点。停稳后原样回来，过渡 160ms。
 * 关掉系统动画时不做过渡，直接切状态。
 */
@Composable
private fun ShelfDock(
    scrolling: Boolean,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paper = LocalPaper.current
    val reduceMotion = rememberReducedMotion()
    val baseAlpha by animateFloatAsState(
        targetValue = if (scrolling) 0.5f else 1f,
        animationSpec = if (reduceMotion) snap() else tween(durationMillis = 160),
        label = "dock-base",
    )
    Box(
        modifier.padding(end = ShelfMargin, bottom = ShelfMargin),
    ) {
        // 层一：底座与它唯一的阴影。只有这一层会淡。
        Box(
            Modifier
                .size(DockWidth, DockHeight)
                .graphicsLayer { alpha = baseAlpha }
                .shadow(elevation = 6.dp, shape = RoundedCornerShape(26.dp), clip = false)
                .clip(RoundedCornerShape(26.dp))
                .background(paper.raised),
        )
        // 层二：两个圆与符号。始终不透明，触控照常。
        Column(
            Modifier.size(DockWidth, DockHeight).padding(DockRim),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DockTap(
                label = "搜索文件名",
                discFill = paper.sunken,
                onClick = onSearch,
                glyph = { SearchGlyph(tint = paper.brand) },
            )
            DockTap(
                label = "打开文件",
                discFill = paper.action,
                onClick = onImport,
                glyph = { PlusGlyph(tint = paper.actionInk) },
            )
        }
    }
}

/** 一个 48dp 触控位，里面一个 40dp 的圆。 */
@Composable
private fun DockTap(
    label: String,
    discFill: Color,
    onClick: () -> Unit,
    glyph: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(DockTouchSize)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(DockDisc).clip(CircleShape).background(discFill),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(26.dp)) { glyph() }
        }
    }
}

/** 放大镜。线宽与其余图标一致。 */
@Composable
private fun SearchGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(26.dp)) {
        val s = size.minDimension / 20f
        val w = 1.8f * s
        drawCircle(
            tint,
            radius = 5.6f * s,
            center = androidx.compose.ui.geometry.Offset(8.4f * s, 8.4f * s),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w),
        )
        drawLine(
            tint,
            androidx.compose.ui.geometry.Offset(12.8f * s, 12.8f * s),
            androidx.compose.ui.geometry.Offset(17f * s, 17f * s),
            strokeWidth = w,
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

/** 加号。两条等长线，端点圆头。 */
@Composable
private fun PlusGlyph(tint: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(26.dp)) {
        val c = androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)
        val r = size.minDimension * 0.36f
        val w = 1.9f * size.minDimension / 20f
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(tint, androidx.compose.ui.geometry.Offset(c.x - r, c.y), androidx.compose.ui.geometry.Offset(c.x + r, c.y), strokeWidth = w, cap = cap)
        drawLine(tint, androidx.compose.ui.geometry.Offset(c.x, c.y - r), androidx.compose.ui.geometry.Offset(c.x, c.y + r), strokeWidth = w, cap = cap)
    }
}

/**
 * 搜索行。
 *
 * 只在点开放大镜之后出现，占据品牌行原来的高度。输入即时过滤文件名与标题，
 * 右侧「取消」是随时可达的退出动作；系统返回键同样退出（见 `BackHandler`）。
 *
 * 「全文」把现有的全库检索挂在次要位置：这里默认只按书名找，
 * 正文检索是另一条路，不该把这一屏变成两个搜索。
 */
@Composable
private fun ShelfSearchRow(
    value: String,
    onValueChange: (String) -> Unit,
    onCancel: () -> Unit,
    onFullText: (() -> Unit)?,
    enabled: Boolean,
) {
    val paper = LocalPaper.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // 一进入搜索态就把焦点给输入框并拉起键盘：点放大镜之后的下一步一定是打字。
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(paper.sunken)
                .border(BorderStroke(1.dp, paper.rule), RoundedCornerShape(9.dp))
                .padding(horizontal = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(16.dp)) { SearchGlyph(tint = paper.inkFaint) }
            Spacer(Modifier.width(9.dp))
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text(
                        text = "搜索文件名",
                        color = paper.inkFaint,
                        fontSize = scaledSp(16),
                        fontFamily = Fonts.ui,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                androidx.compose.foundation.text.BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = paper.ink,
                        fontSize = scaledSp(16),
                        fontFamily = Fonts.ui,
                    ),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(paper.amber),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onSearch = { keyboard?.hide() },
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .semantics { contentDescription = "搜索文件名和标题" },
                )
            }
            if (value.isNotEmpty()) {
                Box(
                    Modifier
                        .size(scaledTouch.dp)
                        .clickable(enabled = enabled, onClickLabel = "清空关键词", role = Role.Button) { onValueChange("") }
                        .semantics { contentDescription = "清空关键词" },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Text("×", color = paper.inkFaint, fontSize = scaledSp(17), fontFamily = Fonts.ui)
                }
            }
        }
        Spacer(Modifier.width(4.dp))
        // 全文检索：次要入口，放在取消左边，字号更小、颜色更淡。
        if (onFullText != null) Box(
            Modifier
                .heightIn(min = scaledTouch.dp)
                .clip(RoundedCornerShape(6.dp))
                .widthIn(min = 48.dp)
                .clickable(enabled = enabled, onClickLabel = "改搜全库", role = Role.Button, onClick = onFullText)
                .semantics { contentDescription = "改搜全库" }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("全库", color = paper.inkSoft, fontSize = scaledSp(12), fontFamily = Fonts.ui)
        }
        Box(
            Modifier
                .heightIn(min = scaledTouch.dp)
                .clip(RoundedCornerShape(6.dp))
                .widthIn(min = 48.dp)
                .clickable(enabled = enabled, onClickLabel = "取消搜索", role = Role.Button, onClick = onCancel)
                .semantics { contentDescription = "取消搜索" }
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "取消",
                color = paper.modeInk,
                fontSize = scaledSp(13),
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}
