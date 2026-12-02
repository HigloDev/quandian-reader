package app.quandian.ui.reader

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.model.Resolved
import app.quandian.core.model.SpanStyle as CoreSpanStyle

/**
 * 墨迹落纸。
 *
 * 这个文件的全部内容就是一件事：**把全文偏移翻译成块内偏移，然后加样式。**
 * 文本一个字都不改——[AnnotatedString] 的字符串永远是 `block.plain` 本身。
 *
 * 三层坐标，从粗到细：
 *
 * ```
 * 全文 plainText      "……第①段……\n第②段……"        ← 锚点住在这里
 *   Block.startInDoc  [92, 168)                      ← 解析器给的块起点
 *   块内 offset        [0, 76)                        ← AnnotatedString 的下标
 * ```
 *
 * 任何一次「重新拼文本」都会让锚点、检索偏移、阅读进度一起失效——这是整个 App
 * 最容易做错的地方，所以它被关在这一个文件里，而且全是纯函数。
 */

/** 一条已经解析出位置的墨迹。解析一次，整屏复用。 */
@Immutable
data class InkedMark(
    val mark: Mark,
    val resolved: Resolved?,
) {
    val pen: Pen get() = mark.pen
    val id: String get() = mark.id
}

/**
 * 全文偏移的选区。
 *
 * [start] 与 [end] 都是 `plainText` 的下标。空选区不画。
 */
@Immutable
data class DocSelection(val start: Int, val end: Int) {
    val collapsed: Boolean get() = end <= start
    val length: Int get() = (end - start).coerceAtLeast(0)

    fun normalized(): DocSelection = if (start <= end) this else DocSelection(end, start)

    companion object {
        val None = DocSelection(0, 0)

        /** 把块内区间抬成全文区间。 */
        fun of(block: Block, localStart: Int, localEnd: Int): DocSelection {
            val a = localStart.coerceIn(0, block.plain.length)
            val b = localEnd.coerceIn(0, block.plain.length)
            return DocSelection(block.startInDoc + minOf(a, b), block.startInDoc + maxOf(a, b))
        }
    }
}

/**
 * 解析一批墨迹。**只做一次**，放在 `remember(marks, plainText)` 里。
 *
 * 锚点找不到（原文被改过）时 [InkedMark.resolved] 为 null：那条墨进「待认领」，
 * 不在正文上画，但**不许悄悄丢掉**——页边照样列出来，并写明原因。
 */
fun resolveMarks(marks: List<Mark>, plainText: String): List<InkedMark> =
    marks.map { m ->
        val r = runCatching { AnchorResolver.resolve(plainText, m.anchor) }.getOrNull()
        val safe = r?.let {
            val s = it.start.coerceIn(0, plainText.length)
            val e = it.end.coerceIn(0, plainText.length)
            if (e <= s) null else Resolved(minOf(s, e), maxOf(s, e), it.via)
        }
        InkedMark(mark = m, resolved = safe)
    }

/**
 * 一条墨迹与一个块的交集，块内坐标。不相交返回 null。
 *
 * 这是「跨块选区」的全部秘密：不切文本，只求交。
 */
fun clipToBlock(block: Block, resolved: Resolved): IntRange? {
    val a = maxOf(resolved.start, block.startInDoc)
    val b = minOf(resolved.end, block.startInDoc + block.plain.length)
    if (b <= a) return null
    val localStart = (a - block.startInDoc).coerceIn(0, block.plain.length)
    val localEnd = (b - block.startInDoc).coerceIn(0, block.plain.length)
    if (localEnd <= localStart) return null
    return localStart until localEnd
}

private fun coreSpanStyle(style: CoreSpanStyle): SpanStyle = when (style) {
    CoreSpanStyle.BOLD -> SpanStyle(fontWeight = FontWeight.SemiBold)
    CoreSpanStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
    CoreSpanStyle.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
    CoreSpanStyle.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
    CoreSpanStyle.MARK -> SpanStyle(textDecoration = TextDecoration.Underline)
}

/**
 * 把「一个块 + 它身上所有的墨 + 当前选区」合成一段 [AnnotatedString]。
 *
 * 三条硬规矩：
 *  1. 返回的字符串 === `block.plain`。不许拼接、不许 trim、不许替换、不许补空格。
 *  2. 区间先与块求交，再 `addStyle`。越界的区间直接放过，不抛异常、不挪位置。
 *  3. 样式按「块内行内样式 → 墨 → 选区」叠加，选区在最上层，所以选中的墨迹仍认得出是墨。
 *
 * @param block 当前块
 * @param marks 已经 [resolveMarks] 过的墨迹（全局；函数内部自己按块求交）
 * @param plainText 全文纯文本——空文档时直接不画墨，避免空串上的越界
 * @param washes 笔 → 划线底色的映射。颜色必须从 `PaperColors` 来，所以由调用方注入。
 * @param selection 当前选区（可空）
 * @param selectionWash 选区底色（可空）
 * @param pendingId 正在「落笔」的那条墨：底色不在这里画，留给 220ms 的宽度动效。
 */
