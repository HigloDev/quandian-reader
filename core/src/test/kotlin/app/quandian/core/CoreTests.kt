package app.quandian.core

import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.anchor.TextIndex
import app.quandian.core.dossier.DossierBuilder
import app.quandian.core.dossier.Exhibit
import app.quandian.core.html.HtmlToBlocks
import app.quandian.core.md.MarkdownParser
import app.quandian.core.model.BlockKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.search.DocIndex
import app.quandian.core.search.Searcher
import app.quandian.core.search.Where
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {

    private val md = """
        # 长文本才是最难的界面

        > [!note] 这份文件是示例
        > 选中任意一句，右上角会浮出墨条。

        我们花了两年做一个"文档预览器"，最后发现真正的难点不在渲染。

        ## 渲染是最容易的那一段

        把 **Markdown** 变成 `HTML`，开源库有一百个。

        1. 回来 —— 用户关掉 App 三天后再打开
        2. 留下 —— 读完 40 页，能不能带走一句判断
        3. 找得着 —— 文件名是 report_final_v3.html

        ```js
        const position = { anchor: 'x', offset: 12 };
        ```

        | 存法 | 旋转屏幕 | 改字号 |
        | --- | --- | --- |
        | 像素坐标 | 丢 | 丢 |
        | 引文 + 前后文 | 存 | 存 |

        ---

        [链接文字](https://example.com) 和 ==高亮== 与 ~~删除~~。
    """.trimIndent()

    @Test
    fun `标题被识别且作为文档标题`() {
        val doc = MarkdownParser.parse(md)
        assertEquals("长文本才是最难的界面", doc.title)
        val h1 = doc.blocks.first { it.kind == BlockKind.HEADING }
        assertEquals(1, h1.level)
        assertEquals("长文本才是最难的界面", h1.plain)
    }

    @Test
    fun `callout 抽成独立块并保留标题`() {
        val doc = MarkdownParser.parse(md)
        val co = doc.blocks.first { it.kind == BlockKind.CALLOUT }
        assertEquals("note", co.calloutKind)
        assertEquals("这份文件是示例", co.calloutTitle)
        assertTrue(co.plain.contains("墨条"))
    }

    @Test
    fun `行内码与加粗只留文字不留标记`() {
        val doc = MarkdownParser.parse(md)
        val p = doc.blocks.first { it.kind == BlockKind.PARAGRAPH && it.plain.contains("开源库") }
        assertTrue("不该出现反引号：${p.plain}", !p.plain.contains("`"))
        assertTrue("不该出现星号：${p.plain}", !p.plain.contains("**"))
        assertTrue(p.plain.contains("Markdown"))
        assertTrue(p.spans.any { it.style.contains(app.quandian.core.model.SpanStyle.BOLD) })
        assertTrue(p.spans.any { it.style.contains(app.quandian.core.model.SpanStyle.CODE) })
    }

    @Test
    fun `有序列表三项各自成块`() {
        val doc = MarkdownParser.parse(md)
        val items = doc.blocks.filter { it.kind == BlockKind.LIST_ITEM }
        assertEquals(3, items.size)
        assertTrue("首项实际为：${items[0].plain}", items[0].plain.contains("回来"))
        assertTrue(items[2].plain.contains("report_final_v3.html"))
    }

    @Test
    fun `围栏代码保留换行且不解析行内标记`() {
        val doc = MarkdownParser.parse(md)
        val code = doc.blocks.first { it.kind == BlockKind.CODE }
        assertEquals("js", code.lang)
        assertTrue("实际：${code.plain}", code.plain.contains("const position"))
    }

    @Test
    fun `表格被拆成行列`() {
        val doc = MarkdownParser.parse(md)
        val t = doc.blocks.first { it.kind == BlockKind.TABLE }
        assertEquals(3, t.rows.size)
        assertEquals("存法", t.rows[0][0])
        assertEquals("引文 + 前后文", t.rows[2][0])
    }

    @Test
    fun `链接只留文字高亮与删除线不泄漏标记`() {
        val doc = MarkdownParser.parse(md)
        val p = doc.blocks.last { it.kind == BlockKind.PARAGRAPH }
        assertTrue(p.plain.contains("链接文字"))
        assertTrue("不该出现方括号", !p.plain.contains("]("))
        assertTrue(p.plain.contains("高亮"))
        assertTrue(p.plain.contains("删除"))
        assertTrue(!p.plain.contains("=="))
        assertTrue(!p.plain.contains("~~"))
    }

    @Test
    fun `全文偏移连续且与块区间一致`() {
        val doc = MarkdownParser.parse(md)
        var expect = 0
        doc.blocks.forEachIndexed { i, b ->
            if (i > 0) expect += 1
            assertEquals("块 $i 起始偏移", expect, b.startInDoc)
            expect += b.plain.length
        }
        assertEquals(expect, doc.plainText.length)
    }

    @Test
    fun `空输入不炸`() {
        val doc = MarkdownParser.parse("")
        assertEquals(0, doc.blocks.size)
        assertEquals("", doc.plainText)
    }

    @Test
    fun `TextIndex 能把任意偏移映射回块`() {
        val doc = MarkdownParser.parse(md)
        val idx = TextIndex.of(doc.blocks)
        doc.blocks.forEachIndexed { i, b ->
            if (b.plain.isEmpty()) return@forEachIndexed
            assertEquals("偏移 ${b.startInDoc} 应落在块 $i", i, idx.blockAt(b.startInDoc))
            assertEquals(i, idx.blockAt(b.startInDoc + b.plain.length - 1))
        }
    }
}

