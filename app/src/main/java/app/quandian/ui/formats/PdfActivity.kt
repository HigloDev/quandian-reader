package app.quandian.ui.formats

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.ScaleGestureDetector
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.doOnNextLayout
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.sqrt

class PdfActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private var pending: Future<*>? = null
    private var generation = 0
    private var total = 0
    private var page = 0
    private var openingAnnotationPage: Int? = null
    private var zoom = 100
    private var pdf: PdfRenderer? = null
    private var lastQuery = ""
    private lateinit var label: TextView
    private lateinit var image: ImageView
    private lateinit var horizontal: HorizontalScrollView
    private lateinit var vertical: ScrollView
    private val preferences by lazy { getSharedPreferences("format-reading-position", MODE_PRIVATE) }
    private val key get() = "pdf:" + intent.getStringExtra(LocalReader.DOCUMENT_ID).orEmpty()
    private val reading by lazy { OfficePosition(this, "pdf") }
    private val shell by lazy { FormatReaderShell(this) }
    private val displayName get() = intent.getStringExtra(LocalReader.DISPLAY_NAME) ?: "PDF"
    private lateinit var previous: Button
    private lateinit var next: Button
    private lateinit var jumpButton: Button
    private lateinit var annotations: Button
    private lateinit var tools: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        annotations = shell.button("批注", ::annotate)
        tools = shell.button("工具", ::showTools)
        shell.header(displayName, annotations, tools)
        label = shell.status("正在读取页面…")
        shell.root.addView(label)

        image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            setBackgroundColor(Color.WHITE)
        }
        vertical = ScrollView(this).apply { addView(image) }
        horizontal = PdfSurface().apply {
            setBackgroundColor(shell.paper.originalMat.toArgb())
            addView(vertical)
        }
        shell.document(horizontal)

        previous = shell.button("上一页") { changePage(page - 1) }
        jumpButton = shell.button("跳页", ::jump)
        next = shell.button("下一页") { changePage(page + 1) }
        shell.controls(previous, jumpButton, next)
        shell.install()
        refreshControls()

        page = savedInstanceState?.getInt("page") ?: preferences.getInt(key, 0)
        zoom = savedInstanceState?.getInt("zoom", 100) ?: reading.number("zoom", 100)
        lastQuery = savedInstanceState?.getString("query").orEmpty()
        openingAnnotationPage = if (savedInstanceState == null) LocalReader.startingAnchor(intent, FormatKind.PDF)?.page?.minus(1) else null
        val savedScroll = savedInstanceState?.let { it.getInt("left") to it.getInt("top") }
        horizontal.post { if (!isFinishing) render(savedScroll) }
        horizontal.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (total > 0 && right - left != oldRight - oldLeft) render()
        }
    }

    private fun annotate() {
        FormatAnnotations.open(
            shell = shell,
            docId = intent.getStringExtra(LocalReader.DOCUMENT_ID),
            fileName = displayName,
            kind = FormatKind.PDF,
            current = { FormatAnchor.pdf(page + 1, confirmed = page in 0 until total) },
            jump = { anchor ->
                val target = anchor.page - 1
                if (target in 0 until total) {
                    changePage(target)
                    true
                } else {
                    false
                }
            },
        )
    }

    private fun refreshControls() {
        previous.isEnabled = page > 0 && total > 0
        next.isEnabled = page + 1 < total
        jumpButton.isEnabled = total > 0
        annotations.isEnabled = total > 0
        tools.isEnabled = total > 0
    }

    private fun showTools() {
        val tools = buildList<Pair<String, () -> Unit>> {
            if (Build.VERSION.SDK_INT >= 35) add("查找" to { search() })
            add("缩小" to { applyZoom(zoom - 25) })
            add("适宽" to { applyZoom(100) })
            add("放大" to { applyZoom(zoom + 25) })
        }
        shell.dialog().setTitle(if (Build.VERSION.SDK_INT >= 35) "PDF 工具" else "PDF 工具 · 查找需 Android 15+")
            .setItems(tools.map { it.first }.toTypedArray()) { _, item -> tools[item].second() }
            .setNegativeButton("关闭", null).show()
    }

    private fun jump() {
        if (total == 0) return
        val input = shell.input().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((page + 1).toString())
            setSelection(0, text.length)
        }
        val dialog = shell.dialog().setTitle("跳到 PDF 页").setMessage("输入 1 至 ${total}")
            .setView(input).setPositiveButton("跳转", null).setNegativeButton("取消", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val next = input.text.toString().toIntOrNull()
                if (next == null || next !in 1..total) input.error = "请输入有效页码"
                else { dialog.dismiss(); changePage(next - 1) }
            }
        }
        dialog.show()
    }

    private fun changePage(next: Int) {
        if (next in 0 until total && next != page) {
            page = next
            refreshControls()
            render()
        }
    }

    private fun applyZoom(value: Int) {
        val next = value.coerceIn(75, 250)
        if (total == 0 || next == zoom) return
        val multiplier = next.toFloat() / zoom
        val x = (horizontal.scrollX * multiplier).toInt()
        val y = (vertical.scrollY * multiplier).toInt()
        zoom = next
        render(x to y)
    }

    private fun renderer(): PdfRenderer = pdf ?: LocalReader.openPdf(LocalReader.source(this, intent)).also { pdf = it }

    private fun render(scrollPosition: Pair<Int, Int>? = null) {
        val ticket = ++generation
        pending?.cancel(false)
        val notePage = openingAnnotationPage
        val target = page
        val width = horizontal.width.coerceAtLeast(shell.dp(120))
        val level = zoom
        pending = worker.submit {
            try {
                renderer().let { pdf ->
                    require(pdf.pageCount > 0) { "PDF 没有可读页面。" }
                    val index = notePage?.takeIf { it in 0 until pdf.pageCount } ?: target.coerceIn(0, pdf.pageCount - 1)
                    val result = pdf.openPage(index).use { pdfPage ->
                        val ratio = pdfPage.height.toDouble() / pdfPage.width.coerceAtLeast(1)
                        val displayWidth = (width * (level / 100f)).toInt().coerceAtLeast(1)
                        val displayHeight = (displayWidth * ratio).toInt().coerceIn(1, 30_000)
                        val scale = minOf(1.0, sqrt(2_800_000.0 / (displayWidth.toDouble() * displayHeight)))
                        val pixels = Bitmap.createBitmap((displayWidth * scale).toInt().coerceAtLeast(1),
                            (displayHeight * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        pixels.eraseColor(Color.WHITE)
                        val transform = Matrix().apply {
                            setScale(pixels.width.toFloat() / pdfPage.width, pixels.height.toFloat() / pdfPage.height)
                        }
                        pdfPage.render(pixels, null, transform, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        Triple(pixels, displayWidth, displayHeight)
                    }
                    val count = pdf.pageCount
                    runOnUiThread {
                        if (ticket != generation || isDestroyed) { result.first.recycle(); return@runOnUiThread }
                        total = count
                        openingAnnotationPage = null
                        if (notePage != null && notePage !in 0 until count) {
                            android.widget.Toast.makeText(this, "批注页已超出文件范围。", android.widget.Toast.LENGTH_SHORT).show()
                        }
                        page = index
                        refreshControls()
                        val (bitmap, imageWidth, imageHeight) = result
                        image.layoutParams = android.widget.FrameLayout.LayoutParams(imageWidth, imageHeight)
                        image.setImageBitmap(bitmap)
                        image.contentDescription = "PDF 第 ${page + 1} 页"
                        label.text = "第 ${page + 1} / ${total} 页 · ${level}%"
                        image.doOnNextLayout {
                            horizontal.scrollTo(scrollPosition?.first ?: 0, 0)
                            vertical.scrollTo(0, scrollPosition?.second ?: 0)
                        }
                        preferences.edit().putInt(key, index).apply()
                        reading.save("zoom" to level)
                        reading.reading("第 ${index + 1} 页")
                        ProbeLog.log("PDF_PAGE", "page" to (page + 1), "of" to total, "zoom" to level)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    if (ticket == generation && !isDestroyed) label.text = e.message ?: "无法显示这一页。"
                }
            }
        }
    }

    private fun search() {
        if (Build.VERSION.SDK_INT < 35 || total == 0) return
        val field = shell.input().apply {
            hint = "PDF 中的文字"
            setSingleLine()
            setText(lastQuery)
            setSelection(text.length)
        }
        shell.dialog().setTitle("查找 PDF 正文").setView(field).setNegativeButton("取消", null)
            .setPositiveButton("查找") { _, _ ->
                val query = field.text.toString().trim()
                if (query.isNotEmpty()) {
                    lastQuery = query.take(2_000)
                    scanText(lastQuery)
                }
            }.show()
    }

    @androidx.annotation.RequiresApi(35)
    private fun scanText(query: String) {
        val ticket = ++generation
        pending?.cancel(false)
        label.text = "正在查找文字…"
        pending = worker.submit {
            val hits = runCatching {
                renderer().let { pdf ->
                    (0 until pdf.pageCount).take(1000).filter { index ->
                        if (Thread.currentThread().isInterrupted) return@filter false
                        pdf.openPage(index).use { it.searchText(query).isNotEmpty() }
                    }
                }
            }.getOrNull()
            runOnUiThread {
                if (ticket != generation || isDestroyed) return@runOnUiThread
                label.text = "第 ${page + 1} / ${total} 页 · ${zoom}%"
                if (hits.isNullOrEmpty()) {
                    shell.dialog().setMessage("没有找到匹配的文字。扫描页可按原页阅读。")
                        .setPositiveButton("知道了", null).show()
                } else {
                    val choices = hits.map { "第 ${it + 1} 页" }.toTypedArray()
                    shell.dialog().setTitle("命中的页面").setItems(choices) { _, item -> changePage(hits[item]) }.show()
                }
            }
        }
    }

    override fun onDestroy() {
        generation++
        pending?.cancel(true)
        worker.execute { pdf?.close(); pdf = null }
        worker.shutdown()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("page", page)
        outState.putInt("zoom", zoom)
        outState.putInt("left", horizontal.scrollX)
        outState.putInt("top", vertical.scrollY)
        outState.putString("query", lastQuery)
    }

    private inner class PdfSurface : HorizontalScrollView(this@PdfActivity) {
        private var pinching = false
        private var proposedZoom = 100f
        private val scales = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                proposedZoom = zoom.toFloat()
                return total > 0
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                proposedZoom = (proposedZoom * detector.scaleFactor).coerceIn(75f, 250f)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                applyZoom(proposedZoom.toInt())
            }
        })
        private val pages = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                if (zoom > 100 || kotlin.math.abs(dx) < shell.dp(64) ||
                    kotlin.math.abs(dx) < 1.5f * kotlin.math.abs(e2.y - start.y)
                ) return false
                changePage(page + if (dx < 0) 1 else -1)
                return true
            }
        })

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) pinching = false
            if (!pinching && event.pointerCount > 1) {
                pinching = true
                MotionEvent.obtain(event).also {
                    it.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(it)
                    pages.onTouchEvent(it)
                    it.recycle()
                }
            }
            scales.onTouchEvent(event)
            if (pinching) return true
            if (pages.onTouchEvent(event) && event.actionMasked == MotionEvent.ACTION_UP) {
                // Deliver the up event to release any child scroll gesture.
                super.dispatchTouchEvent(event)
                return true
            }
            return super.dispatchTouchEvent(event)
        }
    }
}
