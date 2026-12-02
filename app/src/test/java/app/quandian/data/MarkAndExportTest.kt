package app.quandian.data

import android.content.ClipboardManager
import app.quandian.core.model.Pen
import app.quandian.core.model.Pen.JU
import app.quandian.data.repo.ImportOutcome
import app.quandian.data.repo.MarkRepository
import app.quandian.data.exports.DossierFormat
import app.quandian.data.exports.ExportCopyResult
import app.quandian.ui.ports.DataDeps
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 墨迹与圈点本。
 *
 * 「划线 → 存锚点 → 重新定位 → 导出」是产品的完整闭环，这里走一遍。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkAndExportTest {

    private lateinit var rig: Fx.Rig

    private fun open(): Fx.Rig {
        rig = Fx.rig()
        return rig
    }

    @After
    fun tearDown() {
        if (::rig.isInitialized) rig.close()
    }

    @Test
    fun allDossierLoadsAndCopiesTwoDocumentsWithTheirSources() = runTest {
        val r = open()
        val a = r.documents.importBytes("a.md", "# 甲章\n\n核对甲原句。".toByteArray()) as ImportOutcome.Added
        val b = r.documents.importBytes("b.md", "# 乙章\n\n核对乙原句。".toByteArray()) as ImportOutcome.Added
        for ((doc, word) in listOf(a to "甲原句", b to "乙原句")) {
            val body = checkNotNull(r.documents.plainText(doc.docId))
            val start = body.indexOf(word)
            r.marks.ink(doc.docId, Pen.JU, body, start, start + word.length, "验收 $word")
        }
        val deps = DataDeps(r.ctx, r.db, r.documents, r.marks, r.search, r.settings, r.exporter).deps
        assertEquals(2, deps.dossier.entries(null).size)
        assertEquals(2, deps.dossier.observeAll().first().size)
        assertEquals(ExportCopyResult.COPIED, deps.exports.copyMarkdown(null))
        val clipboard = r.ctx.getSystemService(ClipboardManager::class.java)
        val text = clipboard.primaryClip?.getItemAt(0)?.text.toString()
        assertTrue(text.contains("a.md") && text.contains("甲章") && text.contains("甲原句"))
        assertTrue(text.contains("b.md") && text.contains("乙章") && text.contains("乙原句"))
        val html = checkNotNull(deps.exports.fileText(null, app.quandian.core.reading.MaterialFormat.HTML))
        assertTrue(html.contains("a.md") && html.contains("b.md") && html.contains("甲章"))
    }

    @Test
    fun reviewScopesSurviveStorageAndShareAnExactRangeWithAnOrdinaryMark() = runTest {
        val r = open()
        val imported = r.documents.importBytes("article.md", "# 建议\n\n甲   乙。".toByteArray()) as ImportOutcome.Added
        val doc = imported.docId
        val plain = checkNotNull(r.documents.plainText(doc))
        val start = plain.indexOf("甲")
        val change = app.quandian.core.model.ReviewChange("precise", app.quandian.core.model.ReviewScope.SELECTION,
            start, start + 5, "精确修改", false)
        r.marks.saveReview(doc, plain, change)
        r.marks.saveReview(doc, plain, change)
        r.marks.ink(doc, JU, plain, start, start + 5, "旧划线")
        r.marks.saveReview(doc, plain, change.copy(id = "article", scope = app.quandian.core.model.ReviewScope.ARTICLE,
            start = -1, end = -1, text = "调整结构"))
        assertEquals(3, r.marks.forDoc(doc).size)
        assertEquals(plain.substring(start, start + 5), r.marks.byId("precise")!!.anchor.quote)
        assertEquals("", r.marks.byId("article")!!.anchor.quote)
        r.marks.saveReview(doc, plain, change.copy(editing = true, text = "加上出处"))
        assertEquals("加上出处", r.marks.byId("precise")!!.note)
        val markdown = checkNotNull(r.exporter.fileText(doc, DossierFormat.MARKDOWN))
        assertTrue("全文修改意见" in markdown && "调整结构" in markdown && "加上出处" in markdown)
    }

    @Test
    fun inkStoresAnchorThatResolvesBack() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!

        val at = plain.indexOf("三支笔")
        val mark = r.marks.ink(doc.docId, JU, plain, at, at + 3, "这里开始分三支笔")

        assertEquals("三支笔", mark.anchor.quote)
        assertEquals(at, mark.anchor.atChar)
        assertTrue(mark.anchor.prefix.isNotEmpty())

        // 反查：同一份正文里必须落回原处
        val anchored = r.marks.anchoredForDoc(doc.docId, plain)
        assertEquals(1, anchored.size)
        assertNotNull("锚点没解析回来", anchored.first().resolved)
        assertEquals(at, anchored.first().resolved!!.start)
        assertEquals(at + 3, anchored.first().resolved!!.end)
    }

    @Test
    fun secondInkOnSameSpanReplacesInsteadOfDuplicating() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val at = plain.indexOf("三支笔")

        val first = r.marks.ink(doc.docId, JU, plain, at, at + 3, "判断")
        val second = r.marks.ink(doc.docId, Pen.DIAN, plain, at, at + 3)

        assertEquals(1, r.marks.countForDoc(doc.docId))
        assertEquals(first.id, second.id)                 // 同一个 id：换笔色
        assertEquals(Pen.DIAN, second.pen)
        assertEquals("判断", second.note)                  // 换笔不丢批注
    }

    @Test
    fun twoOccurrencesOfSameQuoteGetDifferentOrdinals() = runTest {
        val r = open()
        val doc = r.documents.importBytes(
            "dup.md",
            "# 重复\n\n同一句话。中间隔开。同一句话。".toByteArray(),
        ) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val first = plain.indexOf("同一句话")
        val second = plain.indexOf("同一句话", first + 1)

        val m1 = r.marks.ink(doc.docId, JU, plain, first, first + 4)
        val m2 = r.marks.ink(doc.docId, Pen.SONG, plain, second, second + 4)

        assertEquals(0, m1.anchor.ordinal)
        assertEquals(1, m2.anchor.ordinal)
        assertEquals(2, r.marks.countForDoc(doc.docId))
    }

    @Test
    fun anchorStillResolvesAfterTextEdits() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val at = plain.indexOf("读书留痕")
        val mark = r.marks.ink(doc.docId, JU, plain, at, at + 4, "开头这句")

        // 文件被改：前面加一段，再改掉引文里的一个字
        val edited = "新增的前言段落。\n\n" + plain.replace("读书留痕", "读书留印记")
        val resolved = r.marks.anchor(listOf(mark), edited).first().resolved
        assertNotNull("文本被改后锚点彻底丢了", resolved)
        assertTrue(edited.substring(resolved!!.start, resolved.end).startsWith("读书留印"))
    }

    @Test
    fun noteAndErase() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val mark = r.marks.ink(doc.docId, JU, plain, 0, 5)

        assertEquals("", mark.note)
        val updated = r.marks.note(mark.id, "补写的批注")!!
        assertEquals("补写的批注", updated.note)
        assertEquals(mark.anchor.quote, updated.anchor.quote)     // 锚点不动

        r.marks.erase(mark.id)
        assertEquals(0, r.marks.countForDoc(doc.docId))
        assertNull(r.marks.note("不存在的 id", "x"))
    }

    @Test
    fun observeForDocEmitsAfterInk() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        assertEquals(0, r.marks.observeForDoc(doc.docId).first().size)

        r.marks.ink(doc.docId, JU, plain, 0, 5)
        assertEquals(1, r.marks.observeForDoc(doc.docId).first().size)
        assertEquals(1, r.marks.all.first().size)
    }

    // ── 圈点本 ────────────────────────────────────────────

    @Test
    fun dossierContainsEveryExhibitWithQuoteAndNote() = runTest {
        val r = open()
        val doc = r.documents.importBytes("圈点的方法.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val a = r.marks.ink(doc.docId, JU, plain, 0, 6, "第一条批注")
        val b = r.marks.ink(doc.docId, Pen.SONG, plain, 20, 26, "第二条批注")

        val html = r.exporter.toHtml(doc.docId)
        assertTrue(html.contains(a.anchor.quote))
        assertTrue(html.contains("第一条批注"))
        assertTrue(html.contains(b.anchor.quote))
        // 自包含：不许有外链
        assertTrue("圈点本里出现了外链", !html.contains("http://") && !html.contains("https://"))
        assertTrue(html.contains("<style>"))

        val md = r.exporter.toMarkdown(doc.docId)!!
        assertTrue(md.contains("第 01 处") && md.contains("第 02 处"))
        assertTrue(md.contains("第一条批注"))
        assertTrue(md.startsWith("# "))
    }

    @Test
    fun dossierForWholeLibrarySpansDocuments() = runTest {
        val r = open()
        val d1 = r.documents.importBytes("一.md", "# 一\n\n第一篇的正文。".toByteArray()) as ImportOutcome.Added
        val d2 = r.documents.importBytes("二.md", "# 二\n\n第二篇的正文。".toByteArray()) as ImportOutcome.Added
        r.marks.ink(d1.docId, JU, r.documents.plainText(d1.docId)!!, 0, 3, "批注一")
        r.marks.ink(d2.docId, JU, r.documents.plainText(d2.docId)!!, 0, 3, "批注二")

        val md = r.exporter.toMarkdown(null)!!
        assertTrue(md.contains("批注一") && md.contains("批注二"))
        assertTrue(md.contains("一.md") && md.contains("二.md"))
    }

    @Test
    fun emptyDossierProducesNothingToShare() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        assertNull("一条墨迹都没有时不该给出可复制的内容", r.exporter.copyMarkdown(doc.docId))
        assertNull("没有墨迹不该写出文件", r.exporter.writeHtml(doc.docId))
        assertEquals(false, r.exporter.shareHtml(doc.docId))
        assertNull(r.exporter.writeMarkdown(null))
    }

    @Test
    fun writesRealFileAndBuildsShareIntent() = runTest {
        val r = open()
        val doc = r.documents.importBytes("圈点的方法.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        r.marks.ink(doc.docId, JU, plain, 0, 6, "会被写进文件")

        val exported = r.exporter.writeHtml(doc.docId)
        assertNotNull("文件没写出来", exported)
        assertTrue(exported!!.file.exists())
        assertTrue(exported.file.readText().contains("会被写进文件"))
        assertTrue(exported.file.parentFile!!.absolutePath.endsWith("/exports"))
        assertEquals("text/html", exported.mime)

        // Robolectric 的默认清单里没有 FileProvider，所以这里注入一个假 uri：
        // 要验的是「构造出来的 Intent 对不对」，不是 FileProvider 本身能不能用
        val fakeUri = android.net.Uri.parse("content://app.quandian.fileprovider/exports/x.html")
        val exporterWithFakeUri = app.quandian.data.exports.ExportService(
            r.ctx, r.documents, r.marks, uriFor = { fakeUri },
        )
        val intent = exporterWithFakeUri.shareIntent(exported)
        assertNotNull("shareIntent 没构造出来", intent)
        assertEquals("text/html", intent!!.type)
        @Suppress("DEPRECATION")
        val stream = intent.getParcelableExtra<android.net.Uri>(android.content.Intent.EXTRA_STREAM)
        assertEquals("content://app.quandian.fileprovider/exports/x.html", stream.toString())
        assertEquals(exported.title, intent.getStringExtra(android.content.Intent.EXTRA_SUBJECT))
        assertTrue(
            "缺 GRANT_READ_URI_PERMISSION，接收方打不开这个 content://",
            intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0,
        )

        // uri 取不到时必须明确返回 null，而不是抛异常
        val brokenExporter = app.quandian.data.exports.ExportService(
            r.ctx, r.documents, r.marks, uriFor = { null },
        )
        assertNull(brokenExporter.shareIntent(exported))

        val md = r.exporter.writeMarkdown(doc.docId)!!
        assertEquals("md", DossierFormat.MARKDOWN.ext)
        assertTrue(md.file.name.endsWith(".md"))
    }

    @Test
    fun fileNameIsSanitized() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a/b:奇怪的 名字*.md", "# 标题/带:符号\n\n正文。".toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        r.marks.ink(doc.docId, JU, plain, 0, 2, "x")
        val exported = r.exporter.writeHtml(doc.docId)!!
        val name = exported.file.name
        assertTrue("文件名里还有非法字符：$name", !name.contains('/') && !name.contains(':') && !name.contains('*'))
        assertTrue(name.endsWith(".html"))
    }

    @Test
    fun marksAreOrderedByCreationInDossier() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        var t = 1000L
        val repo = MarkRepository(r.db.marks(), now = { t })
        repo.ink(doc.docId, JU, plain, 0, 3, "先")
        t = 2000L
        repo.ink(doc.docId, Pen.SONG, plain, 10, 13, "后")

        val md = r.exporter.toMarkdown(doc.docId)!!
        assertTrue(
            "圈点本没有按落笔先后编号",
            md.indexOf("先") < md.indexOf("后"),
        )
    }
}
