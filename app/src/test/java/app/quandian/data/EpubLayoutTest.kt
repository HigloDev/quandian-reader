package app.quandian.data

import app.quandian.core.epub.EpubParser
import app.quandian.core.epub.Viewport
import app.quandian.core.model.DocKind
import app.quandian.data.imports.ImportAttempt
import app.quandian.data.imports.ImportStep
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EpubLayoutTest {
    @Test
    fun mixedLayoutKeepsSpineOrderViewportAndNavigation() = runTest {
        val bytes = book()
        val parsed = EpubParser.parse(bytes)
        assertTrue(parsed.hasFixedLayout)
        assertEquals(listOf("OPS/sheet.xhtml", "OPS/flow.xhtml"), parsed.chapters.map { it.path })
        assertEquals(listOf(Viewport(800, 1100), null), parsed.chapters.map { it.viewport })
        assertEquals(listOf("原页", "可重排章节"), parsed.chapters.map { it.title })
        assertEquals("text/css", parsed.media["OPS/style.css"])
        val rig = Fx.rig()
        try {
            val attempt = rig.imports.importBytes("mixed.epub", bytes) as ImportAttempt.Ready
            assertEquals(DocKind.EPUB_LAYOUT, attempt.prepared.kind)
            assertTrue(attempt.prepared.parsed.plainText.contains("原始内容用于索引"))
            assertTrue(attempt.prepared.contentDigest.isNotBlank())
            rig.imports.discard(attempt.prepared)
        } finally {
            rig.close()
        }
    }

    @Test
    fun plainReflowableBookKeepsCommonReader() = runTest {
        val rig = Fx.rig()
        try {
            val bytes = book(fixed = false)
            assertFalse(EpubParser.parse(bytes).hasFixedLayout)
            val attempt = rig.imports.importBytes("reflow.epub", bytes) as ImportAttempt.Ready
            assertEquals(DocKind.EPUB, attempt.prepared.kind)
            rig.imports.discard(attempt.prepared)
        } finally {
            rig.close()
        }
    }

    @Test
    fun missingViewportAndProtectedChapterHaveSpecificErrors() = runTest {
        val rig = Fx.rig()
        try {
            val invalid = rig.imports.importBytes("invalid.epub", book(viewport = "width=device-width")) as ImportAttempt.Failed
            assertEquals(ImportStep.PARSE, invalid.step)
            assertTrue(invalid.detail.contains("原页宽度和高度"))
            val protected = rig.imports.importBytes("protected.epub", book(encrypted = true)) as ImportAttempt.Failed
            assertEquals(ImportStep.PARSE, protected.step)
            assertTrue(protected.detail.contains("DRM"))
        } finally {
            rig.close()
        }
    }

    @Test
    fun protectedResourceIsNeverExposedToPageReader() {
        val bytes = book(encrypted = true, cipherPath = "OPS/style.css")
        val parsed = EpubParser.parse(bytes)
        assertTrue(parsed.hasProtectedResources)
        assertFalse(parsed.media.containsKey("OPS/style.css"))
    }

    private fun book(
        fixed: Boolean = true,
        viewport: String = "width=800, height=1100",
        encrypted: Boolean = false,
        cipherPath: String = "OPS/sheet.xhtml",
    ): ByteArray {
        val layout = if (fixed) "pre-paginated" else "reflowable"
        val entries = mutableListOf(
            "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""",
            "OPS/book.opf" to """<package><metadata><title>样书</title>
                <meta property="rendition:layout">$layout</meta></metadata>
                <manifest><item id="a" href="sheet.xhtml" media-type="application/xhtml+xml"/>
                <item id="b" href="flow.xhtml" media-type="application/xhtml+xml"/>
                <item id="css" href="style.css" media-type="text/css"/>
                <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest>
                <spine><itemref idref="a"/><itemref idref="b" properties="rendition:layout-reflowable"/></spine></package>""",
            "OPS/sheet.xhtml" to """<html><head><meta name="viewport" content="$viewport"/></head>
                <body><h1>原页</h1><p>原始内容用于索引</p></body></html>""",
            "OPS/flow.xhtml" to """<html><body><p id="p1">重排文字。</p></body></html>""",
            "OPS/nav.xhtml" to """<html><body><nav type="toc">
                <a href="sheet.xhtml">原页</a><a href="flow.xhtml#p1">可重排章节</a></nav></body></html>""",
            "OPS/style.css" to "body { color: #124456; }",
        )
        if (encrypted) {
            entries.add("META-INF/encryption.xml" to
                """<encryption><EncryptedData><CipherData><CipherReference URI="$cipherPath"/>
                </CipherData></EncryptedData></encryption>""")
        }
        return Fx.zip(*entries.toTypedArray())
    }
}
