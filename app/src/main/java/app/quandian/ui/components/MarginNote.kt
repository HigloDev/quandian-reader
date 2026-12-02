package app.quandian.ui.components

import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledTouch
import kotlin.math.roundToInt

/**
 * 页边上的一条。
 *
 * [anchorY] 是这条墨的锚点在**内容坐标**里的 y（px）。null 表示锚点没解析出来
 * （原文被改过）——那条墨不丢，沉到最底下并写明原因。这就是「待认领」。
 */
@Immutable
data class MarginItem(
    val mark: Mark,
    val anchorY: Float?,
    val pen: Pen,
    val quote: String,
    val note: String,
    /**
     * 锚点在正文里找不到（原文被改过）。
     *
     * 与 `anchorY == null` 不是一回事：`anchorY` 为 null 只说明「排版还没就绪」，
     * 那时候卡片照常按顺序排，不可以说「原文已改」——首帧误报一句假话，
     * 比晚 16ms 落座更糟。
     */
    val dangling: Boolean = false,
    val anchorOffset: Int? = mark.anchor.atChar.takeUnless { dangling },
)

/**
 * 页边批注栏（宽屏）。
 *
 * 它是一条**结构线**，不是留白：卡片按锚点所在行的 y 落座，正文滚到哪它跟到哪。
 * 两条墨挤在同一行附近时，后一条顺次下推 12dp——纸上的眉批本来就会挤。
 *
 * 唯一的「深度」是 1px 硬边（`raised` 底 + `rule` 边），没有阴影。
 */
@Composable
fun MarginColumn(
    items: List<MarginItem>,
    width: Dp,
    height: Dp,
    onOpen: (String) -> Unit,
    onErase: (String) -> Unit,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
    newIds: Set<String> = emptySet(),
) {
    val sorted = items.sortedWith(compareBy({ it.anchorY ?: Float.MAX_VALUE }, { it.mark.createdAt }))

    Layout(
        modifier = modifier
            .width(width)
            .then(if (height == Dp.Infinity) Modifier else Modifier.height(height))
            .semantics { contentDescription = "批注，${items.size} 条" },
        content = {
        sorted.forEach { item ->
            key(item.mark.id) {
                MarginCard(
                    item = item,
                    fresh = item.mark.id in newIds,
                    onOpen = { onOpen(item.mark.id) },
                    onErase = { onErase(item.mark.id) },
                    onJump = { item.anchorOffset?.let(onJump) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val children = measurables.map {
            it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
        }
        var bottom = 0
        val offsets = children.mapIndexed { index, child ->
            val wanted = sorted[index].anchorY?.roundToInt() ?: (bottom + gap)
            val top = maxOf(bottom, wanted)
            bottom = top + child.height + gap
            top
        }
        layout(constraints.maxWidth, constraints.constrainHeight(bottom)) {
            children.forEachIndexed { index, child -> child.placeRelative(0, offsets[index]) }
        }
    }
}

/**
 * 一条页边卡。
 *
 * 内容只有四样：笔色 + 序号、引文、批注、擦除。没有图标行——点它就地展开编辑，
 * 长按是删。菜单是懒惰，能就地做就就地做。
 */
@Composable
fun MarginCard(
    item: MarginItem,
    fresh: Boolean,
    onOpen: () -> Unit,
    onErase: () -> Unit,
    onJump: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paper = LocalPaper.current
    val pen = item.pen
    // 页边落座：晚 140ms，160ms 内从「上方 6dp + 透明」到位。全 App 两处授权动效之二。
    var settled by remember(item.mark.id, fresh) { mutableStateOf(!fresh) }
    LaunchedEffect(item.mark.id, fresh) { settled = true }
    val seatAlpha by animateFloatAsState(
        targetValue = if (settled) 1f else 0f,
        animationSpec = tween(durationMillis = 160, delayMillis = 140, easing = LinearOutSlowInEasing),
        label = "marginAlpha",
    )

    Row(
        modifier
            .graphicsLayer {
                alpha = seatAlpha
                translationY = -6.dp.toPx() * (1f - seatAlpha)
            },
    ) {
        // 一条 1px 界行，颜色取本笔。这是页边唯一的颜色事件。
        Box(Modifier.width(1.dp).heightIn(min = 44.dp).background(pen.line()))
        Spacer(Modifier.width(10.dp))
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(2.dp))
                .clickable(onClickLabel = "打开这条批注", role = Role.Button, onClick = onOpen)
                .padding(vertical = 4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .heightIn(min = scaledTouch.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .clickable(enabled = item.anchorOffset != null, onClickLabel = "跳到原文", role = Role.Button, onClick = onJump)
                        .padding(horizontal = 2.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = item.mark.reviewScope?.let { it.label + "修改意见" } ?: pen.label,
                        color = pen.ink(),
                        fontSize = ScaledType.micro.sp,
                        fontFamily = Fonts.ui,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.6.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .height(44.dp)
                        .width(44.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .clickable(onClickLabel = "擦掉这条墨", role = Role.Button, onClick = onErase)
                        .semantics { contentDescription = "擦掉这条墨" },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = "×",
                        style = TextStyle(color = paper.inkFaint, fontSize = ScaledType.body.sp, fontFamily = Fonts.ui),
                    )
                }
            }
            if (item.dangling) {
                Text(
                    text = "原文已改，这处引文没找到",
                    color = paper.inkFaint,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.micro * 1.5f).sp,
                )
                Spacer(Modifier.height(2.dp))
            }
            if (item.quote.isNotBlank()) {
                Text(
                    text = "「" + item.quote.replace(Regex("\\s+"), " ").take(56) +
                        (if (item.quote.length > 56) "…" else "") + "」",
                    color = paper.inkSoft,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.reading,
                    lineHeight = (ScaledType.micro * 1.5f).sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
            }
            if (item.note.isNotBlank()) {
                Text(
                    text = item.note,
                    color = paper.ink,
                    fontSize = ScaledType.small.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.small * 1.5f).sp,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 窄屏的页边：收到底部，按落墨顺序流式排布。
 *
 * 不按 y 对齐——单栏里正文占满宽度，没有「旁边」这回事。
 * 这里保留「笔色 + 引文 + 批注」，把**位置**交给点击跳转。
 */
@Composable
fun MarginFlow(
    items: List<MarginItem>,
    onOpen: (String) -> Unit,
    onErase: (String) -> Unit,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
    newIds: Set<String> = emptySet(),
) {
    val paper = LocalPaper.current
    Column(modifier.fillMaxWidth()) {
        Rule()
        items.forEach { item ->
            key(item.mark.id) {
                Box(Modifier.padding(vertical = 2.dp)) {
                    MarginCard(
                        item = item,
                        fresh = item.mark.id in newIds,
                        onOpen = { onOpen(item.mark.id) },
                        onErase = { onErase(item.mark.id) },
                        onJump = { onJump(item.mark.anchor.atChar) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                    )
                }
            }
        }
        if (items.isEmpty()) {
            Text(
                text = "还没有划线。长按正文选中一句，会浮出三支笔。",
                color = paper.inkFaint,
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
                lineHeight = (ScaledType.micro * 1.5f).sp,
                modifier = Modifier.padding(vertical = 14.dp),
            )
        }
    }
}
