package app.quandian.ui.preview

import android.net.Uri
import app.quandian.data.model.ImportChoice
import app.quandian.data.model.ImportConflict
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.dossier.DossierBuilder
import app.quandian.core.dossier.Exhibit
import app.quandian.core.html.HtmlToBlocks
import app.quandian.core.md.MarkdownParser
import app.quandian.core.model.DocKind
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.search.DocIndex
import app.quandian.core.search.Hit
import app.quandian.core.search.Searcher
import app.quandian.ui.ports.DossierEntry
import app.quandian.ui.ports.DossierPort
import app.quandian.ui.ports.ExportPort
import app.quandian.ui.ports.ImportPort
import app.quandian.ui.ports.ImportResult
import app.quandian.ui.ports.LocalQuandianDeps
import app.quandian.ui.ports.QuandianDeps
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.ReaderPort
import app.quandian.ui.ports.SearchPort
import app.quandian.ui.ports.SettingsPort
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.ports.ShelfPort
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.QuandianTheme
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * 一份真内容的内存实现。
 *
 * 它**不是**生产路径：真机的数据来自 `data/`。这份东西存在的理由有三个：
 *
 *  1. `@Preview` 需要一个 CompositionLocal 才能装配，而预览里没有数据库；
 *  2. 界面可以在数据层写完之前先跑起来——不必等；
 *  3. 「没有设备怎么验收」这个问题，靠它就能出一批有真内容的渲染图。
 *
 * 示例正文交给 `core` 的真实解析器解析，所以 `Block.startInDoc` 是算出来的，
 * 不是编的——预览里的划线、页边对齐与真机走的是同一套坐标。
 * 正文内容为本项目自写，不引用任何出版物。
 */

const val SAMPLE_REPORT_MD: String = """
# 在手机上读文档

一份四十页的报告，在手机上打开，读完你带不走任何东西。
收藏只能标整个文件，搜索只搜文件名，想回看某一段只能重新滚。

## 三个问题

1. 回来：关掉 App 三天后再打开，光标还在上次那句话上吗？
2. 留下：读完 40 页，能不能带走一句自己的判断？
3. 找得着：文件名是 report_final_v3.html 的时候，搜索还有用吗？

## 划线怎么定位

不是记「这段话在第几百个字符」，而是记「这句话本身」，加上前后各三十来字。
文件被改过、段落前移，都还能贴回原句。

> 找不到也不丢。它会进「没找到原文」，等你回来指认。

## 导出

每条划线带编号，可以复制成 Markdown，或者存成一个 HTML 文件发出去。
"""

const val SAMPLE_NOTE_MD: String = """
# 批注

右边那条窄栏不是留白，是批注区。卡片按原文里划线所在的位置对齐，撞上了就往下推一点。

## 三个按钮

- **重点**：这段话有用，要记住。
- **疑问**：没看懂，或者不同意。
- **摘录**：要引用的。

三个就够了。多一个颜色，就多一种要解释的意思。
"""

const val SAMPLE_HTML: String = """<!doctype html><html><head><meta charset="utf-8"><title>周报：这一周做了什么</title></head>
<body><h1>周报：这一周做了什么</h1>
<p>这周只做了一件事：把划线的定位方式从「存坐标」改成「存引文」。</p>
<h2>为什么要改</h2>
<p>原来的做法是记住这段话在第几百个字符。用户一换字号，字符位置就全变了。</p>
<h2>下周</h2>
<ul><li>把批注卡片对齐到原文那一行</li><li>导出时给每条划线编号</li></ul>
</body></html>
"""

/** 解析好的三份示例（只在内存里，不落库）。 */
object Samples {

    private val report by lazy { MarkdownParser.parse(SAMPLE_REPORT_MD, "在手机上读文档") }
    private val note by lazy { MarkdownParser.parse(SAMPLE_NOTE_MD, "批注") }
    private val weekly by lazy { HtmlToBlocks.parse(SAMPLE_HTML, "周报：这一周做了什么") }

