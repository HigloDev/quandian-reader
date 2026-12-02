package app.quandian.data.imports

import android.content.Context
import app.quandian.core.legacy.CompoundFile
import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.core.model.ParsedDoc
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipFile
import qd.oo.pptx.ChartShape
import qd.oo.pptx.GroupShape
import qd.oo.pptx.Ppt97
import qd.oo.pptx.PptxDoc
import qd.oo.pptx.PptxParser
import qd.oo.pptx.PShape
import qd.oo.pptx.TableShape
import qd.oo.pptx.TextBox
import qd.oo.xlsx.Biff8
import qd.oo.xlsx.Workbook
import qd.oo.xlsx.XlsxParser

internal const val MAX_FILE_BYTES = 48 * 1024 * 1024

internal class LocalOriginals(private val context: Context) {
    private val root get() = File(context.filesDir, "originals")

    fun resolveOriginal(dir: String, legacyDir: String): File? = resolve(dir.ifBlank { legacyDir })

    fun store(bytes: ByteArray): File {
        val directory = root.apply { mkdirs() }.toPath()
        val folder = Files.createTempDirectory(directory, "doc-").toFile()
        return try {
            File(folder, "source").apply { writeBytes(bytes) }
        } catch (e: Exception) {
            File(folder, "source").delete()
            folder.delete()
            throw e
        }
    }
    fun resolve(directory: String): File? = runCatching {
        if (directory.isBlank()) return null
        val path = File(directory)
        val folder = (if (path.isAbsolute) path else File(root, directory)).canonicalFile
        if (folder.parentFile != root.canonicalFile || !folder.name.startsWith("doc-")) return null
        File(folder,"source").takeIf { it.isFile && it.canonicalFile.parentFile == folder }
    }.getOrNull()

    fun remove(directory: String) {
        resolve(directory)?.let { file ->
            file.delete()
            file.parentFile?.delete()
        }
    }

    fun fingerprint(bytes: ByteArray): String =
        "sha256:" + MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

internal object FormatInput {
    const val LEGACY_EXCEL_MIME = "application/vnd.ms-excel"
    const val LEGACY_POWERPOINT_MIME = "application/vnd.ms-powerpoint"
    private val mimes = mapOf(
        LEGACY_EXCEL_MIME to DocKind.XLSX,
        LEGACY_POWERPOINT_MIME to DocKind.PPTX,
        "application/pdf" to DocKind.PDF,
        "application/epub+zip" to DocKind.EPUB,
        "application/msword" to DocKind.DOC,
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to DocKind.DOCX,
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to DocKind.PPTX,
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to DocKind.XLSX,
        "text/csv" to DocKind.CSV,
        "text/tab-separated-values" to DocKind.CSV,
    )

    fun byMime(mime: String?): DocKind? = mimes[mime?.substringBefore(';')?.trim()?.lowercase()]

    fun defaultExtension(kind: DocKind, mime: String): String =
        when {
            mime.substringBefore(';').trim().equals(LEGACY_EXCEL_MIME, true) -> "xls"
            mime.substringBefore(';').trim().equals(LEGACY_POWERPOINT_MIME, true) -> "ppt"
            kind == DocKind.CSV && mime.startsWith("text/tab-separated-values") -> "tsv"
            else -> kind.name.lowercase()
        }

    fun isPdf(data: ByteArray): Boolean =
        data.copyOfRange(0, minOf(1024, data.size)).toString(Charsets.ISO_8859_1).contains("%PDF-")

    fun zipKind(file: File): DocKind = ZipFile(file).use { zip ->
        require(zip.size() <= 12000) { "文件包内的项目数量超过可读范围。" }
        var expanded = 0L
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val size = entries.nextElement().size
            require(size in 0..(96L * 1024 * 1024) && expanded <= 96L * 1024 * 1024 - size) {
                "文件包解压后超过 96 MB。"
            }
            expanded += size
        }
        when {
            zip.getEntry("word/document.xml") != null -> DocKind.DOCX
            zip.getEntry("ppt/presentation.xml") != null -> DocKind.PPTX
            zip.getEntry("xl/workbook.xml") != null -> DocKind.XLSX
            zip.getEntry("META-INF/container.xml") != null -> DocKind.EPUB
            else -> DocKind.ZIP
        }
    }
}

internal fun withOffsets(title: String, blocks: List<Block>): ParsedDoc {
    val text = StringBuilder()
    val adjusted = blocks.mapIndexed { index, block ->
        if (index > 0) text.append("\n\n")
        val result = block.copy(startInDoc = text.length, ordinal = index)
        text.append(block.plain)
        result
    }
    return ParsedDoc(title, adjusted, text.toString())
}

internal fun readPresentation(bytes: ByteArray): PptxDoc =
    if (CompoundFile.looksLike(bytes)) Ppt97.parse(bytes) else PptxParser.parse(bytes)

internal fun presentationIndex(title: String, slides: PptxDoc): ParsedDoc {
    fun texts(shape: PShape): List<String> = when (shape) {
        is TextBox -> shape.paras.map { it.text }
        is TableShape -> shape.rows.map { it.joinToString("　") }
        is ChartShape -> listOfNotNull(shape.chart.title, shape.chart.valAxisTitle)
        is GroupShape -> shape.children.flatMap(::texts)
        else -> emptyList()
    }
    return withOffsets(title, slides.slides.flatMap { slide ->
        listOf(Block(BlockKind.HEADING, "第 ${slide.num} 页", level = 2)) +
            slide.shapes.flatMap(::texts).take(30).map { Block(BlockKind.PARAGRAPH, it.take(1200)) }
    })
}

internal fun readExcelWorkbook(bytes: ByteArray): Workbook =
    if (CompoundFile.looksLike(bytes)) Biff8.parse(bytes) else XlsxParser.parse(bytes)

internal fun workbookIndex(title: String, book: Workbook): ParsedDoc =
    withOffsets(title, book.sheets.filter { it.visibility == qd.oo.xlsx.SheetVisibility.VISIBLE }
        .map { Block(BlockKind.HEADING, it.name, level = 2) })
