package app.quandian.ui.reader

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.ui.components.IconAction
import app.quandian.ui.components.Rule
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledSp
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledTouch

/** 标记反馈和书架底座共用系统的减少动效设置。 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        scale == 0f
    }
}

/** 阅读顶栏占用独立的布局空间，正文从下方开始滚动。 */
@Composable
fun ReaderHead(
    title: String,
    onBack: () -> Unit,
    onMore: (() -> Unit)?,
    backLabel: String = "返回",
) {
    val paper = LocalPaper.current
    Column(Modifier.fillMaxWidth().background(paper.paper)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconAction(Icons.AutoMirrored.Filled.ArrowBack, backLabel, onBack)
            Text(
                text = title,
                color = paper.ink,
                fontSize = ScaledType.small.sp,
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            if (onMore != null) IconAction(Icons.Filled.MoreVert, "更多阅读选项", onMore)
        }
        Rule()
    }
}

/** 阅读动作各有对应图形，统一按 24 单位网格绘制。 */
internal enum class ReaderDockIcon(path: String) {
    REVISE("M4 16.5 L15.5 5 L19 8.5 L7.5 20 L3 21 Z M14 6.5 L17.5 10 M17 3.5 L18 2.5 Q19 1.5 20 2.5 L21.5 4 Q22.5 5 21.5 6 L20.5 7"),
    NOVEL("M12 6 Q8 3 2.5 4.5 V19 Q8 17.5 12 20 Q16 17.5 21.5 19 V4.5 Q16 3 12 6 Z M12 6 V20"),
    CONTENTS("M4 5 H6 M10 5 H20 M4 12 H6 M10 12 H20 M4 19 H6 M10 19 H20"),
    SEARCH("M18 10.5 A7.5 7.5 0 1 1 3 10.5 A7.5 7.5 0 1 1 18 10.5 Z M16 16 L21 21"),
    ANNOTATIONS("M4 3.5 H20 Q21 3.5 21 5 V15.5 Q21 17 19.5 17 H10 L5 21 V17 H4 Q3 17 3 15.5 V5 Q3 3.5 4 3.5 Z M7 8 H17 M7 12 H14"),
    EXPORT("M12 15 V3 M7 8 L12 3 L17 8 M4 14 V20 H20 V14"),
    NOTEBOOK("M6 3.5 H20 V20.5 H6 Q3 20.5 3 17.5 V6.5 Q3 3.5 6 3.5 Z M7 3.5 V20 M10 8 H17 M10 12 H15"),
    HANDOFF("M3 11 L21 3 L16 21 L11 15 L3 11 Z M11 15 L21 3");

    val vector: ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

@Composable
internal fun RowScope.DockTool(
    label: String,
    icon: ReaderDockIcon,
    accent: Boolean = false,
    onClick: () -> Unit,
) {
    val paper = LocalPaper.current
    val tint = if (accent) paper.modeInk else paper.ink
    Column(
        Modifier.weight(1f)
            .fillMaxHeight()
            .heightIn(min = scaledTouch.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (accent) paper.modeFill else Color.Transparent)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .padding(horizontal = 1.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon.vector, contentDescription = null, tint = tint,
            modifier = Modifier.size((26f * scaledIcon).coerceIn(24f, 32f).dp))
        Spacer(Modifier.height(1.dp))
        Text(
            label, color = tint, fontSize = scaledSp(13), lineHeight = scaledSp(16),
            fontFamily = Fonts.ui, fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
    }
}

/** 放在正文视口上方。调用方将测得的高度加进可滚动内容末端。 */
@Composable
internal fun ReaderDock(
    actionCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val paper = LocalPaper.current
    Surface(
        modifier = modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            .widthIn(max = 520.dp).fillMaxWidth().testTag("reader-dock"),
        shape = RoundedCornerShape(22.dp), color = paper.raised,
        border = BorderStroke(1.dp, paper.rule), shadowElevation = 6.dp,
    ) {
        BoxWithConstraints(Modifier.padding(4.dp)) {
            val minWidth = 48.dp * actionCount
            val rowWidth = maxOf(minWidth, maxWidth)
            val scrolling = if (minWidth > maxWidth) Modifier.horizontalScroll(rememberScrollState()) else Modifier
            Row(scrolling.width(rowWidth).height(IntrinsicSize.Min), content = content)
        }
    }
}

/** 阅读页里可选的面板。一处枚举，避免散落一堆 boolean。 */
enum class ReaderSheet { MORE, TOC, FIND, EXPORT, HANDOFF, REVIEW }
