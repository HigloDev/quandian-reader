package app.quandian.ui.reader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.Pen
import app.quandian.ui.components.wash
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType

/**
 * 正在落笔的那一条墨。
 *
 * 它已经写进数据了（上层已经 `ink()`），只是还没被画成 span：这一段交给
 * [PendingInkLayer] 用 220ms 的宽度动画铺开，铺满后 [ProseView] 的 `pending`
 * 传 null，它就成了普通墨迹的 SpanStyle。
 *
 * 两段之间不留缝——铺满时的行框与 span 的底色是同一块矩形（同一份 TextLayoutResult）。
 */
@Immutable
data class PendingInk(
    val markId: String,
    val pen: Pen,
    val start: Int,
    val end: Int,
)

/**
 * 正文。
 *
 * 只做三件事：把 [Block] 画成 AnnotatedString、把坐标记进 [ProseState]、
 * 把长按拖动翻译成一次 [DocSelection]。文本永远只是 `block.plain`。
 *
 * 选区不用 `SelectionContainer`，理由写在 [ProseState] 的类注释里。
 *
 * @param pending 正在落笔的墨（走动画）；为 null 时全部墨迹都由 SpanStyle 画。
 * @param selection 当前选区，选中部分用 paper.ruleSoft 衬出来，不抢墨的颜色。
 */
@Composable
fun ProseView(
    blocks: List<Block>,
    plainText: String,
    marks: List<InkedMark>,
    fontSize: Int,
    lineHeight: Int,
    state: ProseState,
    modifier: Modifier = Modifier,
    pending: PendingInk? = null,
    selection: DocSelection? = null,
    searchMatch: DocSelection? = null,
    contentLabel: String = "正文",
    originalPath: String? = null,
    onOpenNote: (String) -> Unit = {},
    /** 当前展开的批注 id。默认空：阅读页默认只有高亮和小气泡。 */
    expandedNotes: Set<String> = emptySet(),
    onToggleNote: (String) -> Unit = {},
    onToggleBlockNotes: ((List<String>) -> Unit)? = null,
    splitAfter: Int? = null,
    reviewEditor: (@Composable () -> Unit)? = null,
) {
    LaunchedEffect(blocks) { state.bind(blocks) }

    // 墨按块分桶：每个块只拿到「与自己相交的那几条」。
    // 之前是每个块都遍历整份 marks（600 块 × 60 墨 = 36,000 次求交/每次落笔），
    // 现在是 O(块 + 墨)。分桶结果随 (blocks, marks) 缓存，落笔时只重建受影响的块。
    val byBlock: Map<Int, List<InkedMark>> = remember(blocks, plainText, marks) {
        if (marks.isEmpty() || plainText.isEmpty()) emptyMap()
        else {
            val map = HashMap<Int, MutableList<InkedMark>>()
            marks.forEach { inked ->
                val r = inked.resolved ?: return@forEach
                var i = ProseState.indexIn(blocks, r.start)
                if (i == null) return@forEach
                while (i < blocks.size && blocks[i].startInDoc < r.end) {
                    map.getOrPut(i) { ArrayList(2) }.add(inked)
                    i++
                }
            }
            map
        }
    }

    // 版心靠**父容器**约束，不在这里 widthIn：fillMaxWidth 会把 min 宽度也钉死，
    // 之后的 widthIn 只能改 max，宽屏上就压不下来。
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("prose")
            .onGloballyPositioned { state.attachContent(it) }
            .semantics { contentDescription = "$contentLabel，共 ${blocks.size} 段" }
            .pointerInput(blocks, reviewEditor == null) {
                if (reviewEditor != null) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset -> state.beginSelection(offset) },
                    onDrag = { change, _ ->
                        change.consume()
                        state.extendSelection(change.position)
                    },
                    onDragEnd = { },
                    onDragCancel = { },
                )
            },
    ) {
        if (splitAfter == -1) reviewEditor?.invoke()
        blocks.forEachIndexed { index, block ->
            BlockView(
                index = index,
                block = block,
                plainText = plainText,
                marks = byBlock[index].orEmpty(),
                fontSize = fontSize,
                lineHeight = lineHeight,
                state = state,
                pending = pending,
                selection = selection,
                searchMatch = searchMatch,
                originalPath = originalPath,
                onOpenNote = onOpenNote,
                expandedNotes = expandedNotes,
                onToggleNote = onToggleNote,
                onToggleBlockNotes = onToggleBlockNotes,
            )
            if (splitAfter == index) reviewEditor?.invoke()
        }
    }
}

