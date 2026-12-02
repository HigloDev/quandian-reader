package app.quandian.ui.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.BlockKind
import app.quandian.core.search.Searcher
import app.quandian.ui.components.ChoiceRow
import app.quandian.ui.components.SheetFrame
import app.quandian.ui.components.SheetGroup
import app.quandian.ui.components.SheetInput
import app.quandian.ui.components.SheetLabel
import app.quandian.ui.components.SheetPrimary
import app.quandian.ui.components.TextAction
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.TextScale
import app.quandian.ui.theme.scaledTouch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun TocSheet(
    structure: app.quandian.core.reading.ArticleStructure,
    onJump: (Int) -> Unit,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    state: androidx.compose.foundation.lazy.LazyListState,
) {
    val entries = structure.outline
    SheetFrame(title = "目录", onDismiss = onDismiss) {
        if (entries.isEmpty()) SheetLabel("这份文件没有可提取的文字。")
        else {
            SheetLabel(if (structure.paragraphIndex) "按正文生成段落索引" else "从全文提取了 ${entries.size} 个标题")
            Row {
                TextAction("复制目录", onCopy, emphasis = true)
                TextAction("另存目录", onSave)
            }
            val limit = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.55f).dp
            androidx.compose.foundation.lazy.LazyColumn(state = state, modifier = Modifier.heightIn(max = limit)) {
                items(entries.size, key = { entries[it].offset }) { index ->
                    val ch = entries[index]
                    Text(
                        text = ch.title,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { onJump(ch.offset) }
                            .heightIn(min = scaledTouch.dp)
                            .padding(start = (4 + (ch.level - 1) * 12).dp, end = 4.dp, top = 10.dp, bottom = 8.dp),
                        color = LocalPaper.current.ink, fontSize = ScaledType.small.sp, fontFamily = Fonts.reading,
                    )
                }
            }
        }
    }
}

/** 本文里的一处命中。 */
internal data class FindHit(val offset: Int, val end: Int, val before: String, val match: String, val after: String)

internal const val MAX_FIND_HITS = 200

@Composable
internal fun rememberFindHits(text: String, query: String): List<FindHit>? {
    var hits by remember(text, query) { mutableStateOf<List<FindHit>?>(null) }
    LaunchedEffect(text, query) {
        if (query.isBlank()) {
            hits = emptyList()
        } else {
            delay(160)
            hits = withContext(Dispatchers.Default) { findIn(text, query) }
        }
    }
    return hits
}

/**
 * 查找。
 *
 * 只在**本文**里找。全库检索是书架那条路，两件事不能混：用户在这里按查找，
 * 要的是「这一页里还有没有」，不是「别的文件里有没有」。
 *
 * 重复词全部列出，每条带着自己的偏移，点了跳到那一处，不会一直跳第一处。
 */
@Composable
internal fun FindSheet(
    query: String,
    onQuery: (String) -> Unit,
    hits: List<FindHit>?,
    onJump: (Int, FindHit) -> Unit,
    onDismiss: () -> Unit,
) {
    val paper = LocalPaper.current

    SheetFrame(title = "查找", onDismiss = onDismiss) {
        SheetInput(
            value = query,
            onValueChange = onQuery,
            placeholder = "在这份文件里找",
            onSubmit = { hits?.firstOrNull()?.let { onJump(0, it) } },
        )
        Spacer(Modifier.height(8.dp))
        SheetLabel(
            when {
                query.isBlank() -> "在当前文件的正文中查找。"
                hits == null -> "正在查找…"
                hits.isEmpty() -> "没有找到「$query」。"
                hits.size > MAX_FIND_HITS -> "显示前 $MAX_FIND_HITS 处命中"
                else -> "${hits.size} 处命中"
            }
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.heightIn(max = 340.dp)) {
          itemsIndexed(hits.orEmpty().take(MAX_FIND_HITS), key = { _, hit -> hit.offset }) { i, h ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = scaledTouch.dp)
                    .clickable(
                        onClickLabel = "跳到第 ${i + 1} 处",
                        role = Role.Button,
                        onClick = { onJump(i, h) },
                    )
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            ) {
                Text(
                    text = "…${h.before}【${h.match}】${h.after}…",
                    color = paper.inkSoft,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.reading,
                    lineHeight = (ScaledType.micro * 1.6f).sp,
                )
            }
          }
        }
        Spacer(Modifier.height(6.dp))
    }
}

private fun findIn(text: String, query: String): List<FindHit> {
    val pattern = Searcher.textPattern(query) ?: return emptyList()
    return pattern.findAll(text).take(MAX_FIND_HITS + 1).map { result ->
        val start = result.range.first
        val end = result.range.last + 1
        FindHit(
            offset = start,
            end = end,
            before = text.substring((start - 12).coerceAtLeast(0), start).replace('\n', ' '),
            match = result.value.replace('\n', ' '),
            after = text.substring(end, (end + 12).coerceAtMost(text.length)).replace('\n', ' '),
        )
    }.toList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoreSheet(
    settings: UiSettings,
    showLayout: Boolean,
    mode: ReaderMode,
    onChangeSettings: (UiSettings) -> Unit,
    onModeChange: (ReaderMode) -> Unit,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
    onHandoff: () -> Unit,
    onReadNovel: (() -> Unit)? = null,
) {
    val paper = LocalPaper.current
    SheetFrame(title = "阅读选项", onDismiss = onDismiss) {
        onReadNovel?.let { TextAction("小说模式", it, emphasis = true) }
        if (showLayout) {
            SheetGroup("当前文件版式")
            ChoiceRow(
                "手机版式",
                "按屏幕宽度排版，可划线和写批注",
                mode == ReaderMode.STATIC,
            ) { onModeChange(ReaderMode.STATIC) }
            ChoiceRow(
                "原稿版式",
                "保留网页的排版与图表",
                mode != ReaderMode.STATIC,
            ) {
                onModeChange(if (settings.readerMode == ReaderMode.SEALED) ReaderMode.SEALED else ReaderMode.LIVE)
            }
        }

        SheetGroup("应用字号")
        SheetLabel("同时调整应用界面和文档正文。")
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = 5,
        ) {
            TextScale.entries.forEach { scale ->
                val selected = scale == settings.textScale
                Box(
                    modifier = Modifier
                        .sizeIn(minWidth = scaledTouch.dp, minHeight = scaledTouch.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (selected) paper.amberSoft else paper.raised)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            onChangeSettings(settings.copy(textScale = scale))
                        }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = scale.label,
                        color = if (selected) paper.amberInk else paper.inkSoft,
                        fontSize = ScaledType.micro.sp,
                        fontFamily = Fonts.ui,
                    )
                }
            }
        }

        SheetGroup("本篇批注")
        SheetPrimary("导出这份文件的批注", onClick = onExport)
        TextAction("交给 AI", onHandoff)
    }
}