class AnchorResolverTest {

    private val base = """
        前言。我们花了两年做一个文档预览器，最后发现真正的难点不在渲染。
        把 Markdown 变成 HTML，开源库有一百个。
        坐标是关于界面的，引文是关于内容的。
        页边不是留白。
        页边不是留白。
        读完这一段，你应该已经划过至少一句了。
    """.trimIndent()

    private fun mark(quote: String, at: Int? = null): Mark {
        val pos = at ?: base.indexOf(quote)
        val a = AnchorResolver.makeAnchor(base, pos, pos + quote.length)
        return Mark("m1", "d1", Pen.JU, "", a, 0L)
    }

    @Test
    fun `原样精确命中`() {
        val m = mark("页边不是留白。")
        val r = AnchorResolver.resolve(base, m.anchor)!!
        assertEquals("exact", r.via)
        assertEquals("页边不是留白。", base.substring(r.start, r.end))
    }

    @Test
    fun `整段前移仍命中`() {
        val edited = "新增第一段，很长很长。\n\n新增第二段。\n\n$base"
        val m = mark("坐标是关于界面的，引文是关于内容的。")
        val r = AnchorResolver.resolve(edited, m.anchor)!!
        assertTrue(edited.substring(r.start, r.end).startsWith("坐标是关于界面的"))
    }

    @Test
    fun `句中改字靠截断命中`() {
        val edited = base.replace("坐标是关于界面的，引文是关于内容的。", "坐标关于界面，引文关于内容。")
        val m = mark("坐标是关于界面的，引文是关于内容的。")
        val r = AnchorResolver.resolve(edited, m.anchor)!!
        assertTrue("命中方式应为 trim 或 context，实际 ${r.via}",
            r.via == "trim" || r.via == "context")
        assertTrue("实际命中：${edited.substring(r.start, r.end)}",
            edited.substring(r.start, r.end).contains("坐标关于界面")
                || edited.substring(r.start, r.end).contains("坐标"))
    }

    @Test
    fun `重复句按上下文挑对第二处`() {
        val firstAt = base.indexOf("页边不是留白。")
        val secondAt = base.indexOf("页边不是留白。", firstAt + 1)
        val m = mark("页边不是留白。", secondAt)
        val r = AnchorResolver.resolve(base, m.anchor)!!
        assertTrue("应贴到第二处", kotlin.math.abs(r.start - secondAt) <= 1)
    }

    @Test
    fun `完全找不到返回 null`() {
        val m = mark("这句话在改后的文件里根本不存在。")
        assertNull(AnchorResolver.resolve("完全不同的内容。", m.anchor))
    }

    @Test
    fun `换行差异仍命中`() {
        val edited = base.replace("\n", " ")
        val m = mark("把 Markdown 变成 HTML，开源库有一百个。")
        val r = AnchorResolver.resolve(edited, m.anchor)!!
        assertTrue(edited.substring(r.start, r.end).contains("开源库有一百个"))
    }

