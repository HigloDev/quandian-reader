package app.quandian.ui.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.quandian.core.model.Pen
import app.quandian.ui.components.InkBar
import app.quandian.ui.components.Label
import app.quandian.ui.components.MarginColumn
import app.quandian.ui.components.MarginFlow
import app.quandian.ui.components.MarginItem
import app.quandian.ui.components.Rule
import app.quandian.ui.dossier.DossierScreen
import app.quandian.ui.ports.LineWidth
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.reader.DocSelection
import app.quandian.ui.reader.InkedMark
import app.quandian.ui.reader.ProseState
import app.quandian.ui.reader.ProseView
import app.quandian.ui.reader.ReaderScreen
import app.quandian.ui.reader.resolveMarks
import app.quandian.ui.search.SearchScreen
import app.quandian.ui.settings.SettingsScreen
import app.quandian.ui.shelf.ShelfScreen
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.Metrics
import app.quandian.ui.theme.ThemeMode

/**
 * 渲染证据。
 *
 * 每一屏两档宽度（390 手机 / 834 平板）两档明暗，加两张**只关于划线映射**的图
 * （跨块选区、同块两条墨迹）。这两张是整个界面里唯一可能悄悄出错的地方，
 * 所以它们单独成一屏，能一眼看出「文本有没有被重排」。
 */

private const val PHONE = 390
private const val TABLET = 834

private val settings17 = UiSettings(
    textScale = app.quandian.ui.theme.TextScale.M,
    fontSize = 17,
    lineWidth = LineWidth.NORMAL,
    theme = ThemeMode.LIGHT,
    readerMode = ReaderMode.STATIC,
)

// ── 书架 ─────────────────────────────────────────────────────────────────

