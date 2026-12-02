package app.quandian.data

import app.quandian.core.legacy.CompoundFile
import app.quandian.core.model.DocKind
import app.quandian.data.imports.ImportAttempt
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import qd.oo.pptx.Ppt97
import qd.oo.pptx.TextBox

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacySlidesTest {
    // Written and reopened by Apache POI HSLF 5.4.1 using three original test slides.
    private fun fixture() = javaClass.getResourceAsStream("/legacy-ppt/PPT-Legacy-Proof.ppt")!!.use { it.readBytes() }

    @Test
    fun rejectsEncryptedHeaderBeforeReadingAnySlide() {
        val bytes = fixture()
        val currentUser = CompoundFile(bytes).stream("Current User")!!
        val offset = (0..bytes.size - currentUser.size).single { offset ->
            currentUser.indices.all { currentUser[it] == bytes[offset + it] }
        }
        val encrypted = byteArrayOf(0xDF.toByte(), 0xC4.toByte(), 0xD1.toByte(), 0xF3.toByte())
        encrypted.copyInto(bytes, destinationOffset = offset + 12)
        val rejected = assertThrows(IllegalArgumentException::class.java) { Ppt97.parse(bytes) }
        assertTrue(rejected.message.orEmpty().contains("加密"))
    }

    @Test
    fun readsActualPowerPointBinaryTextBoxesAndRetainsEmptySourcePage() = runTest {
        val bytes = fixture()
        val deck = Ppt97.parse(bytes)
        assertTrue(deck.legacyTextOnly)
        assertEquals(listOf(256L, 257L, 258L), deck.slides.map { it.slideId })
        assertEquals(listOf(
            listOf("第一张原稿", "PPT-FIRST-SENTINEL"),
            emptyList(),
            listOf("第三张原稿", "审阅数额 12,850.25 元"),
        ), deck.slides.map { page -> page.shapes.filterIsInstance<TextBox>().flatMap { box -> box.paras.map { it.text } } })
        val rig = Fx.rig()
        try {
            val ready = rig.imports.importBytes("未知二进制.bin", bytes) as ImportAttempt.Ready
            assertEquals(DocKind.PPTX, ready.prepared.kind)
            assertTrue(ready.prepared.parsed.plainText.contains("第 2 页"))
            assertTrue(ready.prepared.parsed.plainText.contains("审阅数额 12,850.25 元"))
            assertTrue(ready.prepared.contentDigest.isNotBlank())
            rig.imports.discard(ready.prepared)
        } finally {
            rig.close()
        }
    }
}
