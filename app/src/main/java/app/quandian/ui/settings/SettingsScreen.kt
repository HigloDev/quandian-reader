package app.quandian.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.ui.components.Label
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.RuleSoft
import app.quandian.BuildConfig
import app.quandian.ui.components.SectionHeader
import app.quandian.ui.components.TickSlider
import app.quandian.ui.components.SegmentRow
import app.quandian.ui.components.SettingRow
import app.quandian.ui.components.TextAction
import app.quandian.ui.ports.LineWidth
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.Metrics
import app.quandian.ui.theme.ThemeMode
import app.quandian.ui.theme.ScaledType

/**
 * 设置。
 *
 * 四项，全是阅读时真的会调的：字多大、版心多宽、纸亮还是暗、允许页面干什么。
 * 每一项下面都写清楚「会发生什么」——尤其是渲染档，它不是开关，是隔离级别。
 *
 * 改一项就存一项，没有「保存」。工具不该有提交按钮。
 */
@Composable
fun SettingsScreen(
    settings: UiSettings,
    onChange: (UiSettings) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onExportBackup: (() -> Unit)? = null,
    onRestoreBackup: (() -> Unit)? = null,
    backupBusy: Boolean = false,
) {
    val paper = LocalPaper.current

    Column(modifier.fillMaxSize().background(paper.paper)) {
        PaperTopBar(title = "设置", onBack = onBack)
        Column(
            Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .weight(1f)
                .align(Alignment.CenterHorizontally)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            SectionHeader("外观")
            SettingRow(
                title = "应用主题",
                detail = "小说静读使用阅读器里选的纸色。",
                stacked = true,
            ) {
                SegmentRow(
                    options = listOf(
                        ThemeMode.LIGHT to "浅色",
                        ThemeMode.DARK to "深色",
                        ThemeMode.SYSTEM to "跟随系统",
                    ),
                    selected = settings.theme,
                    onSelect = { onChange(settings.copy(theme = it)) },
                    label = "主题",
                )
            }

            SectionHeader("字号")
            Column(Modifier.padding(top = 10.dp, bottom = 4.dp)) {
                Text(
                    text = "整个界面的字一起放大：正文、标签、按钮、标题。",
                    color = paper.inkFaint,
                    fontSize = ScaledType.micro.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.micro * 1.5f).toInt().sp,
                )
                Spacer(Modifier.height(18.dp))
                TickSlider(
                    options = app.quandian.ui.theme.TextScale.entries,
                    selected = settings.textScale,
                    label = { it.label },
                    onSelect = { onChange(settings.copy(textScale = it)) },
                    contentLabel = "界面字号，当前${settings.textScale.label}",
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "正文预览 · ${settings.textScale.label}",
                    color = paper.ink,
                    fontSize = settings.scaledFontSize.sp,
                    lineHeight = settings.scaledLineHeightSp.sp,
                    fontFamily = Fonts.reading,
                )
            }
            RuleSoft()

            SectionHeader("正文")
            SettingRow(
                title = "正文字号",
                detail = "只改正文，不影响界面其他部分。",
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepButton("A−", "缩小正文字号", enabled = settings.fontSize > UiSettings.MIN_FONT) {
                        onChange(settings.copy(fontSize = settings.fontSize - 1))
                    }
                    Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                        Text(
                            text = "${settings.fontSize}",
                            color = paper.ink,
                            fontSize = ScaledType.body.sp,
                            fontFamily = Fonts.ui,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    StepButton("A+", "放大正文字号", enabled = settings.fontSize < UiSettings.MAX_FONT) {
                        onChange(settings.copy(fontSize = settings.fontSize + 1))
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            SettingRow(
                title = "宽度",
                detail = "宽屏阅读时的每行长度。",
                stacked = true,
            ) {
                SegmentRow(
                    options = LineWidth.entries.map { it to it.label },
                    selected = settings.lineWidth,
                    onSelect = { onChange(settings.copy(lineWidth = it)) },
                    label = "正文宽度",
                )
            }

            SectionHeader("渲染档")
            Column(Modifier.padding(top = 10.dp)) {
                ReaderMode.entries.forEach { mode ->
                    ModeRow(
                        mode = mode,
                        selected = settings.readerMode == mode,
                        onSelect = { onChange(settings.copy(readerMode = mode)) },
                    )
                }
            }

            if (onExportBackup != null && onRestoreBackup != null) {
                SectionHeader("资料备份")
                SettingRow(
                    title = "备份到本地文件",
                    detail = "包含可用原件、批注、进度和设置。请选择私密位置。",
                ) {
                    TextAction(
                        if (backupBusy) "处理中" else "导出备份",
                        onClick = onExportBackup,
                        enabled = !backupBusy,
                    )
                }
                SettingRow(
                    title = "从备份恢复",
                    detail = "核对备份后添加资料，并保留当前文档与批注。",
                ) {
                    TextAction("选择备份", onClick = onRestoreBackup, enabled = !backupBusy)
                }
            }

            SectionHeader("关于")
            Column(Modifier.padding(vertical = 14.dp)) {
                Text(
                    text = "稿件和批注保存在本机。开启局域网传书后，可从同一网络的浏览器向手机添加材料。",
                    color = paper.inkSoft,
                    fontSize = ScaledType.small.sp,
                    fontFamily = Fonts.ui,
                    lineHeight = (ScaledType.small * 1.55f).sp,
                )
                Spacer(Modifier.height(10.dp))
                Label("本地阅读工作台 · ${BuildConfig.VERSION_NAME}")
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

@Composable
private fun StepButton(label: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    val paper = LocalPaper.current
    Box(
        Modifier
            .size(Metrics.touch.dp)
            .clip(RoundedCornerShape(2.dp))
            .clickable(enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (enabled) paper.ink else paper.inkFaint.copy(alpha = 0.45f),
            fontSize = ScaledType.small.sp,
            fontFamily = Fonts.ui,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 一个渲染档。
 *
 * 三档都是「隔离级别」，不是脚本开关：每一档都要能被读懂，
 * 所以每一档都带一句「会发生什么」。选中的那一档左边有一条朱线——
 * 朱在这里不表示「人动过」，表示「你正在这个级别里读」——这是全 App 唯一
 * 允许的例外，因为这一屏本身就是关于「边界」的。
 */
@Composable
private fun ModeRow(
    mode: ReaderMode,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val paper = LocalPaper.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Metrics.touch.dp)
            .clickable(onClickLabel = "切到${mode.label}", role = Role.RadioButton, onClick = onSelect)
            .semantics { contentDescription = "${mode.label}：${mode.detail}" }
            .padding(vertical = 10.dp),
    ) {
        Box(
            Modifier
                .width(1.dp)
                .height(40.dp)
                .background(if (selected) paper.ju else paper.ruleSoft),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = mode.label,
                    color = if (selected) paper.ink else paper.inkSoft,
                    fontSize = ScaledType.small.sp,
                    fontFamily = Fonts.ui,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                )
                if (selected) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "当前",
                        color = paper.ju,
                        fontSize = ScaledType.micro.sp,
                        fontFamily = Fonts.ui,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = mode.detail,
                color = paper.inkFaint,
                fontSize = ScaledType.micro.sp,
                fontFamily = Fonts.ui,
                lineHeight = (ScaledType.micro * 1.55f).sp,
            )
        }
    }
    RuleSoft()
}