@Preview(name = "书架 · 手机 · 昼", widthDp = 390, heightDp = 880, showBackground = true)
@Composable
private fun ShelfPhoneLight() {
    PreviewShell(PHONE.dp, dark = false) {
        ShelfScreen(
            docs = shelfFrom(Samples.docs, Samples.marks()),
            loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }
}

@Preview(name = "书架 · 手机 · 夜", widthDp = 390, heightDp = 880, showBackground = true)
@Composable
private fun ShelfPhoneDark() {
    PreviewShell(PHONE.dp, dark = true) {
        ShelfScreen(
            docs = shelfFrom(Samples.docs, Samples.marks()),
            loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }
}

@Preview(name = "书架 · 平板 · 昼", widthDp = 834, heightDp = 720, showBackground = true)
@Composable
private fun ShelfTabletLight() {
    PreviewShell(TABLET.dp, dark = false) {
        ShelfScreen(
            docs = shelfFrom(Samples.docs, Samples.marks()),
            loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }
}

@Preview(name = "书架 · 空态", widthDp = 390, heightDp = 760, showBackground = true)
@Composable
private fun ShelfEmpty() {
    PreviewShell(PHONE.dp, dark = false) {
        ShelfScreen(
            docs = emptyList(),
            loading = false,
            onOpen = {}, onSearch = {}, onSettings = {}, onImport = {}, onDelete = {},
        )
    }
}

// ── 阅读台 ───────────────────────────────────────────────────────────────

@Preview(name = "阅读台 · 演算档（原样预览）", widthDp = 834, heightDp = 780, showBackground = true)
@Composable
private fun ReaderLiveRaw() {
    PreviewShell(TABLET.dp, dark = false) {
        ReaderScreen(
            doc = Samples.weeklyDoc,
            marks = emptyList(),
            settings = settings17.copy(readerMode = ReaderMode.LIVE),
            loading = false,
            onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
            onOpenDossier = {},
        )
    }
}

@Preview(name = "阅读台 · 平板 · 昼（双栏 + 页边）", widthDp = 834, heightDp = 900, showBackground = true)
@Composable
private fun ReaderTabletLight() {
    PreviewShell(TABLET.dp, dark = false) {
        ReaderScreen(
            doc = Samples.reportDoc,
            // 只喂这一篇自己的墨：跨文档的墨当然解不出来，那不是界面该演示的状态
            marks = Samples.marks().filter { it.docId == Samples.reportDoc.id } + Samples.crossBlockMark(),
            settings = settings17,
            loading = false,
            onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
            onOpenDossier = {},
        )
    }
}

@Preview(name = "阅读台 · 手机 · 夜（单栏 + 页边收底）", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun ReaderPhoneDark() {
    PreviewShell(PHONE.dp, dark = true) {
        ReaderScreen(
            doc = Samples.reportDoc,
            marks = Samples.marks().filter { it.docId == Samples.reportDoc.id },
            settings = settings17.copy(theme = ThemeMode.DARK),
            loading = false,
            onBack = {}, onInk = { _, _, _, _ -> }, onNote = { _, _, _ -> }, onErase = {},
            onOpenDossier = {},
        )
    }
}

// ── 划线映射（这两张是技术验收，不是界面验收） ─────────────────────────────

/**
 * 跨块选区：一条墨从引用块的最后一句，延续到下一节的标题。
 *
 * 看点：两段都着色、中间的换行不着色、文本一个字没变、标题仍是标题的字号。
 * 如果实现里「重新拼了文本」，这张图的字号层级会塌掉。
 */
@Preview(name = "划线 · 跨块选区", widthDp = 460, heightDp = 620, showBackground = true)
@Composable
private fun InkAcrossBlocks() {
    val doc = Samples.reportDoc
    val marks = remember { resolveMarks(listOf(Samples.crossBlockMark()), doc.plainText) }
    val state = remember { ProseState() }
    PreviewShell(460.dp, dark = false) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Label("跨块：引用块末句 → 下一节标题")
            Spacer(Modifier.height(10.dp))
            ProseView(
                blocks = doc.blocks,
                plainText = doc.plainText,
                marks = marks,
                fontSize = 16,
                lineHeight = 29,
                state = state,
            )
        }
    }
}

/**
 * 同块两条墨迹：朱圈与靛点挨在同一段里，还有一段当前选区。
 *
 * 看点：两条墨各自只染自己那一段、互不侵吞；选区在最上层，仍是纸上的一道浅痕。
 */
@Preview(name = "划线 · 同块两条墨 + 选区", widthDp = 460, heightDp = 620, showBackground = true)
@Composable
private fun InkSameBlockPlusSelection() {
    val doc = Samples.reportDoc
    val base = remember { Samples.marks() }
    val marks: List<InkedMark> = remember {
        resolveMarks(
            base + Samples.anchorIn("doc-report", doc.plainText, "收藏只能标整个文件", Pen.SONG, "", 9),
            doc.plainText,
        )
    }
    val state = remember { ProseState() }
    val sel = remember {
        val at = doc.plainText.indexOf("想回看某一段")
        if (at >= 0) DocSelection(at, at + 9) else null
    }
    PreviewShell(460.dp, dark = true) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Label("同块两条墨 + 一道选区")
            Spacer(Modifier.height(10.dp))
            ProseView(
                blocks = doc.blocks,
                plainText = doc.plainText,
                marks = marks,
                fontSize = 16,
                lineHeight = 29,
                state = state,
                selection = sel,
            )
        }
    }
}

// ── 组件 ─────────────────────────────────────────────────────────────────

@Preview(name = "墨条 · 昼", widthDp = 300, heightDp = 96, showBackground = true)
@Composable
private fun InkBarPreview() {
    PreviewShell(300.dp, dark = false) {
        Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
            InkBar(onPen = {}, onWrite = {}, charCount = 24)
        }
    }
}

@Preview(name = "墨条 · 夜", widthDp = 300, heightDp = 96, showBackground = true)
@Composable
private fun InkBarPreviewDark() {
    PreviewShell(300.dp, dark = true) {
        Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
            InkBar(onPen = {}, onWrite = {}, charCount = 24)
        }
    }
}

@Preview(name = "页边 · 平板（按锚点落座）", widthDp = 300, heightDp = 720, showBackground = true)
@Composable
private fun MarginColumnPreview() {
    val items = remember { marginItemsFrom(Samples.reportDoc) }
    PreviewShell(300.dp, dark = false) {
        Column(Modifier.fillMaxSize().padding(start = 16.dp)) {
            Spacer(Modifier.height(20.dp))
            MarginColumn(
                items = items,
                width = 260.dp,
                height = 640.dp,
                onOpen = {}, onErase = {}, onJump = {},
                newIds = setOf(items.firstOrNull()?.mark?.id.orEmpty()),
            )
        }
    }
}

