package app.quandian.data.repo

import app.quandian.core.model.Block
import app.quandian.core.model.BlockKind
import app.quandian.core.model.DocKind
import app.quandian.core.model.ParsedDoc
import app.quandian.core.model.ReadingPos
import app.quandian.data.codec.BlocksCodec
import app.quandian.data.db.DocDao
import app.quandian.data.db.DocEntity
import app.quandian.data.db.DocumentStorage
import app.quandian.data.db.normalizedShelfGroup
import app.quandian.data.db.MarkDao
import app.quandian.data.db.QuandianDb
import app.quandian.data.imports.ImportAttempt
import app.quandian.data.imports.ImportService
import app.quandian.data.imports.ImportStep
import app.quandian.data.imports.PreparedImport
import app.quandian.data.model.ImportChoice
import app.quandian.data.model.ImportConflict
import app.quandian.data.model.toKind
import app.quandian.data.prefs.removeDocumentPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * 书架上的一张卡片的全部数据。
 *
 * [excerpt] 只带前几块：书架缩略区要画真实排版（而不是一张灰色占位图），
 * 但没必要为了 6 个 block 把整篇的 JSON 都解出来。
 */
data class DocSummary(
    val id: String,
    val name: String,
    val title: String,
    val kind: DocKind,
    val addedAt: Long,
    val sizeBytes: Long,
    val inkCount: Int,
    val excerpt: List<Block>,
    /** 最后一次阅读时间（progress.updatedAt）。0 = 从没打开过。 */
    val lastOpenedAt: Long = 0L,
    /** 最近一条**写了字**的批注。只划线没写字的墨不进这里。 */
    val recentNote: RecentNote? = null,
    /** 进度偏移所在章节的标题。放在「继续阅读」那一行代替文件名。 */
    val progressChapter: String? = null,
    val noteCount: Int = 0,
    val shelfGroup: String = "",
)

/** 最近批注：书架那一行要能直接跳回去。 */
data class RecentNote(
    val markId: String,
    val text: String,
    val quote: String,
    val penLabel: String,
)

/** 阅读台要的一篇。 */
data class LoadedDoc(
    val entity: DocEntity,
    val blocks: List<Block>,
    val plainText: String,
    val kind: DocKind,
    /** 演算 / 隔离档要的原文。静读档用不上，但也在。 */
    val source: String,
    /** ZIP 网页包的包内文件，非 ZIP 为空表。 */
    val bundle: List<app.quandian.data.model.BundleEntry>,
    val progress: Int,
    val originalPath: String? = null,
)

/** 一次导入的结局。失败也带步骤，界面照着说清楚。 */
sealed interface ImportOutcome {
    data class Added(
        val docId: String,
        val name: String,
        val title: String,
        val kind: DocKind,
        val blocks: Int,
        val existing: Boolean,
    ) : ImportOutcome

    data object Canceled : ImportOutcome

    data class Failed(
        val fileName: String,
        val step: ImportStep,
        val detail: String,
    ) : ImportOutcome
}

/** 一批文件的结果。 */
data class ImportSummary(
    val added: Int = 0,
    val existing: Int = 0,
    val canceled: Int = 0,
    val problems: List<ImportOutcome.Failed> = emptyList(),
)

/**
 * 文档仓库。
 *
 * 三件事：导入落库、列架、删除（级联清墨迹）。
 *
 * 导入是「解析完再一次写入」而不是「边解析边写」：一篇文档要么完整在架上，
 * 要么不在。走到一半失败留下一行半截记录，比导入失败更糟——它会永远躺在书架上，
 * 点开是空白，用户还不知道该删不该删。
 */
