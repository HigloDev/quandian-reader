package app.quandian.data.model

import app.quandian.core.model.Anchor
import app.quandian.core.model.DocKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.data.db.DocEntity
import app.quandian.data.db.MarkEntity

/**
 * core 模型 ⇄ Room 实体。
 *
 * 全部换算是纯函数，没有副作用，可以在不碰数据库的情况下测。
 * 枚举一律存名字（`JU` / `MARKDOWN`），不存序号——序号会随枚举增删而错位，
 * 那是迁移当天才会发现、而且无法回溯修复的坑。
 */

fun DocKind.toDb(): String = name

fun docKindOf(raw: String): DocKind =
    DocKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DocKind.TEXT

fun Pen.toDb(): String = name

fun penOf(raw: String): Pen =
    Pen.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: Pen.JU

fun Mark.toEntity(): MarkEntity = MarkEntity(
    id = id,
    docId = docId,
    pen = pen.toDb(),
    note = note,
    quote = anchor.quote,
    prefix = anchor.prefix,
    suffix = anchor.suffix,
    ordinal = anchor.ordinal,
    atChar = anchor.atChar,
    createdAt = createdAt,
    reviewScope = reviewScope?.name,
    formatKind = format?.kind?.name,
    formatPage = format?.page?.takeIf { it > 0 },
    formatSlideId = format?.slideId?.takeIf { it > 0L },
    formatSheet = format?.sheet?.takeIf { it.isNotBlank() },
    formatCell = format?.cell?.takeIf { it.isNotBlank() },
    formatValue = format?.value?.takeIf { it.isNotBlank() },
    formatConfirmed = format?.confirmed,
    formatObjectId = format?.objectId?.takeIf { it > 0L },
    formatParagraph = format?.paragraph?.takeIf { it > 0 },
)

fun MarkEntity.toMark(): Mark = Mark(
    id = id,
    docId = docId,
    pen = penOf(pen),
    note = note,
    anchor = Anchor(quote = quote, prefix = prefix, suffix = suffix, ordinal = ordinal, atChar = atChar),
    createdAt = createdAt,
    reviewScope = reviewScope?.let { key -> app.quandian.core.model.ReviewScope.entries.find { it.name == key } },
    format = formatKind?.let { raw ->
        app.quandian.core.format.FormatAnchor(
            kind = app.quandian.core.format.FormatKind.entries
                .firstOrNull { it.name == raw } ?: return@let null,
            page = formatPage ?: 0,
            slideId = formatSlideId ?: 0L,
            sheet = formatSheet.orEmpty(),
            cell = formatCell.orEmpty(),
            value = formatValue.orEmpty(),
            // 老数据没有这一列，读成 true 而不是 false：它们本来就不是格式批注
            confirmed = formatConfirmed ?: true,
            objectId = formatObjectId ?: 0L,
            paragraph = formatParagraph ?: 0,
        )
    },
)

fun DocEntity.toKind(): DocKind = docKindOf(kind)