@Composable
private fun BlockView(
    index: Int,
    block: Block,
    plainText: String,
    marks: List<InkedMark>,
    fontSize: Int,
    lineHeight: Int,
    state: ProseState,
    pending: PendingInk?,
    selection: DocSelection?,
    searchMatch: DocSelection?,
    originalPath: String?,
    onOpenNote: (String) -> Unit,
    expandedNotes: Set<String>,
    onToggleNote: (String) -> Unit,
    onToggleBlockNotes: ((List<String>) -> Unit)?,
) {
    val paper = LocalPaper.current
    val tapNote = if (onToggleBlockNotes != null) onToggleNote else onOpenNote
    // 章与章之间那条细线：样稿 .chapter + .chapter { border-top }。
    // 只有真正的章标题（一级）才画，且第一章不画——文件的第一行标题上面
    // 不需要一条线来宣布「开始了」。
    val chapterRule = block.kind == BlockKind.HEADING && block.level <= 1 &&
        blocksBefore(first = index == 0)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = block.topGap().dp, bottom = block.bottomGap().dp)
            .onGloballyPositioned { state.attachBlock(index, it) },
    ) {
        if (chapterRule) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
            Spacer(Modifier.height(8.dp))
        }
        when (block.kind) {
            BlockKind.DIVIDER ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))

            BlockKind.CODE -> CodeBlock(
                index, block, plainText, marks, fontSize, lineHeight, state, pending, selection, searchMatch, tapNote,
            )

            BlockKind.QUOTE, BlockKind.CALLOUT -> {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(paper.rule),
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        val tag = block.calloutTitle ?: block.calloutKind?.let { calloutLabel(it) }
                        if (tag != null) {
                            BasicText(
                                text = tag,
                                style = TextStyle(
                                    color = paper.inkFaint,
                                    fontSize = ScaledType.micro.sp,
                                    fontFamily = Fonts.ui,
                                    letterSpacing = 1.sp,
                                ),
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                        }
                        TextRun(
                            index, block, plainText, marks, fontSize, lineHeight, state, pending, selection,
                            searchMatch = searchMatch, onTapMark = tapNote,
                        )
                    }
                }
            }

            BlockKind.IMAGE -> ImageBlock(block, originalPath)
            BlockKind.TABLE -> TableBlock(block)

            else -> {
                TextRun(
                    index = index,
                    block = block,
                    plainText = plainText,
                    marks = marks,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    state = state,
                    pending = pending,
                    selection = selection,
                    searchMatch = searchMatch,
                    onTapMark = tapNote,
                )
            }
        }
        if (marks.isNotEmpty() && onToggleBlockNotes != null) {
            NoteBubble(
                count = marks.size,
                expanded = marks.any { it.id in expandedNotes },
                onClick = { onToggleBlockNotes(marks.map { it.id }) },
            )
            marks.filter { it.id in expandedNotes }.forEach { inked ->
                InlineNoteCard(
                    penLabel = inked.mark.reviewScope?.let { it.label + "修改意见" } ?: inked.pen.label,
                    note = inked.mark.note,
                    onOpen = { onOpenNote(inked.id) },
                    onCollapse = { onToggleNote(inked.id) },
                )
            }
        }
    }
}

/** 章标题前的细线只在「不是文档第一块」时画。 */
private fun blocksBefore(first: Boolean): Boolean = !first

/**
 * 一段可划的文字。
 *
 * 图层顺序很关键：先声明 [PendingInkLayer]（画在字下面），再声明 [BasicText]。
 * 墨是纸的底色，永远不该盖住字。
 */
