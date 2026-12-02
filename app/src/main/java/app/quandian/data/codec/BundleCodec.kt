package app.quandian.data.codec

import app.quandian.core.model.Block
import app.quandian.core.model.DocKind
import app.quandian.core.model.ParsedDoc
import app.quandian.core.html.HtmlToBlocks
import app.quandian.core.md.MarkdownParser
import app.quandian.data.model.BundleEntry
import app.quandian.data.model.BundleEntryDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * 网页包（ZIP）的拆解与还原。
 *
 * 用 `java.util.zip.ZipInputStream`，不自己写 inflate：解压是边界条件极多的活
 * （压缩方法、数据描述符、目录项、UTF-8 flag），JDK 的实现是被几十亿次下载验证过的。
 * 这里只负责「把 zip 摊平成一组内存文件」和「再把它们塞回 JSON」。
 */
object BundleCodec {

    /** 单个文件的上限。网页包通常是图文，600MB 是给一张大图留的余量，不是常规值。 */
    const val MAX_ENTRY_BYTES: Int = 64 * 1024 * 1024

    /** 整包上限，防止 zip 炸弹把手机内存吃干。 */
    const val MAX_TOTAL_BYTES: Long = 600L * 1024 * 1024

    const val MAX_ENTRIES: Int = 4000

    /** 入口的候选名，按优先级排。 */
    private val ENTRY_CANDIDATES = listOf("index.html", "index.htm")

