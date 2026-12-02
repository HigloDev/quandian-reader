package app.quandian.data

import app.quandian.core.format.FormatAnchor
import app.quandian.core.model.Pen
import app.quandian.data.backup.LibraryBackup
import app.quandian.data.repo.ImportOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import qd.oo.pptx.PptxParser
import qd.oo.pptx.TextBox
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PptxSourceAnchorTest {
    private fun fileBytes() =
        javaClass.getResourceAsStream("/fixtures/Object-Anchor-Proof.pptx")!!.use { it.readBytes() }

    @Test
    fun sameNamesKeepDifferentIdsAndBlankParagraphKeepsItsPlace() {
        val slide = PptxParser.parse(fileBytes()).slides.first()
        assertEquals(256L, slide.slideId)
        assertEquals(listOf(2L, 3L), slide.sourceObjects.map { it.sourceId })
        assertEquals(listOf("重复名称", "重复名称"), slide.sourceObjects.map { it.name })
        val second = slide.sourceObject(3L) as TextBox
        assertEquals("OBJECT-TWO-THIRD-LINE-1\nOBJECT-TWO-THIRD-LINE-2",
            second.paras.single { it.sourceParagraph == 3 }.text)
        assertNull(slide.sourceObject(999L))
        assertFalse(FormatAnchor.pptx(1, 0, objectId = 3L).jumps)
        assertFalse(FormatAnchor.pptx(1, 256L, paragraph = 3).jumps)
    }

    @Test
    fun duplicateIdsCannotBecomeSourceObjects() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { writer ->
            ZipInputStream(ByteArrayInputStream(fileBytes())).use { reader ->
                while (true) {
                    val entry = reader.nextEntry ?: break
                    val original = reader.readBytes()
                    var updated = original
                    if (entry.name == "ppt/slides/slide1.xml") {
                        val xml = original.toString(Charsets.UTF_8)
                        val needle = "cNvPr id=\"3\""
                        assertTrue(xml.contains(needle))
                        updated = xml.replace(needle, "cNvPr id=\"2\"").toByteArray()
                    }
                    writer.putNextEntry(ZipEntry(entry.name))
                    writer.write(updated)
                    writer.closeEntry()
                }
            }
        }
        val slide = PptxParser.parse(output.toByteArray()).slides.first()
        assertEquals(2, slide.shapes.size)
        assertTrue(slide.sourceObjects.isEmpty())
    }

    @Test
    fun objectAndParagraphAreReopenedFromBackupAndWrittenToMarkdown() = runTest {
        val source = Fx.rig()
        val destination = Fx.rig()
        val zip = File.createTempFile("pptx-anchor-", ".zip", source.ctx.cacheDir)
        try {
            val imported = source.documents.importBytes("定位.pptx", fileBytes()) as ImportOutcome.Added
            val position = FormatAnchor.pptx(1, 256L, "OBJECT-TWO-THIRD-LINE-1\nOBJECT-TWO-THIRD-LINE-2",
                objectId = 3L, paragraph = 3)
            val mark = source.marks.annotate(imported.docId, Pen.JU, "第二个框的第三段", position)
            assertEquals(position, source.marks.forDoc(imported.docId).single().format)
            val markdown = requireNotNull(source.exporter.formatMarkdown(imported.docId))
            assertTrue(markdown.contains("对象 ID 3 · 第 3 段"))
            assertTrue(markdown.contains("OBJECT-TWO-THIRD-LINE-1 OBJECT-TWO-THIRD-LINE-2"))
            LibraryBackup(source.ctx, source.db, source.documents, source.settings).writeArchive(zip)
            LibraryBackup(destination.ctx, destination.db, destination.documents, destination.settings).readArchive(zip)
            val restored = destination.marks.forDoc(imported.docId).single()
            assertEquals(mark.id, restored.id)
            assertEquals(position, restored.format)
        } finally {
            zip.delete()
            source.close()
            destination.close()
        }
    }
}