class DocumentRepository(
    private val docs: DocDao,
    private val marks: MarkDao,
    private val importService: ImportService,
    private val progressDao: app.quandian.data.db.ProgressDao? = null,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    /** 造仓库的便捷入口：少了哪个 DAO 都能从库上拿。 */
    constructor(db: QuandianDb, importService: ImportService) : this(
        docs = db.docs(),
        marks = db.marks(),
        importService = importService,
        progressDao = db.progress(),
    )

    private val importLock = Mutex()

    internal suspend fun <T> withStableFiles(action: suspend () -> T): T = importLock.withLock { action() }

    /** 书架。按导入时间倒序，墨迹数与摘要一起给，界面不用再查一次。 */
    /** progress 表可缺（测试里常不给）。缺了就当「从没打开过」，不编时间。 */
    private val progressFlow: Flow<List<app.quandian.data.db.ProgressEntity>> =
        progressDao?.observeAll() ?: kotlinx.coroutines.flow.flowOf(emptyList())

    val shelf: Flow<List<DocSummary>> = docs.observeAll()
        .combine(marks.observeAll()) { allDocs, allMarks -> allDocs to allMarks }
        .combine(progressFlow) { (allDocs, allMarks), allProgress ->
            val counts = allMarks.groupingBy { it.docId }.eachCount()
            val notes = allMarks.filter { it.note.isNotBlank() }
            val noteCounts = notes.groupingBy { it.docId }.eachCount()
            val progress = allProgress.associateBy { it.docId }
            // 最近批注按 createdAt 取最新一条有字的；同一毫秒下按 id 稳定排序
            val latestNote = notes
                .asSequence()
                .sortedWith(compareByDescending<app.quandian.data.db.MarkEntity> { it.createdAt }.thenBy { it.id })
                .distinctBy { it.docId }
                .associateBy { it.docId }
            allDocs.map { d ->
                DocSummary(
                    id = d.id,
                    name = d.name,
                    title = d.title,
                    kind = d.toKind(),
                    addedAt = d.addedAt,
                    sizeBytes = d.sizeBytes,
                    inkCount = counts[d.id] ?: 0,
                    noteCount = noteCounts[d.id] ?: 0,
                    shelfGroup = d.shelfGroup,
                    excerpt = excerptOf(d),
                    progressChapter = progress[d.id]?.let {
                        it.formatLocation ?: chapterAt(d, it.charOffset)
                    },
                    lastOpenedAt = progress[d.id]?.updatedAt ?: 0L,
                    recentNote = latestNote[d.id]?.let { m ->
                        RecentNote(
                            markId = m.id,
                            text = m.note,
                            quote = m.quote,
                            penLabel = when (m.pen) {
                                "DIAN" -> "疑问"
                                "SONG" -> "摘录"
                                else -> "重点"
                            },
                        )
                    },
                )
            }
        }
        .flowOn(Dispatchers.Default)

    /** 只要行，不解 JSON。书架之外的列表、导出选择器用得上。 */
    val rows: Flow<List<DocEntity>> = docs.observeAll()

    fun observe(id: String): Flow<DocEntity?> = docs.observeById(id)

    suspend fun all(): List<DocEntity> = withContext(Dispatchers.IO) { docs.all() }

    suspend fun count(): Int = withContext(Dispatchers.IO) { docs.count() }

    /** 取单篇的完整视图。blocksJson 读不出来时用 source 重新解析，绝不返回空正文。 */
    suspend fun load(id: String): LoadedDoc? = withContext(Dispatchers.IO) {
        val e = docs.byId(id) ?: return@withContext null
        val kind = e.toKind()
        val blocks = Reparse.blocks(e, kind)
        LoadedDoc(
            entity = e,
            blocks = blocks,
            plainText = e.plainText,
            kind = kind,
            source = e.source,
            // 落盘优先；旧库里的 bundleJson 仍能读，不丢老数据
            bundle = when {
                kind != DocKind.ZIP -> emptyList()
                e.bundleDir.isNotBlank() -> app.quandian.data.codec.BundleCodec.readFrom(e.bundleDir)
                else -> app.quandian.data.codec.BundleCodec.decode(e.bundleJson)
            },
            progress = progressDao?.forDoc(id)?.charOffset ?: 0,
            originalPath = originalFile(e)?.path,
        )
    }

    suspend fun get(id: String): DocEntity? = withContext(Dispatchers.IO) { docs.byId(id) }

    suspend fun plainText(id: String): String? = withContext(Dispatchers.IO) { docs.byId(id)?.plainText }

    suspend fun delete(id: String) {
        deleteSelected(setOf(id))
    }

    suspend fun groupSelected(ids: Set<String>, group: String): Int = withContext(Dispatchers.IO) {
        val name = normalizedShelfGroup(group)
        withStableFiles { docs.groupSelected(ids, name) }
    }

    /** Delete exactly these shelf entries. A restored copy may share files with another entry. */
    suspend fun deleteSelected(ids: Set<String>): Int = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext 0
        withStableFiles {
            withContext(NonCancellable) {
                val (removed, kept) = docs.deleteSelectedAndSnapshotFiles(ids).partition { it.id in ids }
                // The SQL transaction has committed before any file is unlinked. The import/backup
                // lock stays held until cleanup finishes, including when the caller leaves the shelf.
                val originals = removed.originalDirectories() - kept.originalDirectories()
                val bundles = removed.bundleDirectories() - kept.bundleDirectories()
                for (directory in originals) importService.removeOriginal(directory.path)
                for (directory in bundles) importService.removeBundle(directory.path)
                removeDocumentPreferences(importService.applicationContext, ids)
                removed.size
            }
        }
    }

    private fun List<DocumentStorage>.originalDirectories() = mapNotNullTo(mutableSetOf()) { item ->
        // Early binary imports used bundleDir for the original. Resolve aliases and relative
        // directory names against the same private originals root used when opening a document.
        importService.originalFor(item.originalDir, item.bundleDir)?.parentFile
    }

    private fun List<DocumentStorage>.bundleDirectories() =
        mapNotNullTo(mutableSetOf()) { importService.bundleDirectory(it.bundleDir) }

    // ── 导入 ──────────────────────────────────────────────

    suspend fun importUri(
        uri: android.net.Uri,
        choose: suspend (ImportConflict) -> ImportChoice = { ImportChoice.KEEP_COPY },
    ): ImportOutcome = settle(importService.importUri(uri), choose)

    suspend fun importBytes(
        name: String,
        bytes: ByteArray,
        mime: String? = null,
        displayTitle: String? = null,
        choose: suspend (ImportConflict) -> ImportChoice = { ImportChoice.KEEP_COPY },
    ): ImportOutcome = settle(importService.importBytes(name, bytes, mime, displayTitle), choose)

    /** 单项失败后继续处理剩余文件。 */
    suspend fun importUris(
        uris: List<android.net.Uri>,
        choose: suspend (ImportConflict) -> ImportChoice,
    ): ImportSummary {
        var added = 0
        var existing = 0
        var canceled = 0
        val problems = ArrayList<ImportOutcome.Failed>()
        for (uri in uris) {
            when (val result = importUri(uri, choose)) {
                is ImportOutcome.Added -> if (result.existing) existing++ else added++
                is ImportOutcome.Failed -> problems.add(result)
                ImportOutcome.Canceled -> canceled++
            }
        }
        return ImportSummary(added, existing, canceled, problems)
    }

    private suspend fun settle(
        attempt: ImportAttempt,
        choose: suspend (ImportConflict) -> ImportChoice,
    ): ImportOutcome = when (attempt) {
        is ImportAttempt.Failed -> ImportOutcome.Failed(attempt.fileName, attempt.step, attempt.detail)
        is ImportAttempt.Raw -> importBytes(attempt.file.name, attempt.file.bytes, attempt.file.mime, choose = choose)
        is ImportAttempt.Ready -> storeImport(attempt.prepared, choose)
    }

    private suspend fun storeImport(
        prepared: PreparedImport,
        choose: suspend (ImportConflict) -> ImportChoice,
    ): ImportOutcome {
        var committed = false
        try {
            return withContext(Dispatchers.IO) {
                importLock.withLock {
                    val duplicate = docs.byContent(prepared.kind.name, prepared.contentDigest)
                        .firstOrNull {
                            prepared.kind != DocKind.CSV ||
                                it.name.endsWith(".tsv", true) == prepared.name.endsWith(".tsv", true)
                        }
                    if (duplicate != null && originalFile(duplicate) != null) {
                        return@withLock asImported(duplicate, prepared, existing = true)
                    }

                    val clash = if (duplicate == null) docs.byName(prepared.name) else null
                    val lineage = clash?.let { it.revisionOfId ?: it.id }
                    val current = lineage?.let { docs.latestRevision(it) } ?: clash
                    val decision = if (current == null) ImportChoice.KEEP_COPY else choose(
                        ImportConflict(prepared.name, current.name, marks.countForDoc(current.id)),
                    )
                    if (decision == ImportChoice.CANCEL) return@withLock ImportOutcome.Canceled

                    // Restoring missing bytes with the same digest preserves the stored text and anchors.
                    val entity = if (duplicate != null) {
                        duplicate.copy(originalDir = prepared.originalDir)
                    } else {
                        val revision = lineage.takeIf { decision == ImportChoice.NEW_REVISION }
                        val (name, displaySuffix) = if (clash == null) {
                            prepared.name to ""
                        } else {
                            availableName(prepared.name, revision != null)
                        }
                        DocEntity(
                            id = newId(),
                            name = name,
                            title = prepared.parsed.title.ifBlank { prepared.name.substringBeforeLast('.') } + displaySuffix,
                            kind = prepared.kind.name,
                            sizeBytes = prepared.sizeBytes,
                            addedAt = now(),
                            source = prepared.source,
                            plainText = prepared.parsed.plainText,
                            blocksJson = prepared.blocksJson,
                            bundleDir = prepared.bundleDir,
                            bundleJson = prepared.bundleJson,
                            originalDir = prepared.originalDir,
                            contentDigest = prepared.contentDigest,
                            revisionOfId = revision,
                        )
                    }
                    withContext(NonCancellable) {
                        docs.upsert(entity)
                        committed = true
                    }
                    if (duplicate != null && prepared.kind == DocKind.ZIP) importService.removeBundle(prepared.bundleDir)
                    asImported(entity, prepared, existing = duplicate != null)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return ImportOutcome.Failed(prepared.name, ImportStep.SAVE, "无法保存。请检查本机空间后重试。")
        } finally {
            if (!committed) withContext(NonCancellable + Dispatchers.IO) { importService.discard(prepared) }
        }
    }

    private suspend fun availableName(name: String, revision: Boolean): Pair<String, String> {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot)
        val extension = name.substring(dot)
        var number = 2
        while (true) {
            val label = if (revision) "新版 $number" else "$number"
            val suffix = "（$label）"
            val candidate = "$stem$suffix$extension"
            if (docs.byName(candidate) == null) return candidate to suffix
            number++
        }
    }

    private fun asImported(entity: DocEntity, prepared: PreparedImport, existing: Boolean) =
        ImportOutcome.Added(entity.id, entity.name, entity.title, prepared.kind, prepared.parsed.blocks.size, existing)

    internal fun originalFile(entity: DocEntity): java.io.File? =
        importService.originalFor(originalDirectory(entity))

    private fun originalDirectory(entity: DocEntity): String = entity.originalDir.ifBlank {
        if (entity.toKind().retainsOriginal) entity.bundleDir else ""
    }

    // ── 阅读位置 ──────────────────────────────────────────

    suspend fun saveProgress(docId: String, charOffset: Int) {
        val at = now()
        withContext(Dispatchers.IO) {
            progressDao?.record(docId, charOffset.coerceAtLeast(0), null, at)
        }
    }

    suspend fun recordReading(docId: String, formatLocation: String? = null, at: Long = now()) {
        withContext(Dispatchers.IO) {
            progressDao?.record(docId, null, formatLocation?.take(512), at)
        }
    }

    suspend fun progress(docId: String): ReadingPos? = withContext(Dispatchers.IO) {
        progressDao?.forDoc(docId)?.let { ReadingPos(it.charOffset, it.updatedAt) }
    }

    // ── 内部 ──────────────────────────────────────────────

    /** 缩略区只解前 6 块。解整篇会让书架在 200 篇时明显卡顿。 */
    private fun excerptOf(d: DocEntity): List<Block> = Reparse.blocks(d, d.toKind()).take(EXCERPT_BLOCKS)

    /**
     * 进度偏移落在哪一章。
     *
     * 「继续阅读」那一行不重复文件名（标题就在同一行），改说「读到大标题的这一章」——
     * 用户扫书架时想知道的是「我停在哪」，不是「这叫什么」。
     * 只认标题块；没有标题就返回 null，界面上就不写这一段，不编一个「第 N 段」。
     */
    private fun chapterAt(d: DocEntity, charOffset: Int): String? {
        if (charOffset <= 0) return null
        var best: String? = null
        for (b in Reparse.blocks(d, d.toKind())) {
            if (b.startInDoc > charOffset) break
            if (b.kind == BlockKind.HEADING && b.plain.isNotBlank()) best = b.plain.trim()
        }
        return best
    }

    companion object {
        const val EXCERPT_BLOCKS = 6
    }
}

