package app.quandian.ui.ports

import android.content.Context
import android.net.Uri
import app.quandian.data.backup.LibraryBackup
import app.quandian.data.model.ImportChoice
import app.quandian.data.model.ImportConflict
import app.quandian.core.model.Anchor
import app.quandian.core.model.DocKind
import app.quandian.core.model.Pen
import app.quandian.data.db.QuandianDb
import app.quandian.data.prefs.SettingsStore
import app.quandian.data.repo.DocumentRepository
import app.quandian.data.repo.ImportSummary
import app.quandian.data.repo.MarkRepository
import app.quandian.data.repo.SearchService
import app.quandian.data.exports.ReadingNoteSource
import app.quandian.data.exports.ExportService
import app.quandian.data.exports.ExportCopyResult
import app.quandian.data.exports.copyExportText
import app.quandian.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import app.quandian.data.prefs.LineWidth as DataLineWidth
import app.quandian.data.prefs.ReaderMode as DataReaderMode
import app.quandian.data.prefs.Settings as DataSettings

/**
 * 真数据层 → 界面口子。
 *
 * 这一层的存在理由：界面不认识 Room、不认识 DataStore、也不该认识
 * `DocEntity.blocksJson`。它只认识七个很小的接口（见 `UiPorts.kt`）。
 * 适配放在这里，数据的形状变了只改这一个文件。
 *
 * 三处**必须显式映射**、不能靠名字碰巧对上：
 *
 * 1. `ui/ports/LineWidth` ↔ `data/prefs/LineWidth`（两套同名枚举，数值一致）
 * 2. `ui/ports/ReaderMode` ↔ `data/prefs/ReaderMode`（同上，默认都是 STATIC）
 * 3. `DocInformation`：`LoadedDoc` 的 `source` 是原文（HTML 或 Markdown），
 *    界面只在演算/隔离档要用 HTML，所以 MD 也照样塞进去，由渲染档自己判断。
 */
class DataDeps(
    context: Context,
    private val db: QuandianDb,
    documents: DocumentRepository,
    marks: MarkRepository,
    search: SearchService,
    settingsStore: SettingsStore,
    private val exporter: ExportService,
) {

    private val appContext = context.applicationContext
    private val libraryBackup = LibraryBackup(appContext, db, documents, settingsStore)

    val deps: QuandianDeps = QuandianDeps(
        shelf = object : ShelfPort {
            override val shelf: Flow<List<ShelfDoc>> =
                documents.shelf.map { list ->
                    list.map {
                        ShelfDoc(
                            id = it.id,
                            name = it.name,
                            title = it.title,
                            kind = it.kind,
                            addedAt = it.addedAt,
                            inkCount = it.inkCount,
                            noteCount = it.noteCount,
                            excerpt = it.excerpt,
                            sizeBytes = it.sizeBytes,
                            lastOpenedAt = it.lastOpenedAt,
                            progressChapter = it.progressChapter,
                            shelfGroup = it.shelfGroup,
                            recentNote = it.recentNote?.let { n ->
                                ShelfNote(
                                    markId = n.markId,
                                    text = n.text,
                                    quote = n.quote,
                                    penLabel = n.penLabel,
                                )
                            },
                        )
                    }
                }

            override suspend fun removeSelected(ids: Set<String>) = documents.deleteSelected(ids)
            override suspend fun groupSelected(ids: Set<String>, group: String) = documents.groupSelected(ids, group)
        },

        reader = object : ReaderPort {
            override suspend fun doc(docId: String): ReaderDoc? {
                val loaded = documents.load(docId) ?: return null
                return ReaderDoc(
                    id = loaded.entity.id,
                    name = loaded.entity.name,
                    title = loaded.entity.title,
                    kind = loaded.kind,
                    blocks = loaded.blocks,
                    // 只读事实：这是落库时那份 plainText，绝不重新拼
                    plainText = loaded.plainText,
                    originalPath = loaded.originalPath,
                    progress = loaded.progress,
                    contentDigest = loaded.entity.contentDigest.takeIf { it.isNotBlank() },
                    sourceHtml = loaded.source.takeIf { loaded.kind == DocKind.HTML || loaded.kind == DocKind.ZIP },
                    bundle = loaded.bundle.map {
                        BundledFile(path = it.path, mime = it.mime, bytes = it.bytes)
                    },
                )
            }

            override fun marks(docId: String): Flow<List<app.quandian.core.model.Mark>> =
                marks.observeForDoc(docId)

            override suspend fun annotationLocation(docId: String, markId: String) =
                marks.byId(markId)?.takeIf { it.docId == docId }?.format

            override suspend fun ink(
                docId: String,
                pen: Pen,
                plainText: String,
                start: Int,
                end: Int,
                note: String,
            ): app.quandian.core.model.Mark = marks.ink(docId, pen, plainText, start, end, note)

            override suspend fun saveReview(docId: String, plain: String, change: app.quandian.core.model.ReviewChange) =
                marks.saveReview(docId, plain, change)

            override suspend fun note(markId: String, note: String, pen: Pen) {
                checkNotNull(marks.note(markId, note, pen))
            }

            override suspend fun erase(markId: String) {
                marks.erase(markId)
            }

            override suspend fun progress(docId: String, charOffset: Int) {
                documents.saveProgress(docId, charOffset)
            }

            override suspend fun recordReading(docId: String) = documents.recordReading(docId)
        },

        search = object : SearchPort {
            override suspend fun search(query: String): List<app.quandian.core.search.Hit> =
                search.search(query).hits
        },

        dossier = object : DossierPort {
            override fun observeAll(): Flow<List<DossierEntry>> {
                val sources = documents.rows.map { docs ->
                    docs.associate { it.id to ReadingNoteSource(it) }
                }
                return marks.all.combine(sources) { all, files ->
                    all.asReversed().mapIndexedNotNull { i, mark ->
                        files[mark.docId]?.let { source ->
                            val section = if (mark.format == null) source.sectionAt(mark.anchor) else null
                            DossierEntry(i + 1, mark, source.name, textSection = section)
                        }
                    }
                }.flowOn(Dispatchers.Default)
            }

            override suspend fun entries(docId: String?): List<DossierEntry> {
                val all = if (docId == null) marks.allOnce() else marks.forDoc(docId)
                if (all.isEmpty()) return emptyList()
                val names = documents.all().associate { it.id to it.name }
                return all.mapIndexed { i, m ->
                    DossierEntry(
                        no = i + 1,
                        mark = m,
                        docName = names[m.docId] ?: "已删除的文件",
                    )
                }
            }

            override suspend fun markdown(docId: String?): String = exporter.toMarkdown(docId)

            override suspend fun html(docId: String?): String = exporter.toHtml(docId)
        },

        settings = object : SettingsPort {
            override val settings: Flow<UiSettings> =
                settingsStore.settings.map { it.toUi() }

            override suspend fun save(next: UiSettings) {
                settingsStore.save(next.toData())
            }
        },

        imports = object : ImportPort {
            override suspend fun importIncoming(
                uris: List<Uri>,
                choose: suspend (ImportConflict) -> ImportChoice,
            ): ImportResult {
                if (uris.isEmpty()) return ImportResult()
                if (uris.size == 1) return documents.importUri(uris.single(), choose).toResult()
                val summary: ImportSummary = documents.importUris(uris, choose)
                return ImportResult(
                    added = summary.added,
                    existing = summary.existing,
                    canceled = summary.canceled,
                    skipped = summary.problems.size,
                    problem = summary.problems.firstOrNull()?.let { "${it.fileName} · ${it.detail}" },
                )
            }
        },

        backup = object : BackupPort {
            override suspend fun exportSelected(uri: Uri, ids: Set<String>) =
                libraryBackup.exportSelected(uri, ids)

            override suspend fun export(uri: Uri): String {
                val saved = libraryBackup.export(uri)
                return "已备份 " + saved.documents + " 份文档，" + saved.annotations + " 条批注"
            }

            override suspend fun restore(uri: Uri): String {
                val result = libraryBackup.restore(uri)
                val count = "新增 " + result.documents + " 份文档、" + result.annotations + " 条批注"
                return if (result.settingsRestored) "恢复完成 · $count" else "$count，部分阅读设置未能恢复"
            }
        },

        exports = object : ExportPort {
            override suspend fun copyMarkdown(docId: String?): ExportCopyResult {
                val text = exporter.copyMarkdown(docId) ?: return ExportCopyResult.EMPTY
                return withContext(Dispatchers.Main.immediate) { copyExportText(appContext, "圈点本", text) }
            }

            override suspend fun shareHtml(docId: String?): Boolean =
                exporter.shareHtml(docId)

            override suspend fun fileText(docId: String?, format: app.quandian.core.reading.MaterialFormat): String? =
                exporter.fileText(docId, if (format == app.quandian.core.reading.MaterialFormat.HTML) {
                    app.quandian.data.exports.DossierFormat.HTML
                } else {
                    app.quandian.data.exports.DossierFormat.MARKDOWN
                })
        },
    )
}

