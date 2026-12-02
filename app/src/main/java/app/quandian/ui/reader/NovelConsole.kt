package app.quandian.ui.reader

import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.reading.OutlineEntry
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun NovelConsole(
    panel: NovelPanel, prefs: NovelPreferences, fraction: Float, entries: List<OutlineEntry>, bookmarks: List<Int>,
    text: String, title: String, activeChapter: Int, indexOnly: Boolean, loading: Boolean,
    onNavigate: (NovelPanel) -> Unit, onPrefs: (NovelPreferences) -> Unit, onSeek: (Float) -> Unit,
    onJump: (Int) -> Unit, onRemove: (Int) -> Unit,
) {
    val colors = prefs.palette
    Column(Modifier.fillMaxWidth().testTag("novel-console").padding(horizontal = 14.dp, vertical = 5.dp)) {
        when (panel) {
            NovelPanel.MAIN -> {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    var drag by remember { mutableStateOf<Float?>(null) }
                    val percent = drag ?: fraction
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("阅读进度", color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                        Text(String.format(Locale.ROOT, "%.1f%%", percent * 100), color = colors.ink,
                            fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    NovelSlider("阅读进度", percent, 0f..1f, { drag = it }, colors,
                        onFinish = { drag?.let(onSeek); drag = null })
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        NovelAction("目录", colors) { onNavigate(NovelPanel.CONTENTS) }
                        NovelAction("亮度", colors) { onNavigate(NovelPanel.BRIGHTNESS) }
                        NovelAction(if (prefs.night) "日间" else "夜间", colors) { onPrefs(prefs.copy(night = !prefs.night)) }
                        NovelAction("设置", colors) { onNavigate(NovelPanel.SETTINGS) }
                    }
                }
            }
            NovelPanel.CONTENTS, NovelPanel.BOOKMARKS -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    NovelAction("目录", colors, selected = panel == NovelPanel.CONTENTS) { onNavigate(NovelPanel.CONTENTS) }
                    NovelAction("书签", colors, selected = panel == NovelPanel.BOOKMARKS) { onNavigate(NovelPanel.BOOKMARKS) }
                    Spacer(Modifier.weight(1f))
                    NovelAction("返回菜单", colors) { onNavigate(NovelPanel.MAIN) }
                }
                if (panel == NovelPanel.CONTENTS) {
                    if (indexOnly && entries.isNotEmpty()) Detail("段落索引", colors)
                    val contentsState = rememberLazyListState(initialFirstVisibleItemIndex = activeChapter.coerceAtLeast(0))
                    if (entries.isEmpty()) Detail(if (loading) "正在整理目录…" else "这篇材料没有章节标题", colors)
                    else LazyColumn(state = contentsState, modifier = Modifier.heightIn(max = 380.dp)) {
                        itemsIndexed(entries) { i, entry ->
                            Text(entry.title, color = if (i == activeChapter) colors.accent else colors.ink,
                                fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().clickable { onJump(entry.offset) }
                                    .padding(start = (6 + 12 * (entry.level - 1).coerceIn(0,3)).dp,
                                        end = 8.dp, top = 12.dp, bottom = 12.dp))
                        }
                    }
                } else {
                    if (bookmarks.isEmpty()) Detail("还没有书签，阅读时点「加书签」即可记录当前位置。", colors)
                    else LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(bookmarks, key = { it }) { at ->
                            val bookChapter = entries.getOrNull(chapterIndex(entries, at))?.title ?: title
                            val start = at.coerceIn(0,text.length)
                            val sample = text.substring(start,(start + 58).coerceAtMost(text.length)).replace('\n',' ').trim()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { onJump(start) }.padding(horizontal = 6.dp, vertical = 10.dp)) {
                                    Text(bookChapter, color = colors.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(sample, color = colors.ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                NovelAction("删除", colors) { onRemove(at) }
                            }
                        }
                    }
                }
            }
            NovelPanel.SETTINGS -> {
                Heading("阅读设置", colors) { onNavigate(NovelPanel.MAIN) }
                ReaderTypesetting(prefs, onPrefs)
            }
            NovelPanel.BRIGHTNESS -> {
                Heading("阅读亮度", colors) { onNavigate(NovelPanel.MAIN) }
                val context = LocalContext.current
                val system = remember { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f }
                val brightness = prefs.brightness.takeIf { it >= 0f } ?: system
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Detail(if (prefs.brightness < 0) "跟随系统" else "${(brightness * 100).roundToInt()}%", colors)
                    NovelSlider("阅读亮度", brightness.coerceIn(.03f, 1f), .03f..1f,
                        { onPrefs(prefs.copy(brightness = it)) }, colors)
                    NovelAction("跟随系统亮度", colors, selected = prefs.brightness < 0) {
                        onPrefs(prefs.copy(brightness = -1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String, colors: NovelPaper, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = colors.ink, fontWeight = FontWeight.Medium, fontSize = 18.sp)
        NovelAction("返回菜单", colors, onClick = onClose)
    }
}

@Composable
private fun Detail(text: String, colors: NovelPaper) {
    Text(text, color = colors.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 7.dp, bottom = 4.dp))
}

@Composable
private fun NovelSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit,
                        colors: NovelPaper, steps: Int = 0, onFinish: (() -> Unit)? = null) {
    Slider(value = value, onValueChange = change, valueRange = range, steps = steps, onValueChangeFinished = onFinish,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent,
            inactiveTrackColor = colors.accent.copy(alpha = .18f)))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderTypesetting(prefs: NovelPreferences, choose: (NovelPreferences) -> Unit) {
    val colors = prefs.palette
    Column(Modifier.heightIn(max = 390.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("字号  ${prefs.size}", color = colors.ink, fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            NovelAction("缩小", colors) { choose(prefs.copy(size = (prefs.size - 1).coerceAtLeast(12))) }
            NovelAction("放大", colors) { choose(prefs.copy(size = (prefs.size + 1).coerceAtMost(48))) }
        }
        NovelSlider("正文字号", prefs.size.toFloat(), 12f..48f, { choose(prefs.copy(size = it.roundToInt())) }, colors, steps = 35)
        Choices("字体", NovelFace.values().asList(), prefs.face, { it.label }, colors) { choose(prefs.copy(face = it)) }
        Choices("字距", NovelSpacing.values().asList(), prefs.tracking, { it.label }, colors) { choose(prefs.copy(tracking = it)) }
        Choices("行距", NovelSpacing.values().asList(), prefs.line, { it.label }, colors) { choose(prefs.copy(line = it)) }
        Choices("背景", NovelPaper.values().asList(), prefs.palette, { it.label }, colors) {
            choose(if (it == NovelPaper.NIGHT) prefs.copy(night = true) else prefs.copy(daylight = it, night = false))
        }
        Choices("翻页", NovelTurn.values().asList(), prefs.turn,
            { when (it) { NovelTurn.COVER -> "左右覆盖"; NovelTurn.SCROLL -> "上下滚动"; NovelTurn.CURL -> "仿真翻页" } }, colors) {
            choose(prefs.copy(turn = it))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(label: String, options: List<T>, current: T, name: (T) -> String,
                         colors: NovelPaper, onSelect: (T) -> Unit) {
    Detail(label, colors)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (choice in options) {
            val text = name(choice)
            NovelAction(text, colors, modifier = Modifier.semantics { contentDescription = label + " · " + text },
                selected = current == choice) { onSelect(choice) }
        }
    }
}
