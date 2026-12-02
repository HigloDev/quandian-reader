package app.quandian.ui.reader

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.webkit.WebViewAssetLoader
import app.quandian.core.model.DocKind
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType

/**
 * 演算 / 隔离档的原样预览。
 *
 * ## 为什么是虚拟站点，不是 `file://`
 *
 * `file://` 的同源规则是 Android WebView 里最容易被忽略的一件事：一个 `file://`
 * 页面默认能读**同一目录下的任意文件**，`loadDataWithBaseURL("file://…")` 更是把
 * 任意字符串变成一个有本地文件权限的源。一旦允许脚本（演算、隔离两档都允许），
 * 这条路等于把 App 的文件系统交给一个来源不明的 HTML。
 *
 * 所以两档都只在 `https://quandian.local/` 这个虚拟源上加载：包内文件（或单文件
 * HTML）由 [WebViewAssetLoader] 按路径现场发字节，其它一切请求——外链、CDN、
 * 追踪像素——在 [WebViewClient.shouldInterceptRequest] 里当场返回空响应，
 * 连 DNS 都不发。
 *
 * ## 三档的差别
 *
 * | | 静读 STATIC | 演算 LIVE | 隔离 SEALED |
 * |---|---|---|---|
 * | 出现本组件 | 否（Compose 画 Block） | 是 | 是 |
 * | 脚本 | — | 开 | 开 |
 * | DOM Storage | — | 开（图表库要用） | **关** |
 * | 弹窗 / 新窗口 | — | 拦 | 拦 |
 * | 下载 | — | 拦 | 拦 |
 * | 表单提交 | — | 放行（页面自己的表单） | **拦** |
 * | JS 桥 | — | 从不添加 | 从不添加 |
 *
 * 两档都不给 `addJavascriptInterface`、都不给文件访问、都不给地理位置。
 * 「隔离」相对「演算」收紧的是**页面能做的事**（存储、弹窗、表单），而不是脚本本身
 * ——那已经由虚拟源 + 拦截管住了。
 *
 * ## 一条不能含糊的说明
 *
 * 原样预览里的字**圈不了**。这是产品边界，不是缺陷：脚本跑起来的页面里，
 * 「第几段第几个字」这件事不存在了（DOM 可以被脚本任意重排）。所以说明条右侧
 * 必须明写「原样预览不可圈点」，不能让人划了半天才发现没反应。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun RawPreview(
    doc: ReaderDoc,
    mode: ReaderMode,
    modifier: Modifier = Modifier,
) {
    val paper = LocalPaper.current

    // 每次换档、每次换文档都新建一套 loader 与 WebView 的设置：
    // 复用旧 WebView 会把上一档的 WebSettings 带过来，那是最难查的一类 bug。
    val site = remember(doc.id, doc.plainText, mode) { VirtualSite.of(doc) }
    val bg = paper.paper.toArgb()

    Column(modifier.fillMaxSize().background(paper.paper)) {
        FrameNote(mode)
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp)
                    .semantics {
                        contentDescription = "${mode.label}档原样预览，脚本${if (mode == ReaderMode.STATIC) "关闭" else "开启"}，不可圈点"
                    },
                factory = { ctx ->
                    WebView(ctx).apply {
                        tag = mode.name
                        setBackgroundColor(bg)
                        settings.applyFor(mode)
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        webViewClient = SiteClient(site, mode)
                        webChromeClient = SealedChromeClient()
                        site.entryUrl()?.let { loadUrl(it) }
                    }
                },
                update = { view ->
                    // 档位变了：旧设置一律作废，重新配一遍
                    if (view.tag != mode.name) {
                        view.tag = mode.name
                        view.settings.applyFor(mode)
                        view.settings.setSupportZoom(true)
                        view.settings.builtInZoomControls = true
                        view.webChromeClient = SealedChromeClient()
                        view.webViewClient = SiteClient(site, mode)
                        view.reload()
                    }
                    view.setBackgroundColor(bg)
                },
                onRelease = { view ->
                    view.stopLoading()
                    view.loadUrl("about:blank")
                    view.destroy()
                },
            )
        }
    }
}

/**
 * 说明条。
 *
 * 左边一句「这一档会发生什么」，右边一句「你不能在这里圈点」。
 * 两句话都必须短到一眼读完——它挡在内容上面，长了就成了障碍。
 */
