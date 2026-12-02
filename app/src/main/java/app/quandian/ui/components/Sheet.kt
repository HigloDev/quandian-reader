package app.quandian.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledTouch

/**
 * 底部面板的统一外壳。
 *
 * 五处用到它：导出、交给 AI、目录、查找、阅读设置。共用一套外壳与内衬，
 * 就不会出现「这个面板的按钮高 44、那个 50」这种只能靠并排截图才看得出的漂移。
 */
@Composable
fun SheetFrame(
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    content: @Composable ColumnScopeAlias.() -> Unit,
) {
    val paper = LocalPaper.current
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(paper.scrim)) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(onClickLabel = "关闭", role = Role.Button, onClick = onDismiss),
        )
        Column(
            modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(paper.raised, RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                .border(
                    BorderStroke(1.dp, paper.rule),
                    RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp),
                )
                .verticalScroll(scrollState)
                .padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    color = paper.ink,
                    fontSize = ScaledType.lead.sp,
                    fontFamily = Fonts.reading,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (ScaledType.lead * 1.25f).sp,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                TextAction("关闭", onDismiss)
            }
            Spacer(Modifier.height(10.dp))
            ColumnScopeAlias.content()
        }
    }
}

/** 让 [SheetFrame] 的 content 能借用 Column 的 Modifier 作用域。 */
object ColumnScopeAlias

/** 面板里的小节名。 */
@Composable
fun SheetGroup(text: String) {
    val paper = LocalPaper.current
    Text(
        text = text,
        color = paper.inkFaint,
        fontSize = ScaledType.micro.sp,
        fontFamily = Fonts.ui,
        modifier = Modifier.padding(bottom = 5.dp, top = 6.dp),
    )
}

/** 面板里的说明文字。 */
@Composable
fun SheetLabel(text: String, color: Color? = null) {
    val paper = LocalPaper.current
    Text(
        text = text,
        color = color ?: paper.inkSoft,
        fontSize = ScaledType.small.sp,
        fontFamily = Fonts.ui,
        lineHeight = (ScaledType.small * 1.55f).sp,
    )
}

/** 一个单选项。选中用琥珀圆点标记，不用对勾。 */
@Composable
fun ChoiceRow(
    title: String,
    detail: String?,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val paper = LocalPaper.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = scaledTouch.dp)
            .background(if (selected) paper.amberSoft else Color.Transparent, RoundedCornerShape(6.dp))
            .clickable(enabled = enabled, onClickLabel = title, role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = if (detail != null) "$title。$detail" else title
                this.selected = selected
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(14.dp)
                .height(14.dp)
                .background(if (selected) paper.amber else paper.rule, RoundedCornerShape(7.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (selected) paper.amberInk else paper.ink,
                fontSize = ScaledType.small.sp,
                fontFamily = Fonts.ui,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    color = paper.inkFaint,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                )
            }
        }
    }
}

/** 面板主按钮：墨蓝底，纸色字。 */
@Composable
fun SheetPrimary(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val paper = LocalPaper.current
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .background(if (enabled) paper.brand else paper.sunken, RoundedCornerShape(7.dp))
            .clickable(enabled = enabled, onClickLabel = text, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) paper.paper else paper.inkFaint,
            fontSize = ScaledType.small.sp,
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 面板里的单行输入。 */
@Composable
fun SheetInput(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: (() -> Unit)? = null,
) {
    val paper = LocalPaper.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(
            color = paper.ink,
            fontSize = ScaledType.small.sp,
            fontFamily = Fonts.ui,
        ),
        cursorBrush = SolidColor(paper.amber),
        keyboardOptions = KeyboardOptions(imeAction = if (onSubmit == null) ImeAction.Done else ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSubmit?.invoke() }),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = scaledTouch.dp)
            .background(paper.paper, RoundedCornerShape(5.dp))
            .border(BorderStroke(1.dp, paper.rule), RoundedCornerShape(5.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics { contentDescription = placeholder },
        decorationBox = { input ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(placeholder, color = paper.inkFaint, fontSize = ScaledType.small.sp, fontFamily = Fonts.ui)
                }
                input()
            }
        },
    )
}
