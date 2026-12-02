package app.quandian.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.search.Hit
import app.quandian.core.search.Where
import app.quandian.ui.components.EmptyState
import app.quandian.ui.components.IconAction
import app.quandian.ui.components.Label
import app.quandian.ui.components.PaperField
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.Rule
import app.quandian.ui.components.RuleSoft
import app.quandian.ui.components.SkeletonLines
import app.quandian.ui.components.ink
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType

/**
 * 检索。
 *
 * 与样本产品最重要的差异：这里搜的是**正文、标题、以及每一条批注**，
 * 不是文件名。文件名只是结果里的一种标注。
 *
 * 结果按「圈点 → 标题 → 正文 → 文件名」排序（core 的 Searcher 给分），
 * 每条标出它命中的是哪一面——这三个字是这一屏的全部信息量。
 */
@Composable
fun SearchScreen(
    hits: List<Hit>,
    loading: Boolean,
    onQuery: (String) -> Unit,
    onOpen: (Hit) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** 进来时预填的词。深链「搜我上次搜的」、从书架的搜索框带词过来都用它。 */
    initialQuery: String = "",
) {
    val paper = LocalPaper.current
    var q by rememberSaveable { mutableStateOf(initialQuery) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        if (q.isBlank()) runCatching { focus.requestFocus() }
    }
    LaunchedEffect(q) { onQuery(q) }

    Column(modifier.fillMaxSize().background(paper.paper)) {
        PaperTopBar(
            title = "全库检索",
            onBack = onBack,
            actions = {
                if (q.isNotEmpty()) {
                    IconAction(Icons.Filled.Close, "清空关键词", { q = "" })
                }
            },
        )

        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            Box(Modifier.focusRequester(focus)) {
                PaperField(
                    value = q,
                    onValueChange = { q = it },
                    placeholder = "文件名、标题、正文或批注",
                    onAction = { keyboard?.hide() },
                ) {
                    Spacer(Modifier.width(4.dp))
                    IconAction(Icons.Filled.Search, "检索", { keyboard?.hide() })
                }
            }
            if (q.isNotBlank() && (loading || hits.isNotEmpty())) {
                Spacer(Modifier.height(10.dp))
                Label(if (loading) "正在检索" else "${hits.size} 条结果")
            }
        }
        Rule()

        when {
            loading && hits.isEmpty() -> SkeletonLines(8, Modifier.padding(20.dp))

            q.isBlank() -> Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
                EmptyState(
                    title = "输入关键词查找",
                    body = "查找全库的文件名、可索引正文和批注。PDF 正文和表格单元格可在各自的阅读页中查找。",
                )
            }

            hits.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = 48.dp), contentAlignment = Alignment.TopCenter) {
                EmptyState(
                    title = "没有找到匹配内容",
                    body = "试试更短的关键词。查找 PDF 文字或表格单元格时，请打开对应文件。",
                )
            }

            else -> LazyColumn(
                contentPadding = PaddingValues(bottom = 64.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(hits, key = { "${it.docId}/${it.where.name}/${it.markId ?: it.charOffset}" }) { hit ->
                    HitRow(hit) { onOpen(hit) }
                }
            }
        }
    }
}

@Composable
private fun HitRow(hit: Hit, onClick: () -> Unit) {
    val paper = LocalPaper.current
    val whereLabel = hit.where.zh()
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = "打开这条命中", role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${whereLabel}命中：${hit.snippet.take(24)}" }
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 命中面：一个短标签。朱只在「圈点」上用——那是人写过字的地方。
            val mark = hit.where == Where.MARK
            val color = if (mark && hit.pen != null) hit.pen!!.ink() else paper.inkFaint
            Box(
                Modifier
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (mark) paper.sunken else paper.paper)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            ) {
                Text(
                    text = whereLabel,
                    color = color,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.6.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = hit.docName,
                color = paper.inkFaint,
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = hit.snippet.replace(Regex("\\s+"), " ").trim(),
            color = paper.ink,
            fontSize = ScaledType.body.sp,
            fontFamily = if (hit.where == Where.MARK) Fonts.ui else Fonts.reading,
            lineHeight = (ScaledType.body * 1.5f).sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        RuleSoft()
    }
}
