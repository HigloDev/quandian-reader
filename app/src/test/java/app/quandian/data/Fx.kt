package app.quandian.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.quandian.data.db.QuandianDb
import app.quandian.data.exports.ExportService
import app.quandian.data.imports.ImportService
import app.quandian.data.prefs.SettingsStore
import app.quandian.data.repo.DocumentRepository
import app.quandian.data.repo.MarkRepository
import app.quandian.data.repo.SearchService
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 测试装配。
 *
 * 数据库一律用 `inMemoryDatabaseBuilder`：每个测试一份干净的库，
 * 测试之间没有顺序依赖，也不用手写清库。`allowMainThreadQueries` 是为了让
 * `runTest` 的协程能在同一条线程上跑完，不必为测试额外铺调度器。
 */
object Fx {

    fun context(): Context = ApplicationProvider.getApplicationContext()

    fun db(): QuandianDb = Room.inMemoryDatabaseBuilder(context(), QuandianDb::class.java)
        .allowMainThreadQueries()
        .build()

    /** 一套完整的数据层，跟 [app.quandian.QuandianApp] 里的装配方式一致。 */
    class Rig(val db: QuandianDb = Fx.db()) {
        val ctx: Context = Fx.context()
        val imports = ImportService(ctx)
        val documents = DocumentRepository(db.docs(), db.marks(), imports, db.progress())
        val marks = MarkRepository(db.marks())
        val search = SearchService(db.docs(), db.marks(), db.search())
        val exporter = ExportService(ctx, documents, marks)
        val settings = SettingsStore(ctx)

        fun close() = db.close()
    }

    fun rig(): Rig = Rig()

    /** 造一个内存里的 zip，条目按 (路径, 内容) 给。 */
    fun zip(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            entries.forEach { (path, text) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    // ── 三份小样本，各测一种格式的特性 ──────────────────────

    val MARKDOWN = """
        # 圈点的方法

        读书留痕，遇要紧处画圈，再要紧处圈里加点。

        ## 三支笔

        - **朱圈**：判断
        - **靛点**：疑问
        - **松抹**：摘录

        > 不求甚解，每有会意，便欣然忘食。
    """.trimIndent()

    val HTML = """
        <!doctype html>
        <html><head><title>纸与朱</title></head><body>
        <h1>纸与朱</h1>
        <p>正文的背景不是白，是纸。</p>
        <ul><li>朱是判断</li><li>靛是疑问</li></ul>
        <blockquote>批注是名词，圈点是动词。</blockquote>
        </body></html>
    """.trimIndent()

    val TEXT = """
        第一段：这是纯文本的第一段，讲的是圈点这件事本身。

        第二段：这里没有任何标记，只有空行分段。

        第三段：结尾。
    """.trimIndent()

    val INDEX_HTML = """
        <!doctype html>
        <html><head><title>网页包入口</title>
        <link rel="stylesheet" href="./style.css"></head>
        <body><h1>网页包入口</h1>
        <p>这一页来自一个 zip，正文要能被解析出来。</p>
        <img src="img/a.png" alt="图">
        </body></html>
    """.trimIndent()

    const val STYLE_CSS = "body{background:#FBF9F5}"
}
