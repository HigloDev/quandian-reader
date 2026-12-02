package app.quandian.ui.shelf

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.reader.ReaderDockIcon
import app.quandian.ui.reader.rememberReducedMotion
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.scaledSp
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

private val DockShape = RoundedCornerShape(25.dp)

@Composable
fun FeedScreen(
    docs: List<ShelfDoc>,
    loading: Boolean,
    onLibrary: () -> Unit,
    onImport: () -> Unit,
    onOpen: (String) -> Unit,
    onRead: (String) -> Unit,
    onNotes: (String) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    val paper = LocalPaper.current
    // Keep the identity outside of the pager. Opening a file can change its position in the shelf.
    var anchorId by rememberSaveable { mutableStateOf<String?>(null) }
    var anchorIndex by rememberSaveable { mutableIntStateOf(0) }
    val ids = remember(docs) { docs.map { it.id } }
    Column(
        Modifier.fillMaxSize().background(paper.paper).drawBehind {
            drawRect(Brush.radialGradient(
                listOf(paper.modeFill, paper.paper),
                center = Offset(size.width * 1.13f, size.height * 1.06f),
                radius = size.maxDimension * .68f,
            ))
        }
    ) {
        FeedHeader(onLibrary)
        if (docs.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(28.dp).semantics { contentDescription = "正在读取书架" }, color = paper.focus)
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有稿件", color = paper.ink, fontSize = scaledSp(26), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(18.dp))
                        Row(Modifier.clip(DockShape).background(paper.focus)
                            .clickable(role = Role.Button, onClick = onImport)
                            .heightIn(min = 48.dp).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Add, null, tint = paper.paper, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("导入材料", color = paper.paper, fontSize = scaledSp(15))
                        }
                    }
                }
            }
            if (!loading) FeedDock(onSearch, onImport, onSettings, scrolling = false)
        } else {
            key(ids) {
                val initial = feedIndex(ids, anchorId, anchorIndex)
                val pager = rememberPagerState(initialPage = initial) { ids.size }
                val scope = rememberCoroutineScope()
                val reduceMotion = rememberReducedMotion()
                LaunchedEffect(pager) {
                    snapshotFlow { pager.settledPage }.collect { index ->
                        anchorIndex = index
                        anchorId = ids.getOrNull(index)
                    }
                }
                fun step(direction: Int) {
                    val destination = (pager.currentPage + direction).coerceIn(ids.indices)
                    scope.launch {
                        if (reduceMotion) pager.scrollToPage(destination) else pager.animateScrollToPage(destination)
                    }
                }
                VerticalPager(state = pager, modifier = Modifier.fillMaxWidth().weight(1f), key = { ids[it] }) { index ->
                    val doc = docs[index]
                    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
                        FeedPage(doc, Modifier.fillMaxWidth().weight(1f),
                            onOpen = { onOpen(doc.id) }, onRead = { onRead(doc.id) }, onNotes = { onNotes(doc.id) })
                        PageControls(doc.kind, index, ids.size, { step(-1) }, { step(1) })
                    }
                }
                FeedDock(onSearch, onImport, onSettings, pager.isScrollInProgress)
            }
        }
    }
}

internal fun feedIndex(ids: List<String>, savedId: String?, savedIndex: Int): Int {
    if (ids.isEmpty()) return 0
    val found = ids.indexOf(savedId)
    return if (found >= 0) found else savedIndex.coerceIn(ids.indices)
}

@Composable
private fun FeedHeader(onLibrary: () -> Unit) {
    val paper = LocalPaper.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("稿件流", fontFamily = Fonts.ui, color = paper.ink, fontSize = scaledSp(19), fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            Box(Modifier.width(18.dp).height(2.dp).background(paper.focus))
        }
        Row(Modifier.heightIn(min = 48.dp).clip(DockShape).clickable(role = Role.Button, onClick = onLibrary)
            .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ReaderDockIcon.NOTEBOOK.vector, null, tint = paper.inkSoft, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(6.dp))
            Text("书架", color = paper.ink, fontSize = scaledSp(14))
        }
    }
}

private val excerptKinds = setOf(BlockKind.PARAGRAPH, BlockKind.QUOTE, BlockKind.LIST_ITEM, BlockKind.CALLOUT,
    BlockKind.FIGCAPTION, BlockKind.TABLE, BlockKind.CODE)

internal data class FeedCopy(val title: String, val heading: String?, val excerpt: String)

internal fun feedCopy(doc: ShelfDoc): FeedCopy {
    val title = doc.title.trim().ifEmpty { doc.name }.ifBlank { "未命名材料" }
    val titles = setOf(title, doc.name, doc.name.substringBeforeLast('.'))
    val heading = doc.excerpt.firstOrNull {
        it.kind == BlockKind.HEADING && it.plain.isNotBlank() && it.plain.trim() !in titles
    }?.plain?.trim()
    val excerpt = doc.excerpt.asSequence().filter { it.kind in excerptKinds }
        .flatMap { it.plain.lineSequence() }
        .map { it.trim() }.filter { it.isNotEmpty() && it !in titles && it != heading }
        .take(2).joinToString("\n") { if (it.length > 180) it.take(180).trimEnd() + "…" else it }
    return FeedCopy(title, heading, excerpt)
}