/**
 * blocksJson ⇄ Block 的最后一道兜底。
 *
 * 库里的 JSON 可能来自旧版本，也可能被外部工具改坏。这时不能给用户一篇空文，
 * 而是要能拿 `source` 重新解析——`source` 是原文，永远比 JSON 更可信。
 */
internal object Reparse {

    fun blocks(entity: DocEntity, kind: DocKind): List<Block> {
        val decoded = BlocksCodec.decode(entity.blocksJson)
        if (decoded.isNotEmpty() || entity.source.isBlank()) return decoded
        return parse(entity.source, kind, entity.name).blocks
    }

    fun parse(source: String, kind: DocKind, name: String): ParsedDoc {
        val title = name.substringBeforeLast('.').ifBlank { "未命名" }
        return when (kind) {
            // docx 没有可重解析的源：正文只存在于 blocksJson。走到这里说明 blocksJson 也空了，
            // 给一个空文档而不是崩——用户看到「没有正文」比看到闪退好。
            DocKind.DOCX, DocKind.DOC, DocKind.PDF, DocKind.EPUB, DocKind.EPUB_LAYOUT, DocKind.PPTX, DocKind.XLSX, DocKind.CSV ->
                ParsedDoc(title = title, blocks = emptyList(), plainText = "")
            DocKind.MARKDOWN -> app.quandian.data.codec.BundleCodec.parseMarkdown(source, title)
            DocKind.HTML -> app.quandian.data.codec.BundleCodec.parseHtml(source, title)
            DocKind.ZIP -> app.quandian.data.codec.BundleCodec.parseHtml(source, title)
            DocKind.TEXT -> app.quandian.data.codec.BundleCodec.parseText(source, title)
        }
    }
}
