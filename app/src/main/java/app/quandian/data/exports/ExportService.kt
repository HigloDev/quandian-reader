package app.quandian.data.exports

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import app.quandian.core.dossier.DossierBuilder
import app.quandian.core.model.Mark
import app.quandian.data.repo.DocumentRepository
import app.quandian.data.repo.MarkRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import qd.oo.xlsx.ColRef

/** 圈点本写成哪一种文件。 */
enum class DossierFormat(val ext: String, val mime: String) {
    HTML("html", "text/html"),
    MARKDOWN("md", "text/markdown"),
}

internal val formatAnnotationOrder = compareBy<Mark>(
    { it.format?.page ?: 0 },
    { it.format?.sheet.orEmpty() },
    { ColRef.parse(it.format?.cell.orEmpty())?.second ?: 0 },
    { ColRef.parse(it.format?.cell.orEmpty())?.first ?: 0 },
    { it.format?.objectId ?: 0L },
    { it.format?.paragraph ?: 0 },
    { it.createdAt },
)

/** 写出来的文件，连同它该以什么身份发出去。 */
data class ExportedFile(
    val file: File,
    val mime: String,
    val title: String,
) {
    val name: String get() = file.name
    val sizeBytes: Long get() = file.length()
}

/**
 * 圈点本的出口。
 *
 * 这是产品真正的出口：读者拿走的不是文件，是**被自己筛过一遍**的文件。
 * 所以这里有两条硬要求：
 *
 * 1. **自包含**。生成的 HTML 不许有任何外链（core 的 [DossierBuilder] 已经做到：
 *    样式全内联、字体走系统栈）。发出去之后断网也能看。
 * 2. **写不出去要说实话**。磁盘满、目录建不出来，都返回 null / false，
 *    由界面明确告诉用户，而不是弹一个「已导出」。
 *
 * 文件落在 `filesDir/exports/`——`res/xml/file_paths.xml` 里 `<files-path name="exports"
 * path="exports/">` 已经声明过，FileProvider 能授权出去。
 */
