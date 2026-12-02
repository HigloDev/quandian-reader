package app.quandian.core.epub

import java.net.URI
import qd.xml.XNode
import qd.xml.Xml
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class Book(
    val title: String?,
    val chapters: List<Chapter>,
    val media: Map<String, String> = emptyMap(),
    val hasProtectedResources: Boolean = false,
) {
    val hasFixedLayout: Boolean get() = chapters.any { it.viewport != null }
}

class Chapter(
    val path: String,
    val html: String,
    val mediaType: String = "application/xhtml+xml",
    val viewport: Viewport? = null,
    val title: String? = null,
)

data class Viewport(val width: Int, val height: Int)

object EpubParser {
    private const val MAX_FILE = 48L * 1024 * 1024
    private const val MAX_UNCOMPRESSED = 64L * 1024 * 1024
    private const val MAX_ENTRY = 32L * 1024 * 1024
    private const val MAX_CHAPTERS = 2000

    class EpubException(message: String) : RuntimeException(message)

    fun parse(bytes: ByteArray): Book {
        require(bytes.size <= MAX_FILE) { "EPUB 原件超过可读范围。" }
        val zip = unzip(bytes)
        return catalog(zip::get)
    }

    // The native reader loads spine metadata and documents; styles, images and fonts
    // are streamed by path only when the current chapter requests them.
    fun parse(zip: ZipFile): Book {
        require(zip.size() <= 12000) { "EPUB 文件包项目过多。" }
        val entries = zip.entries()
        val seen = HashSet<String>()
        var total = 0L
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement()
            if (entry.isDirectory) continue
            require(validEntry(entry.name) && seen.add(entry.name)) { "EPUB 包有重复或无效路径。" }
            require(entry.size in 0..MAX_ENTRY && total <= MAX_UNCOMPRESSED - entry.size) {
                "EPUB 解压后的内容超过可读范围。"
            }
            total += entry.size
        }
        return catalog { read(zip, it) }
    }

    fun read(zip: ZipFile, path: String): ByteArray? {
        if (!validEntry(path)) return null
        val entry = zip.getEntry(path)?.takeUnless { it.isDirectory } ?: return null
        require(entry.size in 0..MAX_ENTRY) { "EPUB 资源超过可读范围。" }
        return zip.getInputStream(entry).use { input ->
            val data = readBounded(input, entry.size)
            require(data.size.toLong() == entry.size) { "EPUB 资源不完整。" }
            data
        }
    }

    private fun readBounded(input: InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return out.toByteArray()
            total += n
            require(total <= limit) { "EPUB 资源超过可读范围。" }
            out.write(buffer, 0, n)
        }
    }

    private data class ManifestItem(val href: String, val mediaType: String, val properties: List<String>)

    private fun catalog(read: (String) -> ByteArray?): Book {
        val opfPath = resolve("", containerRoot(read("META-INF/container.xml")))
        val opf = xml(read(opfPath) ?: throw EpubException("missing opf: $opfPath"))
        val dir = opfPath.substringBeforeLast('/', "")
        val defaultFixed = isFixedLayout(opf)
        val encrypted = encryptedPaths(read("META-INF/encryption.xml"))
        val manifest = HashMap<String, ManifestItem>()
        for (item in opf["manifest"]?.all("item").orEmpty()) {
            val id = item.attr("id").orEmpty()
            if (id.isEmpty()) continue
            val entry = ManifestItem(item.attr("href").orEmpty(), item.attr("media-type").orEmpty(),
                item.attr("properties").orEmpty().split(Regex("\\s+")))
            if (manifest.put(id, entry) != null) throw EpubException("duplicate manifest id: $id")
        }
        val spine = opf["spine"]
        val titles = chapterTitles(manifest.values, spine?.attr("toc")?.let(manifest::get), dir, read)
        val refs = spine?.all("itemref").orEmpty()
        if (refs.isEmpty()) throw EpubException("empty spine")
        if (refs.size > MAX_CHAPTERS) throw EpubException("too many spine items")
        val chapters = ArrayList<Chapter>(refs.size)
        val seen = HashSet<String>()
        for (ref in refs) {
            val idref = ref.attr("idref").orEmpty()
            if (idref.isEmpty()) throw EpubException("spine item without idref")
            val item = manifest[idref] ?: throw EpubException("missing manifest item: $idref")
            val path = resolve(dir, item.href)
            val properties = ref.attr("properties").orEmpty().split(Regex("\\s+"))
            val fixed = "rendition:layout-pre-paginated" in properties
            val reflows = "rendition:layout-reflowable" in properties
            require(!(fixed && reflows)) { "EPUB 同一节声明了两种版式。" }
            if (!seen.add(path)) continue
            if (path in encrypted) throw EpubException("这本 EPUB 的章节受加密或 DRM 保护。")
            val data = read(path) ?: throw EpubException("missing chapter: $path")
            val type = item.mediaType.ifBlank { "application/xhtml+xml" }
            val viewport = if (fixed || defaultFixed && !reflows) fixedViewport(data, type) else null
            chapters.add(Chapter(path, String(data, Charsets.UTF_8), type, viewport, titles[path]))
        }
        require(chapters.isNotEmpty()) { "这本 EPUB 没有可读章节。" }
        val resources = manifest.values.mapNotNull { item ->
            if (item.mediaType !in resourceTypes) return@mapNotNull null
            val path = runCatching { resolve(dir, item.href) }.getOrNull() ?: return@mapNotNull null
            path to item.mediaType
        }.toMap()
        return Book(
            opf["metadata"]?.get("title")?.text?.trim()?.ifEmpty { null },
            chapters,
            resources.filterKeys { it !in encrypted },
            resources.keys.any { it in encrypted },
        )
    }

    private fun chapterTitles(
        manifest: Collection<ManifestItem>,
        ncx: ManifestItem?,
        dir: String,
        read: (String) -> ByteArray?,
    ): Map<String, String> = runCatching {
        val epubNav = manifest.firstOrNull { "nav" in it.properties }
        val navFile = resolve(dir, (epubNav ?: ncx ?: return emptyMap()).href)
        val root = xml(read(navFile) ?: return emptyMap())
        val navDir = navFile.substringBeforeLast('/', "")
        val links = if (epubNav != null) {
            val toc = root.deepAll("nav").firstOrNull {
                "toc" in (it.attr("epub:type") ?: it.attr("type")).orEmpty().split(' ')
            } ?: root.deepFirst("nav")
            toc?.deepAll("a").orEmpty().map { it.attr("href").orEmpty() to it.text }
        } else {
            root.deepAll("navPoint").map { it["content"]?.attr("src").orEmpty() to it.path("navLabel", "text")?.text.orEmpty() }
        }
        val labels = LinkedHashMap<String, String>()
        for ((href, title) in links) {
            if (href.isBlank() || title.isBlank()) continue
            val path = runCatching { resolve(navDir, href) }.getOrNull() ?: continue
            labels.putIfAbsent(path, title.trim().take(160))
        }
        labels
    }.getOrDefault(emptyMap())

    val pageTypes = setOf("application/xhtml+xml", "text/html", "image/svg+xml")

    private fun fixedViewport(data: ByteArray, type: String): Viewport {
        val root = xml(data)
        val dimensions = when (type) {
            "application/xhtml+xml", "text/html" -> {
                val viewport = root["head"]?.all("meta").orEmpty().firstOrNull {
                    it.attr("name").equals("viewport", ignoreCase = true)
                }?.attr("content").orEmpty()
                val values = viewport.split(',', ';').mapNotNull { entry ->
                    val key = entry.substringBefore('=').trim()
                    val value = entry.substringAfter('=', "").trim().toIntOrNull()
                    value?.let { key to it }
                }.toMap()
                values["width"] to values["height"]
            }
            "image/svg+xml" -> {
                require(root.name == "svg") { "固定版式 EPUB 的 SVG 页面不完整。" }
                val values = root.attr("viewBox").orEmpty().trim().split(Regex("[,\\s]+"))
                val width = values.getOrNull(2)?.toDoubleOrNull() ?: root.attr("width")?.removeSuffix("px")?.toDoubleOrNull()
                val height = values.getOrNull(3)?.toDoubleOrNull() ?: root.attr("height")?.removeSuffix("px")?.toDoubleOrNull()
                width?.takeIf { it.isFinite() && it > 0 && it <= 32768 }?.let { kotlin.math.ceil(it).toInt() } to
                    height?.takeIf { it.isFinite() && it > 0 && it <= 32768 }?.let { kotlin.math.ceil(it).toInt() }
            }
            else -> throw EpubException("固定版式 EPUB 的原页格式暂不兼容。")
        }
        val width = dimensions.first
        val height = dimensions.second
        if (width == null || height == null || width !in 1..32768 || height !in 1..32768) {
            throw EpubException("固定版式 EPUB 缺少有效的原页宽度和高度。")
        }
        return Viewport(width, height)
    }

    private val resourceTypes = setOf(
        "text/css", "image/png", "image/jpeg", "image/gif", "image/webp", "image/svg+xml",
        "font/otf", "font/ttf", "font/woff", "font/woff2",
        "application/vnd.ms-opentype", "application/font-sfnt", "application/font-woff",
    )

    private fun validEntry(name: String): Boolean = name.isNotBlank() && !name.startsWith('/') &&
        '\\' !in name && '\u0000' !in name && name.split('/').none { it == ".." }

    private fun unzip(bytes: ByteArray): HashMap<String, ByteArray> {
        val zip = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var expanded = 0L
            var count = 0
            while (true) {
                val entry = z.nextEntry ?: break
                require(++count <= 12000) { "EPUB 文件包项目过多。" }
                val name = entry.name
                if (!validEntry(name)) throw EpubException("unsafe entry: $name")
                if (entry.isDirectory) {
                    readBounded(z, 0)
                } else {
                    if (zip.containsKey(name)) throw EpubException("duplicate entry: $name")
                    val data = readBounded(z, minOf(MAX_ENTRY, MAX_UNCOMPRESSED - expanded))
                    expanded += data.size
                    zip[name] = data
                }
                z.closeEntry()
            }
        }
        return zip
    }

    private fun containerRoot(data: ByteArray?): String {
        if (data == null) throw EpubException("EPUB 缺少图书容器。")
        val root = xml(data).path("rootfiles","rootfile")
        return root?.attr("full-path")?.takeIf { it.isNotBlank() }
            ?: throw EpubException("EPUB 没有原始的内容清单。")
    }

    private fun encryptedPaths(data: ByteArray?): Set<String> {
        if (data == null) return emptySet()
        return xml(data).deepAll("CipherReference").mapNotNull { n ->
            n.attr("URI")?.takeIf { it.isNotBlank() }?.let { resolve("", it) }
        }.toSet()
    }

    private fun isFixedLayout(opf: XNode): Boolean =
        opf["metadata"]?.all("meta").orEmpty().any { n ->
            (n.attr("property")?.trim() == "rendition:layout" && n.text.trim() == "pre-paginated") ||
                (n.attr("name")?.trim().equals("fixed-layout", true) && n.attr("content")?.trim().equals("true", true))
        }

    private fun xml(data: ByteArray): XNode = try {
        require(data.size <= 2 * 1024 * 1024)
        Xml.parse(data)
    } catch (e: Exception) {
        throw EpubException("图书文件的 XML 索引无法读取。")
    }

    private fun resolve(dir: String, href: String): String {
        val path = href.substringBefore('#').substringBefore('?')
        require(!path.startsWith('/') && ':' !in path && '\\' !in path) { "EPUB 章节必须是本地文件。" }
        val clean = URI(path.replace(" ", "%20")).path
        require(!clean.startsWith('/') && '\\' !in clean && '\u0000' !in clean) { "EPUB 的章节路径无效。" }
        val parts = ArrayList<String>()
        val full = if (dir.isEmpty()) clean else "$dir/$clean"
        for (seg in full.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isEmpty()) throw EpubException("path escape: $href") else parts.removeAt(parts.size - 1)
                else -> parts.add(seg)
            }
        }
        if (parts.isEmpty()) throw EpubException("empty path: $href")
        return parts.joinToString("/")
    }
}
