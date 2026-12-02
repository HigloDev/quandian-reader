package app.quandian.ui.reading

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.reading.MaterialFormat
import app.quandian.core.reading.MaterialScope
import app.quandian.core.reading.MaterialWriter
import app.quandian.core.reading.ReadingMaterial
import app.quandian.data.exports.MAX_SHARED_TEXT_LENGTH
import app.quandian.data.exports.copyExportText
import app.quandian.ui.components.ChoiceRow
import app.quandian.ui.components.SheetFrame
import app.quandian.ui.components.SheetGroup
import app.quandian.ui.components.SheetInput
import app.quandian.ui.components.SheetLabel
import app.quandian.ui.components.SheetPrimary
import app.quandian.ui.components.TextAction
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 预览面板最多显示多少字。超过就明确标出「只看了前 N 字 / 共 M 字」。 */
private const val PREVIEW_LIMIT = 6000

/**
 * 材料出口的两种动作：另存为文件、交给别的应用。
 *
 * 三个入口共用：阅读页「更多」、只看批注页、导出面板。
 */
@Composable
fun rememberMaterialActions(
    material: ReadingMaterial,
    onNotice: (String) -> Unit,
): MaterialActions {
    val context = LocalContext.current
    val documentSave = rememberDocumentSave(onNotice)
    return MaterialActions(
        save = { text, format ->
            documentSave.launch(format, MaterialWriter.fileNameFor(material, format)) { text }
        },
        share = { text, onTooLarge ->
            if (text.length > MAX_SHARED_TEXT_LENGTH) {
                onTooLarge()
            } else {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                    putExtra(Intent.EXTRA_SUBJECT, material.docTitle)
                }
                if (runCatching { context.startActivity(Intent.createChooser(intent, "交给 AI")) }.isFailure) {
                    onNotice("无法打开分享，请另存为文件")
                }
            }
        },
        copy = { text -> onNotice(copyExportText(context, "圈点材料", text).message) },
    )
}

/** 三个动作的句柄。空实现用于兜底，调用方不必判空。 */
data class MaterialActions(
    val save: (String, MaterialFormat) -> Unit,
    val share: (String, onTooLarge: () -> Unit) -> Unit,
    val copy: (String) -> Unit,
)

/**
 * 导出面板。
 *
 * 两个范围、两种格式。默认「批注段落」——大多数人要的是一份能发出去的批注清单，
 * 不是把整份报告再存一遍。
 */
@Composable
fun ExportSheet(
    material: ReadingMaterial,
    actions: MaterialActions,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
) {
    var scope by rememberSaveable { mutableStateOf(MaterialScope.ANNOTATED_PARAGRAPHS) }
    var format by rememberSaveable { mutableStateOf(MaterialFormat.HTML) }
    val render = rememberMaterialRenderer(onNotice)
    val canExport = material.hasAnnotations || scope == MaterialScope.FULL_TEXT
    fun export(complete: (String, MaterialFormat) -> Unit) {
        val chosenScope = scope
        val chosenFormat = format
        render(
            {
                when (chosenFormat) {
                    MaterialFormat.MARKDOWN -> MaterialWriter.markdown(material, chosenScope)
                    MaterialFormat.HTML -> MaterialWriter.html(material, chosenScope)
                }
            },
            { text -> complete(text, chosenFormat) },
        )
    }

    SheetFrame(title = "导出", onDismiss = onDismiss) {
        SheetLabel(
            if (material.hasAnnotations) "${material.annotations.size} 处批注 · 只导出这份文件"
            else "这份文件还没有批注，可以选「全文」导出正文"
        )

        SheetGroup("范围")
        ChoiceRow(
            "批注段落",
            "只导出带批注的段落与批注",
            scope == MaterialScope.ANNOTATED_PARAGRAPHS,
        ) { scope = MaterialScope.ANNOTATED_PARAGRAPHS }
        ChoiceRow(
            "全文与批注",
            "整篇正文，批注嵌在对应段落下面",
            scope == MaterialScope.FULL_TEXT,
        ) { scope = MaterialScope.FULL_TEXT }

        SheetGroup("格式")
        ChoiceRow("HTML", "单文件，浏览器直接打开", format == MaterialFormat.HTML) {
            format = MaterialFormat.HTML
        }
        ChoiceRow("Markdown", "粘进任何笔记工具", format == MaterialFormat.MARKDOWN) {
            format = MaterialFormat.MARKDOWN
        }

        Spacer(Modifier.height(14.dp))
        SheetPrimary("另存为文件", enabled = canExport) { export(actions.save) }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextAction("复制到剪贴板", { export { text, _ -> actions.copy(text) } }, enabled = canExport)
        }
        Spacer(Modifier.height(4.dp))
    }
}

