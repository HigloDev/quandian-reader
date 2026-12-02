package app.quandian.ui.formats

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.data.imports.readPresentation
import qd.oo.pptx.ChartShape
import qd.oo.pptx.Connector
import qd.oo.pptx.GroupShape
import qd.oo.pptx.PShape
import qd.oo.pptx.Picture
import qd.oo.pptx.PptxDoc
import qd.oo.pptx.PptxSlide
import qd.oo.pptx.TableShape
import qd.oo.pptx.TextBox
import qd.oo.pptx.Unresolved
import java.util.concurrent.Executors

class PptxActivity : Activity() {

    companion object {
        const val MODE_READING = 0
        const val MODE_MS = 1
    }

    private val shell by lazy { FormatReaderShell(this) }
    private val displayName get() = intent.getStringExtra(LocalReader.DISPLAY_NAME) ?: "幻灯片"
    private fun dp(v: Int) = shell.dp(v)

    private var doc: PptxDoc? = null
    private var page = 0
    private var sourceObjectId = 0L
    private var sourceParagraph = 0
    private var overrideMode: IntArray = IntArray(0)
    private val pictureWorker = Executors.newSingleThreadExecutor()
    private var renderedGeneration = 0
    private val bitmapCache = object : LruCache<String, Bitmap>(18 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val position by lazy { OfficePosition(this, "pptx") }

    private lateinit var tvPage: TextView
    private lateinit var btnReading: Button
    private lateinit var btnMs: Button
    private lateinit var contentFrame: FrameLayout
    private lateinit var modeBar: LinearLayout
    private lateinit var previous: Button
    private lateinit var next: Button
    private lateinit var directory: Button
    private lateinit var annotations: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        annotations = shell.button("批注", ::openAnnotations).apply { isEnabled = false }
        shell.header(displayName, annotations)
        tvPage = shell.status()
        shell.root.addView(tvPage)
        btnReading = shell.button("阅读") { setMode(MODE_READING) }
        btnMs = shell.button("原稿") { setMode(MODE_MS) }
        modeBar = shell.controls(btnReading, btnMs).apply { visibility = View.GONE }

        contentFrame = FlingFrame(this) { sign -> nav(if (sign > 0) 1 else -1) }
        shell.document(contentFrame)

        previous = shell.button("上一页") { nav(-1) }.apply { isEnabled = false }
        next = shell.button("下一页") { nav(1) }.apply { isEnabled = false }
        directory = shell.button("目录", ::openDirectory).apply { isEnabled = false }
        shell.controls(previous, directory, next)

        shell.install()
        showLoading("正在读取幻灯片…")

        Thread {
            try {
                parsed(LocalReader.source(this, intent).readBytes(), savedInstanceState)
            } catch (e: Exception) {
                runOnUiThread { if (!isDestroyed) showLoading(e.message ?: "PPT 原件无法读取。") }
            }
        }.start()
    }

    private fun openDirectory() {
        val d = doc ?: return
        val rows = d.slides.map { s ->
            val heading = s.shapes.filterIsInstance<TextBox>()
                .flatMap { it.paras }.firstOrNull { it.text.isNotBlank() }?.text.orEmpty()
            "第 ${s.num} 页　" + heading.take(50)
        }.toTypedArray()
        shell.dialog().setTitle("幻灯片目录")
            .setSingleChoiceItems(rows, page) { dialog, index ->
                dialog.dismiss()
                changePage(index)
            }.setNegativeButton("关闭", null).show()
    }

    private fun openAnnotations() {
        val deck = doc ?: return
        val slide = deck.slides[page]
        FormatAnnotations.open(
            shell = shell,
            docId = intent.getStringExtra(LocalReader.DOCUMENT_ID),
            fileName = displayName,
            kind = FormatKind.PPTX,
            current = ::currentAnchor,
            jump = { anchor -> moveToAnchor(anchor) && run { buildPage(); true } },
            chooseSource = if (pageHasUniqueId(slide) && slide.sourceObjects.isNotEmpty()) ::openObjects else null,
        )
    }

