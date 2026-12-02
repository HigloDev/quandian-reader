package app.quandian.data.model

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.Span
import app.quandian.core.model.SpanStyle
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * `core` 的 [Block] 的可序列化镜像。
 *
 * 为什么不直接给 `Block` 加 `@Serializable`：
 * `core` 是纯 Kotlin JVM 模块，`build.gradle.kts` 里没引 kotlinx-serialization 插件，
 * 给它加注解就要动别人的构建文件；而且把「存储格式」绑在「解析模型」上，
 * 以后改解析结构就会连带改数据库里已有的 JSON。
 *
 * 镜像 DTO 多一层，换来的是：库里的旧 JSON 永远能读，模型随便演进。
 * 代价是两边要同步维护——所以 [toBlock] 对每个未知枚举值都给了兜底，不许抛异常。
 */
@Serializable
data class BlockDto(
    @SerialName("kind") val kind: String,
    @SerialName("plain") val plain: String,
    @SerialName("spans") val spans: List<SpanDto> = emptyList(),
    @SerialName("level") val level: Int = 0,
    @SerialName("start") val startInDoc: Int = 0,
    @SerialName("ord") val ordinal: Int = 0,
    @SerialName("href") val href: String? = null,
    @SerialName("lang") val lang: String? = null,
    @SerialName("rows") val rows: List<List<String>> = emptyList(),
    @SerialName("calloutKind") val calloutKind: String? = null,
    @SerialName("calloutTitle") val calloutTitle: String? = null,
)

@Serializable
data class SpanDto(
    @SerialName("s") val start: Int,
    @SerialName("e") val end: Int,
    @SerialName("st") val styles: List<String> = emptyList(),
    @SerialName("href") val href: String? = null,
)

fun Block.toDto(): BlockDto = BlockDto(
    kind = kind.name,
    plain = plain,
    spans = spans.map { it.toDto() },
    level = level,
    startInDoc = startInDoc,
    ordinal = ordinal,
    href = href,
    lang = lang,
    rows = rows,
    calloutKind = calloutKind,
    calloutTitle = calloutTitle,
)

fun Span.toDto(): SpanDto = SpanDto(
    start = start,
    end = end,
    styles = style.map { it.name },
    href = href,
)

fun BlockDto.toBlock(): Block = Block(
    kind = kindOf(this.kind),
    plain = plain,
    spans = spans.map { it.toSpan() },
    level = level,
    startInDoc = startInDoc,
    ordinal = ordinal,
    href = href,
    lang = lang,
    rows = rows,
    calloutKind = calloutKind,
    calloutTitle = calloutTitle,
)

fun SpanDto.toSpan(): Span = Span(
    start = start,
    end = end,
    style = styles.mapNotNull { styleOf(it) }.toSet(),
    href = href,
)

/** 未知 kind 当段落读——丢一个字比丢整篇好。 */
private fun kindOf(raw: String): BlockKind =
    BlockKind.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: BlockKind.PARAGRAPH

private fun styleOf(raw: String): SpanStyle? =
    SpanStyle.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