    val reportDoc: ReaderDoc by lazy {
        ReaderDoc(
            id = "doc-report",
            name = "在手机上读文档.md",
            title = report.title,
            kind = DocKind.MARKDOWN,
            blocks = report.blocks,
            plainText = report.plainText,
        )
    }

    val noteDoc: ReaderDoc by lazy {
        ReaderDoc(
            id = "doc-note",
            name = "批注.md",
            title = note.title,
            kind = DocKind.MARKDOWN,
            blocks = note.blocks,
            plainText = note.plainText,
        )
    }

    val weeklyDoc: ReaderDoc by lazy {
        ReaderDoc(
            id = "doc-weekly",
            name = "周报：这一周做了什么.html",
            title = weekly.title,
            kind = DocKind.HTML,
            blocks = weekly.blocks,
            plainText = weekly.plainText,
            sourceHtml = SAMPLE_HTML,
        )
    }

    /** Word 文档：验证「标题层级 / 有序列表 / 表格」在阅读台里的排版。 */
    private val docx by lazy {
        MarkdownParser.parse(
            """# 季度复盘：三个数字

这一季我们盯了三个数字。三个数字都变好了，但其中只有两个是真的。

## 一、留存

**次周留存**从 34% 涨到 41%。拆开看，增量几乎全部来自「导入过一次文件」的用户。

## 二、阅读时长

人均阅读时长涨了 62%。但同期我们把默认字号从 15px 调到 17px，字数没变，行数变了。

1. 把「导入」的顺滑度降级为基础能力
2. 把「归档」提到首屏

| 阶段 | 计划 | 实际 |
| --- | --- | --- |
| 第一周 | 范围冻结 | 范围冻结 |
| 第二周 | 联调完成 | 联调 60% |

凡是能用排版解释的增长，都不要记在产品头上。""",
            "季度复盘：三个数字",
        )
    }

    val docxDoc: ReaderDoc by lazy {
        ReaderDoc(
            id = "doc-docx",
            name = "季度复盘.docx",
            title = docx.title,
            kind = DocKind.DOCX,
            blocks = docx.blocks,
            plainText = docx.plainText,
        )
    }

    val docs: List<ReaderDoc> by lazy { listOf(reportDoc, noteDoc, weeklyDoc, docxDoc) }

    /**
     * 四条墨。
     *
     * 第一条**故意跨块**：从引用块的最后一句到下一段开头。这是预览里最该看的一张图——
     * 跨块选区如果只画了第一块，这里一眼就能看出来。
     */
    fun marks(): List<Mark> {
        val r = reportDoc
        val ju = anchorIn("doc-report", r.plainText, "读的时候手会痒", Pen.JU, "这一句是对的场景描述，不是功能描述。", 1)
        val dian = anchorIn("doc-report", r.plainText, "收藏只能标整个文件", Pen.DIAN, "", 2)
        val song = anchorIn("doc-report", r.plainText, "划线存的是引文，不是坐标", Pen.SONG, "锚点的全部要点在这一句。", 3)
        val n = noteDoc
        val ju2 = anchorIn("doc-note", n.plainText, "页边是「这里等着内容」", Pen.JU, "", 4)
        return listOf(ju, dian, song, ju2)
    }

    /** 一条跨块的墨：从「留痕」那句到下一节的开头。预览用。 */
    fun crossBlockMark(): Mark {
        val d = reportDoc
        val from = d.plainText.indexOf("是一个留痕的问题")
        val to = d.plainText.indexOf("三件事") + 3
        val s = if (from >= 0) from else 0
        val e = if (to > s) to else s + 20
        return Mark(
            id = "mark-cross",
            docId = d.id,
            pen = Pen.JU,
            note = "跨块的墨：从引用块末尾到下一节标题。",
            anchor = AnchorResolver.makeAnchor(d.plainText, s, e),
            createdAt = 1_700_000_000_500L,
        )
    }

