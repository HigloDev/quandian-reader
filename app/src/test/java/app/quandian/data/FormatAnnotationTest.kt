package app.quandian.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.quandian.core.format.FormatAnchor
import app.quandian.core.format.FormatKind
import app.quandian.core.model.DocKind
import app.quandian.core.model.Pen
import app.quandian.data.db.MIGRATION_3_4
import app.quandian.data.db.MIGRATION_4_5
import app.quandian.data.db.QuandianDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 专用格式批注：存得住、读得回、导得出，而且 v3 的老资料一条不少。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FormatAnnotationTest {

    private lateinit var rig: Fx.Rig

    @Before fun setUp() {
        rig = Fx.rig()
    }

    @After fun tearDown() = rig.close()

    private suspend fun seedPdf(): String {
        val id = "doc-pdf"
        rig.db.docs().upsert(
            app.quandian.data.db.DocEntity(
                id = id,
                name = "巡查手册.pdf",
                title = "巡查手册",
                kind = DocKind.PDF.name,
                sizeBytes = 1024,
                addedAt = 1_700_000_000_000L,
                source = "",
                plainText = "",
                blocksJson = "[]",
            )
        )
        return id
    }

    @Test
    fun `PDF 批注按页存回并按页读出`() = runTest {
        val docId = seedPdf()
        rig.marks.annotate(docId, Pen.JU, "第三页的图要换", FormatAnchor.pdf(page = 3, value = "图 3"))
        rig.marks.annotate(docId, Pen.JU, "第一页抬头", FormatAnchor.pdf(page = 1))

        val marks = rig.marks.observeFormat(docId).first()
        assertEquals(2, marks.size)
        assertEquals(listOf(1, 3), marks.map { it.format?.page })
        assertEquals(FormatKind.PDF, marks.first().format?.kind)
        assertEquals("第三页的图要换", marks.last().note)
    }

    @Test
    fun `PPTX 存的是 slideId 而不是页序`() = runTest {
        val docId = seedPdf()
        rig.marks.annotate(docId, Pen.DIAN, "这一页的结论要再核", FormatAnchor.pptx(page = 2, slideId = 256))

        val mark = rig.marks.observeFormat(docId).first().single()
        assertEquals(256L, mark.format?.slideId)
        assertEquals(2, mark.format?.page)
        // 正文锚点对格式批注没有意义，必须是空的
        assertEquals("", mark.anchor.prefix)
        assertEquals("", mark.anchor.suffix)
        assertEquals(0, mark.anchor.ordinal)
    }

    @Test
    fun `XLSX 保留工作表与 A1 以及原值`() = runTest {
        val docId = seedPdf()
        rig.marks.annotate(docId, Pen.SONG, "这个数对不上", FormatAnchor.xlsx("数据", "B7", value = "42"))

        val mark = rig.marks.observeFormat(docId).first().single()
        assertEquals("数据", mark.format?.sheet)
        assertEquals("B7", mark.format?.cell)
        assertEquals("42", mark.format?.value)
        assertEquals("工作表「数据」· B7", mark.format?.where())
    }

    @Test
    fun `坐标不可信的批注照样存得住，但不给位置`() = runTest {
        val docId = seedPdf()
        rig.marks.annotate(docId, Pen.JU, "找不到原来的格子了", FormatAnchor.xlsx("", "", confirmed = false))

        val mark = rig.marks.observeFormat(docId).first().single()
        assertEquals("", mark.format?.where())
        assertEquals(false, mark.format?.jumps)
        assertEquals("找不到原来的格子了", mark.note)
    }

    @Test
    fun `正文批注不会混进格式批注列表`() = runTest {
        val docId = seedPdf()
        // 一条正文墨（有 plainText 才能落，这里直接 upsert 一条）
        rig.marks.upsert(
            app.quandian.core.model.Mark(
                id = "body-1",
                docId = docId,
                pen = Pen.JU,
                note = "正文里的批注",
                anchor = app.quandian.core.model.Anchor("引文", "前", "后", 1, 3),
                createdAt = 1_700_000_000_001L,
            )
        )
        rig.marks.annotate(docId, Pen.JU, "第三页", FormatAnchor.pdf(3))

        assertEquals(1, rig.marks.observeFormat(docId).first().size)
        assertEquals(2, rig.marks.forDoc(docId).size)
    }

    @Test
    fun `导出带文件名与坐标`() = runTest {
        val docId = seedPdf()
        rig.marks.annotate(docId, Pen.JU, "这里要复核", FormatAnchor.pdf(page = 3))

        val md = rig.exporter.formatMarkdown(docId)
        assertNotNull(md)
        assertTrue(md!!.contains("巡查手册.pdf"))
        assertTrue(md.contains("第 3 页"))
        assertTrue(md.contains("这里要复核"))
    }

    @Test
    fun `没有格式批注时导出为空`() = runTest {
        val docId = seedPdf()
        assertNull(rig.exporter.formatMarkdown(docId))
    }

    /**
     * v3 → v4：老库升上来，正文批注一条不少，新列全是 NULL。
     *
     * 这里用真的 SQLite 文件走一遍迁移，而不是断言 SQL 字符串——
     * 迁移写错最常见的方式是「语句看着对，跑起来列不存在」。
     */
    @Test
    fun `v3 升级到 v4 保留全部资料`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val name = "migration-test.db"
        ctx.deleteDatabase(name)

        // 手工造一个 v3 结构的库，塞一条正文批注
        val legacy = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
            ctx.getDatabasePath(name).also { it.parentFile?.mkdirs() }, null,
        )
        legacy.execSQL(
            """CREATE TABLE marks (
                id TEXT NOT NULL PRIMARY KEY, docId TEXT NOT NULL, pen TEXT NOT NULL,
                note TEXT NOT NULL, quote TEXT NOT NULL, prefix TEXT NOT NULL,
                suffix TEXT NOT NULL, ordinal INTEGER NOT NULL, atChar INTEGER NOT NULL,
                createdAt INTEGER NOT NULL)"""
        )
        legacy.execSQL(
            "INSERT INTO marks VALUES ('m1','d1','JU','老批注','引文','前','后',1,5,1700000000000)"
        )
        legacy.execSQL("PRAGMA user_version = 3")
        legacy.close()

        val callback = object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(3) {
            override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
            override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, old: Int, new: Int) = Unit
        }
        val config = androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(ctx)
            .name(name)
            .callback(callback)
            .build()
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(config)
        val support = helper.writableDatabase
        MIGRATION_3_4.migrate(support)
        support.execSQL("INSERT INTO marks VALUES ('m2','d1','JU','老页批注','','','',0,0,1700000000000,'PPTX',2,256,NULL,NULL,NULL,1)")
        MIGRATION_4_5.migrate(support)
        support.close()

        val check = android.database.sqlite.SQLiteDatabase.openDatabase(
            ctx.getDatabasePath(name).path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
        )
        check.rawQuery("SELECT id, note, formatKind, formatPage FROM marks WHERE id='m1'", null).use { c ->
            assertTrue("迁移后必须还有那一行", c.moveToFirst())
            assertEquals("m1", c.getString(0))
            assertEquals("老批注", c.getString(1))
            assertTrue("旧行不能被塞进格式坐标", c.isNull(2))
            assertTrue(c.isNull(3))
        }
        check.rawQuery("SELECT formatSlideId, formatPage, formatObjectId, formatParagraph FROM marks WHERE id='m2'", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(256L, c.getLong(0))
            assertEquals(2, c.getInt(1))
            assertTrue(c.isNull(2))
            assertTrue(c.isNull(3))
        }
        check.close()
        ctx.deleteDatabase(name)
    }
}
