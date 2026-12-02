package app.quandian.data

import androidx.room.Room
import androidx.room.migration.bundle.SchemaBundle
import app.quandian.core.model.Pen
import app.quandian.data.backup.LibraryBackup
import app.quandian.data.db.MIGRATION_7_8
import app.quandian.data.db.QuandianDb
import app.quandian.data.repo.ImportOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * 数据库层：外键级联、FTS 同步、阅读位置。
 *
 * 这三条都是「Room 说它自动做了」的事，能不能信必须在真 SQLite 上验一次——
 * Robolectric 跑的是 Android 的 SQLite 实现，与真机同一套。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DataLayerTest {

    private lateinit var rig: Fx.Rig

    private fun open(): Fx.Rig {
        rig = Fx.rig()
        return rig
    }

    @After
    fun tearDown() {
        if (::rig.isInitialized) rig.close()
    }

    // ── 外键级联 ──────────────────────────────────────────

    @Test
    fun deleteCascadesMarks() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!

        r.marks.ink(doc.docId, Pen.JU, plain, 0, 8, "第一条")
        r.marks.ink(doc.docId, Pen.DIAN, plain, 20, 30, "第二条")
        assertEquals(2, r.marks.countForDoc(doc.docId))

        r.documents.delete(doc.docId)

        assertEquals(0, r.marks.countForDoc(doc.docId))
        assertEquals(0, r.marks.all.first().size)
        assertNull(r.documents.get(doc.docId))
        assertEquals(0, r.documents.count())
    }

    @Test
    fun bulkDeleteKeepsUnselectedCopyAndRemovesOnlySelectedReaderState() = runTest {
        val r = open()
        val zip = Fx.zip("index.html" to Fx.INDEX_HTML, "style.css" to Fx.STYLE_CSS)
        val imported = r.documents.importBytes("work.zip", zip) as ImportOutcome.Added
        val original = r.documents.get(imported.docId)!!
        val sharedFile = r.documents.originalFile(original)!!
        val bundle = File(original.bundleDir)
        val keep = original.copy(id = "keep-copy", originalDir = sharedFile.parentFile!!.absolutePath)
        r.db.docs().upsert(keep)
        val extra = r.documents.importBytes("second.txt", Fx.TEXT.toByteArray()) as ImportOutcome.Added
        val extraFile = r.documents.originalFile(r.documents.get(extra.docId)!!)!!
        val marks = r.ctx.getSharedPreferences("novel_reader", 0)
        val modes = r.ctx.getSharedPreferences("reader_modes", 0)
        val positions = r.ctx.getSharedPreferences("format-reading-position", 0)
        marks.edit().putInt("TEXT.size", 27).commit()
        for (id in listOf(original.id, keep.id, extra.docId)) {
            marks.edit().putStringSet("marks.$id", setOf("10")).commit()
            modes.edit().putBoolean(id, true).commit()
            positions.edit().putInt("pdf:$id", 2).putInt("pptx:$id:slide", 3).commit()
            r.documents.saveProgress(id, 10)
            r.marks.ink(id, Pen.JU, r.documents.plainText(id)!!, 0, 2, "需修改")
        }
        val selected = setOf(original.id, extra.docId, "missing")
        assertEquals(2, r.documents.deleteSelected(selected))
        assertEquals(0, r.documents.deleteSelected(selected))
        assertEquals(0, r.documents.deleteSelected(emptySet()))

        assertEquals(listOf(keep.id), r.documents.all().map { it.id })
        assertTrue(sharedFile.readBytes().contentEquals(zip))
        assertTrue(bundle.isDirectory)
        assertFalse(extraFile.exists())
        assertEquals(listOf(keep.id), r.db.marks().all().map { it.docId })
        // A stale activity closing after deletion must not recreate a progress record.
        r.documents.saveProgress(original.id, 14)
        assertEquals(listOf(keep.id), r.db.progress().all().map { it.docId })
        assertEquals(27, marks.getInt("TEXT.size", 0))
        for (id in listOf(original.id, keep.id, extra.docId)) {
            assertEquals(id == keep.id, marks.contains("marks.$id"))
            assertEquals(id == keep.id, modes.contains(id))
            assertEquals(id == keep.id, positions.contains("pdf:$id"))
            assertEquals(id == keep.id, positions.contains("pptx:$id:slide"))
        }
        r.documents.delete(keep.id)
        assertFalse(bundle.exists())
        assertFalse(sharedFile.exists())
    }

    @Test
    fun largeBatchRollsBackAllChunksBeforeFileCleanup() = runTest {
        val r = open()
        val first = r.documents.importBytes("one.txt", Fx.TEXT.toByteArray()) as ImportOutcome.Added
        val second = r.documents.importBytes("two.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val firstFile = r.documents.originalFile(r.documents.get(first.docId)!!)!!
        r.documents.saveProgress(first.docId, 12)
        val ids = linkedSetOf(first.docId).apply {
            repeat(1000) { add("missing-$it") }
            add(second.docId)
        }
        val sql = r.db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER reject_second BEFORE DELETE ON docs WHEN OLD.name = 'two.md' " +
            "BEGIN SELECT RAISE(ABORT, 'rollback test'); END")
        assertTrue(runCatching { r.documents.deleteSelected(ids) }.isFailure)
        assertEquals(2, r.documents.count())
        assertEquals(12, r.db.progress().forDoc(first.docId)!!.charOffset)
        assertTrue(firstFile.isFile)
        sql.execSQL("DROP TRIGGER reject_second")
        assertEquals(2, r.documents.deleteSelected(ids))
        assertEquals(0, r.documents.count())
        assertFalse(firstFile.exists())
    }

    @Test
    fun groupingUsesIdsAndValidatesTheFullNameBeforeChangingAnyRows() = runTest {
        val r = open()
        val imported = r.documents.importBytes("same.txt", Fx.TEXT.toByteArray()) as ImportOutcome.Added
        val source = r.documents.get(imported.docId)!!
        // Older archive metadata omitted the group field entirely.
        val legacyRow = Json.encodeToString(source)
        assertFalse(legacyRow.contains("\"shelfGroup\""))
        assertEquals("", Json.decodeFromString<app.quandian.data.db.DocEntity>(legacyRow).shelfGroup)
        val keep = source.copy(id = "other", shelfGroup = "留存")
        r.db.docs().upsert(keep)
        val ids = linkedSetOf(source.id).apply { repeat(1001) { add("missing-$it") } }
        val longName = "📚".repeat(32)
        assertEquals(1, r.documents.groupSelected(ids, "  $longName  "))
        assertEquals(0, r.documents.groupSelected(ids, longName))
        assertEquals(0, r.documents.groupSelected(emptySet(), "整理"))
        for (bad in listOf("$longName!", "包含\n换行", "\r末尾", "不应\u2028换行")) {
            assertTrue(runCatching { r.documents.groupSelected(setOf(source.id, keep.id), bad) }.isFailure)
        }
        assertEquals(longName, r.documents.shelf.first().single { it.id == source.id }.shelfGroup)
        assertEquals(keep, r.documents.get(keep.id))
        assertEquals(1, r.documents.groupSelected(ids, " "))
        assertEquals("", r.documents.get(source.id)!!.shelfGroup)
    }

    @Test
    fun shelfGroupRoundTripsInBothArchivesAndKeepsLocalChoiceOnRestore() = runTest {
        val source = open()
        val imported = source.documents.importBytes("group.txt", Fx.TEXT.toByteArray()) as ImportOutcome.Added
        val id = imported.docId
        source.documents.groupSelected(setOf(id), "原稿")
        val backup = LibraryBackup(source.ctx, source.db, source.documents, source.settings)
        for (selection in listOf(null, setOf(id))) {
            val target = Fx.rig()
            val archive = File.createTempFile("group-", ".zip", source.ctx.cacheDir)
            try {
                backup.writeArchive(archive, selection)
                val restore = LibraryBackup(target.ctx, target.db, target.documents, target.settings)
                assertEquals(1, restore.readArchive(archive).documents)
                assertEquals("原稿", target.documents.get(id)!!.shelfGroup)
                target.documents.groupSelected(setOf(id), "我的分组")
                assertEquals(0, restore.readArchive(archive).documents)
                assertEquals("我的分组", target.documents.get(id)!!.shelfGroup)
            } finally {
                target.close()
                archive.delete()
            }
        }
    }

    @Test
    fun versionSevenShelfOpensWithItsDocumentsNotesAndProgressInUngrouped() = runTest {
        val ctx = Fx.context()
        val dbName = "shelf-migration-v7.db"
        val dbFile = ctx.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        val schema = "schemas/app.quandian.data.db.QuandianDb/7.json"
        val exported = listOf(File(schema), File("app", schema)).first { it.isFile }
        val versionSeven = exported.inputStream().use { SchemaBundle.deserialize(it).database }
        try {
            android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { old ->
                versionSeven.buildCreateQueries().forEach { old.execSQL(it) }
                old.execSQL("INSERT INTO docs(id,name,title,kind,sizeBytes,addedAt,source,plainText,blocksJson,bundleDir,bundleJson) " +
                    "VALUES('old','file.txt','标题','TXT',3,1,'正文','正文','[]','','')")
                old.execSQL("INSERT INTO marks(id,docId,pen,note,quote,prefix,suffix,ordinal,atChar,createdAt) " +
                    "VALUES('note','old','JU','保留','正文','','',0,0,1)")
                old.execSQL("INSERT INTO progress(docId,charOffset,updatedAt) VALUES('old',2,1)")
                old.version = 7
            }
            val upgraded = Room.databaseBuilder(ctx, QuandianDb::class.java, dbName)
                .addMigrations(MIGRATION_7_8).allowMainThreadQueries().build()
            try {
                val old = upgraded.docs().byId("old")!!
                assertEquals("", old.shelfGroup)
                assertEquals("正文", old.plainText)
                assertEquals("保留", upgraded.marks().forDoc(old.id).single().note)
                assertEquals(2, upgraded.progress().forDoc(old.id)!!.charOffset)
            } finally {
                upgraded.close()
            }
        } finally {
            ctx.deleteDatabase(dbName)
        }
    }

    @Test
    fun deleteAlsoClearsProgress() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        r.documents.saveProgress(doc.docId, 42)
        assertEquals(42, r.documents.progress(doc.docId)!!.charOffset)

        r.documents.delete(doc.docId)

        // progress 是独立表、没有外键，这一条证明我们手动清了
        assertEquals(0, r.db.progress().count())
    }

    // ── FTS ───────────────────────────────────────────────

    @Test
    fun ftsTracksUpsertUpdateAndDelete() = runTest {
        val r = open()
        // 用空格分词的正文，让 FTS 的 simple 分词器行为可预测
        val doc = r.documents
            .importBytes("a.md", "# alpha\n\nalpha beta gamma".toByteArray()) as ImportOutcome.Added

        // ① 插入后立刻可查（Room 的 @Fts4 contentEntity 会自动建同步触发器）
        val afterInsert = r.db.search().docRows("\"alpha\"")
        assertEquals(1, afterInsert.size)
        assertEquals(doc.docId, r.db.docs().byRowId(afterInsert.first().rowid)!!.id)

        // ② 覆盖同一行后，旧内容必须查不到、新内容必须查得到
        val entity = r.db.docs().byId(doc.docId)!!
        r.db.docs().upsert(entity.copy(plainText = "delta epsilon"))
        assertEquals(0, r.db.search().docRows("\"gamma\"").size)
        assertEquals(1, r.db.search().docRows("\"epsilon\"").size)

        // ③ 删除后索引也空
        r.documents.delete(doc.docId)
        assertEquals(0, r.db.search().docRows("\"epsilon\"").size)
    }

    /**
     * FTS4 的 simple 分词器把一整段连续中文当成**一个** token：中文里的标点
     * （，。：）不算分隔符。实测 `"读书留痕，遇要紧处画圈，再要紧处圈里加点"` 是
     * 一个 token，所以搜「读书留痕」命中 0 而搜整句才能命中。
     *
     * 这条断言是 `SearchService` 里那趟 LIKE 兜底的**理由**，不是它的缺陷记录：
     * 删掉 LIKE，中文检索就只剩「整句照抄」这一种用法。
     */
    @Test
    fun ftsCjkTokenizerTreatsWholeRunAsOneToken() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added

        // 整句（一个 token）能搜到
        val wholeLine = r.db.docs().byId(doc.docId)!!.plainText.lines().first { it.startsWith("读书留痕") }
        assertTrue("整行是一个 token，按整行查必须命中", r.db.search().docRows("\"$wholeLine\"").isNotEmpty())

        // 词中间截一刀就搜不到了——这是 FTS 的行为，不是 bug
        assertEquals("中文短词在 MATCH 里命中 0，这正是需要 LIKE 的原因", 0, r.db.search().docRows("\"留痕\"").size)

        // LIKE 能补上
        assertTrue(r.db.docs().like("留痕", 10).isNotEmpty())
    }

    @Test
    fun marksFtsFollowsNoteEdits() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        val mark = r.marks.ink(doc.docId, Pen.JU, plain, 0, 8, "第一次的批注")

        assertEquals(1, r.db.search().markRows("\"第一次的批注\"").size)

        r.marks.note(mark.id, "改过的批注")
        assertEquals(0, r.db.search().markRows("\"第一次的批注\"").size)
        assertEquals(1, r.db.search().markRows("\"改过的批注\"").size)
    }

    @Test
    fun foreignKeysPragmaIsOn() = runTest {
        val r = open()
        val on = r.db.openHelper.readableDatabase
            .query("PRAGMA foreign_keys")
            .use { c -> c.moveToFirst() && c.getInt(0) == 1 }
        assertTrue("PRAGMA foreign_keys 没打开，级联删除会静默失效", on)
    }

    // ── 阅读位置 ──────────────────────────────────────────

    @Test
    fun progressRoundTrip() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        r.documents.saveProgress(doc.docId, 128)

        val loaded = r.documents.load(doc.docId)!!
        assertEquals(128, loaded.progress)
        assertNotNull(r.documents.progress(doc.docId))
    }

    // ── blocksJson ────────────────────────────────────────

    @Test
    fun blocksSurviveRoundTripThroughDatabase() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.html", Fx.HTML.toByteArray()) as ImportOutcome.Added
        val loaded = r.documents.load(doc.docId)!!

        assertTrue(loaded.blocks.isNotEmpty())
        // 解析结果与库里的 blocksJson 解出来必须一致——包括块内 span 与行内码
        val reparsed = app.quandian.core.html.HtmlToBlocks.parse(Fx.HTML, "x")
        assertEquals(reparsed.blocks.map { it.plain }, loaded.blocks.map { it.plain })
        assertEquals(reparsed.plainText, loaded.plainText)
    }

    @Test
    fun corruptBlocksJsonFallsBackToSource() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        // 外部工具把 JSON 弄坏（或者旧版本留下的格式）
        r.db.docs().upsert(r.db.docs().byId(doc.docId)!!.copy(blocksJson = "{ not json"))

        val loaded = r.documents.load(doc.docId)!!
        assertTrue("坏 JSON 必须退回重新解析 source，而不是给空正文", loaded.blocks.isNotEmpty())
        assertTrue(loaded.blocks.any { it.plain.contains("三支笔") })
    }

    @Test
    fun shelfCountsInkAndShipsExcerpt() = runTest {
        val r = open()
        val doc = r.documents.importBytes("a.md", Fx.MARKDOWN.toByteArray()) as ImportOutcome.Added
        val plain = r.documents.plainText(doc.docId)!!
        r.marks.ink(doc.docId, Pen.SONG, plain, 0, 6)

        val shelf = r.documents.shelf.first()
        assertEquals(1, shelf.size)
        assertEquals(1, shelf.first().inkCount)
        assertTrue(shelf.first().excerpt.isNotEmpty())
        assertTrue(shelf.first().excerpt.size <= app.quandian.data.repo.DocumentRepository.EXCERPT_BLOCKS)
    }

    @Test
    fun inMemoryDatabaseIsReallyInMemory() {
        val a: QuandianDb = Room.inMemoryDatabaseBuilder(Fx.context(), QuandianDb::class.java)
            .allowMainThreadQueries().build()
        val b: QuandianDb = Room.inMemoryDatabaseBuilder(Fx.context(), QuandianDb::class.java)
            .allowMainThreadQueries().build()
        assertFalse(a === b)
        a.close()
        b.close()
    }
}