@Preview(name = "页边 · 手机流式", widthDp = 390, heightDp = 620, showBackground = true)
@Composable
private fun MarginFlowPreview() {
    val items = remember { marginItemsFrom(Samples.noteDoc) }
    PreviewShell(PHONE.dp, dark = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(20.dp))
            MarginFlow(items = items, onOpen = {}, onErase = {}, onJump = {})
        }
    }
}

// ── 检索 ─────────────────────────────────────────────────────────────────

@Preview(name = "检索 · 手机 · 昼", widthDp = 390, heightDp = 760, showBackground = true)
@Composable
private fun SearchPhoneLight() {
    val hits = remember {
        app.quandian.core.search.Searcher.search(
            "读",
            Samples.docs.map {
                app.quandian.core.search.DocIndex(it.id, it.name, it.title, it.plainText, it.blocks)
            },
            Samples.marks(),
        )
    }
    PreviewShell(PHONE.dp, dark = false) {
        SearchScreen(hits = hits, loading = false, onQuery = {}, onOpen = {}, onBack = {})
    }
}

@Preview(name = "检索 · 无命中", widthDp = 390, heightDp = 560, showBackground = true)
@Composable
private fun SearchEmpty() {
    PreviewShell(PHONE.dp, dark = true) {
        SearchScreen(hits = emptyList(), loading = false, onQuery = {}, onOpen = {}, onBack = {})
    }
}

// ── 圈点本 ───────────────────────────────────────────────────────────────

@Preview(name = "圈点本 · 平板 · 昼", widthDp = 834, heightDp = 900, showBackground = true)
@Composable
private fun DossierTabletLight() {
    val entries = remember { dossierFrom(Samples.marks()) }
    PreviewShell(TABLET.dp, dark = false) {
        DossierScreen(
            entries = entries,
            title = "二〇二六年的本地阅读",
            loading = false,
            onCopy = {}, onShare = {}, onSave = {}, onErase = {}, onJump = {},
            onBack = {},
        )
    }
}

@Preview(name = "圈点本 · 手机 · 夜", widthDp = 390, heightDp = 820, showBackground = true)
@Composable
private fun DossierPhoneDark() {
    val entries = remember { dossierFrom(Samples.marks().take(2)) }
    PreviewShell(PHONE.dp, dark = true) {
        DossierScreen(
            entries = entries,
            title = "二〇二六年的本地阅读",
            loading = false,
            onCopy = {}, onShare = {}, onSave = {}, onErase = {}, onJump = {},
            onBack = {},
        )
    }
}

// ── 设置 ─────────────────────────────────────────────────────────────────

@Preview(name = "设置 · 手机 · 昼", widthDp = 390, heightDp = 860, showBackground = true)
@Composable
private fun SettingsPhoneLight() {
    PreviewShell(PHONE.dp, dark = false) {
        SettingsScreen(settings = settings17, onChange = {}, onBack = {})
    }
}

@Preview(name = "设置 · 平板 · 夜", widthDp = 834, heightDp = 820, showBackground = true)
@Composable
private fun SettingsTabletDark() {
    PreviewShell(TABLET.dp, dark = true) {
        SettingsScreen(
            settings = settings17.copy(theme = ThemeMode.DARK, readerMode = ReaderMode.SEALED, fontSize = 20),
            onChange = {},
            onBack = {},
        )
    }
}

// ── 原样预览（演算 / 隔离） ───────────────────────────────────────────────

/**
 * 演算档：脚本可跑，外连被断。
 *
 * @Preview 不够看 WebView（layoutlib 里它不渲染），所以这一张图的价值是
 * **说明条与版式**：它会证明「原样预览不可圈点」这句话确实在屏幕最上面，
 * 而且不会被内容盖住。真正的页面渲染在真机上验。
 */
