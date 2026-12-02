package app.quandian.core.format

/**
 * 专用格式读者的批注坐标。
 *
 * PDF、PPTX、XLSX 没有「第 N 段」这回事——它们的定位单位是页、源页 id、
 * 工作表的 A1。硬把这些批注塞进正文锚点，会得到一个能存进去、却回不去的段号，
 * 所以这一族单独一套坐标，字段全部可选，只说得出什么就存什么。
 *
 * 一条批注只说得出一种坐标：[kind] 决定哪几个字段有意义。
 */
enum class FormatKind { PDF, PPTX, XLSX, EPUB }

/**
 * 一条格式批注的落点。
 *
 * [confirmed] 是这套设计的核心：**不确定就不给定位**。
 * 当页码、sldId、A1 其中有任何一个拿不准（例如文件被替换、行号超出范围），
 * 调用方把 `confirmed` 置 false，导出里只写文件与显示值，不写一个可能骗人的坐标。
 */
data class FormatAnchor(
    val kind: FormatKind,
    /** PDF：1 起的页号。PPTX：1 起的源页序号。EPUB：1 起的阅读顺序。其余为 0。 */
    val page: Int = 0,
    /** PPTX：presentation.xml 里的原始 sldId。这是跨保存稳定的那个数。0 = 未知。 */
    val slideId: Long = 0L,
    /** XLSX：工作表名。空串 = 未知。 */
    val sheet: String = "",
    /** XLSX：A1 记法的单元格，例如 B7。空串 = 未知。 */
    val cell: String = "",
    /** 批注时说得出的人话值：PDF/PPTX 的页标题或首行，XLSX 的单元格显示值。 */
    val value: String = "",
    /** 坐标是否可信。false 时界面与导出都只保留原值，不给可跳转的位置。 */
    val confirmed: Boolean = true,
    val objectId: Long = 0L,
    val paragraph: Int = 0,
) {
    /** 导出与界面共用的一句话位置。不可信时返回空串——宁可不说，也不说错。 */
    fun where(): String {
        if (!confirmed || kind == FormatKind.PPTX && !jumps) return ""
        return when (kind) {
            FormatKind.PDF -> if (page > 0) "第 $page 页" else ""
            FormatKind.EPUB -> if (page > 0) "第 $page 节" else ""
            FormatKind.PPTX -> listOfNotNull(
                page.takeIf { it > 0 }?.let { "第 $it 页" },
                slideId.takeIf { it > 0L }?.let { "sldId $it" },
                objectId.takeIf { it > 0L }?.let { "对象 ID $it" },
                paragraph.takeIf { it > 0 }?.let { "第 $it 段" },
            ).joinToString(" · ")
            FormatKind.XLSX -> when {
                sheet.isNotBlank() && cell.isNotBlank() -> "工作表「$sheet」· $cell"
                sheet.isNotBlank() -> "工作表「${sheet}」"
                cell.isNotBlank() -> cell
                else -> ""
            }
        }
    }

    /** 有没有一条能用来回跳的坐标。 */
    val jumps: Boolean
        get() = confirmed && when (kind) {
            FormatKind.PDF, FormatKind.EPUB -> page > 0
            FormatKind.PPTX -> when {
                paragraph > 0 -> slideId > 0L && objectId > 0L
                objectId > 0L -> slideId > 0L
                else -> page > 0 || slideId > 0L
            }
            FormatKind.XLSX -> sheet.isNotBlank() && cell.isNotBlank()
        }

    companion object {
        fun pdf(page: Int, value: String = "", confirmed: Boolean = true) =
            FormatAnchor(FormatKind.PDF, page = page, value = value, confirmed = confirmed)

        fun epub(section: Int, title: String) =
            FormatAnchor(FormatKind.EPUB, page = section, value = title.take(200))

        fun pptx(
            page: Int, slideId: Long, value: String = "", confirmed: Boolean = true,
            objectId: Long = 0L, paragraph: Int = 0,
        ) = FormatAnchor(
            FormatKind.PPTX, page = page, slideId = slideId, value = value, confirmed = confirmed,
            objectId = objectId, paragraph = paragraph,
        )

        fun xlsx(sheet: String, cell: String, value: String = "", confirmed: Boolean = true) =
            FormatAnchor(
                FormatKind.XLSX,
                sheet = sheet,
                cell = cell,
                value = value.take(200),
                confirmed = confirmed,
            )
    }
}

/**
 * 格式批注的 Markdown。
 *
 * 每一节写清楚**文件名 + 坐标 + 当时的显示值 + 批注**。
 * 坐标不可信时坐标那行整行不写，只留文件名与值——一份没有坐标的导出，
 * 好过一份坐标是错的导出。
 */
object FormatExport {

    fun markdown(
        fileName: String,
        entries: List<Pair<FormatAnchor, String>>,
        title: String = "",
        dateText: String = "",
        contentDigest: String = "",
    ): String {
        val sb = StringBuilder()
        sb.append("# ").append(title.ifBlank { fileName }).append("\n\n")
        sb.append("> ").append(fileName).append("　·　").append(entries.size).append(" 处批注")
        if (contentDigest.isNotBlank()) sb.append("　·　修订 ").append(contentDigest.take(12))
        if (dateText.isNotBlank()) sb.append("　·　").append(dateText)
        sb.append("\n\n")
        if (entries.isEmpty()) {
            sb.append("（这份文件还没有批注。）\n")
            return sb.toString()
        }
        entries.forEachIndexed { i, (a, note) ->
            val where = a.where()
            sb.append("## ").append(i + 1).append(". ")
            sb.append(where.ifBlank { "位置不明" }).append("\n\n")
            sb.append("文件：").append(fileName).append("\n\n")
            if (a.value.isNotBlank()) {
                sb.append("原文：").append(a.value.trim().replace(Regex("\\s+"), " ")).append("\n\n")
            }
            if (note.isBlank()) {
                sb.append("批注：（只标注，未写字）\n\n")
            } else {
                sb.append("批注：").append(note.trim()).append("\n\n")
            }
            if (where.isBlank()) {
                // 明确讲清楚为什么没有坐标，而不是让读者以为漏了
                sb.append("说明：这一处无法确认坐标，只保留文件与原文值。\n\n")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }
}
