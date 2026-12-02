package app.quandian.core

import app.quandian.core.docx.DocxParser
import app.quandian.core.model.BlockKind
import app.quandian.core.model.SpanStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 用真实 .docx（现场用 ZipOutputStream 造，符合 OOXML 最小结构）验证解析。
 *
 * 不引第三方 docx 库：这里要的就是「我们的解析器能不能读懂 Word 生成的东西」，
 * 拿别人的库来造样本反而更可信——手工拼的 zip 只含我们关心的标签，
 * 真 Word 会塞进 themes、settings、rels 等一堆无关文件，那些必须被忽略。
 */
class DocxParserTest {

    private fun zip(files: Map<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            files.forEach { (name, content) ->
                z.putNextEntry(ZipEntry(name))
                z.write(content.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    private val documentXml = """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
        <w:body>
          <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>季度复盘</w:t></w:r></w:p>
          <w:p><w:r><w:t>这一季我们盯了三个数字。</w:t></w:r></w:p>
          <w:p><w:pPr><w:pStyle w:val="Heading2"/></w:pPr><w:r><w:t>一、留存</w:t></w:r></w:p>
          <w:p>
            <w:r><w:rPr><w:b/></w:rPr><w:t>次周留存</w:t></w:r>
            <w:r><w:t>从 34% 涨到 41%。</w:t></w:r>
          </w:p>
          <w:p>
            <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr>
            <w:r><w:t>第一件事</w:t></w:r>
          </w:p>
          <w:p>
            <w:pPr><w:numPr><w:ilvl w:val="0"/><w:numId w:val="2"/></w:numPr></w:pPr>
            <w:r><w:t>第二件事</w:t></w:r>
          </w:p>
          <w:tbl>
            <w:tr><w:tc><w:r><w:t>阶段</w:t></w:r></w:tc><w:tc><w:r><w:t>计划</w:t></w:r></w:tc></w:tr>
            <w:tr><w:tc><w:r><w:t>第一周</w:t></w:r></w:tc><w:tc><w:r><w:t>范围冻结</w:t></w:r></w:tc></w:tr>
          </w:tbl>
          <w:p><w:r><w:t>收尾一句。</w:t></w:r></w:p>
        </w:body>
        </w:document>
    """.trimIndent()

    private val stylesXml = """
        <w:styles xmlns:w="x">
          <w:style w:styleId="Heading1"><w:name w:val="heading 1"/></w:style>
          <w:style w:styleId="Heading2"><w:name w:val="heading 2"/></w:style>
        </w:styles>
    """.trimIndent()

    private val numberingXml = """
        <w:numbering xmlns:w="x">
          <w:abstractNum w:abstractNumId="0">
            <w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/></w:lvl>
          </w:abstractNum>
          <w:num w:numId="2"><w:abstractNumId w:val="0"/></w:num>
        </w:numbering>
    """.trimIndent()

    private fun sample(): ByteArray = zip(
        mapOf(
            "[Content_Types].xml" to "<Types/>",
            "word/document.xml" to documentXml,
            "word/styles.xml" to stylesXml,
            "word/numbering.xml" to numberingXml,
            "word/theme/theme1.xml" to "<theme/>",
        )
    )

    @Test
    fun `标题按样式名识别，一级标题成为文档标题`() {
        val doc = DocxParser.parse(sample())
        assertEquals("季度复盘", doc.title)
        val h1 = doc.blocks.first { it.kind == BlockKind.HEADING }
        assertEquals(1, h1.level)
        val h2 = doc.blocks.filter { it.kind == BlockKind.HEADING }[1]
        assertEquals(2, h2.level)
        assertEquals("一、留存", h2.plain)
    }

    @Test
    fun `正文段落与加粗只留文字`() {
        val doc = DocxParser.parse(sample())
        val p = doc.blocks.first { it.plain.contains("次周留存") }
        assertEquals("次周留存从 34% 涨到 41%。", p.plain)
        assertTrue("应有加粗片段", p.spans.any { it.style.contains(SpanStyle.BOLD) })
    }

    @Test
    fun `有序列表被识别，每项一个块`() {
        val doc = DocxParser.parse(sample())
        val items = doc.blocks.filter { it.kind == BlockKind.LIST_ITEM }
        assertEquals(2, items.size)
        // 有序列表要带序号，不能和无序混为一谈
        assertEquals("1. 第一件事", items[0].plain)
        assertEquals("2. 第二件事", items[1].plain)
    }

    @Test
    fun `表格按行列抽出`() {
        val doc = DocxParser.parse(sample())
        val t = doc.blocks.first { it.kind == BlockKind.TABLE }
        assertEquals(2, t.rows.size)
        assertEquals(listOf("阶段", "计划"), t.rows[0])
        assertEquals(listOf("第一周", "范围冻结"), t.rows[1])
    }

    @Test
    fun `无关的 zip 条目被忽略`() {
        val doc = DocxParser.parse(sample())
        assertTrue(doc.plainText.contains("收尾一句"))
        assertTrue(!doc.plainText.contains("theme"))
    }

    @Test
    fun `全文偏移连续`() {
        val doc = DocxParser.parse(sample())
        var expect = 0
        doc.blocks.forEachIndexed { i, b ->
            if (i > 0) expect += 1
            assertEquals(expect, b.startInDoc)
            expect += b.plain.length
        }
        assertEquals(expect, doc.plainText.length)
    }

    @Test
    fun `outlineLvl 也能判标题`() {
        val xml = """
            <w:document xmlns:w="x"><w:body>
              <w:p><w:pPr><w:outlineLvl w:val="2"/></w:pPr><w:r><w:t>三级标题</w:t></w:r></w:p>
              <w:p><w:r><w:t>正文</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()
        val doc = DocxParser.parse(zip(mapOf("word/document.xml" to xml)))
        val h = doc.blocks.first { it.kind == BlockKind.HEADING }
        assertEquals(3, h.level)
    }

    @Test
    fun `实体被解码`() {
        val xml = """
            <w:document xmlns:w="x"><w:body>
              <w:p><w:r><w:t>a &amp; b &lt;c&gt; &quot;d&quot;</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()
        val doc = DocxParser.parse(zip(mapOf("word/document.xml" to xml)))
        assertTrue(doc.plainText.contains("a & b <c> \"d\""))
    }

    @Test
    fun `缺 document_xml 时抛可读的错误`() {
        val e = runCatching { DocxParser.parse(zip(mapOf("x.txt" to "hi"))) }.exceptionOrNull()
        assertTrue(e is IllegalArgumentException)
        assertTrue(e!!.message!!.contains("document.xml"))
    }

    @Test
    fun `looksLikeDocx 只认 zip 且含 document_xml`() {
        assertTrue(DocxParser.looksLikeDocx(sample()))
        assertTrue(!DocxParser.looksLikeDocx("not a zip".toByteArray()))
        assertTrue(!DocxParser.looksLikeDocx(zip(mapOf("a.xml" to "<a/>"))))
    }

    @Test
    fun `分页符不产生空块`() {
        val xml = """
            <w:document xmlns:w="x"><w:body>
              <w:p><w:r><w:t>第一页末</w:t></w:r></w:p>
              <w:p><w:r><w:br w:type="page"/></w:r></w:p>
              <w:p><w:r><w:t>第二页首</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()
        val doc = DocxParser.parse(zip(mapOf("word/document.xml" to xml)))
        assertEquals(2, doc.blocks.size)
        assertTrue(doc.plainText.contains("第一页末"))
        assertTrue(doc.plainText.contains("第二页首"))
    }
}