class ExportService(
    private val context: Context,
    private val documents: DocumentRepository,
    private val marks: MarkRepository,
    private val now: () -> Long = { System.currentTimeMillis() },
    /**
     * 文件 → 可对外授权的 `content://`。
     *
     * 抽成函数只有一个理由：`FileProvider.getUriForFile` 要读 Manifest 里的
     * provider 声明，而 Robolectric 的单元测试跑在它自己的默认清单上，根本
     * 没有那个 provider。把它做成可注入的，`shareIntent` 的其余部分
     * （type / EXTRA_STREAM / 读权限标志）就能在 JVM 上被真正断言，
     * 而不是整条分享路径都没测过。
     */
    private val uriFor: (File) -> Uri? = { file ->
        runCatching { FileProvider.getUriForFile(context, authorityOf(context), file) }.getOrNull()
    },
) {

    // ── 纯文本产出：不落盘，直接给剪贴板 / 预览 ──────────────

    /** [docId] 为 null 时是全库的圈点本。 */
    suspend fun toHtml(docId: String? = null): String = withContext(Dispatchers.Default) {
        val bundle = collect(docId)
        DossierBuilder.toHtml(bundle.title, bundle.exhibits, bundle.dateText)
    }

    suspend fun toMarkdown(docId: String? = null): String = withContext(Dispatchers.Default) {
        val bundle = collect(docId)
        DossierBuilder.toMarkdown(bundle.title, bundle.exhibits, bundle.dateText)
    }

    /**
     * 「复制 Markdown」：没有墨迹时返回 null。
     *
     * core 的 `DossierBuilder` 总是产出一份带标题的文档，所以「空」这件事
     * 必须在这里判断——否则用户会复制到一份只有「0 处圈点」的空壳。
     */
    suspend fun copyMarkdown(docId: String? = null): String? = fileText(docId, DossierFormat.MARKDOWN)

    suspend fun fileText(docId: String?, format: DossierFormat): String? = withContext(Dispatchers.Default) {
        val bundle = collect(docId)
        if (bundle.exhibits.isEmpty()) return@withContext null
        bodyOf(bundle, format)
    }

    /**
     * 专用格式（PDF / PPTX / XLSX）的批注导出。
     *
     * 与正文圈点本分开：格式批注的定位单位是页、sldId、工作表 + A1，
     * 混进正文导出就会出现「第 3 段」这种对 PDF 毫无意义的段号。
     * 文件名与坐标都写在每一节里，拿到就能对着原文件找回去。
     */
    suspend fun formatMarkdown(docId: String): String? = withContext(Dispatchers.Default) {
        val doc = documents.load(docId) ?: return@withContext null
        val list = marks.forDoc(docId)
            .filter { it.format != null }
            .sortedWith(formatAnnotationOrder)
        if (list.isEmpty()) return@withContext null
        app.quandian.core.format.FormatExport.markdown(
            fileName = doc.entity.name,
            entries = list.map { (it.format!!) to it.note },
            title = doc.entity.title.ifBlank { doc.entity.name },
            dateText = formatDate(now()),
            contentDigest = doc.entity.contentDigest,
        )
    }

    // ── 落盘 ──────────────────────────────────────────────

    suspend fun write(docId: String?, format: DossierFormat): ExportedFile? = withContext(Dispatchers.IO) {
        val bundle = collect(docId)
        if (bundle.exhibits.isEmpty()) return@withContext null

        val dir = exportsDir() ?: return@withContext null
        val body = bodyOf(bundle, format)
        val file = runCatching {
            File.createTempFile(fileStem(bundle.title) + "-", ".${format.ext}", dir)
        }.getOrNull() ?: return@withContext null
        if (runCatching { file.writeText(body, Charsets.UTF_8) }.isFailure) {
            file.delete()
            return@withContext null
        }
        ExportedFile(file, format.mime, bundle.title)
    }

    suspend fun writeHtml(docId: String? = null): ExportedFile? = write(docId, DossierFormat.HTML)

    suspend fun writeMarkdown(docId: String? = null): ExportedFile? = write(docId, DossierFormat.MARKDOWN)

    /**
     * 分享圈点本。返回 false = 没写成，界面该说「导出失败」而不是打开空分享面板。
     *
     * `FLAG_GRANT_READ_URI_PERMISSION` 必须给：接收方（微信、邮件、文件管理器）
     * 是另一个进程，没有这个标志它打不开 `content://` 指向的文件。
     */
    suspend fun shareHtml(docId: String? = null): Boolean = share(docId, DossierFormat.HTML)

    suspend fun shareMarkdown(docId: String? = null): Boolean = share(docId, DossierFormat.MARKDOWN)

    private suspend fun share(docId: String?, format: DossierFormat): Boolean {
        val exported = write(docId, format) ?: return false
        val intent = shareIntent(exported) ?: return false
        withContext(Dispatchers.Main) {
            val chooser = Intent.createChooser(intent, "分享圈点本").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
        return true
    }

    /**
     * 构造分享 Intent。
     *
     * FileProvider 的 authority 是 `${applicationId}.fileprovider`，与 Manifest 里一致。
     * 取不到 uri（file_paths 没覆盖这个目录）就返回 null——宁可明确失败，
     * 也不要抛 `IllegalArgumentException` 让整个流程崩在分享那一步。
     */
    fun shareIntent(exported: ExportedFile): Intent? {
        val uri: Uri = uriFor(exported.file) ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = exported.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, exported.title)
            putExtra(Intent.EXTRA_TITLE, exported.title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun authority(): String = authorityOf(context)

    /** 导出目录。建不出来返回 null（磁盘满 / 没有 filesDir 的宿主）。 */
    fun exportsDir(): File? {
        val dir = File(context.filesDir, "exports")
        if (!dir.exists() && !dir.mkdirs()) return null
        return if (dir.isDirectory && dir.canWrite()) dir else null
    }

    /** 清掉旧导出。导出物是「一次性拿走」的东西，攒着只会占空间。 */
    suspend fun clearExports(keep: File? = null) = withContext(Dispatchers.IO) {
        val dir = exportsDir() ?: return@withContext
        dir.listFiles()?.forEach { f ->
            if (keep == null || f.absolutePath != keep.absolutePath) f.delete()
        }
    }

    // ── 内部 ──────────────────────────────────────────────

    private data class Bundle(
        val title: String,
        val exhibits: List<app.quandian.core.dossier.Exhibit>,
        val dateText: String,
    )

    private fun bodyOf(bundle: Bundle, format: DossierFormat): String = when (format) {
        DossierFormat.HTML -> DossierBuilder.toHtml(bundle.title, bundle.exhibits, bundle.dateText)
        DossierFormat.MARKDOWN -> DossierBuilder.toMarkdown(bundle.title, bundle.exhibits, bundle.dateText)
    }

    /**
     * 收集证物。
     *
     * 顺序按 `createdAt` 升序（MarkRepository.forDoc 已经排好），
     * 也就是「你划的先后顺序」——圈点本的编号是阅读的次序，不是文档的次序。
     */
    private suspend fun collect(docId: String?): Bundle {
        val dateText = formatDate(now())
        val docRows = if (docId == null) documents.all() else listOfNotNull(documents.get(docId))
        val names = docRows.associate { it.id to it.name }
        val allMarks: List<Mark> = if (docId == null) {
            marks.allOnce().filter { it.docId in names }
        } else {
            marks.forDoc(docId)
        }
        val sources = docRows.associate { it.id to ReadingNoteSource(it) }
        val locations = allMarks.mapNotNull { mark ->
            if (mark.format != null) null else sources[mark.docId]?.sectionAt(mark.anchor)?.let { mark.id to it }
        }.toMap()
        val title = DossierBuilder.titleOf(
            docTitle = if (docId != null) docRows.firstOrNull()?.title else null,
            single = docId != null,
        )
        return Bundle(
            title = title,
            exhibits = DossierBuilder.fromMarks(allMarks, names, dateText, locations),
            dateText = dateText,
        )
    }

    private fun fileStem(title: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(Date(now()))
        val safe = title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "-").trim('-').take(40).ifBlank { "圈点本" }
        return "$safe-$stamp"
    }

    private fun formatDate(ts: Long): String =
        SimpleDateFormat("yyyy 年 M 月 d 日", Locale.CHINA).format(Date(ts))

    private companion object {
        /** 与 Manifest 里 `<provider android:authorities="${applicationId}.fileprovider">` 一致。 */
        fun authorityOf(context: Context): String = "${context.packageName}.fileprovider"
    }
}