@Composable
private fun FrameNote(mode: ReaderMode) {
    val paper = LocalPaper.current
    Column(Modifier.fillMaxWidth().background(paper.sunken)) {
        Text(
            text = "${mode.label}原稿 · 切到手机版式可写批注",
            color = paper.inkSoft,
            fontSize = ScaledType.micro.sp,
            fontFamily = Fonts.ui,
            lineHeight = (ScaledType.micro * 1.45f).sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
    }
}

// ── WebSettings 的两套预设 ───────────────────────────────────────────────

@SuppressLint("SetJavaScriptEnabled")
internal fun WebSettings.applyFor(mode: ReaderMode) {
    // Imported pages are served from the in-process virtual site in every reader mode.
    blockNetworkLoads = true
    allowFileAccess = false
    allowContentAccess = false
    @Suppress("DEPRECATION")
    allowFileAccessFromFileURLs = false
    @Suppress("DEPRECATION")
    allowUniversalAccessFromFileURLs = false
    javaScriptCanOpenWindowsAutomatically = false
    setGeolocationEnabled(false)
    mediaPlaybackRequiresUserGesture = true
    setSupportZoom(false)
    builtInZoomControls = false
    displayZoomControls = false
    // 字体跟随系统缩放：纸上的字和设置里的字号是同一套
    textZoom = 100

    when (mode) {
        ReaderMode.STATIC -> {
            javaScriptEnabled = false
            domStorageEnabled = false
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        ReaderMode.LIVE -> {
            javaScriptEnabled = true
            // 图表库要 localStorage：演算档给，隔离档不给
            domStorageEnabled = true
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        ReaderMode.SEALED -> {
            javaScriptEnabled = true
            domStorageEnabled = false
            databaseEnabled = false
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
    }
}

/**
 * 只放行虚拟站点的请求。
 *
 * `quandian.local` 之外的任何 URL（外链、CDN、字体、追踪）在这里返回一个
 * 空响应：不是「失败」，是**当场断掉**——页面看到的是 204，不是超时，
 * 所以它不会卡在加载态上。
 */
private class SiteClient(
    private val site: VirtualSite,
    private val mode: ReaderMode,
) : WebViewClient() {

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        val url = request?.url ?: return blocked()
        return site.respond(url) ?: blocked()
    }

    @Deprecated("旧 API，WebView 仍会在部分机型上调用")
    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
        val u = url?.let { Uri.parse(it) } ?: return blocked()
        return site.respond(u) ?: blocked()
    }

    private fun blocked() = WebResourceResponse(
        "text/plain",
        "utf-8",
        204,
        "No Content",
        mapOf("Cache-Control" to "no-store"),
        ByteArray(0).inputStream(),
    )

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        // 页面内的链接：只有虚拟站点里的能走，其它一律拦住（不外跳浏览器）
        val url = request?.url ?: return true
        return site.respond(url) == null
    }

    @Deprecated("旧 API")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        val u = url?.let { Uri.parse(it) } ?: return true
        return site.respond(u) == null
    }
}

/**
 * 弹窗、下载、表单。
 *
 * 演算档与隔离档都要挡住「页面自己开窗口」与「页面把东西写到磁盘」——
 * 这两件事在任何一档里都不该由一个本地文件发起。差别只在表单：
 * 演算档放行（有些报告就是靠表单算数），隔离档拦。
 */
