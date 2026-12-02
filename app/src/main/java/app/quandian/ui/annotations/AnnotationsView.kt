package app.quandian.ui.annotations

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.reading.MaterialAnnotation
import app.quandian.core.reading.MaterialWriter
import app.quandian.core.reading.ReadingMaterial
import app.quandian.ui.reader.InkedMark
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.ui.theme.scaledIcon
import app.quandian.ui.theme.scaledSp
import app.quandian.ui.theme.scaledTouch

/**
 * 只看批注。
 *
 * 结构照样稿 `.notes-*`：一行「文档名 + N 条批注」，然后一条一条：
 * 出处（章节 · 段号）→ 整段原文（圈中处金琥珀高亮）→ 琥珀批注区（带「批注」标签）→ 回到原文。
 *
 * 三条规矩没变：
 *  1. 只划线没写字的墨迹也要列。
 *  2. 定位不到的列在最后并说明，保留当初存的引文，不假装它在这一段里。
 *  3. 「回到原文」用同一次锚点解析的偏移，重复句不会一直跳第一处。
 */
@Composable
fun AnnotationsView(
    material: ReadingMaterial,
    inked: List<InkedMark>,
    onJump: (Int) -> Unit,
    onBackToReading: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (String) -> Unit = {},
    bottomInset: Dp = 0.dp,
) {
    val paper = LocalPaper.current
    val offsetOf = androidx.compose.runtime.remember(inked) {
        inked.associate { it.id to it.resolved?.start }
    }

    if (material.annotations.isEmpty()) {
        Box(modifier.fillMaxSize().padding(bottom = bottomInset), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "还没有批注",
                    color = paper.ink,
                    fontSize = scaledSp(19),
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "回到全文，长按一句话即可划线或写批注。",
                    color = paper.inkFaint,
                    fontSize = scaledSp(15),
                    fontFamily = Fonts.ui,
                )
                Spacer(Modifier.height(20.dp))
                Box(
                    Modifier
                        .heightIn(min = scaledTouch.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(paper.chrome)
                        .clickable(onClickLabel = "回到全文", role = Role.Button, onClick = onBackToReading)
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "回到全文",
                        color = paper.ink,
                        fontSize = scaledSp(15),
                        fontFamily = Fonts.ui,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 18.dp + bottomInset),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        // ── 文档与条数同一行；窄屏放不下自动换行 ──────────────
        item(key = "source") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 13.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = material.docTitle.trim().ifBlank { material.fileName },
                    color = paper.ink,
                    fontSize = scaledSp(17),
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "${material.annotations.size} 条批注",
                    color = paper.inkFaint,
                    fontSize = scaledSp(12),
                    fontFamily = Fonts.ui,
                    maxLines = 1,
                )
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
        }

        items(material.annotations, key = { it.id }) { a ->
            Record(
                a = a,
                offset = offsetOf[a.id],
                onJump = onJump,
                onEdit = onEdit,
            )
        }
    }
}

