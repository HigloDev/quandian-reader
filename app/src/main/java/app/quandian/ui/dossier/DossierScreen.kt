package app.quandian.ui.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Mark
import app.quandian.core.reading.MaterialFormat
import app.quandian.ui.components.EmptyState
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.Rule
import app.quandian.ui.components.RuleSoft
import app.quandian.ui.components.SkeletonLines
import app.quandian.ui.components.SheetFrame
import app.quandian.ui.components.TextAction
import app.quandian.ui.components.ink
import app.quandian.ui.components.line
import app.quandian.ui.formats.readerLocation
import app.quandian.ui.ports.DossierEntry
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType

/**
 * 圈点本。
 *
 * 这是产品真正的出口：读者拿走的不是文件，是被自己筛过一遍的文件。
 *
 * 每条墨迹编号与导出的 HTML 和 Markdown 一致。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DossierScreen(
    entries: List<DossierEntry>,
    title: String,
    loading: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSave: (MaterialFormat) -> Unit,
    onErase: (String) -> Unit,
    onJump: (Mark) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    fromFeed: Boolean = false,
) {
    val paper = LocalPaper.current
    var choosingFormat by remember { mutableStateOf(false) }
    var eraseId by remember { mutableStateOf<String?>(null) }
    val canExport = !loading && entries.isNotEmpty()
    var notesOnly by rememberSaveable(fromFeed) { mutableStateOf(fromFeed) }
    val opinions = remember(entries) { entries.filter { it.mark.note.isNotBlank() } }
    val visibleEntries = if (notesOnly) opinions else entries

    Box(modifier.fillMaxSize().background(paper.paper)) {
        Column(Modifier.fillMaxSize()) {
            PaperTopBar(
                title = "圈点本",
                subtitle = if (loading || fromFeed) title else "$title · ${entries.size} 处",
                onBack = onBack,
            )

            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                if (fromFeed) {
                    FilterChip(selected = notesOnly, onClick = { notesOnly = true },
                        label = { Text("修改意见 ${opinions.size}") })
                    Spacer(Modifier.width(6.dp))
                    FilterChip(selected = !notesOnly, onClick = { notesOnly = false },
                        label = { Text("全部标记 ${entries.size}") })
                    TextAction("导出全部标记", { choosingFormat = true }, enabled = canExport)
                } else {
                    TextAction("另存为文件", { choosingFormat = true }, enabled = canExport, emphasis = true)
                    TextAction("复制 Markdown", onCopy, enabled = canExport)
                    TextAction("分享 HTML", onShare, enabled = canExport)
                }
            }
            Rule()

            when {
                loading -> SkeletonLines(10, Modifier.padding(20.dp))
                visibleEntries.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = 32.dp), contentAlignment = Alignment.TopCenter) {
                    EmptyState(
                        title = if (notesOnly) "还没有修改意见" else "还没有批注",
                        body = when {
                            notesOnly && entries.isNotEmpty() -> "可切换到「全部标记」查看已有划线和摘录。"
                            notesOnly -> "打开这份材料，在选区下写一条修改意见。"
                            else -> "在阅读页划线或写批注后，可以在这里查看和导出。"
                        },
                    )
                }
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 80.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(visibleEntries, key = { it.mark.id }) { e ->
                        ExhibitCard(
                            entry = e,
                            onErase = { eraseId = e.mark.id },
                            onJump = { onJump(e.mark) },
                        )
                    }
                }
            }
        }
        if (choosingFormat) {
            SheetFrame(if (fromFeed) "导出本篇全部标记" else "另存批注", onDismiss = { choosingFormat = false }) {
                if (fromFeed) {
                    Text("包含本篇全部标记的原文摘录、位置和意见。", color = paper.inkSoft)
                    TextAction("复制 Markdown", { choosingFormat = false; onCopy() }, enabled = canExport)
                    TextAction("分享 HTML", { choosingFormat = false; onShare() }, enabled = canExport)
                }
                TextAction("另存为 Markdown", {
                    choosingFormat = false
                    onSave(MaterialFormat.MARKDOWN)
                }, enabled = canExport)
                TextAction("另存为 HTML", {
                    choosingFormat = false
                    onSave(MaterialFormat.HTML)
                }, enabled = canExport)
            }
        }
    }
    eraseId?.let { id ->
        AlertDialog(
            onDismissRequest = { eraseId = null },
            title = { Text("擦掉这条批注？") },
            confirmButton = {
                TextButton(onClick = {
                    eraseId = null
                    onErase(id)
                }) { Text("擦掉") }
            },
            dismissButton = { TextButton(onClick = { eraseId = null }) { Text("取消") } },
        )
    }
}

/**
 * 一条证物。
 *
 * 编号是这一屏唯一允许的「序号」——它承载信息（导出物里也用它），不是装饰。
 * 编号用朱色，因为它是「第几处」，与笔色无关。
 */
@Composable
private fun ExhibitCard(
    entry: DossierEntry,
    onErase: () -> Unit,
    onJump: () -> Unit,
) {
    val paper = LocalPaper.current
    val pen = entry.mark.pen
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp).height(IntrinsicSize.Min)) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(pen.line()))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "第 " + entry.no.toString().padStart(2, '0') + " 处",
                    color = paper.ju,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = pen.label,
                    color = pen.ink(),
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                )
                Spacer(Modifier.weight(1f))
                TextAction("擦掉", onErase)
            }
            val quote = entry.mark.anchor.quote.ifBlank { entry.mark.format?.value.orEmpty() }
            if (quote.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        text = quote.replace(Regex("\\s+"), " ").trim(),
                        color = paper.inkSoft,
                        fontSize = ScaledType.body.sp,
                        fontFamily = Fonts.reading,
                        lineHeight = (ScaledType.body * 1.55f).sp,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (entry.mark.note.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = entry.mark.note.trim(),
                    color = paper.ink,
                    fontSize = ScaledType.small.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.small * 1.55f).sp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = listOfNotNull(
                        entry.docName,
                        entry.mark.format?.readerLocation()?.ifBlank { "位置待确认" },
                        entry.mark.reviewScope?.let { it.label + "修改意见" },
                        entry.textSection,
                    ).joinToString(" · "),
                    color = paper.inkFaint,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(10.dp))
                TextAction("回到原文", onJump)
            }
            Spacer(Modifier.height(10.dp))
            RuleSoft()
        }
    }
}
