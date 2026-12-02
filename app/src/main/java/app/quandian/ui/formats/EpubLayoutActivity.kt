package app.quandian.ui.formats

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import app.quandian.core.epub.Book
import app.quandian.core.epub.Chapter
import app.quandian.core.epub.EpubParser
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.data.codec.BundleCodec
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.reader.applyFor
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import kotlin.math.roundToInt

/** Shows the original spine of EPUBs that contain at least one fixed-layout page. */
class EpubLayoutActivity : Activity() {
    private val shell by lazy { FormatReaderShell(this) }
    private val position by lazy { OfficePosition(this, "epub") }
    private val bookName get() = intent.getStringExtra(LocalReader.DISPLAY_NAME) ?: "EPUB"
    private val io = Executors.newSingleThreadExecutor()
    private var archive: ZipFile? = null
    private var book: Book? = null
    private var web: WebView? = null
    private var section = 0
    private var textSizeIndex = 2
    private val fontSizes = listOf(80, 90, 100, 115, 130)
    private lateinit var label: TextView
    private lateinit var pageFrame: FrameLayout
    private lateinit var backSection: Button
    private lateinit var nextSection: Button
    private lateinit var contents: Button
    private lateinit var annotations: Button
    private lateinit var tools: Button
    private var baseTextZoom = 100
    private var lastQuery = ""
    private var pendingY: Pair<String, Int>? = null
    private var pendingFind: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        annotations = shell.button("批注", ::annotate).apply { isEnabled = false }
        tools = shell.button("工具", ::showTools).apply { isEnabled = false }
        shell.header(bookName, annotations, tools)
        label = shell.status("正在读取 EPUB…")
        shell.root.addView(label)
        pageFrame = FrameLayout(this).apply { setBackgroundColor(shell.paper.originalMat.toArgb()) }
        shell.document(pageFrame)

