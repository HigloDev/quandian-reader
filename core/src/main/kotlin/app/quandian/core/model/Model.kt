package app.quandian.core.model

/**
 * 三支笔。用读书时最直白的三件事命名：
 *  - JU   重点：要记住的、结论、判断
 *  - DIAN 疑问：没看懂、要确认
 *  - SONG 摘录：要引用的
 */
enum class Pen {
    JU, DIAN, SONG;

    val label: String
        get() = when (this) {
            JU -> "重点"
            DIAN -> "疑问"
            SONG -> "摘录"
        }

    /** 短名，页边序号后面用 */
    val short: String
        get() = when (this) {
            JU -> "重点"
            DIAN -> "疑问"
            SONG -> "摘录"
        }
}

enum class DocKind {
    MARKDOWN, HTML, TEXT, ZIP, DOCX, DOC, PDF, EPUB, EPUB_LAYOUT, PPTX, XLSX, CSV;

    val hasNativePageReader: Boolean
        get() = this == PDF || this == PPTX || this == XLSX || this == CSV || this == EPUB_LAYOUT

    val retainsOriginal: Boolean
        get() = hasNativePageReader || this == DOC || this == DOCX || this == EPUB
}

/** 行内片段：一段文字，可带强调。偏移量是 block 内偏移。 */
data class Span(
    val start: Int,
    val end: Int,
    val style: Set<SpanStyle> = emptySet(),
    val href: String? = null,
)

enum class SpanStyle { BOLD, ITALIC, STRIKE, CODE, MARK }

enum class BlockKind {
    HEADING, PARAGRAPH, LIST_ITEM, QUOTE, CODE, TABLE, DIVIDER, IMAGE, CALLOUT, FIGCAPTION
}

/**
 * 一个内容块。
 *
 * [plain] 是块的纯文本（不含标记）；[startInDoc] 是它在全文纯文本里的起始偏移。
 * 划线、锚点、检索全都建立在这两个字段上——这也是为什么解析器必须自己写。
 */
data class Block(
    val kind: BlockKind,
    val plain: String,
    val spans: List<Span> = emptyList(),
    val level: Int = 0,
    val startInDoc: Int = 0,
    val ordinal: Int = 0,
    val href: String? = null,
    val lang: String? = null,
    val rows: List<List<String>> = emptyList(),
    val calloutKind: String? = null,
    val calloutTitle: String? = null,
) {
    val endInDoc: Int get() = startInDoc + plain.length
}

/** 解析结果。 */
data class ParsedDoc(
    val title: String,
    val blocks: List<Block>,
    val plainText: String,
)

/** 一条墨迹的锚点。存的是内容，不是坐标。 */
data class Anchor(
    val quote: String,
    val prefix: String,
    val suffix: String,
    val ordinal: Int,
    val atChar: Int,
)

/** 解析出来的落点。via 记录命中方式，便于调试与「待认领」判断。 */
data class Resolved(
    val start: Int,
    val end: Int,
    val via: String,
)

/** Broad revision instructions describe a part of the article without inventing a quotation. */
enum class ReviewScope(val label: String, val broad: Boolean = false) {
    SELECTION("选中文字"), PARAGRAPH("整段"), ARTICLE("全文", true),
    OPENING("开头", true), ENDING("结尾", true),
}

data class ReviewChange(
    val id: String,
    val scope: ReviewScope,
    val start: Int,
    val end: Int,
    val text: String,
    val editing: Boolean,
) {
    fun newMark(docId: String, plain: String, now: Long): Mark {
        require(!editing && text.isNotBlank())
        val anchor = if (scope.broad) Anchor("", "", "", 0, 0) else {
            require(start in plain.indices && end in (start + 1)..plain.length)
            app.quandian.core.anchor.AnchorResolver.makeAnchor(plain, start, end)
                .copy(quote = plain.substring(start, end))
        }
        return Mark(id, docId, Pen.JU, text, anchor, now, reviewScope = scope)
    }
}

/** 一条墨迹。 */
data class Mark(
    val id: String,
    val docId: String,
    val pen: Pen,
    val note: String,
    val anchor: Anchor,
    val createdAt: Long,
    /**
     * 专用格式的坐标。null = 正文批注，走 [anchor] 的引文定位。
     *
     * 两条路互斥：格式批注没有正文段号，正文批注没有页/格坐标。
     * 把它们混在一起就会出现「PDF 批注说自己在第 3 段」这种假定位。
     */
    val format: app.quandian.core.format.FormatAnchor? = null,
    val reviewScope: ReviewScope? = null,
)

/** 阅读位置：存的是字符偏移，旋转、换字号都不漂。 */
data class ReadingPos(
    val charOffset: Int,
    val updatedAt: Long,
)