/**
 * 交给 AI 面板。
 *
 * 有修改意见时默认带上全文。普通批注默认附相关段落，用户可以在面板中切换范围。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HandoffSheet(
    material: ReadingMaterial,
    actions: MaterialActions,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val paper = LocalPaper.current
    var task by rememberSaveable { mutableStateOf(MaterialWriter.DEFAULT_TASK) }
    var scope by rememberSaveable { mutableStateOf(if (material.annotations.any { it.reviewScope != null })
        MaterialScope.FULL_TEXT else MaterialScope.ANNOTATED_PARAGRAPHS) }
    var previewing by rememberSaveable { mutableStateOf(false) }
    val canExport = material.hasAnnotations || scope == MaterialScope.FULL_TEXT
    val render = rememberMaterialRenderer(onNotice)
    fun prepare(complete: (String) -> Unit) {
        val chosenScope = scope
        val chosenTask = task
        render({ MaterialWriter.markdown(material, chosenScope, chosenTask) }, complete)
    }

    SheetFrame(title = "交给 AI", onDismiss = onDismiss) {
        SheetLabel(
            if (scope == MaterialScope.FULL_TEXT) "整篇正文 · ${material.annotations.size} 处批注和意见"
            else if (material.hasAnnotations) "${material.annotations.size} 处批注和意见 · 含相关段落"
            else "这份文件还没有批注。默认只交出批注语境，所以现在没有内容。"
        )

        Spacer(Modifier.height(10.dp))
        SheetGroup("任务")
        SheetInput(
            value = task,
            onValueChange = { task = it.take(2_000) },
            placeholder = "想让它做什么",
        )

        Spacer(Modifier.height(8.dp))
        SheetGroup("范围")
        ChoiceRow(
            "批注段落",
            "带批注的段落 + 圈点原句 + 批注",
            scope == MaterialScope.ANNOTATED_PARAGRAPHS,
        ) { scope = MaterialScope.ANNOTATED_PARAGRAPHS }
        ChoiceRow(
            "全文",
            if (material.hasAnnotations) "整篇正文，批注嵌在段落后" else "整篇正文（这份文件没有批注）",
            scope == MaterialScope.FULL_TEXT,
        ) { scope = MaterialScope.FULL_TEXT }

        Spacer(Modifier.height(12.dp))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextAction(if (previewing) "收起预览" else "预览材料", { previewing = !previewing }, enabled = canExport)
            TextAction("复制", { prepare(actions.copy) }, enabled = canExport)
        }

        if (previewing && canExport) {
            var preview by remember(material, scope, task) { mutableStateOf<Pair<String, Int>?>(null) }
            LaunchedEffect(material, scope, task) {
                preview = withContext(Dispatchers.Default) {
                    val text = MaterialWriter.markdown(material, scope, task)
                    text.take(PREVIEW_LIMIT) to text.length
                }
            }
            Spacer(Modifier.height(8.dp))
            val shown = preview?.first.orEmpty()
            val count = preview?.second ?: 0
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .background(paper.sunken, RoundedCornerShape(4.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
            ) {
                Text(
                    text = if (preview == null) "正在准备预览…" else shown,
                    color = paper.inkSoft,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.micro * 1.55f).sp,
                )
            }
            if (count > PREVIEW_LIMIT) {
                Spacer(Modifier.height(4.dp))
                SheetLabel(
                    "预览显示前 $PREVIEW_LIMIT 字，所选材料共 $count 字。",
                    color = paper.amberInk,
                )
            } else if (preview != null) {
                Spacer(Modifier.height(4.dp))
                SheetLabel("所选材料共 $count 字。", color = paper.inkFaint)
            }
        }

        Spacer(Modifier.height(14.dp))
        SheetPrimary("发送到其他应用", enabled = canExport) {
            prepare { text ->
                actions.share(text) {
                    onNotice("内容太长，请另存为 Markdown 后再分享")
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            TextAction("另存为 Markdown", { prepare { actions.save(it, MaterialFormat.MARKDOWN) } }, enabled = canExport)
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun rememberMaterialRenderer(onNotice: (String) -> Unit): (() -> String, (String) -> Unit) -> Unit {
    val scope = rememberCoroutineScope()
    return { render, complete ->
        scope.launch {
            try {
                complete(withContext(Dispatchers.Default) { render() })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onNotice("未能生成材料，请重试")
            }
        }
    }
}