    @Test
    fun `删一个字仍能贴回`() {
        val edited = base.replace("页边不是留白。", "页边不是留。")
        val m = mark("页边不是留白。")
        val r = AnchorResolver.resolve(edited, m.anchor)
        assertNotNull("删一个字后应仍能贴回（trim 或 context）", r)
        assertTrue(r!!.start >= 0 && r.end <= edited.length)
    }

    @Test
    fun `偏移不越界`() {
        val m = mark("读完这一段，你应该已经划过至少一句了。")
        val r = AnchorResolver.resolve(base, m.anchor)!!
        assertTrue(r.start >= 0)
        assertTrue(r.end <= base.length)
        assertTrue(r.start < r.end)
    }
}

class HtmlToBlocksTest {

    private val html = """
        <!doctype html><html><head><title>一次合作的复盘</title>
        <style>body{color:red}</style></head>
        <body><h1>一次合作的复盘</h1>
        <p>交付按时、质量达标，但有三处返工。</p>
        <script>window.__x=1</script>
        <h2>三周里发生了什么</h2>
        <ul><li>第一周确定范围</li><li>第二周并行开发</li></ul>
        <table><tr><th>阶段</th><th>计划</th></tr><tr><td>第一周</td><td>范围冻结</td></tr></table>
        <blockquote>返工很少来自能力不足。</blockquote>
        </body></html>
    """.trimIndent()

    @Test
    fun `标题取自 title 标签`() {
        assertEquals("一次合作的复盘", HtmlToBlocks.parse(html).title)
    }

    @Test
    fun `脚本与样式不进正文`() {
        val doc = HtmlToBlocks.parse(html)
        assertTrue(!doc.plainText.contains("window.__x"))
        assertTrue(!doc.plainText.contains("color:red"))
    }

    @Test
    fun `段落列表表格引用都抽出来`() {
        val doc = HtmlToBlocks.parse(html)
        assertTrue(doc.blocks.any { it.plain.contains("三处返工") })
        assertEquals("列表项数量", 2, doc.blocks.count { it.kind == BlockKind.LIST_ITEM })
        val t = doc.blocks.first { it.kind == BlockKind.TABLE }
        assertEquals(listOf("阶段", "计划"), t.rows[0])
        assertTrue(doc.blocks.any { it.kind == BlockKind.QUOTE && it.plain.contains("返工很少") })
    }

    @Test
    fun `实体被解码`() {
        val doc = HtmlToBlocks.parse("<p>a &amp; b &lt;c&gt; &quot;d&quot;</p>")
        assertTrue(doc.plainText.contains("a & b <c> \"d\""))
    }

    @Test
    fun `偏移连续`() {
        val doc = HtmlToBlocks.parse(html)
        var expect = 0
        doc.blocks.forEachIndexed { i, b ->
            if (i > 0) expect += 1
            assertEquals(expect, b.startInDoc)
            expect += b.plain.length
        }
    }
}

class DossierBuilderTest {

    private val exhibits = listOf(
        Exhibit(1, "返工很少来自能力不足", "这句要留在圈点本里。", Pen.JU, "复盘.html", "今天 12:00"),
        Exhibit(2, "没有在开工前对齐", "范围还是验收标准？", Pen.DIAN, "复盘.html", "今天 12:01"),
    )

    @Test
    fun `markdown 含编号引文批注出处`() {
        val md = DossierBuilder.toMarkdown("一次合作的复盘 · 圈点本", exhibits, "2026-11-19")
        assertTrue(md.contains("第 01 处"))
        assertTrue(md.contains("第 02 处"))
        assertTrue(md.contains("返工很少来自能力不足"))
        assertTrue(md.contains("这句要留在圈点本里。"))
        assertTrue(md.contains("复盘.html · 重点"))
        assertTrue(md.startsWith("# 一次合作的复盘 · 圈点本"))
    }

    @Test
    fun `html 自包含且转义`() {
        val html = DossierBuilder.toHtml(
            "圈点本",
            listOf(Exhibit(1, "<script>alert(1)</script>", "a & b", Pen.SONG, "x.md", "今天")),
            "2026-11-19",
        )
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(!html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("a &amp; b"))
        assertTrue(!html.contains("http://"))
        assertTrue(!html.contains("https://"))
        assertTrue(html.contains("第 01 处"))
    }