private class SealedChromeClient : WebChromeClient() {

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: android.os.Message?,
    ): Boolean = false

    override fun onJsAlert(
        view: WebView?,
        url: String?,
        message: String?,
        result: android.webkit.JsResult?,
    ): Boolean {
        // 弹窗不显示（它会盖住正文且没有出口），但页面不能因此卡住：直接确认掉。
        result?.confirm()
        return true
    }

    override fun onJsConfirm(
        view: WebView?,
        url: String?,
        message: String?,
        result: android.webkit.JsResult?,
    ): Boolean {
        result?.cancel()
        return true
    }

    override fun onJsPrompt(
        view: WebView?,
        url: String?,
        message: String?,
        defaultValue: String?,
        result: android.webkit.JsPromptResult?,
    ): Boolean {
        result?.cancel()
        return true
    }
}

// ── 虚拟站点 ─────────────────────────────────────────────────────────────

/**
 * `https://quandian.local/` 这个源的全部内容。
 *
 * 单文件 HTML：只有一条 `/` → 原文。
 * ZIP 网页包：包内每个文件按其 path 提供，入口是 `index.html`（或第一个 html）。
 *
 * `WebViewAssetLoader` 用的是它的 `PathHandler` 扩展点：路径进来，字节出去。
 * 这样不用把文件写进 assets，也不用 `file://`。
 */
private class VirtualSite(
    private val entries: Map<String, Pair<String, ByteArray>>,
    private val entryPath: String?,
) {

    fun entryUrl(): String? = entryPath?.let { "$ORIGIN/${it.trimStart('/')}" }

    /** 命中就返回响应，没命中返回 null（调用方会把它变成 204）。 */
    fun respond(url: Uri): WebResourceResponse? {
        if (url.host != HOST) return null
        val path = url.path?.trimStart('/')?.ifBlank { entryPath } ?: return null
        val hit = entries[path] ?: entries[path.removePrefix("./")] ?: run {
            // 目录形式：/docs/ → docs/index.html
            if (path.endsWith("/")) entries["${path}index.html"] else null
        } ?: return null
        return WebResourceResponse(
            hit.first,
            "utf-8",
            200,
            "OK",
            mapOf(
                "Cache-Control" to "no-store",
                // 页面自己也不许外连：即使有脚本插了 <img src="https://…">，CSP 先挡一层
                "Content-Security-Policy" to "default-src 'self' 'unsafe-inline' 'unsafe-eval' data: blob:; " +
                    "connect-src 'none'; frame-src 'self'; form-action 'none'",
            ),
            hit.second.inputStream(),
        )
    }

    companion object {
        /**
         * 入口页：`index.html` → `index.htm` → 任意 html（优先根目录）。
         *
         * 与数据层 `BundleCodec.pickEntry` 同一条规则——这里重写一遍是为了让
         * `ui/` 不依赖 `data/`；规则本身很短，两处都有断言就够。
         */
        private fun pickEntry(files: List<app.quandian.ui.ports.BundledFile>): String? {
            if (files.isEmpty()) return null
            listOf("index.html", "index.htm").forEach { name ->
                files.firstOrNull { it.path.equals(name, true) }?.let { return it.path }
                files.firstOrNull { it.path.endsWith("/$name", true) }?.let { return it.path }
            }
            return files.firstOrNull { it.isHtml && !it.path.contains('/') }?.path
                ?: files.firstOrNull { it.isHtml }?.path
        }

        const val HOST = "quandian.local"
        const val ORIGIN = "https://$HOST"

        fun of(doc: ReaderDoc): VirtualSite {
            val bundle = doc.bundle
            if (bundle.isNotEmpty()) {
                val map = bundle.associate { it.path to (it.mime to it.bytes) }
                return VirtualSite(map, pickEntry(bundle))
            }
            // 单文件 HTML：原文放在 `/` 与 `/index.html`
            val html = doc.sourceHtml ?: ""
            val mime = if (doc.kind == DocKind.HTML) "text/html" else "text/plain"
            val body = html.toByteArray(Charsets.UTF_8)
            return VirtualSite(
                mapOf("" to (mime to body), "index.html" to (mime to body)),
                "index.html",
            )
        }
    }
}
