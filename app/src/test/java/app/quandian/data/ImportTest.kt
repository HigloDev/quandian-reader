package app.quandian.data

import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.data.imports.ImportAttempt
import app.quandian.core.model.Pen
import app.quandian.data.model.ImportChoice
import org.junit.Assert.assertArrayEquals
import app.quandian.data.imports.ImportService
import app.quandian.data.repo.ImportOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlinx.coroutines.test.runTest

/**
 * 导入：三种文本格式 + 一种网页包。
 *
 * 断言的是「解析出来的东西对不对」，不是「有没有抛异常」——一个把整篇文章
 * 解析成空段落的实现也能不抛异常，那正是要防的。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportTest {

    @Test
    fun markdownImportProducesBlocksAndPlainText() = runTest {
        val rig = Fx.rig()
        val r = rig.imports.importBytes("圈点的方法.md", Fx.MARKDOWN.toByteArray())
        val ready = (r as ImportAttempt.Ready).prepared

        assertEquals(DocKind.MARKDOWN, ready.kind)
        assertEquals("圈点的方法", ready.parsed.title)
        assertTrue("blocks 太少：${ready.parsed.blocks.size}", ready.parsed.blocks.size >= 5)
        assertTrue(ready.parsed.plainText.isNotBlank())
        // 标题块必须是 HEADING 且 level=1，否则正文排版会把它当段落
        val head = ready.parsed.blocks.first()
        assertEquals(BlockKind.HEADING, head.kind)
        assertEquals(1, head.level)
        // 六个 block，起点偏移必须严格递增且与 plainText 对得上
        ready.parsed.blocks.forEach { b ->
            assertEquals(b.plain, ready.parsed.plainText.substring(b.startInDoc, b.endInDoc))
        }
        rig.close()
    }

    @Test
    fun htmlImportStripsChromeAndKeepsProse() = runTest {
        val rig = Fx.rig()
        val r = rig.imports.importBytes("paper.html", Fx.HTML.toByteArray())
        val ready = (r as ImportAttempt.Ready).prepared

        assertEquals(DocKind.HTML, ready.kind)
        assertEquals("纸与朱", ready.parsed.title)
        assertTrue(ready.parsed.plainText.contains("正文的背景不是白"))
        // 列表项必须被识别成 LIST_ITEM，而不是混进段落
        assertTrue(
            "没有列表块：${ready.parsed.blocks.map { it.kind }}",
            ready.parsed.blocks.any { it.kind == BlockKind.LIST_ITEM },
        )
        assertTrue(ready.parsed.blocks.any { it.kind == BlockKind.QUOTE })
        rig.close()
    }

    @Test
    fun txtImportSplitsOnBlankLines() = runTest {
        val rig = Fx.rig()
        val r = rig.imports.importBytes("note.txt", Fx.TEXT.toByteArray())
        val ready = (r as ImportAttempt.Ready).prepared

        assertEquals(DocKind.TEXT, ready.kind)
        assertEquals(3, ready.parsed.blocks.size)
        assertTrue(ready.parsed.plainText.startsWith("第一段"))
        assertTrue(ready.parsed.plainText.endsWith("第三段：结尾。"))
        rig.close()
    }

    @Test
    fun zipImportKeepsEveryEntryAndPicksIndex() = runTest {
        val rig = Fx.rig()
        val bytes = Fx.zip(
            "style.css" to Fx.STYLE_CSS,
            "index.html" to Fx.INDEX_HTML,
            "img/a.png" to "not-a-real-png",
            "__MACOSX/._index.html" to "junk",
            ".DS_Store" to "junk",
        )
        val r = rig.imports.importBytes("包.zip", bytes)
        val ready = (r as ImportAttempt.Ready).prepared

        assertEquals(DocKind.ZIP, ready.kind)
        assertEquals("index.html", ready.entryPath)
        assertEquals("网页包入口", ready.parsed.title)
        assertTrue(ready.parsed.plainText.contains("正文要能被解析出来"))

        // 包内文件：macOS 垃圾被剔掉，剩下的一个不少
        val paths = ready.bundle.map { it.path }.sorted()
        assertEquals(listOf("img/a.png", "index.html", "style.css"), paths)
        // 解回来的字节与原文一致——存 base64 不能有损
        val css = ready.bundle.first { it.path == "style.css" }
        assertEquals(Fx.STYLE_CSS, css.text())
        assertEquals("text/css", css.mime)
        assertEquals("image/png", ready.bundle.first { it.path == "img/a.png" }.mime)

        // 入口页里的相对路径被归一成绝对路径，虚拟站点才查得到
        assertTrue(
            "相对路径没归一：${ready.source}",
            ready.source.contains("href=\"/style.css\"") && ready.source.contains("src=\"/img/a.png\""),
        )
        rig.close()
    }

    @Test
    fun zipFallsBackToFirstHtmlWhenNoIndex() = runTest {
        val rig = Fx.rig()
        val bytes = Fx.zip(
            "readme.txt" to "说明",
            "chapter-1.html" to "<html><body><h1>第一章</h1><p>正文。</p></body></html>",
            "chapter-2.html" to "<html><body><h1>第二章</h1><p>正文。</p></body></html>",
        )
        val ready = (rig.imports.importBytes("book.zip", bytes) as ImportAttempt.Ready).prepared
        assertEquals("chapter-1.html", ready.entryPath)
        assertEquals("第一章", ready.parsed.title)
        rig.close()
    }

    @Test
    fun zipWithoutHtmlIsReportedAsFailure() = runTest {
        val rig = Fx.rig()
        val bytes = Fx.zip("readme.txt" to "只有文字")
        val failed = rig.imports.importBytes("x.zip", bytes) as ImportAttempt.Failed
        assertEquals(app.quandian.data.imports.ImportStep.UNZIP, failed.step)
        assertTrue(failed.detail.isNotBlank())
        rig.close()
    }

    @Test
    fun unknownExtensionIsReportedNotGuessedIntoSilence() = runTest {
        val rig = Fx.rig()
        val failed = rig.imports.importBytes("a.bin", ByteArray(64) { 0 }) as ImportAttempt.Failed
        assertEquals(app.quandian.data.imports.ImportStep.UNSUPPORTED, failed.step)
        rig.close()
    }

    @Test
    fun emptyFileIsReported() = runTest {
        val rig = Fx.rig()
        val failed = rig.imports.importBytes("空的.md", ByteArray(0)) as ImportAttempt.Failed
        assertEquals(app.quandian.data.imports.ImportStep.READ, failed.step)
        rig.close()
    }

    @Test
    fun zipIsDetectedByMagicBytesEvenWithWrongExtension() = runTest {
        val rig = Fx.rig()
        val bytes = Fx.zip("index.html" to Fx.INDEX_HTML)
        // 微信会把 zip 改名成 .txt 再发过来
        val ready = (rig.imports.importBytes("网页.txt", bytes) as ImportAttempt.Ready).prepared
        assertEquals(DocKind.ZIP, ready.kind)
        rig.close()
    }

    /**
     * `importUri` 走 ContentResolver 这条路，与 `importBytes` 是两条入口。
     *
     * 这里验的是「真能按 Uri 读出来并解析」，用 Robolectric 的
     * `ShadowContentResolver.registerInputStream` 造一个 content:// 流。
     * 文件名取不到时退回 Uri 末段——微信/QQ 传文件常常只有一串数字。
     */
    @Test
    fun importUriReadsThroughContentResolver() = runTest {
        val rig = Fx.rig()
        val uri = android.net.Uri.parse("content://app.quandian.test/document/notes.md")
        org.robolectric.Shadows.shadowOf(rig.ctx.contentResolver).registerInputStream(
            uri,
            java.io.ByteArrayInputStream(Fx.MARKDOWN.toByteArray()),
        )

        val ready = (rig.imports.importUri(uri) as ImportAttempt.Ready).prepared
        assertEquals(DocKind.MARKDOWN, ready.kind)
        assertTrue(ready.parsed.plainText.contains("三支笔"))
        assertEquals("notes.md", ready.name)
        rig.close()
    }

    @Test
    fun importUriReportsUnreadableUriInsteadOfCrashing() = runTest {
        val rig = Fx.rig()
        val uri = android.net.Uri.parse("content://app.quandian.test/document/missing.md")
        val failed = rig.imports.importUri(uri) as ImportAttempt.Failed
        assertEquals(app.quandian.data.imports.ImportStep.READ, failed.step)
        assertTrue(failed.detail.isNotBlank())
        rig.close()
    }

    /**
     * 落进库里的两种 JSON 形状是**对外契约**（WebView 虚拟站点、以后的数据迁移都要读它），
     * 所以直接断言字段名，而不是「能解回来就行」。
     */
    @Test
    fun storedJsonShapesMatchTheDocumentedContract() = runTest {
        val rig = Fx.rig()
        val doc = rig.documents.importBytes("包.zip", Fx.zip("index.html" to Fx.INDEX_HTML, "s.css" to "a{}"))
            as ImportOutcome.Added
        val entity = rig.documents.get(doc.docId)!!

        // v2 起：包内文件落盘到 filesDir/bundles/<id>/，bundleDir 记路径；
        // bundleJson 只在落盘失败时作为兜底写入，正常情况下是空串。
        assertTrue("bundleDir 应指向落盘目录", entity.bundleDir.isNotBlank())
        val dir = java.io.File(entity.bundleDir)
        assertTrue("落盘目录不存在: ${entity.bundleDir}", dir.isDirectory)
        assertTrue("落盘目录里应有 index.html", java.io.File(dir, "index.html").exists())
        assertEquals("落盘失败时不该同时写 JSON", "", entity.bundleJson)
        val back = app.quandian.data.codec.BundleCodec.readFrom(entity.bundleDir)
        assertEquals(2, back.size)
        assertTrue(back.any { it.path == "index.html" && it.text().contains("<html", true) })

        // blocksJson: [{kind, plain, spans, level, start, ord, …}]，枚举存名字不存序号
        val blocksArr = kotlinx.serialization.json.Json.parseToJsonElement(entity.blocksJson)
            as kotlinx.serialization.json.JsonArray
        assertTrue(blocksArr.isNotEmpty())
        val b = blocksArr.first() as kotlinx.serialization.json.JsonObject
        assertEquals("HEADING", b["kind"]!!.toString().trim('"'))
        assertTrue(b.containsKey("plain") && b.containsKey("start"))
        rig.close()
    }

    @Test
    fun keepsNotesAndSourceWhenSameNameBecomesNewRevision() = runTest {
        val rig = Fx.rig()
        try {
            val originalBytes = "保留这段旧材料。".toByteArray()
            val first = rig.documents.importBytes("记录.txt", originalBytes) as ImportOutcome.Added
            val text = rig.documents.plainText(first.docId)!!
            rig.marks.ink(first.docId, Pen.JU, text, 0, 2, "旧版批注")
            rig.documents.saveProgress(first.docId, 2)

            val second = rig.documents.importBytes("记录.txt", "新版内容完全不同。".toByteArray()) {
                assertEquals(1, it.markCount)
                ImportChoice.NEW_REVISION
            } as ImportOutcome.Added

            assertTrue(first.docId != second.docId)
            assertEquals(2, rig.documents.count())
            val old = rig.documents.get(first.docId)!!
            assertArrayEquals(originalBytes, rig.documents.originalFile(old)!!.readBytes())
            assertEquals(text, old.plainText)
            assertEquals("旧版批注", rig.db.marks().forDoc(first.docId).single().note)
            assertEquals(0, rig.db.marks().countForDoc(second.docId))
            assertEquals(2, rig.documents.progress(first.docId)?.charOffset)
            val revision = rig.documents.get(second.docId)!!
            assertEquals(first.docId, revision.revisionOfId)
            assertTrue(revision.title.endsWith("（新版 2）"))

            val sameFile = rig.documents.importBytes("来自另一个目录.txt", originalBytes) as ImportOutcome.Added
            assertTrue(sameFile.existing)
            assertEquals(first.docId, sameFile.docId)
            assertEquals(2, rig.documents.count())
        } finally {
            rig.close()
        }
    }

    @Test
    fun pastedTitleIsStoredSeparatelyFromProseAndOriginalBytes() = runTest {
        val rig = Fx.rig()
        try {
            val source = "  这里是正文第一行。\r\n\r\n第二段。  "
            val bytes = source.toByteArray()
            val title = "12 月 / 补充意见"
            val added = rig.documents.importBytes("12 月 补充意见.txt", bytes, displayTitle = title) as ImportOutcome.Added
            val saved = requireNotNull(rig.documents.get(added.docId))
            assertEquals(title, added.title)
            assertEquals(title, saved.title)
            assertEquals(source, saved.source)
            assertEquals("这里是正文第一行。\n第二段。", saved.plainText)
            assertArrayEquals(bytes, rig.documents.originalFile(saved)!!.readBytes())

            val duplicate = rig.documents.importBytes("重试.txt", bytes, displayTitle = "另一个标题") as ImportOutcome.Added
            assertTrue(duplicate.existing)
            assertEquals(saved.id, duplicate.docId)
            assertEquals(title, rig.documents.get(saved.id)?.title)

            val localFile = rig.documents.importBytes("本地材料.txt", "本地文件第一行\n余下正文".toByteArray()) as ImportOutcome.Added
            assertEquals("本地文件第一行", localFile.title)
        } finally {
            rig.close()
        }
    }

    @Test
    fun canceledConflictLeavesExistingLibraryAndOriginalFilesIntact() = runTest {
        val rig = Fx.rig()
        try {
            val originals = java.io.File(rig.ctx.filesDir, "originals")
            val first = rig.documents.importBytes("重名.txt", "原文件".toByteArray()) as ImportOutcome.Added
            val different = "新文件".toByteArray()
            val result = rig.documents.importBytes("重名.txt", different) { ImportChoice.CANCEL }

            assertEquals(ImportOutcome.Canceled, result)
            assertEquals(1, rig.documents.count())
            assertEquals("原文件", rig.documents.plainText(first.docId))
            assertTrue(originals.listFiles().orEmpty().none { dir ->
                val file = java.io.File(dir, "source")
                file.isFile && file.readBytes().contentEquals(different)
            })
        } finally {
            rig.close()
        }
    }

    @Test
    fun seededSamplesAreReadable() = runTest {
        val rig = Fx.rig()
        ImportService.SAMPLES.forEach { (name, text) ->
            val ready = (rig.imports.importBytes(name, text.toByteArray()) as ImportAttempt.Ready).prepared
            assertTrue("$name 没有正文", ready.parsed.plainText.length > 100)
            assertEquals(name, ready.name)
        }
        rig.close()
    }
}