@Composable
private fun TextRun(
    index: Int,
    block: Block,
    plainText: String,
    marks: List<InkedMark>,
    fontSize: Int,
    lineHeight: Int,
    state: ProseState,
    pending: PendingInk?,
    selection: DocSelection?,
    searchMatch: DocSelection? = null,
    monospace: Boolean = false,
    onTapMark: ((String) -> Unit)? = null,
) {
    val paper = LocalPaper.current
    // 笔色必须从 PaperColors 取（深色下是另一组提亮值）。wash() 是 @Composable，
    // 不能进 remember 块，所以在外面先取好三支笔的色，再按 Pen 查。
    // 样稿的正文只有一种高亮：金琥珀底（--mark）。三支笔的语义留在
    // 墨条、页边卡片和「只看批注」里——正文不再用三种底色，否则一页上
    // 出现三种荧光笔，读起来是标记堆，不是书。
    val washColors = mapOf(Pen.JU to paper.mark, Pen.DIAN to paper.mark, Pen.SONG to paper.mark)
    val own = pending?.takeIf { it.start < block.endInDoc && it.end > block.startInDoc && it.markId.isNotEmpty() }
    val annotated: AnnotatedString = remember(block, marks, plainText, selection, searchMatch, own?.markId, paper) {
        buildBlockAnnotation(
            block = block,
            marks = marks,
            plainText = plainText,
            washes = { pen -> washColors.getValue(pen) },
            selection = selection,
            // 编辑中的选区与拖动手柄共享强调色，已保存标记仍使用原高亮。
            selectionWash = paper.focus.copy(alpha = 0.28f),
            pendingId = own?.markId,
            searchMatch = searchMatch,
            searchWash = paper.brand.copy(alpha = 0.24f),
        )
    }
    val microSize = ScaledType.micro
    val style = remember(block, fontSize, lineHeight, monospace, microSize, paper) {
        styleFor(block, fontSize, lineHeight, monospace, paper, microSize)
    }

    Box(Modifier.fillMaxWidth()) {
        if (own != null) {
            PendingInkLayer(block, index, state, own)
        }
        BasicText(
            text = annotated,
            style = style,
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { state.attachText(index, it) }
                .then(
                    // 点高亮 = 展开那条批注。命中判定走排版结果：
                    // 点到的字符落在哪条墨的区间里，就展开哪条。重复句也能各开各的。
                    if (selection != null || onTapMark != null && marks.isNotEmpty()) {
                        Modifier.pointerInput(block, marks, onTapMark) {
                            awaitEachGesture {
                                // Let the parent keep its long press, even over an existing annotation.
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                                if (up.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                                    (up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
                                if (state.hasSelection) {
                                    up.consume()
                                    state.clear()
                                    return@awaitEachGesture
                                }
                                val layout = state.layoutOf(index) ?: return@awaitEachGesture
                                val off = layout.getOffsetForPosition(up.position)
                                val abs = block.startInDoc + off
                                marks.firstOrNull { m ->
                                    val r = m.resolved ?: return@firstOrNull false
                                    abs >= r.start && abs < r.end
                                }?.let { up.consume(); onTapMark?.invoke(it.id) }
                            }
                        }
                    } else Modifier
                ),
            onTextLayout = { state.attachLayout(index, it) },
        )
    }
}

/**
 * 落笔：每行的底色从该行左端向右铺开，220ms，FastOutSlowInEasing。
 *
 * 全 App 两处授权动效之一（另一处是页边落座，晚 140ms）。
 * 从「已经可见的默认态」出发——墨一旦落下就在纸上，只是还没渗到右边。
 */
@Composable
private fun BoxScope.PendingInkLayer(
    block: Block,
    index: Int,
    state: ProseState,
    pending: PendingInk,
) {
    val color = pending.pen.wash()
    val progress = remember(pending.markId) { Animatable(0f) }
    val version = state.version
    LaunchedEffect(pending.markId) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(durationMillis = 220, easing = FastOutSlowInEasing))
    }
    Canvas(Modifier.matchParentSize()) {
        // 读一次版本号，保证排版结果就绪后再画
        @Suppress("UNUSED_EXPRESSION") version
        val rects = state.lineRectsIn(block, pending.start, pending.end)
        rects.forEach { r ->
            if (r.width <= 0f) return@forEach
            drawRect(
                color = color,
                topLeft = Offset(r.left, r.top),
                size = Size(r.width * progress.value, r.height),
            )
        }
    }
}