@Preview(name = "原样预览 · 演算 · 手机 · 昼", widthDp = 390, heightDp = 720, showBackground = true)
@Composable
private fun RawLivePhone() {
    PreviewShell(PHONE.dp, dark = false) {
        app.quandian.ui.reader.RawPreview(
            doc = Samples.weeklyDoc,
            mode = ReaderMode.LIVE,
        )
    }
}

/** 隔离档：连弹窗、下载、表单都关掉。说明条的文案与演算档不同，这是唯一的区别提示。 */
@Preview(name = "原样预览 · 隔离 · 平板 · 夜", widthDp = 834, heightDp = 760, showBackground = true)
@Composable
private fun RawSealedTablet() {
    PreviewShell(TABLET.dp, dark = true) {
        app.quandian.ui.reader.RawPreview(
            doc = Samples.weeklyDoc,
            mode = ReaderMode.SEALED,
        )
    }
}

// ── 密集页边：12 条墨挤在一起 ─────────────────────────────────────────────

/**
 * 一篇文章上 12 条墨。
 *
 * 这是页边落座的**压力测试**：锚点 y 故意给得很近（每条只隔 30px，比一张卡片矮），
 * 于是「冲突时顺序下推 12dp」这条规则必须真的生效，否则卡片会叠在一起。
 * 看一眼就知道有没有重叠。
 */
@Preview(name = "页边 · 12 条墨（顺序下推）", widthDp = 300, heightDp = 900, showBackground = true)
@Composable
private fun MarginDensePreview() {
    val items = remember { denseMarginItems() }
    PreviewShell(300.dp, dark = false) {
        Column(Modifier.fillMaxSize().padding(start = 16.dp)) {
            Spacer(Modifier.height(16.dp))
            Label("12 条墨 · 锚点只隔 30px")
            Spacer(Modifier.height(8.dp))
            MarginColumn(
                items = items,
                width = 264.dp,
                height = 820.dp,
                onOpen = {}, onErase = {}, onJump = {},
            )
        }
    }
}

// ── 预览用的派生数据 ─────────────────────────────────────────────────────

private fun marginItemsFrom(doc: app.quandian.ui.ports.ReaderDoc): List<MarginItem> {
    val marks = Samples.marks().filter { it.docId == doc.id }
    return marks.mapIndexed { i, m ->
        MarginItem(
            mark = m,
            anchorY = (40 + i * 150).toFloat(),
            pen = m.pen,
            quote = m.anchor.quote,
            note = m.note,
        )
    }
}

/** 12 条墨，锚点 y 只隔 30px——比一张卡片矮，必然触发下推。 */
private fun denseMarginItems(): List<MarginItem> {
    val doc = Samples.reportDoc
    val quotes = listOf(
        "先说结论", "留下一件事", "读完之后", "收藏只能标整个文件",
        "搜索只搜文件名", "想回看某一段", "读的时候手会痒", "想到什么想写在旁边",
        "划线存的是引文", "页边是结构线", "批注按锚点落座", "导出物是圈点本",
    )
    val pens = listOf(Pen.JU, Pen.DIAN, Pen.SONG)
    return quotes.mapIndexed { i, q ->
        val at = doc.plainText.indexOf(q).coerceAtLeast(0)
        val mark = app.quandian.core.model.Mark(
            id = "dense-$i",
            docId = doc.id,
            pen = pens[i % pens.size],
            note = if (i % 3 == 0) "第 ${i + 1} 处：这一条有批注，用来验证卡片变高之后仍然不重叠。" else "",
            anchor = app.quandian.core.anchor.AnchorResolver.makeAnchor(doc.plainText, at, at + q.length),
            createdAt = 1_700_000_000_000L + i,
        )
        MarginItem(
            mark = mark,
            anchorY = 20f + i * 30f,
            pen = mark.pen,
            quote = q,
            note = mark.note,
            dangling = false,
        )
    }
}

private fun dossierFrom(marks: List<app.quandian.core.model.Mark>) =
    marks.mapIndexed { i, m ->
        app.quandian.ui.ports.DossierEntry(
            no = i + 1,
            mark = m,
            docName = if (m.docId == "doc-report") "二〇二六年的本地阅读.md" else "页边.md",
        )
    }
