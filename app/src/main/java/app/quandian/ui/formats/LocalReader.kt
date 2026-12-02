package app.quandian.ui.formats

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import app.quandian.core.model.DocKind
import app.quandian.core.model.BlockKind
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.theme.DarkPaper
import app.quandian.ui.theme.LightPaper
import app.quandian.ui.theme.TextScale
import app.quandian.ui.theme.ThemeMode
import java.io.File

internal object LocalReader {
    const val SOURCE = "source"
    const val DOCUMENT_ID = "document-id"
    const val DISPLAY_NAME = "name"
    const val SEPARATOR = "separator"
    const val SEARCH_HEADING = "search-heading"
    const val SEARCH_TEXT = "search-text"

    private const val THEME_MODE = "reader-theme"
    private const val TEXT_SCALE = "reader-text-scale"

    data class Appearance(val dark: Boolean, val textScale: TextScale) {
        val paper get() = if (dark) DarkPaper else LightPaper
    }

    fun applyAppearance(intent: Intent, settings: UiSettings) {
        intent.putExtra(THEME_MODE, settings.theme.name)
            .putExtra(TEXT_SCALE, settings.textScale.key)
    }

    fun appearance(activity: Activity): Appearance {
        val dark = when (activity.intent.getStringExtra(THEME_MODE)) {
            ThemeMode.LIGHT.name -> false
            ThemeMode.DARK.name -> true
            else -> (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
        return Appearance(dark, TextScale.of(activity.intent.getStringExtra(TEXT_SCALE)))
    }

    fun intent(context: Context, doc: ReaderDoc): Intent? {
        val path = doc.originalPath ?: return null
        val screen = when (doc.kind) {
            DocKind.PDF -> PdfActivity::class.java
            DocKind.EPUB_LAYOUT -> EpubLayoutActivity::class.java
            DocKind.PPTX -> PptxActivity::class.java
            DocKind.XLSX, DocKind.CSV -> XlsxActivity::class.java
            else -> return null
        }
        return Intent(context, screen)
            .putExtra(SOURCE, path)
            .putExtra(DOCUMENT_ID, doc.id)
            .putExtra(DISPLAY_NAME, doc.name)
            .putExtra(SEPARATOR, if (doc.kind != DocKind.CSV) null else if (doc.name.endsWith(".tsv", true)) "\t" else ",")
    }

    fun setStartingAnchor(request: Intent, anchor: FormatAnchor) {
        if (!anchor.jumps) return
        request.putExtra("start-kind", anchor.kind.name)
            .putExtra("start-page", anchor.page)
            .putExtra("start-slide", anchor.slideId)
            .putExtra("start-sheet", anchor.sheet)
            .putExtra("start-cell", anchor.cell)
            .putExtra("start-object", anchor.objectId)
            .putExtra("start-paragraph", anchor.paragraph)
    }

    fun setSearchLocation(request: Intent, doc: ReaderDoc, offset: Int) {
        if (offset < 0) return
        val block = doc.blocks.lastOrNull { it.startInDoc <= offset }
        val heading = doc.blocks.lastOrNull { it.kind == BlockKind.HEADING && it.startInDoc <= offset }
        request.putExtra(SEARCH_HEADING, heading?.plain)
        request.putExtra(SEARCH_TEXT, block?.plain?.take(1_200))
        if (doc.kind == DocKind.PPTX) {
            val page = heading?.plain?.removePrefix("第 ")?.removeSuffix(" 页")?.toIntOrNull()
            if (page != null && page > 0) setStartingAnchor(request, FormatAnchor.pptx(page, 0L))
        }
    }

    fun startingAnchor(request: Intent, kind: FormatKind): FormatAnchor? {
        if (request.getStringExtra("start-kind") != kind.name) return null
        return FormatAnchor(
            kind = kind,
            page = request.getIntExtra("start-page", 0),
            slideId = request.getLongExtra("start-slide", 0L),
            sheet = request.getStringExtra("start-sheet").orEmpty(),
            cell = request.getStringExtra("start-cell").orEmpty(),
            objectId = request.getLongExtra("start-object", 0L),
            paragraph = request.getIntExtra("start-paragraph", 0),
        ).takeIf { it.jumps }
    }

    fun source(context: Context, request: Intent): File {
        val path = request.getStringExtra(SOURCE) ?: error("原件不在设备上。")
        val file = File(path).canonicalFile
        val root = File(context.filesDir, "originals").canonicalFile
        require(file.name == "source" && file.parentFile?.parentFile == root && file.isFile) {
            "原件不在设备上，请重新从系统选择文件。"
        }
        return file
    }

    fun openPdf(file: File): PdfRenderer {
        val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        return try { PdfRenderer(fd) } catch (e: Exception) { fd.close(); throw e }
    }
}

/** Show meaningful positions in the UI while preserving exact fields in exports and saved anchors. */
internal fun FormatAnchor.readerLocation(): String {
    if (kind != FormatKind.PPTX) return where()
    if (!jumps) return ""

    val slide = if (page > 0) "第 $page 张幻灯片" else "幻灯片"
    return when {
        paragraph > 0 -> "$slide · 对象内第 $paragraph 段"
        objectId > 0L -> "$slide · 所标对象"
        else -> slide
    }
}

/** Stable format coordinates for the release verification and format-level diagnostics. */
internal object ProbeLog {
    fun log(event: String, vararg values: Pair<String, Any?>) {
        val coordinates = values.filter { it.first in setOf("page", "of", "zoom", "ref", "srcRef", "row", "col", "idx", "slideId", "objectId", "paragraph", "mode", "count", "from", "to", "slides", "maxRow", "maxCol", "complex") }
        if (app.quandian.BuildConfig.DEBUG) Log.i("QuandianFormats", event + " " + coordinates.joinToString(" ") { "${it.first}=${it.second}" })
    }
}