    /** 用 core 的 `makeAnchor` 造一条真锚点，不手编偏移。 */
    fun anchorIn(docId: String, plain: String, quote: String, pen: Pen, note: String, seed: Int): Mark {
        val at = plain.indexOf(quote).coerceAtLeast(0)
        return Mark(
            id = "mark-$docId-$seed",
            docId = docId,
            pen = pen,
            note = note,
            anchor = AnchorResolver.makeAnchor(plain, at, at + quote.length),
            createdAt = 1_700_000_000_000L + seed,
        )
    }
}

/** 书架卡片：缩略区要画前几个块，所以带上 Block。 */
fun shelfFrom(docs: List<ReaderDoc>, marks: List<Mark>): List<ShelfDoc> = docs.map { d ->
    ShelfDoc(
        id = d.id,
        name = d.name,
        title = d.title,
        kind = d.kind,
        addedAt = 1_700_000_000_000L,
        inkCount = marks.count { it.docId == d.id },
        noteCount = marks.count { it.docId == d.id && it.note.isNotBlank() },
        excerpt = d.blocks.filter { it.plain.isNotBlank() }.take(6),
        sizeBytes = d.plainText.length.toLong() * 2,
    )
}

private fun searchOver(query: String, docs: List<ReaderDoc>, marks: List<Mark>): List<Hit> {
    val idx = docs.map {
        DocIndex(id = it.id, name = it.name, title = it.title, plain = it.plainText, blocks = it.blocks)
    }
    return Searcher.search(query, idx, marks)
}

private fun exhibitsOf(marks: List<Mark>, docs: List<ReaderDoc>): List<Exhibit> =
    marks.mapIndexed { i, m ->
        Exhibit(
            no = i + 1,
            quote = m.anchor.quote,
            note = m.note,
            pen = m.pen,
            docName = docs.firstOrNull { it.id == m.docId }?.name ?: "已删除的文件",
            whenText = "2026-11-19",
        )
    }

/**
 * 内存数据。**只用于预览、截图，以及数据层还没写完的这一段时间。**
 *
 * 所有写操作都真的改内存里的表，所以预览里点一下墨条也能看到结果。
 */
