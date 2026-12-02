package app.quandian.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.search.Hit
import app.quandian.data.model.ImportChoice
import app.quandian.data.model.ImportConflict
import app.quandian.data.exports.ExportCopyResult
import app.quandian.core.reading.MaterialFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import app.quandian.ui.ports.DossierEntry
import app.quandian.ui.ports.QuandianDeps
import app.quandian.ui.ports.ReaderDoc
import app.quandian.ui.ports.ShelfDoc
import app.quandian.ui.ports.UiSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 界面状态。
 *
 * 一个类，一个依赖集合，没有 Hilt。整个 App 只有五块屏幕，共享同一份
 * `QuandianDeps`；拆成五个 ViewModel 只会多出五个 Factory 和五份重复的
 * 「失败怎么办」。
 *
 * 单向数据流：界面发意图（方法），状态从这里出（StateFlow）。
 * 所有写操作立刻反映到 Flow，所以落笔后不需要手动刷新。
 */
class QuandianViewModel(private val deps: QuandianDeps) : ViewModel() {

    // 书架 ───────────────────────────────────────────────
    private val _shelf = MutableStateFlow<List<ShelfDoc>>(emptyList())
    val shelf = _shelf.asStateFlow()

    private val _shelfLoading = MutableStateFlow(true)
    val shelfLoading: StateFlow<Boolean> = _shelfLoading.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)

    /** 一次性的提示：导入失败、复制成功之类。界面消费完置空。 */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    init {
        // Only actual repository emissions can confirm that the library is empty.
        viewModelScope.launch {
            deps.shelf.shelf.collect { documents ->
                _shelf.value = documents
                _shelfLoading.value = false
            }
        }
    }

    fun dismissNotice() {
        _notice.value = null
    }

    suspend fun annotationLocation(docId: String, markId: String) =
        deps.reader.annotationLocation(docId, markId)

    fun deleteDoc(id: String) = deleteSelected(setOf(id))

    fun groupSelected(ids: Set<String>, group: String) {
        if (ids.isEmpty()) return
        val name = group.trim()
        libraryAction(fromShelf = true, failure = "分组未完成，请重试。") {
            val count = deps.shelf.groupSelected(ids, name)
            when {
                count == 0 -> "所选文件已无需调整。"
                name.isEmpty() -> "已将 ${count} 份文件移出分组"
                else -> "已将 ${count} 份文件移入「${name}」"
            }
        }
    }

    fun deleteSelected(ids: Set<String>) {
        if (ids.isEmpty()) return
        libraryAction(fromShelf = true, failure = "删除未完成，请返回书架核对后重试。") {
            val removed = deps.shelf.removeSelected(ids)
            if (removed == 0) "所选文件已不在书架中。" else "已删除 ${removed} 份文件"
        }
    }

    // 设置 ───────────────────────────────────────────────
    val settings: StateFlow<UiSettings> = deps.settings.settings
        .stateIn(viewModelScope, SharingStarted.Eagerly, UiSettings())

    fun save(next: UiSettings) {
        viewModelScope.launch { deps.settings.save(next) }
    }

    // 阅读 ───────────────────────────────────────────────
    private val openDocId = MutableStateFlow<String?>(null)

    private val _doc = MutableStateFlow<ReaderDoc?>(null)
    val doc: StateFlow<ReaderDoc?> = _doc.asStateFlow()

    private val _docLoading = MutableStateFlow(false)
    val docLoading: StateFlow<Boolean> = _docLoading.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val marks: StateFlow<List<Mark>> = openDocId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else deps.reader.marks(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var opening: Job? = null

    fun open(id: String) {
        opening?.cancel()
        openDocId.value = id
        _doc.value = null
        _docLoading.value = true
        opening = viewModelScope.launch {
            try {
                _doc.value = deps.reader.doc(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _doc.value = null
            }
            _docLoading.value = false
            if (_doc.value == null) _notice.value = "这份文件打不开了，可能已经被删掉。"
        }
    }

    fun recordReading(id: String) {
        viewModelScope.launch { runCatching { deps.reader.recordReading(id) } }
    }

    fun reportMissingSource() {
        _notice.value = "这处批注的原位置无法打开。摘录和笔记仍在。"
    }

    /**
     * 落一笔墨。
     *
     * 界面给的是**全文偏移**，锚点由 `ReaderPort` 里的实现用
     * `AnchorResolver.makeAnchor` 现算——锚点必须从正文算出来，这条规矩不能靠调用方自觉。
     */
    fun ink(pen: Pen, start: Int, end: Int, note: String = "") {
        val d = _doc.value ?: return
        viewModelScope.launch {
            runCatching { deps.reader.ink(d.id, pen, d.plainText, start, end, note) }
                .onFailure { _notice.value = "这条墨没落下去：${it.message ?: "未知原因"}" }
        }
    }

    suspend fun saveReview(docId: String, change: app.quandian.core.model.ReviewChange) {
        val doc = checkNotNull(_doc.value?.takeIf { it.id == docId })
        deps.reader.saveReview(doc.id, doc.plainText, change)
    }

    fun note(markId: String, text: String, pen: Pen) {
        viewModelScope.launch {
            runCatching { deps.reader.note(markId, text, pen) }
                .onFailure { _notice.value = "批注没存上：${it.message ?: "未知原因"}" }
        }
    }

    fun erase(markId: String) {
        viewModelScope.launch {
            runCatching { deps.reader.erase(markId) }
                .onFailure { _notice.value = "未能擦掉这条批注，请重试" }
        }
    }

    fun progress(docId: String, charOffset: Int) {
        if (openDocId.value != docId) return
        viewModelScope.launch { runCatching { deps.reader.progress(docId, charOffset) } }
    }

    // 检索 ───────────────────────────────────────────────
    private val _hits = MutableStateFlow<List<Hit>>(emptyList())
    val hits: StateFlow<List<Hit>> = _hits.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private var searchJob: Job? = null

    fun search(query: String) {
        searchJob?.cancel()
        _hits.value = emptyList()
        _searching.value = query.isNotBlank()
        searchJob = if (query.isBlank()) null else viewModelScope.launch {
            val results = try {
                deps.search.search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            _hits.value = results
            _searching.value = false
        }
    }

    // 圈点本 ─────────────────────────────────────────────
    val readingNotes: StateFlow<List<DossierEntry>?> = deps.dossier.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun dossierText(docId: String?, format: MaterialFormat): String? =
        deps.exports.fileText(docId, format)

    fun showNotice(message: String) { _notice.value = message }

    fun copyMarkdown(docId: String?) {
        viewModelScope.launch {
            val result = try {
                deps.exports.copyMarkdown(docId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ExportCopyResult.FAILED
            }
            _notice.value = result.message
        }
    }

    fun shareHtml(docId: String?) {
        viewModelScope.launch {
            val ok = runCatching { deps.exports.shareHtml(docId) }.getOrDefault(false)
            if (!ok) _notice.value = "没能生成分享文件。检查一下本机存储还够不够。"
        }
    }

    private val _backupBusy = MutableStateFlow(false)
    val backupBusy = _backupBusy.asStateFlow()
    private val _shelfBatchCompleted = MutableStateFlow(0)
    val shelfBatchCompleted = _shelfBatchCompleted.asStateFlow()
    val hasBackup = deps.backup != null

    fun transferBackup(uri: android.net.Uri, restore: Boolean) {
        val backup = deps.backup ?: return
        libraryAction(fromShelf = false, failure = "未能完成备份操作，请检查文件权限、内容和设备空间") {
            if (restore) backup.restore(uri) else backup.export(uri)
        }
    }

    fun backupSelected(uri: android.net.Uri, ids: Set<String>) {
        val backup = deps.backup ?: return
        if (ids.isEmpty()) return
        libraryAction(fromShelf = true, failure = "备份未完成，请检查目标位置和剩余空间后重试。") {
            backup.exportSelected(uri, ids)
        }
    }

    private fun libraryAction(fromShelf: Boolean, failure: String, perform: suspend () -> String) {
        if (!_backupBusy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                _notice.value = perform()
                if (fromShelf) _shelfBatchCompleted.value++
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                _notice.value = e.message ?: failure
            } catch (e: Exception) {
                _notice.value = failure
            } finally {
                _backupBusy.value = false
            }
        }
    }

    private val importLock = Mutex()
    private var activeImport: Job? = null
    private val _importCount = MutableStateFlow(0)
    val importCount = _importCount.asStateFlow()

    fun cancelImport() {
        activeImport?.cancel()
    }
    private var importChoice: CompletableDeferred<ImportChoice>? = null
    private val _importConflict = MutableStateFlow<ImportConflict?>(null)
    val importConflict = _importConflict.asStateFlow()

    fun chooseImport(choice: ImportChoice) {
        importChoice?.complete(choice)
    }

    private suspend fun askAboutImport(conflict: ImportConflict): ImportChoice =
        withContext(Dispatchers.Main.immediate) {
            val response = CompletableDeferred<ImportChoice>()
            importChoice = response
            _importConflict.value = conflict
            try {
                response.await()
            } finally {
                _importConflict.value = null
                importChoice = null
            }
        }

    fun import(uris: List<android.net.Uri>, onOpened: (String) -> Unit = {}) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            importLock.withLock {
                activeImport = currentCoroutineContext()[Job]
                _importCount.value = uris.size
                try {
                    val result = deps.imports.importIncoming(uris, ::askAboutImport)
                    result.openedDocId?.let(onOpened)
                    _notice.value = listOfNotNull(
                        "导入 ${result.added} 份".takeIf { result.added > 0 },
                        "已在书架 ${result.existing} 份".takeIf { result.existing > 0 },
                        "取消 ${result.canceled} 份".takeIf { result.canceled > 0 },
                        result.problem,
                    ).joinToString(" · ").ifBlank { "没有导入文件" }
                } catch (e: CancellationException) {
                    _notice.value = "导入已取消，已导入的资料保留"
                    throw e
                } catch (e: Exception) {
                    _notice.value = "无法读取或保存文件"
                } finally {
                    _importCount.value = 0
                    activeImport = null
                }
            }
        }
    }

    companion object {
        /** 一个 Factory 够用：依赖在构造时确定。 */
        fun factory(deps: QuandianDeps): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    QuandianViewModel(deps) as T
            }
    }
}
