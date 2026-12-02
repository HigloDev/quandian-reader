package app.quandian.ui.reader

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.ui.components.IconAction
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledTouch

/**
 * 段尾的批注气泡。**默认只显示它**，不显示卡。
 *
 * 阅读页的空间是用户的，不是批注的。一条批注默认只占一个 26dp 的小气泡；
 * 点开才把那一段批注摊出来。两张卡各自展开能把一章推出屏幕——这是必须避免的。
 *
 * 气泡里画一个批注图标，右侧跟上条数（有多条时）。整块热区 48dp 起。
 */
@Composable
fun NoteBubble(
    count: Int,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val paper = LocalPaper.current
    Row(
        modifier
            .heightIn(min = scaledTouch.dp)
            .padding(top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .heightIn(min = 26.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(if (expanded) paper.amberSoft else paper.noteFill)
                .clickable(
                    onClickLabel = if (expanded) "收起批注" else "展开这 $count 条批注",
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics {
                    contentDescription =
                        if (expanded) "收起批注" else "这段有 $count 条批注，点开查看"
                }
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size((14 * scaledIcon).dp)) { NoteGlyphTint(paper.amberInk) }
            if (count > 1) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "$count",
                    color = paper.amberInk,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * 段内批注卡（展开态）。
 *
 * 样稿 `.aside-note`：琥珀底（--note-fill）、圆角 10、内衬 0/10/3/12、
 * 一层很浅的投影、无衬线、字色 accent-ink。它**跟在段落后面**，
 * 是这段话的一部分——不是页边的一条批语，也不是文末的清单。
 *
 * 卡片右上角有关闭：折回气泡，把空间还给正文。整卡仍可点，点开是书写格。
 */
@Composable
fun InlineNoteCard(
    penLabel: String,
    note: String,
    onOpen: () -> Unit,
    onCollapse: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val paper = LocalPaper.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp)
            .shadow(elevation = 4.dp, shape = RoundedCornerShape(10.dp), clip = false)
            .clip(RoundedCornerShape(10.dp))
            .background(paper.noteFill)
            .clickable(
                onClickLabel = "写这条批注",
                role = Role.Button,
                onClick = onOpen,
            )
            .semantics { contentDescription = "批注：$note" }
            .padding(start = 12.dp, end = 10.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "批注",
                color = paper.amberInk,
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = penLabel,
                color = paper.amberInk.copy(alpha = 0.72f),
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
            )
            Spacer(Modifier.weight(1f))
            IconAction(Icons.Filled.Close, "收起这条批注", onCollapse)
        }
        if (note.isBlank()) {
            Text(
                text = "只划了线。点一下写批注。",
                color = paper.amberInk.copy(alpha = 0.66f),
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
            )
        } else {
            Text(
                text = note,
                color = paper.amberInk,
                fontSize = ScaledType.small.sp,
                fontFamily = Fonts.ui,
                lineHeight = (ScaledType.small * 1.62f).sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 段尾的小提示：这一段有几处墨。 */
@Composable
fun NotedHint(count: Int) {
    val paper = LocalPaper.current
    Text(
        text = "有 $count 处批注",
        color = paper.inkFaint,
        fontSize = ScaledType.micro.sp,
        fontFamily = Fonts.ui,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

/** 15dp 的批注图标，跟随传入色。 */
@Composable
private fun NoteGlyphTint(color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(Modifier.size((15 * scaledIcon).dp)) {
        val s = size.minDimension / 15f
        val w = 1.5f * s
        val l = 2.5f * s; val r = 13f * s; val t = 2f * s; val b = 12f * s
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(
            color,
            androidx.compose.ui.geometry.Offset(x1, y1),
            androidx.compose.ui.geometry.Offset(x2, y2),
            strokeWidth = w, cap = cap,
        )
        line(l, t, r, t); line(l, t, l, b); line(r, t, r, b); line(l, b, r, b)
        line(5.5f * s, 6.5f * s, 10f * s, 6.5f * s)
        line(5.5f * s, 9.5f * s, 8.5f * s, 9.5f * s)
    }
}