class InMemoryStore(
    docs: List<ReaderDoc> = Samples.docs,
    marks: List<Mark> = Samples.marks(),
    settings: UiSettings = UiSettings(),
) {
    val docsState = MutableStateFlow(docs)
    val marksState = MutableStateFlow(marks)
    val settingsState = MutableStateFlow(settings)
    private val groups = MutableStateFlow<Map<String, String>>(emptyMap())

    val deps: QuandianDeps = QuandianDeps(
        shelf = object : ShelfPort {
            override val shelf: Flow<List<ShelfDoc>> =
                combine(docsState, marksState, groups) { ds, ms, groupNames ->
                    shelfFrom(ds, ms).map { it.copy(shelfGroup = groupNames[it.id].orEmpty()) }
                }

            override suspend fun removeSelected(ids: Set<String>): Int {
                val previous = docsState.value
                docsState.value = previous.filterNot { it.id in ids }
                marksState.value = marksState.value.filterNot { it.docId in ids }
                groups.value = groups.value - ids
                return previous.size - docsState.value.size
            }

            override suspend fun groupSelected(ids: Set<String>, group: String): Int {
                val entries = docsState.value.map { it.id }.filter { it in ids }
                groups.value = groups.value + entries.associateWith { group }
                return entries.size
            }
        },
        reader = object : ReaderPort {
            private val table: Map<String, ReaderDoc> = docs.associateBy { it.id }
            override suspend fun doc(docId: String): ReaderDoc? = table[docId]
            override fun marks(docId: String): Flow<List<Mark>> =
                marksState.map { all -> all.filter { it.docId == docId } }
            override suspend fun ink(
                docId: String,
                pen: Pen,
                plainText: String,
                start: Int,
                end: Int,
                note: String,
            ): Mark {
                val anchor = AnchorResolver.makeAnchor(plainText, start, end)
                // 同区间再划一次是换笔色，不是并存——与 MarkRepository 的规则一致
                val existing = marksState.value.firstOrNull {
                    it.docId == docId && it.reviewScope == null && it.anchor.quote == anchor.quote && it.anchor.atChar == anchor.atChar
                }
                val mark = Mark(
                    id = existing?.id ?: "m-$docId-$start-$end-${pen.name}",
                    docId = docId,
                    pen = pen,
                    note = note.ifBlank { existing?.note.orEmpty() },
                    anchor = anchor,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
                marksState.value = marksState.value.filterNot { it.id == mark.id } + mark
                return mark
            }
            override suspend fun saveReview(docId: String, plain: String, change: app.quandian.core.model.ReviewChange) {
                if (change.editing) note(change.id, change.text, Pen.JU) else {
                    marksState.value = marksState.value.filterNot { it.id == change.id } +
                        change.newMark(docId, plain, System.currentTimeMillis())
                }
            }
            override suspend fun note(markId: String, note: String, pen: Pen) {
                marksState.value = marksState.value.map { if (it.id == markId) it.copy(note = note, pen = pen) else it }
            }
            override suspend fun erase(markId: String) {
                marksState.value = marksState.value.filterNot { it.id == markId }
            }
            override suspend fun progress(docId: String, charOffset: Int) = Unit
        },
        search = object : SearchPort {
            override suspend fun search(query: String): List<Hit> =
                searchOver(query, docsState.value, marksState.value)
        },
        dossier = object : DossierPort {
            override fun observeAll(): Flow<List<DossierEntry>> = kotlinx.coroutines.flow.combine(docsState, marksState) { _, _ ->
                entries(null).asReversed()
            }

            override suspend fun entries(docId: String?): List<DossierEntry> =
                marksState.value
                    .filter { docId == null || it.docId == docId }
                    .mapIndexed { i, m ->
                        DossierEntry(
                            no = i + 1,
                            mark = m,
                            docName = docsState.value.firstOrNull { it.id == m.docId }?.name ?: "已删除的文件",
                        )
                    }

            override suspend fun markdown(docId: String?): String = DossierBuilder.toMarkdown(
                DossierBuilder.titleOf(docsState.value.firstOrNull { it.id == docId }?.title, docId != null),
                exhibitsOf(marksState.value.filter { docId == null || it.docId == docId }, docsState.value),
                "2026-11-19",
            )

            override suspend fun html(docId: String?): String = DossierBuilder.toHtml(
                DossierBuilder.titleOf(docsState.value.firstOrNull { it.id == docId }?.title, docId != null),
                exhibitsOf(marksState.value.filter { docId == null || it.docId == docId }, docsState.value),
                "2026-11-19",
            )
        },
        settings = object : SettingsPort {
            override val settings: Flow<UiSettings> = settingsState
            override suspend fun save(next: UiSettings) {
                settingsState.value = next
            }
        },
        imports = object : ImportPort {
            override suspend fun importIncoming(
                uris: List<Uri>,
                choose: suspend (ImportConflict) -> ImportChoice,
            ): ImportResult = ImportResult(added = uris.size)
        },
        exports = object : ExportPort {
            override suspend fun copyMarkdown(docId: String?) = app.quandian.data.exports.ExportCopyResult.FAILED
            override suspend fun shareHtml(docId: String?): Boolean = false
        },
    )
}

/** 预览壳：给定宽度与明暗，装好主题与依赖。 */
@Composable
fun PreviewShell(
    width: Dp,
    dark: Boolean,
    deps: QuandianDeps = remember { InMemoryStore().deps },
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalQuandianDeps provides deps) {
        QuandianTheme(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
            Box(Modifier.size(width, 900.dp).background(LocalPaper.current.paper)) { content() }
        }
    }
}

val DefaultPreviewSettings = UiSettings(
    textScale = app.quandian.ui.theme.TextScale.DEFAULT,
    fontSize = 17,
    lineWidth = app.quandian.ui.ports.LineWidth.NORMAL,
    theme = ThemeMode.SYSTEM,
    readerMode = ReaderMode.STATIC,
)