    @Test
    fun `空批注不占一行但引文保留`() {
        val html = DossierBuilder.toHtml("圈点本", listOf(Exhibit(1, "只有引文", "", Pen.JU, "x", "")), "")
        assertTrue(html.contains("只有引文"))
        assertTrue(!html.contains("class=\"note\""))
    }

    @Test
    fun `无原句的页面批注用批注或页码作目录标题`() {
        val pages = listOf(
            Exhibit(1, "", "核对扫描页", Pen.JU, "资料.pdf", "今天", "第 2 页"),
            Exhibit(2, "", "", Pen.JU, "资料.pdf", "今天", "第 3 页"),
        )
        val html = DossierBuilder.toHtml("圈点本", pages, "今天")
        val markdown = DossierBuilder.toMarkdown("圈点本", pages, "今天")
        assertTrue("01　核对扫描页</a>" in html)
        assertTrue("02　资料.pdf · 第 3 页</a>" in html)
        assertTrue("<blockquote>" !in html)
        assertTrue(markdown.lineSequence().none { it.trim() == ">" })
        assertTrue("第 2 页" in markdown && "第 3 页" in markdown)
    }

    @Test
    fun `从墨迹构造证物编号连续`() {
        val marks = listOf(
            Mark("a", "d1", Pen.JU, "有批注", app.quandian.core.model.Anchor("q1", "", "", 0, 0), 0),
            Mark("b", "d1", Pen.DIAN, "", app.quandian.core.model.Anchor("q2", "", "", 0, 0), 0),
        )
        val ex = DossierBuilder.fromMarks(marks, mapOf("d1" to "文件.md"), "今天")
        assertEquals(2, ex.size)
        assertEquals(listOf(1, 2), ex.map { it.no })
        assertEquals("文件.md", ex[0].docName)
    }
}

class SearcherTest {

    private val docs = listOf(
        DocIndex(
            id = "d1", name = "长文本.md", title = "长文本才是最难的界面",
            plain = "我们花了两年做一个文档预览器，最后发现真正的难点不在渲染。页边不是留白。",
        ),
        DocIndex(
            id = "d2", name = "report_final_v3.html", title = "季度复盘",
            plain = "这一季我们盯了三个数字。留存变好了，但只有两个是真的。",
        ),
    )

    private val marks = listOf(
        Mark(
            id = "m1", docId = "d1", pen = Pen.JU, note = "这句话是整篇的题眼。",
            anchor = app.quandian.core.model.Anchor("真正难点不在渲染", "", "", 0, 20), createdAt = 0,
        )
    )

    @Test
    fun `搜文件名`() {
        val hits = Searcher.search("report_final", docs, marks)
        assertTrue(hits.any { it.where == Where.FILE_NAME && it.docId == "d2" })
    }

    @Test
    fun `搜正文`() {
        val hits = Searcher.search("留白", docs, marks)
        assertTrue(hits.any { it.where == Where.BODY && it.snippet.contains("留白") })
    }

    @Test
    fun bodyHitUsesTheOriginalRangeAcrossLineBreaks() {
        val plain = "前言   \n   第一节\n\n核对\t  原句。"
        val doc = DocIndex("doc", "样本.md", "样本", plain)
        val hit = Searcher.search("核对 原句", listOf(doc), emptyList()).single()
        assertEquals(Where.BODY, hit.where)
        assertEquals(plain.indexOf("核对"), hit.charOffset)
        assertEquals("核对\t  原句", plain.substring(hit.charOffset, hit.charEnd))
    }

    @Test
    fun `搜只在批注里出现的词`() {
        val hits = Searcher.search("题眼", docs, marks)
        assertEquals(1, hits.size)
        assertEquals(Where.MARK, hits[0].where)
        assertEquals("m1", hits[0].markId)
    }

    @Test
    fun `圈点优先级高于正文`() {
        val hits = Searcher.search("难点", docs, marks)
        assertEquals(Where.MARK, hits.first().where)
    }

    @Test
    fun `空查询返回空`() {
        assertTrue(Searcher.search("   ", docs, marks).isEmpty())
    }

    @Test
    fun `同一份文件正文最多三处`() {
        val d = DocIndex("d3", "a.md", "a", "目标目标目标目标目标目标目标")
        val hits = Searcher.search("目标", listOf(d), emptyList())
        assertTrue(hits.count { it.where == Where.BODY } <= 3)
    }
}
