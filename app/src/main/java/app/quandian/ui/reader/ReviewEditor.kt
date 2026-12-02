package app.quandian.ui.reader

import androidx.compose.animation.*
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.ReviewChange
import app.quandian.core.model.ReviewScope
import app.quandian.ui.components.*
import app.quandian.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal data class ReviewDraft(
    val scope: ReviewScope,
    val start: Int,
    val end: Int,
    val cut: Int,
    val id: String,
    val editing: Boolean = false,
    val text: String = "",
    val step: Int = -1,
) : java.io.Serializable {
    fun change() = ReviewChange(id, scope, start, end, text.trim(), editing)
}

/** Split only the displayed block. Every fragment keeps its original document offsets and inline styles. */
internal data class ReviewLayout(val blocks: List<Block>, val after: Int) {
    companion object {
        fun at(source: List<Block>, cut: Int): ReviewLayout {
            val index = ProseState.indexIn(source, cut - 1) ?: return ReviewLayout(source, -1)
            val block = source[index]
            if (cut <= block.startInDoc) return ReviewLayout(source, index - 1)
            if (cut >= block.endInDoc || block.kind !in setOf(BlockKind.PARAGRAPH, BlockKind.QUOTE, BlockKind.FIGCAPTION))
                return ReviewLayout(source, index)
            fun part(start: Int, end: Int) = block.copy(
                plain = block.plain.substring(start, end), startInDoc = block.startInDoc + start,
                spans = block.spans.mapNotNull { span ->
                    val left = maxOf(span.start, start)
                    val right = minOf(span.end, end)
                    if (left >= right) null else span.copy(start = left - start, end = right - start)
                },
            )
            val offset = cut - block.startInDoc
            return ReviewLayout(source.toMutableList().apply {
                set(index, part(0, offset))
                add(index + 1, part(offset, block.plain.length))
            }, index)
        }
    }
}

@Composable
internal fun ReviewTools(onScope: (ReviewScope) -> Unit, onSteps: () -> Unit, onOutline: () -> Unit,
                         hasParagraphs: Boolean, onClose: () -> Unit) {
    SheetFrame("文章批改", onDismiss = onClose) {
        TextAction("提取全文目录", onOutline)
        Rule()
        TextAction("逐段批改", onSteps, enabled = hasParagraphs, emphasis = true)
        for (scope in listOf(ReviewScope.ARTICLE, ReviewScope.OPENING, ReviewScope.ENDING)) {
            TextAction(scope.label + "意见", { onScope(scope) })
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewEditor(
    draft: ReviewDraft, quote: String, count: Int, busy: Boolean, error: String?,
    state: ProseState, scroll: ScrollState, viewportHeight: Int,
    onText: (String) -> Unit, onSave: () -> Unit, onCancel: () -> Unit,
    onStep: (Int) -> Unit, onErase: (() -> Unit)?,
) {
    val paper = LocalPaper.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val reduced = rememberReducedMotion()
    val appearance = remember { MutableTransitionState(reduced).apply { targetState = true } }
    var position by remember { mutableStateOf<LayoutCoordinates?>(null) }
    AnimatedVisibility(visibleState = appearance, enter = expandVertically(tween(160), Alignment.CenterVertically) + fadeIn(tween(120))) {
        Column(Modifier.fillMaxWidth().onGloballyPositioned { position = it }.testTag("review-gap")
            .background(paper.noteFill)) {
            Rule()
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(if (draft.step >= 0) "逐段批改 · 第 ${draft.step + 1} / $count 段" else draft.scope.label + "修改意见",
                    color = paper.modeInk, fontSize = ScaledType.small.sp, fontFamily = Fonts.ui)
                if (quote.isNotBlank()) {
                    Text("引用原文", color = paper.modeInk, fontFamily = Fonts.ui, fontSize = scaledSp(12))
                    Text(quote.take(400), color = paper.inkSoft, fontFamily = Fonts.reading,
                        fontSize = ScaledType.micro.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                PaperField(draft.text, onText, "写下修改意见", minLines = 2, maxLines = 4, imeAction = ImeAction.None,
                    fieldModifier = Modifier.focusRequester(focus), readOnly = busy)
                error?.let { Text(it, color = paper.ju, fontSize = ScaledType.small.sp) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextAction("保存意见", onSave, enabled = !busy && draft.text.isNotBlank(), emphasis = true)
                    if (draft.step >= 0) {
                        if (draft.step > 0) TextAction("上一段", { onStep(-1) }, enabled = !busy)
                        if (draft.step + 1 < count)
                            TextAction(if (draft.text.isBlank()) "跳过此段" else "保存并下一段", { onStep(1) }, enabled = !busy)
                    }
                    TextAction("取消", onCancel, enabled = !busy)
                    onErase?.let { TextAction("删除意见", it, enabled = !busy, destructive = true) }
                }
            }
            Rule()
        }
        LaunchedEffect(draft.id) {
            focus.requestFocus()
            keyboard?.show()
        }
    }
    LaunchedEffect(draft.id, viewportHeight, appearance.isIdle) {
        if (!appearance.isIdle || viewportHeight <= 0) return@LaunchedEffect
        delay(40)
        val panel = position?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val top = state.topInScroll(panel) ?: return@LaunchedEffect
        val inset = ((viewportHeight - panel.size.height) / 2).coerceAtLeast(0)
        scroll.scrollTo((top - inset).roundToInt().coerceAtLeast(0))
    }
}
