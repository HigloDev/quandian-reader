@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package app.quandian.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Pen
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledTouch
import app.quandian.ui.theme.ScaledType

/** 选中文字后优先提供修改与选区调整，标记菜单保留旧的划线和写注操作。 */
@Composable
fun InkBar(
    onPen: (Pen) -> Unit,
    onWrite: () -> Unit,
    modifier: Modifier = Modifier,
    charCount: Int = 0,
    onRevise: (() -> Unit)? = null,
    onParagraph: (() -> Unit)? = null,
    selectionText: String = "",
    onAdjust: ((Boolean, Boolean) -> Unit)? = null,
) {
    val paper = LocalPaper.current
    var choosingMark by remember { mutableStateOf(false) }
    var adjusting by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (adjusting && onAdjust != null) {
            Text(
                "已选 $charCount 字　$selectionText",
                maxLines = 1, overflow = TextOverflow.Ellipsis, color = paper.inkSoft,
                fontSize = ScaledType.micro.sp, modifier = Modifier.padding(horizontal = 8.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.Center) {
                for (start in listOf(true, false)) {
                    val edge = if (start) "起点" else "终点"
                    for (forward in listOf(false, true)) {
                        val direction = if (forward) "后移一字" else "前移一字"
                        TextAction(edge + if (forward) "＋" else "－", { onAdjust(start, forward) },
                            modifier = Modifier.semantics { contentDescription = edge + direction })
                    }
                }
            }
        }
        FlowRow(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(paper.raised)
                .border(BorderStroke(1.dp, paper.rule), RoundedCornerShape(8.dp))
                .padding(horizontal = 4.dp, vertical = 2.dp)
                .semantics { contentDescription = "已选 $charCount 个字，可拖动两端调整选区" },
            horizontalArrangement = Arrangement.Center,
            maxItemsInEachRow = 4,
        ) {
            if (onRevise != null) TextAction("修改", onRevise, emphasis = true)
            if (onParagraph != null) TextAction("整段", onParagraph)
            if (onAdjust != null) TextAction("微调", { adjusting = !adjusting })
            Box {
                TextAction("标记", { choosingMark = true })
                DropdownMenu(expanded = choosingMark, onDismissRequest = { choosingMark = false }) {
                    Pen.entries.forEach { pen ->
                        DropdownMenuItem(
                            text = { Text(pen.label) },
                            leadingIcon = { PenGlyph(pen, size = 16.dp) },
                            onClick = {
                                choosingMark = false
                                onPen(pen)
                            },
                        )
                    }
                    DropdownMenuItem(text = { Text("写批注") }, onClick = {
                        choosingMark = false
                        onWrite()
                    })
                }
            }
        }
    }
}

/** 批注编辑器由阅读页留出固定区域。只有提交才写入已选中的内容。 */
@Composable
fun MarginComposer(
    pen: Pen,
    quote: String,
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    saveEnabled: Boolean = true,
    onPenChange: (Pen) -> Unit,
    onErase: (() -> Unit)? = null,
) {
    val paper = LocalPaper.current
    Row(modifier.fillMaxWidth()) {
        Box(
            Modifier
                .width(1.dp)
                .height(84.dp)
                .background(pen.line()),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(bottom = 8.dp)) {
            if (quote.isNotBlank()) {
                Text(
                    text = "「${quote.take(28)}${if (quote.length > 28) "…" else ""}」",
                    color = paper.inkSoft,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.reading,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
            }
            PaperField(
                value = value,
                onValueChange = onValueChange,
                placeholder = "写在这一段旁边",
                imeAction = androidx.compose.ui.text.input.ImeAction.None,
                minLines = 2,
                maxLines = 5,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Pen.entries.forEach { choice ->
                    TextAction(choice.label, { onPenChange(choice) },
                        modifier = Modifier.semantics { selected = choice == pen },
                        emphasis = choice == pen)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextAction("保存批注", onCommit, enabled = saveEnabled, emphasis = true)
                TextAction("取消编辑", onCancel)
                onErase?.let { TextAction("擦掉批注", it) }
            }
        }
    }
}