fun buildBlockAnnotation(
    block: Block,
    marks: List<InkedMark>,
    plainText: String,
    washes: (Pen) -> Color,
    selection: DocSelection? = null,
    selectionWash: Color? = null,
    pendingId: String? = null,
    searchMatch: DocSelection? = null,
    searchWash: Color? = null,
): AnnotatedString {
    val builder = AnnotatedString.Builder(block.plain)
    val valid: (IntRange) -> Boolean = { r ->
        r.first >= 0 && r.last >= r.first && r.last < block.plain.length
    }

    // ① 块自身的行内样式
    block.spans.forEach { span ->
        val r = span.start until span.end
        if (!valid(r)) return@forEach
        span.style.forEach { one -> builder.addStyle(coreSpanStyle(one), r.first, r.last + 1) }
        if (span.href != null) {
            builder.addStyle(
                SpanStyle(textDecoration = TextDecoration.Underline),
                r.first,
                r.last + 1,
            )
        }
    }

    // ② 墨：求交 → 加底色
    if (plainText.isNotEmpty()) {
        marks.forEach { inked ->
            val resolved = inked.resolved ?: return@forEach
            val local = clipToBlock(block, resolved) ?: return@forEach
            if (!valid(local)) return@forEach
            if (inked.id == pendingId) return@forEach
            builder.addStyle(SpanStyle(background = washes(inked.pen)), local.first, local.last + 1)
        }
    }

    if (searchMatch != null && searchWash != null) {
        val local = clipToBlock(block, Resolved(searchMatch.start, searchMatch.end, "search"))
        if (local != null && valid(local)) {
            builder.addStyle(SpanStyle(background = searchWash, textDecoration = TextDecoration.Underline),
                local.first, local.last + 1)
        }
    }

    // ③ 选区在最上层
    if (selection != null && !selection.collapsed && selectionWash != null) {
        val local = clipToBlock(block, Resolved(selection.start, selection.end, "selection"))
        if (local != null && valid(local)) {
            builder.addStyle(SpanStyle(background = selectionWash), local.first, local.last + 1)
        }
    }

    return builder.toAnnotatedString()
}

/**
 * 任务书要求的签名：直接吃原始 [Mark] 列表，内部自己解析。
 *
 * 渲染路径**不走它**（那样每帧会重解析一遍锚点，40 条墨迹就是 40 次全文扫描）；
 * 它留给单测、预览与一次性场景。
 */
fun buildBlockAnnotation(
    block: Block,
    marks: List<Mark>,
    plainText: String,
): AnnotatedString = buildBlockAnnotation(
    block = block,
    marks = resolveMarks(marks, plainText),
    plainText = plainText,
    washes = { pen -> pen.defaultWash() },
)

/**
 * 没有 CompositionLocal 时的兜底色。
 *
 * 只有纯函数测试会走到这里；界面一律从 `PaperColors` 注入。
 * 值与 `LightPaper` 的 wash 一致，所以断言与真机是同一张纸。
 */
fun Pen.defaultWash(): Color = when (this) {
    Pen.JU -> Color(0x17B5342A)
    Pen.DIAN -> Color(0x172B4A6F)
    Pen.SONG -> Color(0x172F5D4E)
}

/**
 * 在 [plainText] 里，[char] 处那一句的范围（含句末标点）。
 *
 * 长按选句而不是选词：中文的词边界本来就不稳，而读书时想划走的东西
 * 几乎总是一句或一段。选完还能拖。
 */
fun sentenceAround(text: String, char: Int): IntRange {
    if (text.isEmpty()) return 0 until 0
    val at = char.coerceIn(0, text.length - 1)
    fun stopsAt(index: Int): Boolean {
        val value = text[index]
        return value in "。！？；!?;\n…" ||
            value == '.' && text.getOrNull(index + 1)?.isWhitespace() != false
    }
    var s = at
    while (s > 0 && !stopsAt(s - 1)) s--
    var e = at
    while (e < text.length && !stopsAt(e)) e++
    if (e < text.length) e++ // 含句末标点
    while (s < e && text[s].isWhitespace()) s++
    while (e > s && text[e - 1].isWhitespace()) e--
    return if (e > s) s until e else at until (at + 1).coerceAtMost(text.length)
}

/** 标题上方的留白比下方大——一段的起手要轻，收尾要短。 */
/**
 * 块与块之间的空。
 *
 * 数值对齐样稿：`.reader-document p + p { margin-top: 14 }`、
 * `h3 { margin: 0 0 13 }`、`.chapter + .chapter { margin-top: 24; padding-top: 24 }`。
 * 章与章之间那条细线由 `ProseView` 画在标题上面（32 = 24 空 + 8 余量），
 * 所以这里的 24 已经被线吃掉一部分，不再另加。
 */
fun Block.topGap(): Int = when (kind) {
    BlockKind.HEADING -> if (level <= 2) 24 else 18
    BlockKind.DIVIDER -> 20
    BlockKind.CODE -> 12
    else -> 14
}

fun Block.bottomGap(): Int = when (kind) {
    BlockKind.HEADING -> 13
    BlockKind.DIVIDER -> 20
    BlockKind.CODE -> 14
    else -> 0
}
