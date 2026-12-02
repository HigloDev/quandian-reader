package app.quandian.ui

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import app.quandian.data.model.ImportChoice
import kotlinx.coroutines.delay
import app.quandian.ui.theme.Fonts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.quandian.core.search.Hit
import app.quandian.ui.dossier.DossierScreen
import app.quandian.ui.dossier.ReadingNotesScreen
import app.quandian.ui.ports.LocalQuandianDeps
import app.quandian.ui.ports.quandianDeps
import app.quandian.ui.ports.QuandianDeps
import app.quandian.ui.preview.InMemoryStore
import app.quandian.ui.reader.ReaderScreen
import app.quandian.ui.reader.ReaderEntryMode
import app.quandian.ui.reading.rememberDocumentSave
import app.quandian.ui.formats.LocalReader
import app.quandian.ui.search.SearchScreen
import app.quandian.ui.settings.SettingsScreen
import app.quandian.ui.shelf.ShelfScreen
import app.quandian.ui.shelf.FeedScreen
import app.quandian.ui.imports.ImportSourceSheet
import app.quandian.ui.imports.LanImportScreen
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import app.quandian.vm.QuandianViewModel

/**
 * 路由。
 *
 * 五块屏，五个路由，没有嵌套图——这个产品的层级就是这么浅。
 * 系统 Back 手势由 NavController 自动接管，不做自定义返回逻辑，
 * 所以预测性返回动画照常可用。
 */
/**
 * 取依赖的顺序：调用方显式给的 → `Application` 提供的真实数据层 → 内存实现。
 *
 * 第三档只服务于「预览、截图、数据层还没就绪」。真机上只要 `QuandianApp`
 * 在，就永远走第二档，界面不需要知道区别，`MainActivity` 也不必改。
 */
@Composable
private fun appDepsOrFallback(): QuandianDeps {
    val context = LocalContext.current
    return remember(context) {
        val app = context.applicationContext
        val real = runCatching {
            (app as? app.quandian.QuandianApp)?.quandianDeps()
        }.getOrNull()
        real ?: InMemoryStore().deps
    }
}

private const val SEARCH_INITIAL_QUERY = "search.initialQuery"
private const val READER_ENTRY_MODE = "reader.entryMode"
private const val DOSSIER_FILTER_NOTES = "dossier.filterNotes"

private fun NavHostController.openFromFeed(docId: String, mode: ReaderEntryMode) {
    navigate(Routes.reader(docId))
    currentBackStackEntry?.savedStateHandle?.set(READER_ENTRY_MODE, mode.name)
}

object Routes {
    const val FEED = "feed"
    const val SHELF = "shelf"
    const val READER = "reader"
    const val SEARCH = "search"
    const val DOSSIER = "dossier"
    const val MY_NOTES = "my-notes"
    const val SETTINGS = "settings"
    const val LAN_IMPORT = "lan-import"

    fun reader(docId: String, markId: String? = null, offset: Int = -1, end: Int = -1): String {
        val route = "$READER/${Uri.encode(docId)}"
        return when {
            markId != null -> "$route?markId=${Uri.encode(markId)}"
            offset >= 0 -> "$route?offset=$offset&end=$end"
            else -> route
        }
    }
    fun dossier(docId: String?) = if (docId == null) DOSSIER else "$DOSSIER?docId=${Uri.encode(docId)}"

    const val READER_PATTERN = "$READER/{docId}?markId={markId}&offset={offset}&end={end}"
    const val DOSSIER_PATTERN = "$DOSSIER?docId={docId}"
}

/**
 * 装配。
 *
 * 依赖从 [LocalQuandianDeps] 拿：真机由 `MainActivity` provide 真实实现，
 * 预览与「数据层还没就绪」时退到内存实现。界面本身不知道区别。
 *
 * @param incoming 系统分享 / 打开进来的 URI。消费后调 [onIncomingConsumed]。
 */