// ── 映射 ─────────────────────────────────────────────────────────────────

private fun DataSettings.toUi(): UiSettings = UiSettings(
    textScale = app.quandian.ui.theme.TextScale.of(textScale),
    fontSize = fontSize,
    // 两套枚举各守各的分层，但 key 是同一套字符串——按 key 往返，
    // 加一个档位时只改两个 enum，不会漏掉这里的第 3 处 when。
    lineWidth = LineWidth.of(lineWidth.key),
    theme = theme,
    readerMode = ReaderMode.of(readerMode.key),
)

private fun UiSettings.toData(): DataSettings = DataSettings(
    textScale = this.textScale.key,
    fontSize = this.fontSize,
    lineWidth = DataLineWidth.of(lineWidth.key),
    theme = this.theme,
    readerMode = DataReaderMode.of(readerMode.key),
)

private fun app.quandian.data.repo.ImportOutcome.toResult(): ImportResult = when (this) {
    is app.quandian.data.repo.ImportOutcome.Added -> if (existing) {
        ImportResult(existing = 1, openedDocId = docId)
    } else {
        ImportResult(added = 1, openedDocId = docId)
    }
    app.quandian.data.repo.ImportOutcome.Canceled -> ImportResult(canceled = 1)
    is app.quandian.data.repo.ImportOutcome.Failed ->
        ImportResult(skipped = 1, problem = "$fileName · ${step.label} · $detail")
}

/** 让 `MainActivity` / 导航图一行就能造出它。缓存一份：Room 与 DataStore 都是懒加载。 */
fun app.quandian.QuandianApp.quandianDeps(): QuandianDeps = depsCache.getOrPut(this) {
    DataDeps(
        context = this,
        db = db,
        documents = documents,
        marks = marks,
        search = search,
        settingsStore = settings,
        exporter = exporter,
    ).deps
}

private val depsCache = java.util.WeakHashMap<app.quandian.QuandianApp, QuandianDeps>()
