package app.quandian.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.model.Mark
import app.quandian.core.model.ReviewChange
import app.quandian.core.model.ReviewScope
import app.quandian.core.reading.ArticleStructure
import app.quandian.core.model.Pen
import app.quandian.ui.annotations.AnnotationsView
import app.quandian.ui.components.InkBar
import app.quandian.ui.components.MarginColumn
import app.quandian.ui.components.MarginComposer
import app.quandian.ui.components.MarginItem
import app.quandian.ui.components.Rule
import app.quandian.ui.components.SkeletonLines
import app.quandian.ui.components.TextAction
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ReaderMode
import app.quandian.ui.ports.UiSettings
import app.quandian.ui.reading.ExportSheet
import app.quandian.ui.reading.HandoffSheet
import app.quandian.ui.reading.materialOf
import app.quandian.ui.reading.rememberMaterialActions
import app.quandian.ui.theme.Fonts
import app.quandian.ui.theme.LocalPaper
import app.quandian.ui.theme.ScaledType
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private val MarginWidth = 240.dp
private val Gutter = 56.dp
private val WideBreakpoint = 600.dp
private val AnchorBreathingRoom = 8.dp

private data class NoteDraft(
    val quote: String,
    val text: String = "",
    val mark: Mark? = null,
    val selection: DocSelection? = null,
    val pen: Pen = mark?.pen ?: Pen.JU,
)

private data class InkRequest(
    val selection: DocSelection,
    val pen: Pen,
    val note: String,
    val previous: Mark?,
)

/** Explicit actions on a feed item override the saved mode for this visit. */
enum class ReaderEntryMode { REVIEW, NOVEL }