@Composable
fun QuandianNavHost(
    incoming: List<Uri> = emptyList(),
    onIncomingConsumed: () -> Unit = {},
    deps: QuandianDeps? = LocalQuandianDeps.current,
    navController: NavHostController = rememberNavController(),
) {
    val resolved = deps ?: appDepsOrFallback()
    val prov by remember(resolved) {
        androidx.compose.runtime.mutableStateOf(resolved)
    }

    CompositionLocalProvider(LocalQuandianDeps provides prov) {
        val vm: QuandianViewModel = viewModel(factory = QuandianViewModel.factory(resolved))
        val paper = LocalPaper.current
        val conflict by vm.importConflict.collectAsStateWithLifecycle()
        val importing by vm.importCount.collectAsStateWithLifecycle()
        if (conflict == null && importing > 0) {
            AlertDialog(
                onDismissRequest = vm::cancelImport,
                containerColor = paper.raised,
                titleContentColor = paper.ink,
                textContentColor = paper.ink,
                title = { Text("正在打开文件") },
                text = { Text("正在读取所选资料。取消时已导入的文件会保留。") },
                confirmButton = {
                    TextButton(onClick = vm::cancelImport) { Text("取消导入") }
                },
            )
        }
        conflict?.let { incomingFile ->
            AlertDialog(
                onDismissRequest = { vm.chooseImport(ImportChoice.CANCEL) },
                containerColor = paper.raised,
                titleContentColor = paper.ink,
                textContentColor = paper.ink,
                title = { Text("已有同名文件") },
                text = { Text("「${incomingFile.existingName}」有 ${incomingFile.markCount} 处批注。旧文件和批注将保留。") },
                confirmButton = {
                    Column(horizontalAlignment = Alignment.End) {
                        TextButton(onClick = { vm.chooseImport(ImportChoice.NEW_REVISION) }) { Text("作为新版") }
                        TextButton(onClick = { vm.chooseImport(ImportChoice.KEEP_COPY) }) { Text("另存一份") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { vm.chooseImport(ImportChoice.CANCEL) }) { Text("取消") }
                },
            )
        }

        // 系统送进来的文件：交给导入口子，然后清空（否则每次重组都会再导一遍）
        LaunchedEffect(incoming) {
            if (incoming.isNotEmpty()) {
                vm.import(incoming) { id -> navController.navigate(Routes.reader(id)) { launchSingleTop = true } }
                onIncomingConsumed()
            }
        }

        var choosingImport by rememberSaveable { mutableStateOf(false) }
        val pickFiles = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenMultipleDocuments()
        ) { uris: List<Uri> ->
            if (uris.isNotEmpty()) vm.import(uris) { id ->
                navController.navigate(Routes.reader(id)) { launchSingleTop = true }
            }
        }

        if (choosingImport) {
            ImportSourceSheet(
                onDismiss = { choosingImport = false },
                onFiles = {
                    choosingImport = false
                    pickFiles.launch(arrayOf("*/*"))
                },
                onLan = {
                    choosingImport = false
                    navController.navigate(Routes.LAN_IMPORT) { launchSingleTop = true }
                },
            )
        }

        val canvas = paper.paper
        val view = LocalView.current
        val window = (view.context as? Activity)?.window
        if (window != null && !view.isInEditMode) {
            SideEffect {
                window.statusBarColor = canvas.toArgb()
                window.navigationBarColor = canvas.toArgb()
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = canvas.luminance() > 0.5f
                    isAppearanceLightNavigationBars = isAppearanceLightStatusBars
                }
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(canvas)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            NavHost(
                navController = navController,
                startDestination = Routes.FEED,
            ) {
                composable(Routes.FEED) {
                    val shelf by vm.shelf.collectAsStateWithLifecycle()
                    val loading by vm.shelfLoading.collectAsStateWithLifecycle()
                    FeedScreen(
                        docs = shelf,
                        loading = loading,
                        onLibrary = { navController.navigate(Routes.SHELF) },
                        onImport = { choosingImport = true },
                        onOpen = { navController.openFromFeed(it, ReaderEntryMode.REVIEW) },
                        onRead = { navController.openFromFeed(it, ReaderEntryMode.NOVEL) },
                        onNotes = { id ->
                            navController.navigate(Routes.dossier(id))
                            navController.currentBackStackEntry?.savedStateHandle?.set(DOSSIER_FILTER_NOTES, true)
                        },
                        onSearch = { navController.navigate(Routes.SEARCH) },
                        onSettings = { navController.navigate(Routes.SETTINGS) },
                    )
                }
                composable(Routes.SHELF) {
                    val shelf by vm.shelf.collectAsStateWithLifecycle()
                    val loading by vm.shelfLoading.collectAsStateWithLifecycle()
                    val busy by vm.backupBusy.collectAsStateWithLifecycle()
                    val completed by vm.shelfBatchCompleted.collectAsStateWithLifecycle()
                    var pendingBackup by rememberSaveable { mutableStateOf<List<String>?>(null) }
                    val saveSelection = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                        val ids = pendingBackup
                        pendingBackup = null
                        if (uri != null && ids != null) vm.backupSelected(uri, ids.toSet())
                    }
                    ShelfScreen(
                        docs = shelf,
                        loading = loading,
                        onOpen = { id -> navController.navigate(Routes.reader(id)) },
                        onSearch = { query ->
                            navController.navigate(Routes.SEARCH)
                            // Keep the literal text as back-stack state, including URI metacharacters.
                            navController.currentBackStackEntry?.savedStateHandle?.set(SEARCH_INITIAL_QUERY, query)
                        },
                        onSettings = { navController.navigate(Routes.SETTINGS) },
                        onImport = { choosingImport = true },
                        onDelete = { id -> vm.deleteDoc(id) },
                        onDeleteSelected = vm::deleteSelected,
                        onGroupSelected = vm::groupSelected,
                        onBackupSelected = if (vm.hasBackup) ({ ids ->
                            if (pendingBackup == null && ids.isNotEmpty()) {
                                pendingBackup = ArrayList(ids)
                                try {
                                    saveSelection.launch("圈点阅读-所选${ids.size}份.zip")
                                } catch (_: android.content.ActivityNotFoundException) {
                                    pendingBackup = null
                                    vm.showNotice("找不到可以保存备份的文件管理器。")
                                }
                            }
                        }) else null,
                        batchBusy = busy || pendingBackup != null,
                        batchCompleted = completed,
                        onOpenNote = { docId, markId ->
                            navController.navigate(Routes.reader(docId, markId))
                        },
                        onMyNotes = { navController.navigate(Routes.MY_NOTES) },
                    )
                }

                composable(Routes.LAN_IMPORT) {
                    LanImportScreen(
                        onBack = { navController.popBackStack() },
                        onShelf = {
                            navController.navigate(Routes.SHELF) {
                                popUpTo(Routes.LAN_IMPORT) { inclusive = true }
                                launchSingleTop = true
                            }
                        },
                    )
                }
                composable(
                    route = Routes.READER_PATTERN,
                    arguments = listOf(
                        navArgument("docId") { type = NavType.StringType },
                        navArgument("markId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                        navArgument("offset") { type = NavType.IntType; defaultValue = -1 },
                        navArgument("end") { type = NavType.IntType; defaultValue = -1 },
                    ),
                ) { entry ->
                    val docId = entry.arguments?.getString("docId").orEmpty()
                    var pendingMark by rememberSaveable { mutableStateOf(entry.arguments?.getString("markId")) }
                    var pendingOffset by rememberSaveable { mutableStateOf(entry.arguments?.getInt("offset", -1) ?: -1) }
                    val focusEnd = entry.arguments?.getInt("end", -1) ?: -1
                    var started by remember { mutableStateOf(false) }
                    LaunchedEffect(entry) {
                        vm.open(docId)
                        started = true
                    }
                    val doc by vm.doc.collectAsStateWithLifecycle()
                    val marks by vm.marks.collectAsStateWithLifecycle()
                    val settings by vm.settings.collectAsStateWithLifecycle()
                    val loading by vm.docLoading.collectAsStateWithLifecycle()

                    val current = doc?.takeIf { started && it.id == docId }
                    val context = LocalContext.current
                    val engine = current?.takeIf { it.kind.hasNativePageReader }?.let { LocalReader.intent(context, it) }
                    if (engine != null) {
                        LaunchedEffect(entry, current.originalPath) {
                            val markId = pendingMark
                            val anchor = markId?.let { vm.annotationLocation(docId, it) }
                            if (markId == null || anchor?.jumps == true) {
                                if (anchor != null) LocalReader.setStartingAnchor(engine, anchor)
                                else LocalReader.setSearchLocation(engine, current, pendingOffset)
                                LocalReader.applyAppearance(engine, settings)
                                context.startActivity(engine)
                            } else {
                                vm.reportMissingSource()
                            }
                            navController.popBackStack()
                        }
                    } else {
                        LaunchedEffect(entry, current?.id) {
                            if (current != null) {
                                val nativeAnchor = pendingMark?.let { vm.annotationLocation(docId, it) }
                                if (nativeAnchor != null) {
                                    vm.reportMissingSource()
                                    navController.popBackStack()
                                } else {
                                    vm.recordReading(docId)
                                }
                            }
                        }
                        if (current?.kind?.hasNativePageReader == true && !loading) {
                            Column(Modifier.fillMaxSize()) {
                                app.quandian.ui.components.PaperTopBar(
                                    title = current.title,
                                    onBack = { navController.popBackStack() },
                                )
                                app.quandian.ui.components.EmptyState(
                                    title = "原件不可用",
                                    body = "批注仍可在书架的「我的批注」中查看。重新打开原文件后可以继续核对。",
                                    modifier = Modifier.padding(top = 28.dp),
                                )
                            }
                        } else ReaderScreen(
                            entryMode = entry.savedStateHandle.get<String>(READER_ENTRY_MODE)?.let { value ->
                                ReaderEntryMode.entries.find { it.name == value }
                            },
                            returnLabel = when (navController.previousBackStackEntry?.destination?.route) {
                                Routes.FEED -> "返回稿件流"
                                Routes.SHELF -> "返回书架"
                                else -> "返回"
                            },
                            doc = current,
                            marks = marks,
                            settings = settings,
                            loading = !started || loading,
                            onBack = { navController.popBackStack() },
                            onInk = vm::ink,
                            onSaveReview = vm::saveReview,
                            onNote = vm::note,
                            onErase = { id -> vm.erase(id) },
                            onOpenDossier = { navController.navigate(Routes.dossier(docId)) },
                            onProgress = { offset -> vm.progress(docId, offset) },
                            onChangeSettings = vm::save,
                            focusMarkId = pendingMark,
                            focusOffset = pendingOffset,
                            focusEnd = focusEnd,
                            onFocusConsumed = {
                                pendingMark = null
                                pendingOffset = -1
                            },
                        )
                    }
                }

                composable(Routes.MY_NOTES) {
                    val notes by vm.readingNotes.collectAsStateWithLifecycle()
                    ReadingNotesScreen(
                        entries = notes,
                        onOpen = { mark ->
                            navController.navigate(Routes.reader(mark.docId, mark.id))
                        },
                        onExport = { navController.navigate(Routes.dossier(null)) },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(Routes.SEARCH) { entry ->
                    val hits by vm.hits.collectAsStateWithLifecycle()
                    val searching by vm.searching.collectAsStateWithLifecycle()
                    SearchScreen(
                        hits = hits,
                        loading = searching,
                        initialQuery = entry.savedStateHandle.get<String>(SEARCH_INITIAL_QUERY).orEmpty(),
                        onQuery = { vm.search(it) },
                        onOpen = { hit: Hit ->
                            navController.navigate(Routes.reader(hit.docId, hit.markId, hit.charOffset, hit.charEnd))
                        },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(
                    route = Routes.DOSSIER_PATTERN,
                    arguments = listOf(
                        navArgument("docId") {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) { entry ->
                    val docId = entry.arguments?.getString("docId")
                    val notes by vm.readingNotes.collectAsStateWithLifecycle()
                    val shelf by vm.shelf.collectAsStateWithLifecycle()
                    val save = rememberDocumentSave(vm::showNotice)
                    val entries = remember(notes, docId) {
                        notes.orEmpty().asReversed().filter { docId == null || it.mark.docId == docId }
                            .mapIndexed { i, note -> note.copy(no = i + 1) }
                    }
                    val docTitle = shelf.find { it.id == docId }?.let { it.title.ifBlank { it.name } }
                    val title = if (docId == null) "全部批注" else docTitle ?: "本篇批注"

                    DossierScreen(
                        fromFeed = entry.savedStateHandle.get<Boolean>(DOSSIER_FILTER_NOTES) == true,
                        entries = entries,
                        title = title,
                        loading = notes == null,
                        onCopy = { vm.copyMarkdown(docId) },
                        onShare = { vm.shareHtml(docId) },
                        onSave = { format ->
                            val name = app.quandian.core.reading.MaterialWriter.fileNameFor(title, format)
                            save.launch(format, name) { vm.dossierText(docId, format) }
                        },
                        onErase = vm::erase,
                        onJump = { mark -> navController.navigate(Routes.reader(mark.docId, mark.id)) },
                        onBack = { navController.popBackStack() },
                    )
                }

                composable(Routes.SETTINGS) {
                    val settings by vm.settings.collectAsStateWithLifecycle()
                    val busy by vm.backupBusy.collectAsStateWithLifecycle()
                    var restoreSource by rememberSaveable { mutableStateOf<Uri?>(null) }
                    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
                        uri?.let { vm.transferBackup(it, restore = false) }
                    }
                    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                        restoreSource = uri
                    }
                    SettingsScreen(
                        settings = settings,
                        onBack = { navController.popBackStack() },
                        onChange = vm::save,
                        onExportBackup = if (vm.hasBackup) ({ save.launch("圈点阅读备份.zip") }) else null,
                        onRestoreBackup = if (vm.hasBackup) ({ restore.launch(arrayOf("application/zip", "application/octet-stream")) }) else null,
                        backupBusy = busy,
                    )
                    restoreSource?.let { uri ->
                        AlertDialog(
                            onDismissRequest = { restoreSource = null },
                            containerColor = paper.raised,
                            titleContentColor = paper.ink,
                            textContentColor = paper.ink,
                            title = { Text("合并恢复资料") },
                            text = { Text("添加备份中的文件、批注和阅读进度，保留现有书架。整库备份还会恢复应用设置。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    restoreSource = null
                                    vm.transferBackup(uri, restore = true)
                                }) { Text("核对并恢复") }
                            },
                            dismissButton = {
                                TextButton(onClick = { restoreSource = null }) { Text("取消") }
                            },
                        )
                    }
                }
            }

            // 一次性提示：导入结果、复制成功、写盘失败……
            // ViewModel 一直在发，之前没有任何界面消费它，所以用户什么都看不到。
            val notice by vm.notice.collectAsStateWithLifecycle()
            val visible = remember(notice) { notice != null }
            LaunchedEffect(notice) {
                if (notice != null) {
                    delay(2_600)
                    vm.dismissNotice()
                }
            }
            if (visible && notice != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 24.dp, vertical = 28.dp)
                        .widthIn(max = 520.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(paper.ink)
                        .padding(horizontal = 16.dp, vertical = 11.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    Text(
                        text = notice.orEmpty(),
                        color = paper.paper,
                        fontSize = ScaledType.micro.sp,
                        lineHeight = (ScaledType.micro * 1.55f).sp,
                        fontFamily = Fonts.ui,
                        fontWeight = FontWeight.Normal,
                    )
                }
            }
        }
    }
}
