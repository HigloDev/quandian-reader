package app.quandian.data

import app.quandian.core.model.Pen
import app.quandian.core.model.DocKind
import android.content.Context
import android.net.Uri
import app.quandian.data.backup.LibraryBackup
import app.quandian.data.prefs.Settings
import app.quandian.data.repo.ImportOutcome
import app.quandian.ui.reader.NovelPaper
import app.quandian.ui.reader.NovelPreferenceStore
import app.quandian.ui.reader.NovelPreferences
import app.quandian.ui.reader.NovelTurn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryBackupTest {
    @Test
    fun selectionRestoresOnlyOneOfTwoIdenticalCopiesAndKeepsDestinationSettings() = runTest {
        val source = Fx.rig()
        val target = Fx.rig()
        val store = NovelPreferenceStore(source.ctx)
        val preferences = source.ctx.getSharedPreferences("novel_reader", Context.MODE_PRIVATE)
        val modes = source.ctx.getSharedPreferences("reader_modes", Context.MODE_PRIVATE)
        val positions = source.ctx.getSharedPreferences("format-reading-position", Context.MODE_PRIVATE)
        val archive = File.createTempFile("shelf-selection-", ".zip", source.ctx.cacheDir)
        try {
            val bytes = Fx.zip("index.html" to Fx.INDEX_HTML, "style.css" to Fx.STYLE_CSS)
            val excluded = (source.documents.importBytes("同名.zip", bytes) as ImportOutcome.Added).docId
            val original = checkNotNull(source.documents.get(excluded))
            val selected = "independent-copy"
            source.db.docs().upsert(original.copy(id = selected, revisionOfId = excluded))
            source.marks.ink(selected, Pen.JU, original.plainText, 0, 2, "保留意见")
            source.marks.ink(excluded, Pen.JU, original.plainText, 0, 2, "排除意见")
            source.documents.saveProgress(selected, 7)
            source.documents.saveProgress(excluded, 3)
            store.save(DocKind.ZIP, NovelPreferences(size = 37))
            store.setBookmark(selected, 7, true)
            store.setBookmark(excluded, 3, true)
            modes.edit().putBoolean(selected, true).putBoolean(excluded, true).commit()
            positions.edit().putInt("pdf:$selected:zoom", 120).putInt("pdf:$excluded:zoom", 125).commit()
            source.settings.save(Settings(textScale = "xl", fontSize = 25))

            val exporter = LibraryBackup(source.ctx, source.db, source.documents, source.settings)
            assertEquals(1, exporter.writeArchive(archive, setOf(selected)).documents)
            ZipFile(archive).use { zip ->
                val metadata = zip.getInputStream(zip.getEntry("library.json")).bufferedReader().use { it.readText() }
                assertEquals(3, zip.size())
                assertFalse(metadata.contains(excluded))
                assertFalse(metadata.contains("排除意见"))
                assertFalse(metadata.contains("\"settings\":"))
                assertFalse(metadata.contains("\"styles\":"))
            }

            preferences.edit().clear().commit()
            modes.edit().clear().commit()
            positions.edit().clear().commit()
            val targetStyle = NovelPreferences(size = 18)
            val targetSettings = Settings(fontSize = 18)
            store.save(DocKind.ZIP, targetStyle)
            target.settings.save(targetSettings)
            val restore = LibraryBackup(target.ctx, target.db, target.documents, target.settings)
            val result = restore.readArchive(archive)
            assertEquals(1, result.documents)
            assertEquals(1, result.annotations)
            assertEquals(selected, target.db.docs().all().single().id)
            assertEquals("保留意见", target.db.marks().forDoc(selected).single().note)
            assertEquals(7, target.documents.progress(selected)?.charOffset)
            val restored = checkNotNull(target.documents.get(selected))
            assertArrayEquals(bytes, target.documents.originalFile(restored)!!.readBytes())
            assertTrue(target.documents.load(selected)!!.bundle.any { it.path == "style.css" })
            assertEquals(mapOf("pdf:$selected:zoom" to 120), positions.all)
            assertEquals(listOf(7), store.bookmarks(selected))
            assertTrue(store.bookmarks(excluded).isEmpty())
            assertEquals(mapOf(selected to true), modes.all)
            assertEquals(targetSettings, target.settings.current())
            assertEquals(targetStyle, store.read(DocKind.ZIP))
            assertEquals(0, restore.readArchive(archive).documents)
        } finally {
            positions.edit().clear().commit()
            preferences.edit().clear().commit()
            modes.edit().clear().commit()
            archive.delete()
            source.close()
            target.close()
        }
    }

    @Test
    fun emptyOrStaleSelectionFailsBeforeOpeningDestination() = runTest {
        val source = Fx.rig()
        val archive = File.createTempFile("preserve-backup-", ".zip", source.ctx.cacheDir)
        try {
            val id = (source.documents.importBytes("保留.txt", Fx.TEXT.toByteArray()) as ImportOutcome.Added).docId
            val backup = LibraryBackup(source.ctx, source.db, source.documents, source.settings)
            backup.writeArchive(archive)
            val previous = archive.readBytes()
            for (ids in listOf(emptySet(), setOf("missing"), setOf(id, "missing"))) {
                val error = runCatching { backup.exportSelected(Uri.fromFile(archive), ids) }.exceptionOrNull()
                assertTrue(error is IllegalArgumentException)
                assertArrayEquals(previous, archive.readBytes())
            }
        } finally {
            archive.delete()
            source.close()
        }
    }

    @Test
    fun restoresNovelStylesAndMergesBookmarksEvenWhenDocumentIdsCollide() = runTest {
        val source = Fx.rig()
        val target = Fx.rig()
        val store = NovelPreferenceStore(source.ctx)
        val novelPrefs = source.ctx.getSharedPreferences("novel_reader", Context.MODE_PRIVATE)
        val modes = source.ctx.getSharedPreferences("reader_modes", Context.MODE_PRIVATE)
        val archive = File.createTempFile("reader-state-", ".zip", source.ctx.cacheDir)
        val legacy = File.createTempFile("older-library-", ".zip", source.ctx.cacheDir)
        try {
            novelPrefs.edit().clear().commit()
            modes.edit().clear().commit()
            val doc = source.documents.importBytes("待批改.txt", "段落内容".toByteArray()) as ImportOutcome.Added
            val style = NovelPreferences(size = 27, daylight = NovelPaper.BEAN, turn = NovelTurn.CURL, brightness = .42f)
            val export = LibraryBackup(source.ctx, source.db, source.documents, source.settings)
            val restore = LibraryBackup(target.ctx, target.db, target.documents, target.settings)
            export.writeArchive(legacy)
            store.save(DocKind.TEXT, style)
            store.setBookmark(doc.docId, 2, true)
            modes.edit().putBoolean(doc.docId, true).commit()
            export.writeArchive(archive)
            ZipFile(archive).use { zip ->
                assertTrue(zip.getInputStream(zip.getEntry("manifest.json")).bufferedReader().use { it.readText() }.contains("\"version\":4"))
            }
            novelPrefs.edit().clear().commit()
            modes.edit().clear().putBoolean(doc.docId, false).commit()
            val different = source.documents.get(doc.docId)!!.copy(
                title = "已有", plainText = "另一份", source = "另一份", originalDir = "", contentDigest = "",
            )
            target.db.docs().upsert(different)
            store.setBookmark(doc.docId, 1, true)
            assertTrue(restore.readArchive(archive).settingsRestored)
            val newId = target.db.docs().all().single { it.id != doc.docId }.id
            assertEquals(style, store.read(DocKind.TEXT))
            assertEquals(listOf(1), store.bookmarks(doc.docId))
            assertEquals(listOf(2), store.bookmarks(newId))
            assertTrue(modes.getBoolean(newId, false))
            assertEquals(false, modes.getBoolean(doc.docId, true))
            store.setBookmark(newId, 3, true)
            assertEquals(0, restore.readArchive(archive).documents)
            assertEquals(listOf(2, 3), store.bookmarks(newId))
            assertTrue(restore.readArchive(legacy).settingsRestored)
            assertEquals(style, store.read(DocKind.TEXT))
            assertEquals(listOf(2, 3), store.bookmarks(newId))
        } finally {
            novelPrefs.edit().clear().commit()
            modes.edit().clear().commit()
            legacy.delete()
            archive.delete()
            source.close()
            target.close()
        }
    }

    @Test
    fun restoresOriginalsNotesWebResourcesAndSettingsWithoutDuplicatingExistingData() = runTest {
        val source = Fx.rig()
        val destination = Fx.rig()
        val archive = File.createTempFile("backup-", ".zip", source.ctx.cacheDir)
        try {
            val bytes = Fx.zip("index.html" to Fx.INDEX_HTML, "style.css" to Fx.STYLE_CSS)
            val imported = source.documents.importBytes("网页资料.zip", bytes) as ImportOutcome.Added
            val plain = source.documents.plainText(imported.docId)!!
            source.marks.ink(imported.docId, Pen.JU, plain, 0, 3, "恢复这条批注")
            source.documents.saveProgress(imported.docId, 10)
            source.settings.save(Settings(textScale = "xl", fontSize = 23))

            val export = LibraryBackup(source.ctx, source.db, source.documents, source.settings)
            val import = LibraryBackup(destination.ctx, destination.db, destination.documents, destination.settings)
            assertEquals(1, export.writeArchive(archive).documents)

            destination.settings.save(Settings())
            destination.documents.importBytes("网页资料.zip", Fx.zip("index.html" to Fx.HTML))
            val result = import.readArchive(archive)
            assertEquals(1, result.documents)
            assertEquals(1, result.annotations)
            assertTrue(result.settingsRestored)
            assertEquals(2, destination.documents.count())
            assertEquals(23, destination.settings.current().fontSize)
            assertEquals("xl", destination.settings.current().textScale)
            assertEquals("恢复这条批注", destination.db.marks().forDoc(imported.docId).single().note)
            assertEquals(10, destination.documents.progress(imported.docId)?.charOffset)
            val row = destination.documents.get(imported.docId)!!
            assertArrayEquals(bytes, destination.documents.originalFile(row)!!.readBytes())
            assertTrue(destination.documents.load(imported.docId)!!.bundle.any { it.path == "style.css" })
            assertEquals(0, import.readArchive(archive).documents)
            assertEquals(1, destination.db.marks().countForDoc(imported.docId))
        } finally {
            archive.delete()
            source.close()
            destination.close()
        }
    }

    @Test
    fun restoresTypedArticleOpinionsAndReadsThemBackInTheSameScope() = runTest {
        val source = Fx.rig()
        val target = Fx.rig()
        val archive = File.createTempFile("review-backup-", ".zip", source.ctx.cacheDir)
        try {
            val id = (source.documents.importBytes("proposal.txt", "材料原稿".toByteArray()) as ImportOutcome.Added).docId
            val change = app.quandian.core.model.ReviewChange("ending", app.quandian.core.model.ReviewScope.ENDING,
                -1, -1, "末尾补上日期", false)
            source.marks.saveReview(id, "材料原稿", change)
            LibraryBackup(source.ctx, source.db, source.documents, source.settings).writeArchive(archive)
            val restore = LibraryBackup(target.ctx, target.db, target.documents, target.settings)
            assertEquals(1, restore.readArchive(archive).annotations)
            val note = target.marks.forDoc(id).single()
            assertEquals(change.scope, note.reviewScope)
            assertEquals(change.text, note.note)
            assertTrue(note.anchor.quote.isEmpty())
            assertEquals(0, restore.readArchive(archive).annotations)
        } finally {
            archive.delete()
            source.close()
            target.close()
        }
    }

    @Test
    fun rejectsModifiedOriginalBeforeMergingAnything() = runTest {
        val source = Fx.rig()
        val destination = Fx.rig()
        val clean = File.createTempFile("clean-", ".zip", source.ctx.cacheDir)
        val damaged = File.createTempFile("damaged-", ".zip", source.ctx.cacheDir)
        try {
            source.documents.importBytes("备份中.txt", Fx.TEXT.toByteArray())
            destination.documents.importBytes("保留.txt", "设备上已有资料。".toByteArray())
            LibraryBackup(source.ctx, source.db, source.documents, source.settings).writeArchive(clean)
            ZipFile(clean).use { input ->
                ZipOutputStream(damaged.outputStream()).use { output ->
                    for (entry in input.entries().asSequence()) {
                        val bytes = input.getInputStream(entry).use { it.readBytes() }
                        if (entry.name.startsWith("originals/")) bytes[0] = (bytes[0].toInt() xor 1).toByte()
                        output.putNextEntry(ZipEntry(entry.name))
                        output.write(bytes)
                        output.closeEntry()
                    }
                }
            }
            val restore = LibraryBackup(destination.ctx, destination.db, destination.documents, destination.settings)
            val failure = runCatching { restore.readArchive(damaged) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals("保留.txt", destination.documents.all().single().name)
        } finally {
            clean.delete()
            damaged.delete()
            source.close()
            destination.close()
        }
    }
}