@Composable
private fun CodeBlock(
    index: Int,
    block: Block,
    plainText: String,
    marks: List<InkedMark>,
    fontSize: Int,
    lineHeight: Int,
    state: ProseState,
    pending: PendingInk?,
    selection: DocSelection?,
    searchMatch: DocSelection?,
    onTapMark: (String) -> Unit,
) {
    val paper = LocalPaper.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(paper.sunken, RoundedCornerShape(2.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        val lang = block.lang
        if (!lang.isNullOrBlank()) {
            BasicText(
                text = lang,
                style = TextStyle(color = paper.inkFaint, fontSize = ScaledType.micro.sp, fontFamily = Fonts.ui),
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        TextRun(index, block, plainText, marks, fontSize, lineHeight, state, pending, selection,
            searchMatch = searchMatch, monospace = true, onTapMark = onTapMark)
    }
}

@Composable
private fun ImageBlock(block: Block, originalPath: String?) {
    val paper = LocalPaper.current
    var loaded by remember(originalPath, block.href) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(originalPath, block.href) {
        val path = originalPath ?: return@LaunchedEffect
        val member = block.href ?: return@LaunchedEffect
        loaded = withContext(pictureDispatcher) { archivedPicture(path, member) }
    }
    val picture = loaded
    if (picture != null) {
        Image(
            bitmap = picture.asImageBitmap(),
            contentDescription = block.plain.ifBlank { "文档内嵌图片" },
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 410.dp),
        )
        return
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(120.dp)
            .background(paper.sunken),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = "图 · " + (block.href?.substringAfterLast('/') ?: block.plain.ifBlank { "未命名" }),
            style = TextStyle(color = paper.inkFaint, fontSize = ScaledType.micro.sp, fontFamily = Fonts.ui),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

private val pictureDispatcher = Dispatchers.IO.limitedParallelism(2)

private fun archivedPicture(path: String, member: String): Bitmap? {
    if (member.startsWith('/') || ':' in member || '\\' in member || member.split('/').any { it == ".." }) return null
    if (member.substringAfterLast('.').lowercase() !in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")) return null
    return runCatching {
        ZipFile(path).use { zip ->
            val entry = zip.getEntry(member) ?: return null
            if (entry.size !in 1..(10L * 1024 * 1024)) return null
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(entry).use { BitmapFactory.decodeStream(it, null, options) }
            if (options.outWidth <= 0 || options.outHeight <= 0) return null
            var sample = 1
            while (options.outWidth / sample > 1100 || options.outHeight / sample > 1100) sample *= 2
            zip.getInputStream(entry).use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }
    }.getOrNull()
}

@Composable
private fun TableBlock(block: Block) {
    val paper = LocalPaper.current
    val columns = block.rows.maxOfOrNull { it.size } ?: return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
      val tableWidth = maxOf(maxWidth, (columns * ScaledType.micro * 5).dp)
      Column(Modifier.horizontalScroll(rememberScrollState()).width(tableWidth)) {
        block.rows.forEachIndexed { i, row ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(if (i == 0) paper.sunken else Color.Transparent)
                    .padding(vertical = 7.dp, horizontal = 4.dp),
            ) {
                repeat(columns) { column ->
                    BasicText(
                        text = row.getOrNull(column).orEmpty(),
                        style = TextStyle(
                            color = if (i == 0) paper.ink else paper.inkSoft,
                            fontSize = ScaledType.micro.sp,
                            fontFamily = Fonts.ui,
                            fontWeight = if (i == 0) FontWeight.Medium else FontWeight.Normal,
                        ),
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                }
            }
            if (i == 0) Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
        }
      }
    }
}

internal fun calloutLabel(kind: String): String = when (kind.lowercase()) {
    "note", "info" -> "记"
    "tip", "hint" -> "诀"
    "important" -> "要"
    "warning", "caution" -> "警"
    "danger", "error" -> "危"
    "example" -> "例"
    "quote", "cite" -> "引"
    "todo" -> "办"
    "question" -> "问"
    else -> kind.take(2)
}

private fun styleFor(block: Block, reading: Int, lineHeight: Int, monospace: Boolean, paper: app.quandian.ui.theme.PaperColors, micro: Int): TextStyle {
    if (monospace) {
        return TextStyle(
            color = paper.ink,
            fontSize = (reading - 3).sp,
            lineHeight = (lineHeight - 3).sp,
            fontFamily = FontFamily.Monospace,
        )
    }
    return when (block.kind) {
        BlockKind.HEADING -> {
            // 样稿：.reader-document h3 { 1.35em; 760; 1.32; -.024em }
            // 逐级收一点，但都不降到正文以下——标题是用来跳读的锚点。
            val (ratio, weight) = when (block.level) {
                1 -> 1.35f to FontWeight.Bold
                2 -> 1.18f to FontWeight.SemiBold
                else -> 1.05f to FontWeight.SemiBold
            }
            val size = (reading * ratio).toInt()
            TextStyle(
                color = paper.ink,
                fontSize = size.sp,
                lineHeight = (size * 1.32f).sp,
                fontFamily = Fonts.ui,
                fontWeight = weight,
                letterSpacing = (-0.024f * size).sp,
            )
        }
        BlockKind.FIGCAPTION -> TextStyle(
            color = paper.inkFaint,
            fontSize = micro.sp,
            lineHeight = (micro * 1.42f).toInt().sp,
            fontFamily = Fonts.ui,
        )
        else -> TextStyle(
            color = paper.ink,
            fontSize = reading.sp,
            lineHeight = lineHeight.sp,
            fontFamily = Fonts.reading,
        )
    }
}
