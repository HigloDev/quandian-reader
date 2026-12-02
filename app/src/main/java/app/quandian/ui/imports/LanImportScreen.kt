package app.quandian.ui.imports

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.quandian.data.lan.LanImportSession
import app.quandian.ui.components.PaperTopBar
import app.quandian.ui.components.RuleSoft
import app.quandian.ui.components.SheetLabel
import app.quandian.ui.components.SheetPrimary
import app.quandian.ui.components.TextAction
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.scaledSp

@Composable
internal fun ImportSourceSheet(onDismiss: () -> Unit, onFiles: () -> Unit, onLan: () -> Unit) {
    val paper = LocalPaper.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = paper.raised) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp)) {
            Text("导入材料", color = paper.ink, fontSize = scaledSp(23), fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(10.dp))
            ImportOption("从手机选择", "打开文件管理器，选择一份或多份材料。", onFiles)
            RuleSoft()
            ImportOption("局域网传书", "用电脑或另一台设备的浏览器添加文件、粘贴文字。", onLan)
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ImportOption(title: String, detail: String, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = LocalPaper.current.ink, fontSize = scaledSp(18), fontWeight = FontWeight.Medium)
        SheetLabel(detail)
    }
}

@Composable
internal fun LanImportScreen(onBack: () -> Unit, onShelf: () -> Unit) {
    val context = LocalContext.current
    val session = remember(context) { LanImportSession(context.applicationContext) }
    val state by session.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var startOnEntry by rememberSaveable { mutableStateOf(true) }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when {
                event == Lifecycle.Event.ON_RESUME && startOnEntry -> {
                    startOnEntry = false
                    session.start()
                }
                event == Lifecycle.Event.ON_STOP -> session.stop()
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            session.stop()
        }
    }

    val url = state.url
    val code = state.pairCode
    val receiving = url != null && code != null
    val view = LocalView.current
    DisposableEffect(view, receiving) {
        val previous = view.keepScreenOn
        if (receiving) view.keepScreenOn = true
        onDispose { if (receiving) view.keepScreenOn = previous }
    }
    val paper = LocalPaper.current
    Column(Modifier.fillMaxSize().background(paper.paper)) {
        PaperTopBar(title = "局域网传书", onBack = { session.stop(); onBack() })
        Column(
            Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp)
                .fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
        ) {
            Text(
                if (receiving) "从浏览器添加材料" else if (state.starting) "正在开启接收…" else "接收已关闭",
                color = paper.ink, fontSize = scaledSp(26), lineHeight = scaledSp(35),
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            if (url != null && code != null) {
                SheetLabel("电脑和手机连到同一 Wi-Fi，在浏览器地址栏输入下方网址。")
                Spacer(Modifier.height(24.dp))
                Column(
                    Modifier.fillMaxWidth().background(paper.sunken, RoundedCornerShape(12.dp)).padding(18.dp),
                ) {
                    SheetLabel("浏览器地址")
                    SelectionContainer {
                        Text(url, color = paper.ink, fontSize = scaledSp(20), lineHeight = scaledSp(27),
                            fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.height(16.dp))
                    RuleSoft()
                    Spacer(Modifier.height(16.dp))
                    SheetLabel("接收码")
                    Text(code, color = paper.focus, fontSize = scaledSp(34), lineHeight = scaledSp(44),
                        letterSpacing = scaledSp(3), fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(12.dp))
                SheetLabel("传输时保持此页打开，离开或锁屏会结束接收。")
            }
            if (state.added > 0 || state.existing > 0) {
                Spacer(Modifier.height(16.dp))
                Text("本次新增 ${state.added} 份 · 已在书架 ${state.existing} 份",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = paper.ink, fontSize = scaledSp(16))
            }
            state.notice?.let {
                Spacer(Modifier.height(8.dp))
                SheetLabel(it)
            }
            Spacer(Modifier.height(24.dp))
            if (receiving || state.added > 0 || state.existing > 0) {
                SheetPrimary("查看书架") { session.stop(); onShelf() }
            }
            if (receiving) {
                TextAction("结束接收", session::stop, Modifier.align(Alignment.CenterHorizontally))
            } else if (!state.starting) {
                TextAction("开启接收", session::start, Modifier.align(Alignment.CenterHorizontally), emphasis = true)
            }
        }
    }
}
