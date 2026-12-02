package app.quandian.data

import app.quandian.core.model.Pen
import app.quandian.core.search.Where
import app.quandian.data.repo.ImportOutcome
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 检索：正文、标题、批注三条都要能搜到。
 *
 * 中文的那条最要紧：FTS4 的 simple 分词器把一整段连续中文当一个 token，
 * 「中文」这样的短词在 `MATCH` 里命中 0——所以底下还有一趟 LIKE。
 * 这里断言的是「搜得到」，不关心它是走哪条路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchTest {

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
    fun findsBodyByAsciiToken() = runTest {
        val r = open()
        r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray())
        r.documents.importBytes("b.md", "# 无关\n\n完全不同的内容，没有那个词。".toByteArray())

        val hits = r.search.search("三支笔").hits
        assertTrue("正文没搜到", hits.isNotEmpty())
        assertTrue(hits.all { it.docName == "a.md" })
    }

    @Test
    fun findsChineseSubstringThatFtsAloneWouldMiss() = runTest {
        val r = open()
        r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray())
        // 「朱圈」出现在列表中段，不是整句——FTS 的整句 token 切不中它
        val hits = r.search.search("朱圈").hits
        assertTrue("中文短词没搜到，LIKE 兜底失效", hits.isNotEmpty())
        assertTrue(hits.any { it.where == Where.BODY })
    }

    @Test
    fun findsMarkNoteAndQuote() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val mark = r.marks.ink(doc.docId, Pen.JU, plain, 0, 8, "这里是一条只有批注里才有的说法：墨守")

        val byNote = r.search.search("墨守").hits
        assertTrue("批注没搜到", byNote.any { it.where == Where.MARK && it.markId == mark.id })

        val byQuote = r.search.search(mark.anchor.quote.take(6)).hits
        assertTrue(byQuote.isNotEmpty())
    }

    @Test
    fun findsFileNameAndTitle() = runTest {
        val r = open()
        r.documents.importBytes("关于留痕的笔记.md", "# 手印\n\n正文。".toByteArray())
        val byName = r.search.search("留痕").hits
        assertTrue(byName.any { it.where == Where.FILE_NAME || it.where == Where.TITLE })

        val byTitle = r.search.search("手印").hits
        assertTrue(byTitle.isNotEmpty())
    }

    @Test
    fun hostilesInputDoesNotCrash() = runTest {
        val r = open()
        r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray())
        // 这些都是会让 MATCH 直接抛 malformed expression 的输入
        listOf("\"", "a OR", "NEAR(", "*", "(", ")", "-", "^", "a:b", "中文*", "\uD83D\uDE00").forEach { q ->
            val res = r.search.search(q)
            assertNotNull("查询 [$q] 崩了", res)
        }
    }

    @Test
    fun matchExpressionNeutralizesSyntax() = runTest {
        val r = open()
        assertEquals("\"三支笔\"", r.search.toMatchExpression("三支笔"))
        assertEquals("\"三支笔\" \"朱圈\"", r.search.toMatchExpression("  三支笔   朱圈  "))
        assertEquals("", r.search.toMatchExpression(" \"*()  "))
        assertEquals("\"abc\"", r.search.toMatchExpression("a-b*c"))
    }

    @Test
    fun emptyQueryReturnsNothing() = runTest {
        val r = open()
        r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray())
        assertTrue(r.search.search("").hits.isEmpty())
        assertTrue(r.search.search("   ").hits.isEmpty())
    }

    @Test
    fun deletedDocDisappearsFromSearch() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        assertTrue(r.search.search("三支笔").hits.isNotEmpty())
        r.documents.delete(doc.docId)
        assertTrue(r.search.search("三支笔").hits.isEmpty())
    }

    @Test
    fun markHitCarriesItsDocName() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        r.marks.ink(doc.docId, Pen.DIAN, plain, 0, 8, "专属词：留白")

        val hit = r.search.search("留白").hits.first { it.where == Where.MARK }
        assertEquals("a.md", hit.docName)
        assertEquals(Pen.DIAN, hit.pen)
    }
}
