package app.quandian.ui.dossier

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.model.Mark
import app.quandian.ui.components.EmptyState
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.RuleSoft
import app.quandian.ui.components.SkeletonLines
import app.quandian.ui.components.TextAction
import app.quandian.ui.components.ink
import app.quandian.ui.formats.readerLocation
import app.quandian.ui.ports.DossierEntry
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType

@Composable
internal fun ReadingNotesScreen(
    entries: List<DossierEntry>?,
    onOpen: (Mark) -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
) {
    val paper = LocalPaper.current
    Column(Modifier.fillMaxSize().background(paper.paper)) {
        PaperTopBar(
            title = "我的批注",
            onBack = onBack,
            actions = {
                if (!entries.isNullOrEmpty()) TextAction("导出全部", onExport)
            },
        )
        when {
            entries == null -> SkeletonLines(6, Modifier.padding(20.dp))
            entries.isEmpty() -> EmptyState(
                title = "还没有划线或批注",
                body = "阅读时选一段正文、一个原页或单元格，留下批注后就能在这里找回。",
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            ) {
                items(entries, key = { it.mark.id }) { entry ->
                    ReadingNoteRow(entry, onOpen)
                    RuleSoft()
                }
            }
        }
    }
}

@Composable
private fun ReadingNoteRow(entry: DossierEntry, onOpen: (Mark) -> Unit) {
    val paper = LocalPaper.current
    val mark = entry.mark
    val format = mark.format
    val review = mark.reviewScope
    val note = mark.note.trim()
    val quote = mark.anchor.quote.ifBlank { format?.value.orEmpty() }.trim()
    val source = when {
        review != null -> listOfNotNull(review.label, entry.textSection).joinToString(" · ")
        format == null -> entry.textSection ?: "正文"
        !format.jumps -> "原位置待确认"
        else -> format.readerLocation()
    }
    val primary = note.ifBlank { quote }.ifBlank { source }
    val type = when {
        review != null -> "修改意见"
        note.isNotEmpty() -> "批注"
        format != null -> "标记"
        else -> "划线"
    }
    val opens = format?.jumps ?: true
    val tap = if (opens) Modifier.clickable(onClickLabel = "回到原文", role = Role.Button) {
        onOpen(mark)
    } else Modifier
    Row(
        Modifier.fillMaxWidth().heightIn(min = 66.dp).then(tap).padding(vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                primary,
                color = paper.ink,
                fontFamily = if (note.isNotEmpty()) Fonts.ui else Fonts.reading,
                fontWeight = FontWeight.SemiBold,
                fontSize = ScaledType.body.sp,
            )
            if (note.isNotEmpty() && quote.isNotEmpty() && quote != note) {
                Text(
                    "原文　$quote",
                    color = paper.inkSoft,
                    fontFamily = Fonts.reading,
                    fontSize = ScaledType.small.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "$type · ${mark.pen.label}",
                    color = mark.pen.ink(),
                    fontFamily = Fonts.ui,
                    fontSize = ScaledType.micro.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    entry.docName,
                    modifier = Modifier.weight(1f),
                    color = paper.inkSoft,
                    fontFamily = Fonts.ui,
                    fontSize = ScaledType.micro.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (source != primary) {
                Text(
                    source,
                    color = paper.inkSoft,
                    fontFamily = Fonts.ui,
                    fontSize = ScaledType.micro.sp,
                )
            }
        }
        if (opens) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = paper.inkSoft,
            )
        }
    }
}