    /**
     * 解包。目录项、macOS 的 `__MACOSX/`、`.DS_Store` 一律丢掉——
     * 它们不是内容，留着只会在虚拟站点里制造 404。
     */
    fun unzip(bytes: ByteArray): List<BundleEntry> {
        val out = ArrayList<BundleEntry>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = normalize(entry.name)
                if (entry.isDirectory || name.isEmpty() || isJunk(name)) {
                    zis.closeEntry()
                    continue
                }
                if (out.size >= MAX_ENTRIES) break
                val data = readCapped(zis, MAX_ENTRY_BYTES)
                if (data == null) {
                    zis.closeEntry()
                    continue
                }
                total += data.size
                if (total > MAX_TOTAL_BYTES) break
                out.add(BundleEntry(path = name, mime = mimeOf(name), bytes = data))
                zis.closeEntry()
            }
        }
        return out
    }

    /**
     * 挑入口页：`index.html` → `index.htm` → 任意 `.html`。
     *
     * 优先根目录（路径里不含 `/`），因为绝大多数「另存为网页」的导出都是根目录一个 index；
     * 嵌套的 `docs/index.html` 只在没有根目录候选时才用。
     */
    fun pickEntry(entries: List<BundleEntry>): BundleEntry? {
        if (entries.isEmpty()) return null
        for (candidate in ENTRY_CANDIDATES) {
            entries.firstOrNull { it.path.equals(candidate, ignoreCase = true) }?.let { return it }
            entries.firstOrNull { it.path.endsWith("/$candidate", ignoreCase = true) }?.let { return it }
        }
        return entries.firstOrNull { it.isHtml() && !it.path.contains('/') }
            ?: entries.firstOrNull { it.isHtml() }
    }

    /**
     * 包内文件 → 目录。
     *
     * 为什么不再全塞进一个 TEXT 列：解包上限 600 MB，base64 后 800 MB，
     * 全放进 Room 的一行 —— SQLite 单行上限 1 GB，且整串要读进内存。
     * 落盘后每个文件独立，WebView 的虚拟站点按路径直接读文件，不再解码 base64。
     *
     * 返回落盘目录的绝对路径；写失败返回 null，由调用方退回 JSON 方案。
     */
    fun writeTo(dir: java.io.File, entries: List<BundleEntry>): String? {
        if (entries.isEmpty()) return ""
        return try {
            if (dir.exists()) dir.deleteRecursively()
            dir.mkdirs()
            val index = ArrayList<Pair<String, String>>(entries.size)
            entries.forEach { e ->
                // 路径里不许出现 ..，否则会写到 bundles/ 之外
                val safe = e.path.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                if (safe.isEmpty()) return@forEach
                val f = java.io.File(dir, safe.joinToString("/"))
                f.parentFile?.mkdirs()
                f.writeBytes(e.bytes)
                index.add(safe.joinToString("/") to e.mime)
            }
            java.io.File(dir, "index.txt").writeText(
                index.joinToString("\n") { (p, m) -> "$p\t$m" }
            )
            dir.absolutePath
        } catch (_: Exception) {
            null
        }
    }

    /** 目录 → 包内文件。目录不存在时返回空表。 */
    fun readFrom(dirPath: String): List<BundleEntry> {
        if (dirPath.isBlank()) return emptyList()
        val dir = java.io.File(dirPath)
        val index = java.io.File(dir, "index.txt")
        if (!index.exists()) return emptyList()
        return try {
            index.readLines().mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) return@mapNotNull null
                val path = line.substring(0, tab)
                val mime = line.substring(tab + 1)
                val f = java.io.File(dir, path)
                if (!f.exists()) return@mapNotNull null
                BundleEntry(path = path, mime = mime, bytes = f.readBytes())
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 包内文件 → JSON。`bundleJson` 就是它的输出。 */
    fun encode(entries: List<BundleEntry>): String {
        if (entries.isEmpty()) return ""
        val dtos = entries.map {
            BundleEntryDto(
                path = it.path,
                mime = it.mime,
                b64 = android.util.Base64.encodeToString(it.bytes, android.util.Base64.NO_WRAP),
            )
        }
        return BlocksCodec.json.encodeToString(ListSerializer(BundleEntryDto.serializer()), dtos)
    }

    /** JSON → 包内文件。坏数据返回空表，不让一次旧数据污染整架书。 */
    fun decode(raw: String): List<BundleEntry> {
        if (raw.isBlank()) return emptyList()
        return try {
            BlocksCodec.json.decodeFromString(ListSerializer(BundleEntryDto.serializer()), raw).mapNotNull { dto ->
                val bytes = runCatching {
                    android.util.Base64.decode(dto.b64, android.util.Base64.NO_WRAP)
                }.getOrNull() ?: return@mapNotNull null
                BundleEntry(path = dto.path, mime = dto.mime.ifBlank { mimeOf(dto.path) }, bytes = bytes)
            }
        } catch (_: SerializationException) {
            emptyList()
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }

    /**
     * 把入口 HTML 里的相对资源路径改成绝对路径 `/path`。
     *
     * WebView 的虚拟站点是按 `https://quandian.local/<path>` 找资源的，
     * 而导出的 HTML 里写的是 `./style.css`、`img/a.png`——`./` 在自定义
     * handler 里会被当成 `https://quandian.local/./style.css`，查表查不到。
     * 在这里归一，渲染层就不用管路径解析。
     */
    fun absolutize(html: String): String {
        if (html.isEmpty()) return html
        val attr = Regex(
            """(\s(?:href|src|poster|data-src)\s*=\s*)(["'])([^"']*)\2""",
            RegexOption.IGNORE_CASE
        )
        return attr.replace(html) { m ->
            val prefix = m.groupValues[1]
            val quote = m.groupValues[2]
            val url = m.groupValues[3]
            prefix + quote + resolveUrl(url) + quote
        }
    }

    /** 相对路径归一。绝对 URL、data:、anchor、协议相对一律不动。 */
    fun resolveUrl(url: String): String {
        val u = url.trim()
        if (u.isEmpty()) return u
        if (u.startsWith("data:") || u.startsWith("blob:") || u.startsWith("#")) return u
        if (u.startsWith("//") || Regex("^[a-zA-Z][\\w+.-]*:").containsMatchIn(u)) return u
        var rest = u.removePrefix("./")
        // 逐段消掉 ../
        val parts = rest.split('/')
        val stack = ArrayList<String>()
        for (p in parts) {
            when (p) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> stack.add(p)
            }
        }
        rest = stack.joinToString("/")
        return if (u.startsWith("/")) "/" + rest else "/" + rest
    }

    /** 包内文件的 MIME。够虚拟站点用，不追求全。 */
    fun mimeOf(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs" -> "application/javascript"
            "json" -> "application/json"
            "map" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "avif" -> "image/avif"
            "bmp" -> "image/bmp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "eot" -> "application/vnd.ms-fontobject"
            "txt", "md", "markdown" -> "text/plain"
            "xml" -> "application/xml"
            "pdf" -> "application/pdf"
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
    }

    /** 扩展名 → 文档类型。未知返回 null，由调用方决定要不要当文本兜底。 */
    fun kindOf(name: String): DocKind? {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "md", "markdown", "mdown", "mkd" -> DocKind.MARKDOWN
            "html", "htm", "xhtml" -> DocKind.HTML
            "txt", "text", "log" -> DocKind.TEXT
            "zip" -> DocKind.ZIP
            "docx" -> DocKind.DOCX
            "doc" -> DocKind.DOC
            "pdf" -> DocKind.PDF
            "epub" -> DocKind.EPUB
            "pptx" -> DocKind.PPTX
            "xlsx" -> DocKind.XLSX
            "csv", "tsv" -> DocKind.CSV
            else -> null
        }
    }

    /**
     * .docx 也是 zip。先按内容判：含 word/document.xml 就是 docx，
     * 否则才是网页包。扩展名不可信——微信会把后缀改掉。
     */
    fun looksLikeDocx(bytes: ByteArray): Boolean = app.quandian.core.docx.DocxParser.looksLikeDocx(bytes)

    /** ZIP 是否真的是 ZIP：看魔数，不信扩展名（微信改过后缀的文件太多了）。 */
    fun looksLikeZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2].toInt() == 3 || bytes[2].toInt() == 5 || bytes[2].toInt() == 7)

    /** 文本是否有明显的二进制味：有 NUL 就当二进制。 */
    fun looksLikeText(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 4096)
        for (i in 0 until n) if (bytes[i] == 0.toByte()) return false
        return true
    }

    fun parseHtml(html: String, fallbackTitle: String): ParsedDoc =
        HtmlToBlocks.parse(html, fallbackTitle)

    fun parseMarkdown(md: String, fallbackTitle: String): ParsedDoc =
        MarkdownParser.parse(md, fallbackTitle)

    /** 纯文本：整篇当一个段落太粗，按空行切块更像「文章」。 */
    fun parseText(text: String, fallbackTitle: String): ParsedDoc {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n')
        val paras = clean.split(Regex("\n{2,}"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val blocks = ArrayList<Block>(paras.size)
        if (paras.isEmpty()) {
            return ParsedDoc(title = fallbackTitle, blocks = emptyList(), plainText = "")
        }
        paras.forEachIndexed { i, p ->
            blocks.add(app.quandian.core.model.Block(kind = app.quandian.core.model.BlockKind.PARAGRAPH, plain = p, ordinal = i))
        }
        val sb = StringBuilder()
        val fixed = blocks.mapIndexed { i, b ->
            if (i > 0) sb.append('\n')
            val nb = b.copy(startInDoc = sb.length)
            sb.append(nb.plain)
            nb
        }
        val title = paras.firstOrNull()?.lineSequence()?.firstOrNull()?.take(80)?.ifBlank { fallbackTitle }
            ?: fallbackTitle
        return ParsedDoc(title = title, blocks = fixed, plainText = sb.toString())
    }

    // ── 内部 ──────────────────────────────────────────────

    private fun normalize(raw: String): String {
        var p = raw.replace('\\', '/').trim()
        while (p.startsWith("/")) p = p.substring(1)
        while (p.startsWith("./")) p = p.substring(2)
        return p
    }

    private fun isJunk(path: String): Boolean =
        path.startsWith("__MACOSX/") ||
            path.endsWith(".DS_Store") ||
            path.substringAfterLast('/') == ".DS_Store" ||
            path.startsWith("._")

    /** 读到 EOF 或上限。超限返回 null，让调用方跳过这一项而不是炸掉整个导入。 */
    private fun readCapped(zis: ZipInputStream, cap: Int): ByteArray? {
        val buf = ByteArray(16 * 1024)
        val out = java.io.ByteArrayOutputStream(minOf(cap, 64 * 1024))
        var total = 0
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            total += n
            if (total > cap) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