        backSection = shell.button("上一节") { show(section - 1) }.apply { isEnabled = false }
        contents = shell.button("目录", ::directory).apply { isEnabled = false }
        nextSection = shell.button("下一节") { show(section + 1) }.apply { isEnabled = false }
        shell.controls(backSection, contents, nextSection)
        shell.install()
        textSizeIndex = (savedInstanceState?.getInt("font") ?: position.number("font", 2)).coerceIn(fontSizes.indices)
        lastQuery = savedInstanceState?.getString("query").orEmpty()
        open(savedInstanceState)
    }

    private fun open(saved: Bundle?) {
        io.execute {
            val result = runCatching {
                val source = LocalReader.source(this, intent)
                require(source.length() <= 48L * 1024 * 1024) { "EPUB 原件超过可读范围。" }
                val zip = ZipFile(source)
                try {
                    val parsed = EpubParser.parse(zip)
                    require(parsed.hasFixedLayout && parsed.chapters.all { it.mediaType in EpubParser.pageTypes }) {
                        "文件中没有可显示的 EPUB 原页。"
                    }
                    val searchText = intent.getStringExtra(LocalReader.SEARCH_TEXT).orEmpty()
                    val sectionHit = if (saved == null && searchText.isNotBlank()) {
                        parsed.chapters.indexOfFirst { chapter ->
                            chapter.title.equals(searchText, ignoreCase = true) ||
                                chapter.mediaType != "image/svg+xml" && BundleCodec.parseHtml(chapter.html, "").plainText
                                    .contains(searchText, ignoreCase = true)
                        }.takeIf { it >= 0 }
                    } else null
                    Triple(zip, parsed, sectionHit)
                } catch (error: Exception) {
                    zip.close()
                    throw error
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    result.getOrNull()?.first?.close()
                    return@runOnUiThread
                }
                result.onFailure { label.text = it.message ?: "无法读取这本 EPUB。" }
                result.onSuccess { (zip, parsed, sectionHit) ->
                    val view = runCatching { WebView(shell.dialogContext) }.getOrNull()
                    if (view == null) {
                        zip.close()
                        label.text = "设备缺少可用的 Android 网页查看组件。"
                        return@onSuccess
                    }
                    archive = zip
                    book = parsed
                    web = view
                    baseTextZoom = view.settings.textZoom
                    view.setBackgroundColor(shell.paper.originalMat.toArgb())
                    view.settings.applyFor(ReaderMode.STATIC)
                    view.settings.displayZoomControls = false
                    if (Build.VERSION.SDK_INT >= 33) view.settings.isAlgorithmicDarkeningAllowed = false
                    view.webViewClient = BookClient(zip, parsed)
                    pageFrame.addView(view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    ))
                    val note = if (saved == null) LocalReader.startingAnchor(intent, FormatKind.EPUB)?.page?.minus(1) else null
                    val resume = (saved?.getInt("section") ?: position.number("section")).coerceIn(parsed.chapters.indices)
                    if (note != null && note !in parsed.chapters.indices) {
                        Toast.makeText(this, "这条批注的原节无法定位。", Toast.LENGTH_SHORT).show()
                    }
                    val target = note?.takeIf { it in parsed.chapters.indices } ?: sectionHit ?: resume
                    val y = if (target == resume && note == null && sectionHit == null) {
                        saved?.getInt("scrollY") ?: position.number("scrollY")
                    } else 0
                    pendingFind = sectionHit?.let { intent.getStringExtra(LocalReader.SEARCH_TEXT) }
                    show(target, restoreY = y)
                    annotations.isEnabled = true
                    contents.isEnabled = true
                    tools.isEnabled = true
                }
            }
        }
    }

    private fun show(index: Int, fragment: String? = null, restoreY: Int = 0): Boolean {
        val current = book ?: return false
        val chapter = current.chapters.getOrNull(index) ?: return false
        val view = web ?: return false
        section = index
        backSection.isEnabled = index > 0
        nextSection.isEnabled = index < current.chapters.lastIndex
        val fixed = chapter.viewport != null
        updateStatus(chapter, current)
        view.settings.useWideViewPort = fixed
        view.settings.loadWithOverviewMode = fixed
        view.settings.setSupportZoom(fixed)
        view.settings.builtInZoomControls = fixed
        if (Build.VERSION.SDK_INT >= 33) view.settings.isAlgorithmicDarkeningAllowed = !fixed && shell.dark
        view.settings.textZoom = if (fixed) 100 else reflowTextZoom()
        view.clearMatches()
        val url = bookUri(chapter.path, fragment).toString()
        pendingY = url to restoreY
        view.loadUrl(url)
        position.save("section" to index, "scrollY" to restoreY)
        position.reading(chapter.title.orEmpty().ifBlank { "第 ${index + 1} 节" })
        return true
    }

    private fun updateStatus(chapter: Chapter, current: Book) {
        val fixed = chapter.viewport != null
        val modeLabel = if (fixed) "固定版式" else "重排 · 字号 ${fontSizes[textSizeIndex]}%"
        label.text = buildString {
            append("第 ${section + 1} / ${current.chapters.size} 节 · $modeLabel")
            chapter.title?.let { append(" · $it") }
            if (current.hasProtectedResources) append("\n部分加密资源无法显示")
        }
    }

    private fun directory() {
        val chapters = book?.chapters ?: return
        val labels = chapters.mapIndexed { index, chapter ->
            "第 ${index + 1} 节" + (chapter.title?.let { " · $it" } ?: "")
        }.toTypedArray()
        shell.dialog().setTitle("目录")
            .setSingleChoiceItems(labels, section) { dialog, item -> show(item); dialog.dismiss() }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun annotate() {
        val current = book?.chapters?.getOrNull(section) ?: return
        FormatAnnotations.open(
            shell = shell,
            docId = intent.getStringExtra(LocalReader.DOCUMENT_ID),
            fileName = bookName,
            kind = FormatKind.EPUB,
            current = { FormatAnchor.epub(section + 1, current.title.orEmpty()) },
            jump = { anchor -> anchor.kind == FormatKind.EPUB && show(anchor.page - 1) },
        )
    }

    private fun changeFont(direction: Int) {
        textSizeIndex = (textSizeIndex + direction).coerceIn(fontSizes.indices)
        web?.settings?.textZoom = reflowTextZoom()
        position.save("font" to textSizeIndex)
        book?.let { updateStatus(it.chapters[section], it) }
    }

    private fun reflowTextZoom(): Int =
        (fontSizes[textSizeIndex] * baseTextZoom / 100f).roundToInt()

    private fun showTools() {
        val view = web ?: return
        val chapter = book?.chapters?.getOrNull(section) ?: return
        val options = buildList<Pair<String, () -> Unit>> {
            add("查找本节" to { searchChapter(view) })
            if (lastQuery.isNotBlank()) {
                add("上一处" to { view.findNext(false) })
                add("下一处" to { view.findNext(true) })
            }
            if (chapter.viewport == null) {
                if (textSizeIndex > 0) add("缩小字号" to { changeFont(-1) })
                if (textSizeIndex < fontSizes.lastIndex) add("放大字号" to { changeFont(1) })
            }
        }
        shell.dialog().setTitle("阅读工具").setItems(options.map { it.first }.toTypedArray()) { _, item ->
            options[item].second()
        }.setNegativeButton("关闭", null).show()
    }

    private fun searchChapter(view: WebView) {
        val input = shell.input().apply {
            hint = "本节中的文字"
            setSingleLine()
            setText(lastQuery)
            setSelection(text.length)
        }
        shell.dialog().setTitle("查找本节").setView(input).setPositiveButton("查找") { _, _ ->
            lastQuery = input.text.toString().trim().take(2_000)
            if (lastQuery.isBlank()) view.clearMatches()
            else {
                view.setFindListener { _, count, done ->
                    if (done && !isDestroyed) Toast.makeText(this, if (count == 0) "本节没有匹配文字" else "本节 $count 处命中", Toast.LENGTH_SHORT).show()
                }
                view.findAllAsync(lastQuery)
            }
        }.setNegativeButton("取消", null).show()
    }

    private fun bookUri(path: String, fragment: String? = null): Uri =
        Uri.Builder().scheme("https").authority(BOOK_HOST).apply {
            path.split('/').forEach { appendPath(it) }
            fragment?.let { fragment(it) }
        }.build()

    private fun localPath(url: Uri): String? = url.path?.removePrefix("/")?.takeIf {
        url.scheme == "https" && url.encodedAuthority == BOOK_HOST
    }

    private fun confirmExternal(url: Uri) {
        val host = url.host ?: return
        shell.dialog().setTitle("打开书外链接？").setMessage(host)
            .setNegativeButton("留在书中", null)
            .setPositiveButton("打开") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, "设备上没有可打开此链接的应用。", Toast.LENGTH_SHORT).show()
                }
            }.show()
    }

    override fun onPause() {
        super.onPause()
        if (book != null) position.save("section" to section, "scrollY" to (web?.scrollY ?: 0), "font" to textSizeIndex)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("section", section)
        outState.putInt("scrollY", web?.scrollY ?: 0)
        outState.putInt("font", textSizeIndex)
        outState.putString("query", lastQuery)
    }

    override fun onDestroy() {
        web?.let { view ->
            pageFrame.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        web = null
        archive?.let { zip -> io.execute { synchronized(zip) { zip.close() } } }
        io.shutdown()
        super.onDestroy()
    }

    private inner class BookClient(private val zip: ZipFile, book: Book) : WebViewClient() {
        private val chapterByPath = book.chapters.associateBy { it.path }
        private val sectionByPath = book.chapters.mapIndexed { index, chapter -> chapter.path to index }.toMap()
        private val media = book.media

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse {
            val path = localPath(request.url) ?: return blocked()
            if (request.method != "GET") return blocked()
            val chapter = chapterByPath[path]
            if (chapter != null && request.isForMainFrame && chapter.mediaType == "image/svg+xml") {
                return svgPage(chapter)
            }
            val mime = chapter?.mediaType ?: media[path] ?: return blocked()
            val bytes = chapter?.let { page ->
                val html = if (page.viewport == null) reflowHtml(page.html) else page.html
                html.toByteArray(Charsets.UTF_8)
            }
                ?: runCatching { synchronized(zip) { EpubParser.read(zip, path) } }.getOrNull()
                ?: return blocked()
            return resource(mime, bytes)
        }

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return true
            val target = localPath(request.url)?.let { sectionByPath[it] }
            if (target != null) {
                if (target == section && request.url.fragment != null) return false
                show(target, request.url.fragment)
            } else if (request.hasGesture() && request.url.scheme in listOf("https", "http") &&
                request.url.host != BOOK_HOST) {
                confirmExternal(request.url)
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            val restore = pendingY?.takeIf { it.first == url } ?: return
            pendingY = null
            view.post {
                if (web !== view || view.url != url) return@post
                view.scrollTo(0, restore.second)
                pendingFind?.let {
                    lastQuery = it
                    view.findAllAsync(it)
                    pendingFind = null
                }
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            pageFrame.removeView(view)
            view.destroy()
            web = null
            label.text = "原页查看组件已停止。返回书架重新打开可继续阅读。"
            annotations.isEnabled = false
            contents.isEnabled = false
            backSection.isEnabled = false
            nextSection.isEnabled = false
            tools.isEnabled = false
            return true
        }

        private fun reflowHtml(html: String): String {
            val headEnd = REFLOW_HEAD_END.find(html)?.range?.first ?: return html
            return html.substring(0, headEnd) + REFLOW_STYLE + html.substring(headEnd)
        }

        private fun svgPage(chapter: Chapter): WebResourceResponse {
            val viewport = chapter.viewport
            val viewportWidth = viewport?.width?.toString() ?: "device-width"
            val imageSize = viewport?.let { """width="${it.width}" height="${it.height}"""" }.orEmpty()
            val image = bookUri(chapter.path)
            val page = """<!doctype html><html><head><meta name="viewport" content="width=$viewportWidth">
                <style>body{margin:0}img{display:block}</style></head><body>
                <img src="$image" $imageSize alt="原页图形"></body></html>"""
            return resource("text/html", page.toByteArray(Charsets.UTF_8))
        }

        private fun resource(mime: String, bytes: ByteArray) = WebResourceResponse(
            mime, if (mime in EpubParser.pageTypes || mime == "text/css") "UTF-8" else null,
            200, "OK", mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to BOOK_POLICY),
            bytes.inputStream(),
        )

        private fun blocked() = WebResourceResponse(
            "text/plain", "UTF-8", 204, "No Content",
            mapOf("Cache-Control" to "no-store"), ByteArray(0).inputStream(),
        )
    }

    private companion object {
        const val BOOK_HOST = "epub.quandian.local"
        val REFLOW_HEAD_END = Regex("</head\\s*>", RegexOption.IGNORE_CASE)
        const val REFLOW_STYLE = "<style>html,body{overflow-wrap:break-word;overflow-wrap:anywhere}" +
            "img,svg{max-width:100%;height:auto}pre{max-width:100%;overflow:auto}</style>"
        const val BOOK_POLICY = "default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; " +
            "font-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'"
    }
}
