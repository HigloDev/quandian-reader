package app.quandian.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.reading.ArticleStructure
import app.quandian.core.reading.OutlineEntry
import app.quandian.ui.ports.ReaderDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

internal enum class NovelPanel { MAIN, CONTENTS, BOOKMARKS, SETTINGS, BRIGHTNESS }

internal fun chapterIndex(entries: List<OutlineEntry>, offset: Int): Int {
    val hit = entries.binarySearchBy(offset) { it.offset }
    return if (hit >= 0) hit else -hit - 2
}

@Composable
internal fun NovelReaderScreen(
    doc: ReaderDoc,
    initialOffset: Int,
    onProgress: (Int) -> Unit,
    onBackToShelf: () -> Unit,
    onReturnToReview: (Int) -> Unit,
    returnLabel: String = "返回书架",
) {
    val context = LocalContext.current
    val store = remember(context) { NovelPreferenceStore(context) }
    var prefs by remember(store, doc.kind) { mutableStateOf(store.read(doc.kind)) }
    var marks by remember(store, doc.id) { mutableStateOf(store.bookmarks(doc.id)) }
    val last = doc.plainText.lastIndex.coerceAtLeast(0)
    var offset by rememberSaveable(doc.id) { mutableIntStateOf(initialOffset.coerceIn(0,last)) }
    val openAt = remember(doc.id) { offset }
    var request by remember(doc.id) { mutableStateOf<NovelJump?>(null) }
    var atEnd by remember(doc.id) { mutableStateOf(false) }
    var menu by rememberSaveable(doc.id) { mutableStateOf(false) }
    var panel by rememberSaveable(doc.id) { mutableStateOf(NovelPanel.MAIN) }
    val progress by rememberUpdatedState(onProgress)
    val recentPrefs by rememberUpdatedState(prefs)
    LaunchedEffect(offset, doc.id) {
        delay(500)
        progress(offset)
    }
    LaunchedEffect(prefs, doc.kind) {
        delay(280)
        store.save(doc.kind, prefs)
    }
    DisposableEffect(doc.id, doc.kind, store) {
        onDispose {
            progress(offset)
            store.save(doc.kind, recentPrefs)
        }
    }

    var article by remember(doc.id, doc.blocks) { mutableStateOf<ArticleStructure?>(null) }
    LaunchedEffect(doc.id, doc.blocks) {
        article = withContext(Dispatchers.Default) { ArticleStructure.extract(doc.blocks, doc.kind) }
    }
    val entries = article?.outline.orEmpty()
    val currentChapter = chapterIndex(entries, offset)
    val title = doc.title.ifBlank { doc.name }
    val chapter = if (article?.paragraphIndex == false) entries.getOrNull(currentChapter)?.title ?: title else title
    val fraction = when {
        doc.plainText.isBlank() -> 0f
        atEnd -> 1f
        else -> offset.toFloat() / last.coerceAtLeast(1)
    }
    val colors = prefs.palette
    val device = rememberNovelDeviceState()
    NovelWindow(prefs.brightness)

    fun closeMenu() { menu = false; panel = NovelPanel.MAIN }
    fun jump(target: Int) {
        request = NovelJump(target.coerceIn(0,last), (request?.serial ?: 0) + 1)
        closeMenu()
    }
    BackHandler {
        when {
            menu && panel != NovelPanel.MAIN -> panel = NovelPanel.MAIN
            menu -> closeMenu()
            else -> onBackToShelf()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.page)
        .windowInsetsPadding(WindowInsets.displayCutout)) {
        val margin = if (maxWidth > 600.dp) 40.dp else 20.dp
        Column(Modifier.fillMaxSize()) {
            Text(chapter, modifier = Modifier.fillMaxWidth().padding(horizontal = margin).padding(top = 12.dp, bottom = 10.dp),
                color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            NovelPages(
                text = doc.plainText, initialOffset = openAt, jump = request, turn = prefs.turn,
                fontSizeSp = prefs.size, lineHeight = prefs.line.height, letterSpacingEm = prefs.tracking.tracking,
                typeface = prefs.face.native, ink = colors.ink, paper = colors.page,
                onOffset = { offset = it.coerceIn(0,last) }, onMenu = { menu = true; panel = NovelPanel.MAIN },
                modifier = Modifier.weight(1f).fillMaxWidth(), onEndVisible = { atEnd = it },
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = margin).padding(top = 8.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(device.time + "    电量 " + (device.battery?.let { "$it%" } ?: "—"),
                    color = colors.muted, fontSize = 11.sp)
                Text(String.format(Locale.ROOT, "%.1f%%", fraction * 100), color = colors.muted, fontSize = 11.sp)
            }
        }
        if (menu) {
            Box(Modifier.fillMaxSize().clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = "收起菜单", onClick = ::closeMenu,
            ))
        }
        AnimatedVisibility(menu, modifier = Modifier.align(Alignment.TopCenter),
            enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).widthIn(max = 620.dp),
                shape = RoundedCornerShape(16.dp), color = colors.surface, contentColor = colors.ink, shadowElevation = 4.dp) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    NovelAction(returnLabel, colors, onClick = onBackToShelf)
                    NovelAction("回到批改", colors) { onReturnToReview(offset) }
                    val marked = offset in marks
                    NovelAction(if (marked) "移除书签" else "加书签", colors, selected = marked) {
                        marks = store.setBookmark(doc.id, offset, !marked)
                    }
                }
            }
        }
        val panelHeight = (maxHeight - 66.dp).coerceAtLeast(80.dp)
        AnimatedVisibility(menu, modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            Surface(Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = panelHeight)
                .padding(horizontal = 10.dp, vertical = 8.dp),
                shape = RoundedCornerShape(18.dp), color = colors.surface, contentColor = colors.ink, shadowElevation = 6.dp) {
                NovelConsole(
                    panel = panel, prefs = prefs, fraction = fraction, entries = entries, bookmarks = marks,
                    text = doc.plainText, title = title, activeChapter = currentChapter,
                    indexOnly = article?.paragraphIndex == true, loading = article == null,
                    onNavigate = { panel = it }, onPrefs = { prefs = it },
                    onSeek = { jump((it * last).roundToInt()) }, onJump = ::jump,
                    onRemove = { at -> marks = store.setBookmark(doc.id, at, false) },
                )
            }
        }
    }
}

@Composable
internal fun NovelAction(label: String, colors: NovelPaper, modifier: Modifier = Modifier,
                         selected: Boolean = false, onClick: () -> Unit) {
    Box(modifier.clip(RoundedCornerShape(8.dp))
        .background(if (selected) colors.accent.copy(alpha = .13f) else androidx.compose.ui.graphics.Color.Transparent)
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center) {
        Text(label, color = if (selected) colors.accent else colors.ink, fontSize = 14.sp)
    }
}