@Composable
private fun Record(
    a: MaterialAnnotation,
    offset: Int?,
    onJump: (Int) -> Unit,
    onEdit: (String) -> Unit,
) {
    val paper = LocalPaper.current
    Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp)) {
        // 出处：12px 灰字，680。读者扫的是位置，不是内容。
        // 笔型放在同一行右端、颜色更淡一档：它是有用的次级信息，
        // 但不该跟「第几章第几段」抢同一行主位。
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = whereText(a),
                color = paper.inkFaint,
                fontSize = scaledSp(12),
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = a.penLabel,
                color = paper.inkFaint.copy(alpha = 0.72f),
                fontSize = scaledSp(12),
                fontFamily = Fonts.ui,
            )
        }
        Spacer(Modifier.height(6.dp))

        // 整段原文，圈中处金琥珀
        if (a.paragraphText.isNotBlank() || a.quote.isNotBlank()) {
            Text(
                text = highlight(a),
                color = paper.ink,
                fontSize = scaledSp(17),
                fontFamily = Fonts.ui,
                lineHeight = (scaledSp(17).value * 1.65f).sp,
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            )
        }

        // 琥珀批注区：标签与内容**同一行**，内容自然续行。
        // 早先「批注 / 重点」独占一行再接正文，每条多花 28dp，
        // 三条就把一屏占满——密度是这一屏的主要问题。
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(paper.noteFill)
                .padding(start = 12.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        ) {
            Text(
                text = if (a.reviewScope == null) "批注" else "意见",
                color = paper.amberInk,
                fontSize = scaledSp(15),
                fontFamily = Fonts.ui,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (a.note.isBlank()) "只划线，未写字" else a.note.trim(),
                color = paper.amberInk,
                fontSize = scaledSp(15),
                fontFamily = Fonts.ui,
                lineHeight = (scaledSp(15).value * 1.62f).sp,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(8.dp))
        if (a.reviewScope != null) app.quandian.ui.components.TextAction("编辑意见", { onEdit(a.id) })
        if (a.located && offset != null) {
            Row(
                Modifier
                    .heightIn(min = scaledTouch.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(
                        onClickLabel = "回到原文这一处",
                        role = Role.Button,
                        onClick = { onJump(offset) },
                    )
                    .semantics { contentDescription = "回到原文：${whereText(a)}" }
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size((15 * scaledIcon).dp)) { JumpGlyph(paper.modeInk) }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "回到原文",
                    color = paper.modeInk,
                    fontSize = scaledSp(12),
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Medium,
                )
            }
        } else if (a.reviewScope?.broad != true) {
            Text(
                text = "原文可能被改过，这一条暂时对不上位置。引文与批注已保留。",
                color = paper.inkFaint,
                fontSize = scaledSp(12),
                fontFamily = Fonts.ui,
                lineHeight = (scaledSp(12).value * 1.55f).sp,
            )
        }

        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
    }
}

/** 「章节 · 第 N 段」，标题写作「标题」。与导出的写法共用同一个函数。 */
private fun whereText(a: MaterialAnnotation): String =
    if (a.located || a.reviewScope?.broad == true) MaterialWriter.whereOf(a) else "没找到原文"

/** 在整段原文里把圈中的那句染成金琥珀。找不到就原样返回，不做猜测。 */
@Composable
private fun highlight(annotation: MaterialAnnotation): AnnotatedString {
    val wash = LocalPaper.current.mark
    return androidx.compose.runtime.remember(annotation, wash) {
        buildAnnotatedString {
            val text = annotation.paragraphText.ifBlank { annotation.quote }
            append(text)
            val start = annotation.markStartInParagraph
            val end = annotation.markEndInParagraph
            if (start in text.indices && end in (start + 1)..text.length) {
                addStyle(SpanStyle(background = wash), start, end)
            }
        }
    }
}

/** 回到原文的箭头：一竖一勾，表示「跳过去」。 */
@Composable
private fun JumpGlyph(color: androidx.compose.ui.graphics.Color) {
    androidx.compose.foundation.Canvas(Modifier.size((15 * scaledIcon).dp)) {
        val s = size.minDimension / 15f
        val w = 1.6f * s
        val cap = androidx.compose.ui.graphics.StrokeCap.Round
        drawLine(color, androidx.compose.ui.geometry.Offset(4f * s, 3f * s), androidx.compose.ui.geometry.Offset(4f * s, 12f * s), strokeWidth = w, cap = cap)
        drawLine(color, androidx.compose.ui.geometry.Offset(4f * s, 12f * s), androidx.compose.ui.geometry.Offset(11f * s, 12f * s), strokeWidth = w, cap = cap)
        drawLine(color, androidx.compose.ui.geometry.Offset(8f * s, 9f * s), androidx.compose.ui.geometry.Offset(11f * s, 12f * s), strokeWidth = w, cap = cap)
    }
}