private fun DocKind.feedLabel() = when (this) {
    DocKind.TEXT -> "纯文本"
    DocKind.MARKDOWN -> "Markdown"
    DocKind.DOCX, DocKind.DOC -> "Word 文档"
    DocKind.EPUB, DocKind.EPUB_LAYOUT -> "EPUB 电子书"
    DocKind.XLSX -> "Excel 表格"
    DocKind.CSV -> "文本表格"
    DocKind.PPTX -> "演示文稿"
    DocKind.PDF -> "PDF 文档"
    DocKind.HTML -> "HTML"
    DocKind.ZIP -> "网页包"
}

@Composable
private fun FeedPage(doc: ShelfDoc, modifier: Modifier, onOpen: () -> Unit, onRead: () -> Unit, onNotes: () -> Unit) {
    val paper = LocalPaper.current
    val copy = remember(doc) { feedCopy(doc) }
    BoxWithConstraints(modifier) {
        val short = maxHeight < 200.dp
        val excerptLines = if (short) 2 else if (maxHeight < 320.dp) 4 else 7
        val horizontalRail = short && maxWidth > 430.dp
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (!short || copy.heading != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(18.dp).height(1.dp).background(paper.focus))
                        Spacer(Modifier.width(7.dp))
                        Text(copy.heading ?: doc.kind.feedLabel(), color = paper.focus, fontFamily = Fonts.ui, fontWeight = FontWeight.Medium, fontSize = scaledSp(14),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(if (short) 3.dp else 9.dp))
                }
                Text(copy.title, color = paper.ink, fontFamily = Fonts.ui, fontSize = scaledSp(if (short) 28 else 34),
                    lineHeight = scaledSp(if (short) 33 else 41), fontWeight = FontWeight.Bold,
                    maxLines = if (short) 1 else 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(if (short) 5.dp else 14.dp))
                Text(copy.excerpt.ifBlank { "打开材料查看全文" }, color = if (copy.excerpt.isBlank()) paper.inkSoft else paper.ink,
                    fontFamily = Fonts.reading, fontSize = scaledSp(if (short) 16 else 18),
                    lineHeight = scaledSp(if (short) 23 else 31),
                    maxLines = excerptLines, overflow = TextOverflow.Ellipsis)
            }
            val rail: @Composable () -> Unit = {
                FeedAction("批改", ReaderDockIcon.REVISE.vector, onOpen)
                FeedAction(if (doc.kind.hasNativePageReader || copy.excerpt.isBlank()) "阅读" else "静读", ReaderDockIcon.NOVEL.vector, onRead)
                FeedAction("${doc.noteCount} 条意见", ReaderDockIcon.ANNOTATIONS.vector, onNotes)
            }
            if (horizontalRail) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) { rail() }
            } else {
                Column(Modifier.widthIn(min = 58.dp, max = 100.dp),
                    verticalArrangement = Arrangement.spacedBy(if (short) 0.dp else 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) { rail() }
            }
        }
    }
}

@Composable
private fun PageControls(kind: DocKind, index: Int, count: Int, previous: () -> Unit, next: () -> Unit) {
    val paper = LocalPaper.current
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(paper.rule))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(kind.feedLabel(), modifier = Modifier.weight(1f), color = paper.inkSoft,
                fontSize = scaledSp(12), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${index + 1} / $count", color = paper.ink, fontSize = scaledSp(13))
            for (back in listOf(true, false)) {
                val enabled = if (back) index > 0 else index < count - 1
                val label = if (back) "上一篇稿件" else "下一篇稿件"
                Box(Modifier.size(48.dp).clip(DockShape).clickable(enabled = enabled, role = Role.Button,
                    onClick = if (back) previous else next).semantics { contentDescription = label },
                    contentAlignment = Alignment.Center) {
                    Icon(if (back) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null,
                        tint = if (enabled) paper.ink else paper.inkSoft.copy(alpha = .38f), modifier = Modifier.size(23.dp))
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(2.dp)) {
            val width = size.width
            drawLine(paper.rule, Offset.Zero, Offset(width, 0f), size.height * 2)
            // Remain legible with hundreds of documents, as well as with one.
            val segment = (width / count).coerceAtLeast(3.dp.toPx()).coerceAtMost(width)
            val start = if (count > 1) (width - segment) * index / (count - 1) else 0f
            drawLine(paper.focus, Offset(start, 0f), Offset(start + segment, 0f), size.height * 2)
        }
    }
}

@Composable
private fun FeedAction(label: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val paper = LocalPaper.current
    Column(modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 3.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = paper.ink, modifier = Modifier.size(23.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = paper.ink, fontFamily = Fonts.ui, fontSize = scaledSp(12), lineHeight = scaledSp(15),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FeedDock(onSearch: () -> Unit, onImport: () -> Unit, onSettings: () -> Unit, scrolling: Boolean) {
    val paper = LocalPaper.current
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 9.dp, bottom = 10.dp)
        .shadow(6.dp, DockShape).clip(DockShape).background(paper.raised.copy(alpha = if (scrolling) .68f else .98f))
        .border(1.dp, paper.rule, DockShape).padding(horizontal = 5.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FeedAction("搜索", ReaderDockIcon.SEARCH.vector, onSearch, Modifier.weight(1f))
        FeedAction("导入", Icons.Filled.Add, onImport, Modifier.weight(1f))
        FeedAction("设置", Icons.Filled.Settings, onSettings, Modifier.weight(1f))
    }
}