    private fun openObjects() {
        val slide = doc?.slides?.getOrNull(page) ?: return
        val objects = slide.sourceObjects
        val names = objects.map(::objectLabel)
        val counts = names.groupingBy { it }.eachCount()
        val labels = listOf("整页批注") + names.mapIndexed { index, name ->
            if (name == "对象" || counts.getValue(name) > 1) "$name · 第 ${index + 1} 个对象" else name
        }
        shell.dialog().setTitle("本页批注位置")
            .setItems(labels.toTypedArray()) { _, index ->
                if (index == 0) chooseAnchor(0, 0)
                else openParagraphs(objects[index - 1])
            }.setNegativeButton("关闭", null).show()
    }

    private fun openParagraphs(shape: PShape) {
        val id = shape.sourceId ?: return
        val paragraphs = (shape as? TextBox)?.paras.orEmpty().filter { it.sourceParagraph > 0 && it.text.isNotBlank() }
        if (paragraphs.isEmpty()) {
            chooseAnchor(id, 0)
            return
        }
        val labels = listOf("整个对象") + paragraphs.map { p ->
            "第 ${p.sourceParagraph} 段 · ${p.text.replace('\n', ' ').take(80)}"
        }
        shell.dialog().setTitle(objectLabel(shape))
            .setItems(labels.toTypedArray()) { _, index ->
                chooseAnchor(id, paragraphs.getOrNull(index - 1)?.sourceParagraph ?: 0)
            }.setNegativeButton("取消", null).show()
    }

    private fun objectLabel(shape: PShape): String =
        shape.name.replace(Regex("[\\p{Cntrl}]"), " ").trim().take(70).ifBlank { "对象" }

    private fun chooseAnchor(objectId: Long, paragraph: Int) {
        sourceObjectId = objectId
        sourceParagraph = paragraph
        buildPage()
        openAnnotations()
    }

    private fun pageHasUniqueId(slide: PptxSlide): Boolean =
        slide.slideId > 0 && doc?.slides?.count { it.slideId == slide.slideId } == 1

    private fun currentAnchor(): FormatAnchor {
        val slide = doc?.slides?.getOrNull(page) ?: return FormatAnchor.pptx(0, 0, confirmed = false)
        val shape = slide.sourceObject(sourceObjectId)
        val exactParagraph = (shape as? TextBox)?.paras?.singleOrNull { it.sourceParagraph == sourceParagraph }
        val value = when {
            exactParagraph != null -> exactParagraph.text
            shape != null -> objectLabel(shape)
            else -> slide.shapes.filterIsInstance<TextBox>().flatMap { it.paras }
                .firstOrNull { it.text.isNotBlank() }?.text.orEmpty()
        }
        val confirmed = pageHasUniqueId(slide) && (sourceObjectId == 0L || shape != null) &&
            (sourceParagraph == 0 || exactParagraph?.text?.isNotBlank() == true)
        return FormatAnchor.pptx(slide.num, slide.slideId, value, confirmed, sourceObjectId, sourceParagraph)
    }

    private fun moveToAnchor(anchor: FormatAnchor): Boolean {
        val deck = doc ?: return false
        if (anchor.kind != FormatKind.PPTX || !anchor.jumps) return false
        val index = if (anchor.slideId > 0) {
            deck.slides.indices.singleOrNull { deck.slides[it].slideId == anchor.slideId } ?: return false
        } else (anchor.page - 1).takeIf { it in deck.slides.indices } ?: return false
        val slide = deck.slides[index]
        if (anchor.objectId > 0 && slide.sourceObject(anchor.objectId) == null) return false
        if (anchor.paragraph > 0 && !((slide.sourceObject(anchor.objectId) as? TextBox)?.paras.orEmpty()
                .any { it.sourceParagraph == anchor.paragraph && it.text.isNotBlank() })) return false
        page = index
        sourceObjectId = anchor.objectId
        sourceParagraph = anchor.paragraph
        return true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("sourceObject", sourceObjectId)
        outState.putInt("sourceParagraph", sourceParagraph)
        outState.putInt("page", page)
        outState.putInt("mode", overrideMode.getOrElse(page) { -1 })
    }