/** The reader shares its notes and history across phone and wide layouts. */
@Composable
fun ReaderScreen(
    doc: ReaderDoc?,
    marks: List<Mark>,
    settings: UiSettings,
    loading: Boolean,
    onBack: () -> Unit,
    onInk: (Pen, Int, Int, String) -> Unit,
    onNote: (String, String, Pen) -> Unit,
    onErase: (String) -> Unit,
    onOpenDossier: () -> Unit,
    modifier: Modifier = Modifier,
    onProgress: ((Int) -> Unit)? = null,
    onChangeSettings: (UiSettings) -> Unit = {},
    focusMarkId: String? = null,
    focusOffset: Int = -1,
    focusEnd: Int = -1,
    onFocusConsumed: () -> Unit = {},
    onSaveReview: (suspend (String, ReviewChange) -> Unit)? = null,
    onBackToShelf: () -> Unit = onBack,
    entryMode: ReaderEntryMode? = null,
    returnLabel: String = "返回书架",
) {
    val paper = LocalPaper.current
    when {
        loading -> SkeletonLines(10, modifier.fillMaxSize().background(paper.paper).padding(24.dp))
        doc == null -> Column(modifier.fillMaxSize().background(paper.paper).padding(24.dp)) {
            TextAction(returnLabel, onBack)
        }
        else -> key(doc.id) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val preferences = remember { context.getSharedPreferences("reader_modes", android.content.Context.MODE_PRIVATE) }
            var novel by rememberSaveable {
                val startInNovel = when (entryMode) {
                    ReaderEntryMode.NOVEL -> true
                    ReaderEntryMode.REVIEW -> false
                    null -> preferences.getBoolean(doc.id, doc.kind == app.quandian.core.model.DocKind.EPUB)
                }
                mutableStateOf(focusMarkId == null && focusOffset < 0 && doc.plainText.isNotBlank() && startInNovel)
            }
            var handoffOffset by rememberSaveable { mutableStateOf<Int?>(null) }
            fun switchMode(toNovel: Boolean, at: Int) {
                handoffOffset = at.coerceIn(0, doc.plainText.length)
                preferences.edit().putBoolean(doc.id, toNovel).apply()
                novel = toNovel
                onProgress?.invoke(at)
            }
            if (novel) NovelReaderScreen(
                doc = doc,
                initialOffset = handoffOffset ?: doc.progress,
                onProgress = { offset -> onProgress?.invoke(offset) },
                onBackToShelf = onBackToShelf,
                returnLabel = returnLabel,
                onReturnToReview = { switchMode(false, it) },
            ) else ReaderDocument(
                doc = handoffOffset?.let { doc.copy(progress = it) } ?: doc,
                onReadNovel = { switchMode(true, it) },
                startInProse = entryMode != null,
                marks = marks,
                settings = settings,
                onBack = onBack,
                onInk = onInk,
                onNote = onNote,
                onErase = onErase,
                onOpenDossier = onOpenDossier,
                modifier = modifier,
                onProgress = onProgress,
                onChangeSettings = onChangeSettings,
                focusMarkId = focusMarkId,
                focusOffset = focusOffset,
                focusEnd = focusEnd,
                onFocusConsumed = onFocusConsumed,
                onSaveReview = onSaveReview,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderDocument(
    doc: ReaderDoc,
    onReadNovel: (Int) -> Unit,
    startInProse: Boolean,
    marks: List<Mark>,
    settings: UiSettings,
    onBack: () -> Unit,
    onInk: (Pen, Int, Int, String) -> Unit,
    onNote: (String, String, Pen) -> Unit,
    onErase: (String) -> Unit,
    onOpenDossier: () -> Unit,
    modifier: Modifier,
    onProgress: ((Int) -> Unit)?,
    onChangeSettings: (UiSettings) -> Unit,
    focusMarkId: String?,
    focusOffset: Int,
    focusEnd: Int,
    onFocusConsumed: () -> Unit,
    onSaveReview: (suspend (String, ReviewChange) -> Unit)?,
) {
    val paper = LocalPaper.current
    val anchorInset = with(LocalDensity.current) { AnchorBreathingRoom.toPx() }
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val reduceMotion = rememberReducedMotion()
    val prose = rememberSaveable(saver = ProseState.Saver) { ProseState() }
    val scroll = rememberScrollState()
    fun openNovel() {
        val offset = prose.charAtScrollHeight(scroll.value + anchorInset) ?: doc.progress
        onReadNovel(offset)
    }
    val outlineScroll = androidx.compose.foundation.lazy.rememberLazyListState()
    val structure = remember(doc.blocks, doc.kind) { ArticleStructure.extract(doc.blocks, doc.kind) }
    val jobs = rememberCoroutineScope()
    var review by rememberSaveable { mutableStateOf<ReviewDraft?>(null) }
    var writing by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var findQuery by rememberSaveable { mutableStateOf("") }
    var findIndex by rememberSaveable { mutableStateOf(-1) }
    val findHits = rememberFindHits(doc.plainText, findQuery)

    var sheet by rememberSaveable { mutableStateOf<ReaderSheet?>(null) }
    var showingNotes by rememberSaveable { mutableStateOf(false) }
    var modeOverride by rememberSaveable { mutableStateOf(if (startInProse) ReaderMode.STATIC else null) }
    val mode = if (doc.canRenderRaw) modeOverride ?: settings.readerMode else ReaderMode.STATIC
    val showingProse = !showingNotes && mode == ReaderMode.STATIC
    var editor by remember { mutableStateOf<NoteDraft?>(null) }
    var expandedNotes by remember { mutableStateOf<Set<String>>(emptySet()) }
    var eraseId by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    val inked = remember(doc.plainText, marks) { resolveMarks(marks, doc.plainText) }
    val latestInk by rememberUpdatedState(inked)
    val material = remember(doc, marks) { materialOf(doc, marks) }
    val actions = rememberMaterialActions(material, onNotice = { notice = it })
    val outlineSave = app.quandian.ui.reading.rememberDocumentSave { notice = it }

    fun markAt(selection: DocSelection): Mark? {
        val anchor = AnchorResolver.makeAnchor(doc.plainText, selection.start, selection.end)
        return marks.firstOrNull { it.reviewScope == null && it.format == null && it.anchor.quote == anchor.quote && it.anchor.ordinal == anchor.ordinal }
    }

    var request by remember { mutableStateOf<InkRequest?>(null) }
    var pending by remember { mutableStateOf<PendingInk?>(null) }
    fun saveInk(selection: DocSelection, pen: Pen, note: String) {
        if (!reduceMotion) request = InkRequest(selection, pen, note, markAt(selection))
        onInk(pen, selection.start, selection.end, note)
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        prose.clear()
    }

    LaunchedEffect(request) {
        val expected = request ?: return@LaunchedEffect
        val anchor = AnchorResolver.makeAnchor(doc.plainText, expected.selection.start, expected.selection.end)
        val hit = withTimeoutOrNull(2_000) {
            snapshotFlow {
                latestInk.firstOrNull { ink ->
                    ink.mark != expected.previous && ink.pen == expected.pen &&
                        ink.mark.anchor.quote == anchor.quote && ink.mark.anchor.ordinal == anchor.ordinal &&
                        (expected.note.isBlank() || ink.mark.note == expected.note)
                }
            }.filterNotNull().first()
        }
        if (hit != null) {
            val span = hit.resolved
            if (span != null) pending = PendingInk(hit.id, hit.pen, span.start, span.end)
        }
        request = null
    }
    LaunchedEffect(pending) {
        if (pending == null) return@LaunchedEffect
        delay(240)
        pending = null
    }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        delay(2_600)
        notice = null
    }

    fun openNote(mark: Mark) {
        prose.clear()
        editor = NoteDraft(quote = mark.anchor.quote, text = mark.note, mark = mark)
    }

    fun writeNote(selection: DocSelection) {
        val saved = markAt(selection)
        if (saved != null) {
            openNote(saved)
        } else {
            prose.clear()
            editor = NoteDraft(
                quote = doc.plainText.substring(selection.start, selection.end).trim(),
                selection = selection,
            )
        }
    }

    fun closeEditor() {
        editor = null
        focus.clearFocus()
    }

    fun saveNote() {
        val draft = editor ?: return
        if (draft.mark == null && draft.text.isBlank()) return
        closeEditor()
        if (draft.mark != null) {
            onNote(draft.mark.id, draft.text, draft.pen)
        } else {
            draft.selection?.let { saveInk(it, draft.pen, draft.text) }
        }
    }

    var positionRestored by remember { mutableStateOf(false) }
    var jumpTarget by remember { mutableStateOf<Int?>(null) }
    var searchMatch by remember { mutableStateOf<DocSelection?>(null) }
    fun goTo(offset: Int, matchEnd: Int = -1) {
        sheet = null
        showingNotes = false
        if (mode != ReaderMode.STATIC) modeOverride = ReaderMode.STATIC
        prose.clear()
        searchMatch = matchEnd.takeIf { it > offset && it <= doc.plainText.length }
            ?.let { DocSelection(offset, it) }
        jumpTarget = offset
    }

    fun paragraphRange(offset: Int): DocSelection? {
        val para = structure.paragraphs.getOrNull(structure.paragraphAt(offset))
        if (para != null && offset in para.start until para.end) return DocSelection(para.start, para.end)
        val block = ProseState.indexIn(doc.blocks, offset)?.let(doc.blocks::get) ?: return null
        return DocSelection(block.startInDoc, block.endInDoc).takeUnless { it.collapsed }
    }

    fun startReview(scope: ReviewScope, range: DocSelection? = null, existing: Mark? = null, step: Int = -1) {
        val mark = existing ?: if (range != null) marks.firstOrNull { it.reviewScope == scope &&
            it.anchor.atChar == range.start && it.anchor.quote == doc.plainText.substring(range.start, range.end) } else null
        val end = range?.end ?: -1
        val last = if (end > 0) prose.indexOfBlock(end - 1) else null
        val layout = last?.let(prose::layoutOf)
        val cut = when {
            scope == ReviewScope.ENDING -> doc.plainText.length
            end < 0 -> doc.blocks.firstOrNull()?.takeIf { it.kind == app.quandian.core.model.BlockKind.HEADING }?.endInDoc ?: 0
            layout == null || last == null -> end
            else -> {
                val block = prose.blocks[last]
                val local = (end - block.startInDoc - 1).coerceIn(0, block.plain.lastIndex.coerceAtLeast(0))
                block.startInDoc + layout.getLineEnd(layout.getLineForOffset(local))
            }
        }
        sheet = null
        showingNotes = false
        modeOverride = ReaderMode.STATIC
        prose.clear()
        reviewError = null
        val id = if (scope == ReviewScope.PARAGRAPH && range != null)
            java.util.UUID.nameUUIDFromBytes("${doc.id}/paragraph/${range.start}/${range.end}".toByteArray())
        else java.util.UUID.randomUUID()
        val draft = ReviewDraft(scope, range?.start ?: -1, end, cut, id = id.toString(), step = step)
        review = if (mark == null) draft else draft.copy(id = mark.id, text = mark.note, editing = true)
    }

    fun openRecord(mark: Mark) {
        val scope = mark.reviewScope
        if (scope == null) openNote(mark) else {
            val span = inked.firstOrNull { it.id == mark.id }?.resolved
            startReview(scope, span?.let { DocSelection(it.start, it.end) }, mark)
        }
    }

    fun startStep(index: Int) {
        val para = structure.paragraphs.getOrNull(index) ?: return
        startReview(ReviewScope.PARAGRAPH, DocSelection(para.start, para.end), step = index)
    }

    fun closeReview() {
        review = null
        reviewError = null
        keyboard?.hide()
        focus.clearFocus()
    }

    fun commitReview(delta: Int = 0) {
        val draft = review ?: return
        val save = onSaveReview ?: return
        if (writing) return
        if (draft.text.isBlank()) {
            if (delta != 0 && !draft.editing) startStep(draft.step + delta)
            else reviewError = "请写下修改意见，或取消编辑。"
            return
        }
        writing = true
        jobs.launch {
            try {
                save(doc.id, draft.change())
                if (delta == 0) closeReview() else startStep(draft.step + delta)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                reviewError = "意见未保存，可以重试。"
            } finally {
                writing = false
            }
        }
    }

    fun openFindHit(index: Int, hit: FindHit) {
        findIndex = index
        focus.clearFocus()
        goTo(hit.offset, hit.end)
    }

    fun moveFindHit(delta: Int) {
        val results = findHits.orEmpty().take(MAX_FIND_HITS)
        if (findIndex !in results.indices) return
        val target = (findIndex + delta + results.size) % results.size
        openFindHit(target, results[target])
    }

    LaunchedEffect(focusOffset, focusEnd) {
        if (focusOffset < 0) return@LaunchedEffect
        goTo(focusOffset, focusEnd)
        onFocusConsumed()
    }

    LaunchedEffect(focusMarkId) {
        val target = focusMarkId ?: return@LaunchedEffect
        val hit = withTimeoutOrNull(3_000) {
            snapshotFlow { latestInk.firstOrNull { it.id == target } }.filterNotNull().first()
        }
        val offset = hit?.resolved?.start
        if (hit?.mark?.reviewScope?.broad == true) openRecord(hit.mark)
        else if (offset != null) goTo(offset)
        else notice = "找不到这条批注的原文位置。"
        onFocusConsumed()
    }

    LaunchedEffect(showingProse, jumpTarget, anchorInset) {
        if (!showingProse || positionRestored && jumpTarget == null) return@LaunchedEffect
        val target = jumpTarget
        val offset = target ?: doc.progress.takeIf { it > 0 }
        if (offset != null) {
            // Wait for coordinates when entering from the notes list or original layout.
            val top = withTimeoutOrNull(3_000) {
                snapshotFlow {
                    prose.version
                    prose.yInScrollContent(offset)?.takeIf { scroll.maxValue != Int.MAX_VALUE }
                }.filterNotNull().first()
            }
            if (top != null) {
                val destination = (top - anchorInset).roundToInt().coerceAtLeast(0)
                scroll.scrollTo(destination)
                if (target != null) onProgress?.invoke(offset)
            } else if (target != null) {
                notice = "找不到这处原文位置。"
            }
        }
        positionRestored = true
        jumpTarget = null
    }

    LaunchedEffect(showingProse, positionRestored, anchorInset) {
        if (!showingProse || !positionRestored || onProgress == null) return@LaunchedEffect
        snapshotFlow { scroll.value.takeUnless { scroll.isScrollInProgress || jumpTarget != null || editor != null || review != null } }
            .filterNotNull()
            .drop(1)
            .collect { scrollY ->
                prose.charAtScrollHeight(scrollY + anchorInset)?.let(onProgress)
            }
    }

    fun back() {
        when {
            sheet != null -> sheet = null
            review != null -> if (!writing) closeReview()
            editor != null -> closeEditor()
            showingNotes -> showingNotes = false
            prose.hasSelection -> prose.clear()
            else -> onBack()
        }
    }

    BackHandler(
        enabled = sheet != null || editor != null || review != null || showingNotes || prose.hasSelection,
        onBack = { back() },
    )

    BoxWithConstraints(modifier.fillMaxSize().background(paper.paper).imePadding()) {
        val draft = editor
        val shortEditor = draft != null && maxHeight < 260.dp
        val editorMaxHeight = if (shortEditor) maxHeight else maxHeight * 0.62f
        val showDock = draft == null && review == null && !(showingProse && prose.hasSelection)
        val canRevise = showingProse && onSaveReview != null
        val canReadNovel = showingProse && doc.plainText.isNotBlank()
        var dockHeight by remember { mutableStateOf(0.dp) }
        val dockInset = if (showDock) dockHeight else 0.dp
        val density = LocalDensity.current
        Column(Modifier.fillMaxSize()) {
            if (!shortEditor) ReaderHead(
                title = if (showingNotes) "只看批注" else doc.title.ifBlank { doc.name },
                onBack = { back() },
                onMore = if (draft == null && review == null && !showingNotes) {
                    {
                        prose.clear()
                        sheet = ReaderSheet.MORE
                    }
                } else null,
            )

            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                when {
                    showingNotes -> AnnotationsView(
                        material = material,
                        inked = inked,
                        bottomInset = dockInset,
                        onJump = { goTo(it) },
                        onBackToReading = { showingNotes = false },
                        onEdit = { id -> marks.firstOrNull { it.id == id }?.let(::openRecord) },
                        modifier = Modifier.fillMaxSize(),
                    )
                    mode != ReaderMode.STATIC -> RawPreview(doc = doc, mode = mode,
                        modifier = Modifier.fillMaxSize().padding(bottom = dockInset))
                    else -> {
                        val selection = prose.selection
                        DocumentBody(
                            doc = doc,
                            settings = settings,
                            marks = inked,
                            state = prose,
                            dockInset = dockInset,
                            scroll = scroll,
                            pending = pending,
                            selection = selection ?: draft?.selection ?: review?.takeIf { it.start >= 0 }?.let { DocSelection(it.start, it.end) },
                            review = review,
                            editorSlot = { current, viewport ->
                                key(current.id) {
                                    ReviewEditor(current, if (current.start >= 0) doc.plainText.substring(current.start, current.end)
                                        else marks.firstOrNull { it.id == current.id }?.anchor?.quote.orEmpty(),
                                        structure.paragraphs.size, writing, reviewError, prose, scroll, viewport,
                                        onText = { text -> review = review?.copy(text = text); reviewError = null },
                                        onSave = { commitReview() }, onCancel = ::closeReview, onStep = ::commitReview,
                                        onErase = if (current.editing) ({ eraseId = current.id }) else null)
                                }
                            },
                            searchMatch = searchMatch,
                            expandedNotes = expandedNotes,
                            onToggleNote = { id ->
                                expandedNotes = if (id in expandedNotes) expandedNotes - id else expandedNotes + id
                            },
                            onToggleBlockNotes = { ids ->
                                expandedNotes = if (ids.any { it in expandedNotes }) expandedNotes - ids.toSet()
                                else expandedNotes + ids
                            },
                            onOpenNote = { id -> if (review == null) marks.firstOrNull { it.id == id }?.let(::openRecord) },
                            onErase = { eraseId = it },
                            onJump = { goTo(it) },
                        )
                    }
                }
                if (showDock) ReaderDock(
                    actionCount = if (showingNotes) 3 else 3 + (if (canRevise) 1 else 0) + (if (canReadNovel) 1 else 0),
                    modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged {
                        dockHeight = with(density) { it.height.toDp() }
                    },
                ) {
                    if (showingNotes) {
                        DockTool("导出", ReaderDockIcon.EXPORT) { sheet = ReaderSheet.EXPORT }
                        DockTool("圈点本", ReaderDockIcon.NOTEBOOK, onClick = onOpenDossier)
                        DockTool("交给 AI", ReaderDockIcon.HANDOFF, accent = true) { sheet = ReaderSheet.HANDOFF }
                    } else {
                        if (canRevise) DockTool("批改", ReaderDockIcon.REVISE, accent = true) { sheet = ReaderSheet.REVIEW }
                        if (canReadNovel) DockTool("小说模式", ReaderDockIcon.NOVEL) { openNovel() }
                        DockTool("目录", ReaderDockIcon.CONTENTS) { sheet = ReaderSheet.TOC }
                        DockTool("查找", ReaderDockIcon.SEARCH) { sheet = ReaderSheet.FIND }
                        DockTool("批注 ${material.annotations.size}", ReaderDockIcon.ANNOTATIONS) { showingNotes = true }
                    }
                }
            }

            if (draft == null && review == null && sheet == null && showingProse && searchMatch != null && findIndex >= 0) {
                Rule()
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                    TextAction("上一处", { moveFindHit(-1) })
                    TextAction("下一处", { moveFindHit(1) })
                    TextAction("结束查找", {
                        findIndex = -1
                        searchMatch = null
                    })
                }
            }
            if (draft != null) {
                Column(
                    Modifier.fillMaxWidth().heightIn(max = editorMaxHeight)
                        .background(paper.raised).verticalScroll(rememberScrollState()),
                ) {
                    Rule()
                    MarginComposer(
                        pen = draft.pen,
                        quote = draft.quote,
                        value = draft.text,
                        onValueChange = { text -> editor = editor?.copy(text = text) },
                        onCommit = { saveNote() },
                        onCancel = { closeEditor() },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        saveEnabled = draft.mark != null || draft.text.isNotBlank(),
                        onPenChange = { pen -> editor = editor?.copy(pen = pen) },
                        onErase = draft.mark?.let { mark -> { eraseId = mark.id } },
                    )
                }
            } else if (review == null && showingProse && prose.selection != null) {
                val selection = checkNotNull(prose.selection)
                Rule()
                InkBar(
                    onPen = { saveInk(selection, it, "") },
                    onWrite = { writeNote(selection) },
                    charCount = doc.plainText.codePointCount(selection.start, selection.end),
                    selectionText = doc.plainText.substring(selection.start, minOf(selection.end, selection.start + 56)),
                    onAdjust = { start, forward -> prose.nudge(doc.plainText, start, forward) },
                    onRevise = onSaveReview?.let { {
                        val scope = if (paragraphRange(selection.start) == selection) ReviewScope.PARAGRAPH else ReviewScope.SELECTION
                        startReview(scope, selection)
                    } },
                    onParagraph = {
                        val first = paragraphRange(selection.start)
                        val last = paragraphRange(selection.end - 1)
                        if (first != null && last != null) prose.select(first.start, last.end)
                    },
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(6.dp),
                )
            }
        }

        when (sheet) {
            ReaderSheet.MORE -> MoreSheet(
                settings = settings,
                onReadNovel = if (doc.plainText.isNotBlank()) ::openNovel else null,
                showLayout = doc.canRenderRaw,
                mode = mode,
                onChangeSettings = onChangeSettings,
                onModeChange = {
                    modeOverride = it
                    prose.clear()
                },
                onDismiss = { sheet = null },
                onExport = { sheet = ReaderSheet.EXPORT },
                onHandoff = { sheet = ReaderSheet.HANDOFF },
            )
            ReaderSheet.TOC -> TocSheet(
                structure = structure,
                onJump = { goTo(it) },
                onCopy = { notice = app.quandian.data.exports.copyExportText(context, "全文目录", structure.outlineText()).message },
                onSave = { outlineSave.launch(app.quandian.core.reading.MaterialFormat.MARKDOWN,
                    app.quandian.core.reading.MaterialWriter.fileNameFor(doc.title + " · 目录", app.quandian.core.reading.MaterialFormat.MARKDOWN)) { structure.outlineText(markdown = true) } },
                onDismiss = { sheet = null },
                state = outlineScroll,
            )
            ReaderSheet.REVIEW -> ReviewTools(onScope = { startReview(it) }, onSteps = { startStep(0) },
                onOutline = { sheet = ReaderSheet.TOC }, hasParagraphs = structure.paragraphs.isNotEmpty(),
                onClose = { sheet = null })
            ReaderSheet.FIND -> FindSheet(
                query = findQuery,
                onQuery = {
                    findQuery = it.take(2_000)
                    findIndex = -1
                    searchMatch = null
                },
                hits = findHits,
                onJump = ::openFindHit,
                onDismiss = { sheet = null },
            )
            ReaderSheet.EXPORT -> ExportSheet(
                material = material,
                actions = actions,
                onDismiss = { sheet = null },
                onNotice = { notice = it },
            )
            ReaderSheet.HANDOFF -> HandoffSheet(
                material = material,
                actions = actions,
                onDismiss = { sheet = null },
                onNotice = { notice = it },
            )
            null -> Unit
        }
        notice?.let { message ->
            Text(
                text = message,
                color = paper.paper,
                fontSize = ScaledType.small.sp,
                fontFamily = Fonts.ui,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(paper.ink)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    eraseId?.let { id ->
        AlertDialog(
            onDismissRequest = { eraseId = null },
            title = { Text("擦掉这条批注？") },
            confirmButton = {
                TextButton(onClick = {
                    eraseId = null
                    if (editor?.mark?.id == id) closeEditor()
                    if (review?.id == id) closeReview()
                    expandedNotes = expandedNotes - id
                    onErase(id)
                }) { Text("擦掉") }
            },
            dismissButton = { TextButton(onClick = { eraseId = null }) { Text("取消") } },
        )
    }
}

/** A single scroll origin ties together selected text, the sidebar and saved reading locations. */
@Composable
private fun DocumentBody(
    doc: ReaderDoc,
    settings: UiSettings,
    marks: List<InkedMark>,
    state: ProseState,
    scroll: ScrollState,
    dockInset: Dp,
    review: ReviewDraft?,
    editorSlot: @Composable (ReviewDraft, Int) -> Unit,
    pending: PendingInk?,
    selection: DocSelection?,
    searchMatch: DocSelection?,
    expandedNotes: Set<String>,
    onToggleNote: (String) -> Unit,
    onToggleBlockNotes: (List<String>) -> Unit,
    onOpenNote: (String) -> Unit,
    onErase: (String) -> Unit,
    onJump: (Int) -> Unit,
) {
    val paper = LocalPaper.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= WideBreakpoint
        val viewport = constraints.maxHeight
        val split = remember(doc.blocks, review?.cut) { review?.let { ReviewLayout.at(doc.blocks, it.cut) } }
        val content: (@Composable () -> Unit)? = if (review == null) null else { { editorSlot(review, viewport) } }
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.fillMaxWidth().onGloballyPositioned { state.attachScrollContent(it) }) {
                val inner = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = dockInset + if (wide) 56.dp else 24.dp)
                Box(inner, contentAlignment = Alignment.TopCenter) {
                    if (wide) {
                        val marginItems = remember(marks, state.version) { marginItems(marks, state) }
                        Row(Modifier.fillMaxWidth().drawBehind {
                            val x = size.width - MarginWidth.toPx()
                            drawLine(paper.rule, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                        }) {
                            Box(Modifier.weight(1f).padding(start = 32.dp, end = 16.dp)) {
                                ProseView(
                                    blocks = split?.blocks ?: doc.blocks,
                                    splitAfter = split?.after,
                                    reviewEditor = content,
                                    plainText = doc.plainText,
                                    marks = marks,
                                    fontSize = settings.scaledFontSize,
                                    lineHeight = settings.scaledLineHeightSp,
                                    state = state,
                                    pending = pending,
                                    selection = selection,
                                    searchMatch = searchMatch,
                                    onOpenNote = onOpenNote,
                                    originalPath = doc.originalPath,
                                    modifier = Modifier.widthIn(max = settings.lineWidth.maxWidthDp.dp),
                                )
                            }
                            Spacer(Modifier.width(Gutter))
                            Column(Modifier.width(MarginWidth).padding(start = 20.dp, end = 16.dp)) {
                                MarginColumn(
                                    items = marginItems,
                                    width = MarginWidth - 36.dp,
                                    height = Dp.Infinity,
                                    onOpen = onOpenNote,
                                    onErase = onErase,
                                    onJump = onJump,
                                    newIds = pending?.let { setOf(it.markId) } ?: emptySet(),
                                )
                            }
                        }
                    } else {
                        ProseView(
                            blocks = split?.blocks ?: doc.blocks,
                            splitAfter = split?.after,
                            reviewEditor = content,
                            plainText = doc.plainText,
                            marks = marks,
                            fontSize = settings.scaledFontSize,
                            lineHeight = settings.scaledLineHeightSp,
                            state = state,
                            pending = pending,
                            selection = selection,
                            searchMatch = searchMatch,
                            originalPath = doc.originalPath,
                            expandedNotes = expandedNotes,
                            onToggleNote = onToggleNote,
                            onToggleBlockNotes = onToggleBlockNotes,
                            onOpenNote = onOpenNote,
                            modifier = Modifier
                                .padding(horizontal = 22.dp)
                                .widthIn(max = settings.lineWidth.maxWidthDp.dp),
                        )
                    }
                }
            }
        }
        if (state.hasSelection && review == null) SelectionHandles(state, scroll, Modifier.matchParentSize())
    }
}

private fun marginItems(inked: List<InkedMark>, prose: ProseState): List<MarginItem> =
    inked.filterNot { it.mark.reviewScope?.broad == true }.map { ink ->
        val mark = ink.mark
        MarginItem(
            mark = mark,
            anchorY = ink.resolved?.let { prose.yInContent(it.start) },
            pen = mark.pen,
            quote = mark.anchor.quote,
            note = mark.note,
            dangling = ink.resolved == null,
            anchorOffset = ink.resolved?.start,
        )
    }