    private fun parsed(bytes: ByteArray, savedInstanceState: Bundle?) {
        try {
            val d = readPresentation(bytes)
            require(d.slides.isNotEmpty()) { "演示文稿没有可读幻灯片。" }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                doc = d
                modeBar.visibility = if (d.legacyTextOnly) View.GONE else View.VISIBLE
                page = (savedInstanceState?.getInt("page") ?: position.number("page")).coerceIn(0, d.slides.lastIndex)
                val slide = d.slides[page]
                val anchor = if (savedInstanceState != null) {
                    FormatAnchor.pptx(slide.num, slide.slideId,
                        objectId = savedInstanceState.getLong("sourceObject"),
                        paragraph = savedInstanceState.getInt("sourceParagraph"))
                } else LocalReader.startingAnchor(intent, FormatKind.PPTX)
                if (anchor != null && !moveToAnchor(anchor)) {
                    android.widget.Toast.makeText(this, "找不到批注对应的原始位置。", android.widget.Toast.LENGTH_SHORT).show()
                }
                if (savedInstanceState == null) {
                    val needle = intent.getStringExtra(LocalReader.SEARCH_TEXT)?.takeIf { it.isNotBlank() }
                    val matched = needle?.let { text ->
                        d.slides[page].sourceObjects.filterIsInstance<TextBox>().flatMap { box ->
                            box.paras.filter { it.text.take(1_200).equals(text, ignoreCase = true) }
                                .map { box to it }
                        }.singleOrNull()
                    }
                    if (matched != null) {
                        sourceObjectId = matched.first.sourceId ?: 0L
                        sourceParagraph = matched.second.sourceParagraph
                    }
                }
                overrideMode = IntArray(d.slides.size) { -1 }
                overrideMode[page] = savedInstanceState?.getInt("mode", -1)
                    ?: if (anchor == null) position.number("mode", -1) else -1
                ProbeLog.log("PPTX_OPEN_DONE", "slides" to d.slides.size)
                buildPage()
            }
        } catch (e: Exception) {
            runOnUiThread { if (!isDestroyed) showLoading(e.message ?: "无法解析幻灯片。") }
        }
    }

    private fun showLoading(msg: String) {
        contentFrame.removeAllViews()
        contentFrame.addView(shell.text(msg, 15f, shell.paper.inkSoft).apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun curMode(): Int {
        val d = doc ?: return MODE_READING
        if (d.legacyTextOnly) return MODE_READING
        return overrideMode[page].takeIf { it >= 0 } ?: if (d.slides[page].complex) MODE_MS else MODE_READING
    }

    private fun setMode(m: Int) {
        val d = doc ?: return
        val from = curMode()
        if (from == m) return
        overrideMode[page] = m
        ProbeLog.log("PPTX_MODE", "from" to modeName(from), "to" to modeName(m),
            "slideId" to d.slides[page].slideId, "page" to (page + 1))
        buildPage()
    }

    private fun modeName(m: Int) = if (m == MODE_READING) "阅读态" else "原稿态"

    private fun nav(delta: Int) {
        val d = doc ?: return
        val np = (page + delta).coerceIn(0, d.slides.size - 1)
        changePage(np)
    }

    private fun changePage(index: Int) {
        if (index == page) return
        page = index
        sourceObjectId = 0
        sourceParagraph = 0
        buildPage()
    }

    @SuppressLint("SetTextI18n")
    private fun buildPage() {
        val d = doc ?: return
        val slide = d.slides[page]
        val mode = curMode()
        updatePageLabel()
        position.save("page" to page, "mode" to overrideMode[page])
        position.reading("第 ${page + 1} 页")
        btnReading.isSelected = mode == MODE_READING
        btnMs.isSelected = mode == MODE_MS
        previous.isEnabled = page > 0
        next.isEnabled = page < d.slides.lastIndex
        directory.isEnabled = true
        annotations.isEnabled = true

        val ticket = ++renderedGeneration
        val pictures = picturePaths(slide.shapes)
        fun show(bitmaps: Map<String, Bitmap>) {
            if (ticket != renderedGeneration || isDestroyed || isFinishing) return
            contentFrame.removeAllViews()
            contentFrame.addView(when {
                d.legacyTextOnly -> buildLegacyText(slide)
                mode == MODE_READING -> buildReadingView(slide, bitmaps)
                else -> buildMsView(slide, bitmaps)
            })
        }
        if (pictures.isEmpty()) show(emptyMap()) else {
            showLoading("正在读取本页图片…")
            pictureWorker.execute {
                val ready = pictures.mapNotNull { path ->
                    val bitmap = bitmapCache.get(path)
                        ?: d.media[path]?.let { decode(it) }?.also { bitmapCache.put(path, it) }
                    bitmap?.let { path to it }
                }.toMap()
                runOnUiThread { show(ready) }
            }
        }
        ProbeLog.log("PPTX_PAGE", "page" to (page + 1), "of" to d.slides.size,
            "slideId" to slide.slideId, "objectId" to sourceObjectId, "paragraph" to sourceParagraph,
            "mode" to modeName(mode), "complex" to slide.complex)
    }

    private fun updatePageLabel() {
        val deck = doc ?: return
        val selected = deck.slides[page].sourceObject(sourceObjectId)
        tvPage.text = buildString {
            append("第 ${page + 1} / ${deck.slides.size} 页")
            if (selected != null) {
                append(" · ${objectLabel(selected)}")
                if (sourceParagraph > 0) append(" · 第 $sourceParagraph 段")
            }
        }
    }

    private fun picturePaths(shapes: List<PShape>): Set<String> = shapes.flatMap { shape ->
        when (shape) {
            is Picture -> listOf(shape.mediaPath)
            is GroupShape -> picturePaths(shape.children)
            else -> emptyList()
        }
    }.toSet()

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1400 || bounds.outHeight / sample > 1400) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    override fun onDestroy() {
        renderedGeneration++
        pictureWorker.shutdownNow()
        bitmapCache.evictAll()
        super.onDestroy()
    }

    private fun vpad(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(20))
    }

    private fun tv(text: String, size: Float, color: Color = shell.paper.ink, bold: Boolean = false): TextView =
        shell.text(text, size, color, bold)

    private fun buildLegacyText(slide: PptxSlide): ScrollView {
        val box = vpad()
        box.addView(tv("PowerPoint 97–2003 · 文字试读", 16f, shell.paper.brand, true))
        box.addView(tv("查看图片、图表和版式时，请打开另存的 .pptx 或 PDF。", 13f, shell.paper.inkSoft).apply {
            setPadding(0, dp(8), 0, dp(20))
        })
        val lines = slide.shapes.filterIsInstance<TextBox>().flatMap { it.paras }
        if (lines.isEmpty()) box.addView(tv("这一页未提取到文字。", 15f))
        lines.forEach { paragraph ->
            box.addView(tv(paragraph.text, 17f).apply { setPadding(0, dp(4), 0, dp(8)) })
        }
        return ScrollView(this).apply { addView(box) }
    }

    private fun buildReadingView(slide: PptxSlide, bitmaps: Map<String, Bitmap>): ScrollView {
        val box = vpad()
        val selected = slide.sourceObject(sourceObjectId)
        if (selected != null) {
            val exact = (selected as? TextBox)?.paras.orEmpty().filter { sourceParagraph == 0 || it.sourceParagraph == sourceParagraph }
            box.addView(tv(exact.joinToString("\n") { it.text }.ifBlank { objectLabel(selected) }, 17f).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setBackgroundColor(shell.paper.noteFill.toArgb())
            })
        }
        for (sh in slide.shapes) {
            when (sh) {
                is TextBox -> {
                    if (sh.placeKind == "title") {
                        box.addView(tv(sh.paras.joinToString("") { it.text }, 21f, shell.paper.brand, true))
                    } else {
                        for (p in sh.paras) {
                            val t = tv(if (p.lvl == 0) "• ${p.text}" else "   － ${p.text}", if (p.lvl == 0) 16f else 14f)
                            t.setPadding(dp(p.lvl * 16), dp(2), 0, dp(2))
                            box.addView(t)
                        }
                    }
                }
                is TableShape -> {
                    box.addView(tv("【表格】", 14f, shell.paper.brand, true))
                    for (row in sh.rows) box.addView(tv(row.joinToString(" ┃ "), 14f))
                }
                is ChartShape -> {
                    box.addView(tv("【图表·${chartTypeName(sh.chart.chartType)}】${sh.chart.title ?: ""}", 14f, shell.paper.brand, true))
                    sh.chart.valAxisTitle?.let { box.addView(tv("纵轴单位：$it", 14f)) }
                    sh.chart.catAxisTitle?.let { box.addView(tv("横轴标题：$it", 14f)) }
                    val cats = sh.chart.series.firstOrNull()?.cats ?: emptyList()
                    box.addView(tv("类别：${cats.joinToString(" / ")}", 14f))
                    for (se in sh.chart.series) {
                        box.addView(tv("系列「${se.name}」：${se.vals.joinToString(" / ")}", 14f))
                    }
                }
                is Picture -> {
                    val bmp = bitmaps[sh.mediaPath]
                    if (bmp != null) {
                        box.addView(ImageView(this).apply {
                            setImageBitmap(bmp)
                            adjustViewBounds = true
                            maxHeight = dp(320)
                            contentDescription = objectLabel(sh)
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    } else box.addView(tv("无法显示图片 · ${objectLabel(sh)}", 14f, shell.paper.inkSoft))
                }
                is GroupShape -> {
                    box.addView(tv("【组合】${sh.children.size} 个子对象", 14f, shell.paper.brand, true))
                    for (c in sh.children) if (c is TextBox && c.paras.isNotEmpty()) {
                        box.addView(tv("   · ${c.paras.joinToString("") { it.text }}", 14f))
                    }
                }
                is Connector -> box.addView(tv("连线 · ${objectLabel(sh)}", 14f, shell.paper.brand, true))
                is Unresolved -> {
                    box.addView(tv("【未还原对象】${sh.kind}", 14f, shell.paper.ju, true))
                }
            }
        }
        slide.notes?.takeIf { it.isNotBlank() }?.let { note ->
            box.addView(tv("备注：$note", 14f, shell.paper.inkSoft).apply { setPadding(0, dp(12), 0, 0) })
        }
        return ScrollView(this).apply { addView(box) }
    }

    private fun chartTypeName(t: String) = when (t) { "bar" -> "柱状图"; "line" -> "折线图"; "pie" -> "饼图"; else -> t }

    private fun buildMsView(slide: PptxSlide, bitmaps: Map<String, Bitmap>): ScrollView {
        val box = vpad()
        box.addView(SlideCanvasView(this, doc!!, slide, bitmaps, slide.sourceObject(sourceObjectId)) { shape ->
            sourceObjectId = shape.sourceId ?: 0L
            sourceParagraph = 0
            updatePageLabel()
        }.apply { contentDescription = "幻灯片原稿，可点选对象或双指缩放" },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        slide.notes?.takeIf { it.isNotBlank() }?.let { note ->
            box.addView(tv("备注：$note", 14f, shell.paper.inkSoft).apply { setPadding(0, dp(12), 0, 0) })
        }
        val unresolved = slide.shapes.filterIsInstance<Unresolved>()
        for (u in unresolved) {
            box.addView(tv("未还原对象：${u.kind}", 13f, shell.paper.ju, true))
        }
        return ScrollView(this).apply { addView(box) }
    }

    /** 横向滑页帧：水平位移显著时拦截手势转页，垂直滚动交给 ScrollView。 */
    private class FlingFrame(ctx: android.content.Context, val onFlingDir: (Int) -> Unit) : FrameLayout(ctx) {
        private var downX = 0f; private var downY = 0f
        private var vt: VelocityTracker? = null
        private var multiplePointers = false
        private val density = resources.displayMetrics.density

        @SuppressLint("Recycle")
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    downY = ev.y
                    multiplePointers = false
                    vt?.recycle()
                    vt = VelocityTracker.obtain().also { it.addMovement(ev) }
                }
                MotionEvent.ACTION_POINTER_DOWN -> multiplePointers = true
                MotionEvent.ACTION_MOVE -> {
                    if (multiplePointers || ev.pointerCount > 1) return false
                    vt?.addMovement(ev)
                    val dx = ev.x - downX; val dy = ev.y - downY
                    if (kotlin.math.abs(dx) > 56 * density && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 2) {
                        vt?.computeCurrentVelocity(1000)
                        val v = vt?.xVelocity ?: 0f
                        if (kotlin.math.abs(v) > 420 * density) {
                            vt?.recycle()
                            vt = null
                            post { onFlingDir(if (v < 0) 1 else -1) }
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { vt?.recycle(); vt = null }
            }
            return false
        }
    }
}
