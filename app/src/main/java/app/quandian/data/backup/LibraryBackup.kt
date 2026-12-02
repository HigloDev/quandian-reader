package app.quandian.data.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import app.quandian.core.model.DocKind
import app.quandian.data.codec.BundleCodec
import app.quandian.data.db.DocEntity
import app.quandian.data.db.MarkEntity
import app.quandian.data.db.ProgressEntity
import app.quandian.data.db.QuandianDb
import app.quandian.data.db.normalizedShelfGroup
import app.quandian.data.imports.LocalOriginals
import app.quandian.data.imports.MAX_FILE_BYTES
import app.quandian.data.prefs.LineWidth
import app.quandian.data.prefs.ReaderMode
import app.quandian.data.prefs.Settings
import app.quandian.data.prefs.SettingsStore
import app.quandian.data.prefs.formatPositionDocumentId
import app.quandian.data.repo.DocumentRepository
import app.quandian.ui.theme.ThemeMode
import app.quandian.ui.reader.NovelPreferenceStore
import app.quandian.ui.reader.SavedReaderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal data class LibraryBackupResult(val documents: Int, val annotations: Int, val settingsRestored: Boolean = true)

@Serializable
private data class LibraryIndex(val version: Int, val dataHash: String, val originals: List<OriginalEntry>)

@Serializable
private data class OriginalEntry(val index: Int, val length: Int, val hash: String) {
    val entryName: String get() = "originals/$index"
}

@Serializable
private data class LibraryData(
    val documents: List<DocEntity>,
    val annotations: List<MarkEntity>,
    val progress: List<ProgressEntity>,
    val settings: SavedSettings? = null,
    val formatPositions: Map<String, Int>,
    val reader: SavedReaderState? = null,
)

@Serializable
private data class SavedSettings(
    val scale: String,
    val font: Int,
    val width: String,
    val theme: String,
    val mode: String,
) {
    constructor(s: Settings) : this(s.textScale, s.fontSize, s.lineWidth.key, s.theme.name, s.readerMode.key)

    fun toSettings() = Settings(scale, Settings.clampFont(font), LineWidth.of(width), ThemeMode.valueOf(theme), ReaderMode.of(mode))
}

internal class LibraryBackup(
    private val context: Context,
    private val database: QuandianDb,
    private val documents: DocumentRepository,
    private val settings: SettingsStore,
) {
    private val originals = LocalOriginals(context.applicationContext)
    private val formatPositions = context.getSharedPreferences("format-reading-position", Context.MODE_PRIVATE)
    private val readerSettings = NovelPreferenceStore(context)

    suspend fun export(destination: Uri): LibraryBackupResult = exportTo(destination, null)

    suspend fun exportSelected(uri: Uri, ids: Set<String>): String {
        val result = exportTo(uri, ids.toSet())
        return "已备份 ${result.documents} 份文件、${result.annotations} 条批注"
    }

    private suspend fun exportTo(destination: Uri, selected: Set<String>?): LibraryBackupResult = withContext(Dispatchers.IO) {
        val staging = File.createTempFile("library-export-", ".zip", context.cacheDir)
        try {
            val result = writeArchive(staging, selected)
            checkNotNull(context.contentResolver.openOutputStream(destination, "wt")) { "系统未提供备份文件写入通道。" }
                .use { target -> staging.inputStream().use { it.copyTo(target) } }
            result
        } finally {
            staging.delete()
        }
    }

    suspend fun restore(source: Uri): LibraryBackupResult = withContext(Dispatchers.IO) {
        val staging = File.createTempFile("library-restore-", ".zip", context.cacheDir)
        try {
            checkNotNull(context.contentResolver.openInputStream(source)) { "系统未提供备份文件读取权限。" }
                .use { input -> staging.outputStream().use { input.copyBounded(it, ARCHIVE_LIMIT) } }
            readArchive(staging)
        } finally {
            staging.delete()
        }
    }

    internal suspend fun writeArchive(staging: File, selected: Set<String>? = null): LibraryBackupResult =
        withContext(Dispatchers.IO) {
            documents.withStableFiles {
                val data = database.withTransaction {
                    val rows = if (selected == null) database.docs().all() else {
                        require(selected.isNotEmpty()) { "请先选择要备份的文件。" }
                        require(selected.size <= MAX_DOCUMENTS) { "所选文件超过备份上限。" }
                        selected.chunked(500).flatMap { database.docs().byIds(it) }
                            .sortedWith(compareByDescending<DocEntity> { it.addedAt }.thenBy { it.id })
                            .also { require(it.size == selected.size) { "部分所选文件已移除，请重新选择。" } }
                    }
                    LibraryData(
                        documents = if (selected == null) rows else rows.map { doc ->
                            doc.copy(revisionOfId = doc.revisionOfId?.takeIf { it in selected })
                        },
                        annotations = if (selected == null) database.marks().all() else
                            selected.chunked(500).flatMap { database.marks().forDocs(it) },
                        progress = database.progress().all().filter { selected == null || it.docId in selected },
                        settings = if (selected == null) SavedSettings(settings.current()) else null,
                        formatPositions = formatPositions.all.mapNotNull { (key, value) ->
                            if (value is Int && (selected == null || formatPositionDocumentId(key) in selected)) key to value else null
                        }.toMap(),
                        reader = readerSettings.snapshot(rows.map { it.id }.toSet(), includeStyles = selected == null),
                    )
                }
                require(data.documents.size <= MAX_DOCUMENTS) { "书架条目超过备份上限。" }
                val portable = data.copy(documents = data.documents.map(::portableDocument))
                val encoded = Json.encodeToString(portable).toByteArray()
                require(encoded.size <= METADATA_LIMIT) { "书架与网页资源超过备份容量。" }
                val index = ArrayList<OriginalEntry>()
                var expanded = encoded.size.toLong()
                ZipOutputStream(staging.outputStream().buffered()).use { zip ->
                    zip.writeEntry(LIBRARY, encoded)
                    data.documents.forEachIndexed { i, document ->
                        val file = documents.originalFile(document)
                        if (file == null) {
                            require(document.originalDir.isBlank() && document.contentDigest.isBlank()) {
                                "找不到原件 ${document.name}，请先重新导入相同文件。"
                            }
                            return@forEachIndexed
                        }
                        require(file.length() in 1..MAX_FILE_BYTES.toLong()) { "原件大小超过备份范围。" }
                        val bytes = file.inputStream().use { it.readBounded(MAX_FILE_BYTES) }
                        expanded += bytes.size
                        require(expanded <= ARCHIVE_LIMIT) { "备份内容超过 512 MiB。" }
                        val entry = OriginalEntry(i, bytes.size, digest(bytes))
                        require(document.contentDigest.isBlank() || entry.hash == document.contentDigest) {
                            "原件校验失败 ${document.name}。"
                        }
                        zip.writeEntry(entry.entryName, bytes)
                        index += entry
                    }
                    val version = when {
                        selected != null -> 5
                        portable.documents.any { it.shelfGroup.isNotEmpty() } -> 6
                        portable.reader != null -> 4
                        portable.annotations.any { it.reviewScope != null } -> 3
                        portable.progress.any { it.formatLocation != null } -> 2
                        else -> 1
                    }
                    zip.writeEntry(MANIFEST, Json.encodeToString(LibraryIndex(version, digest(encoded), index)).toByteArray())
                }
                require(staging.length() <= ARCHIVE_LIMIT) { "备份文件超过 512 MiB。" }
                LibraryBackupResult(data.documents.size, data.annotations.size)
            }
        }

    private fun portableDocument(document: DocEntity): DocEntity {
        val bundle = if (document.kind == DocKind.ZIP.name && document.bundleDir.isNotBlank()) {
            val entries = BundleCodec.readFrom(document.bundleDir)
            require(entries.isNotEmpty()) { "找不到网页资源 ${document.name}。" }
            BundleCodec.encode(entries)
        } else {
            document.bundleJson
        }
        return document.copy(originalDir = "", bundleDir = "", bundleJson = bundle)
    }

    internal suspend fun readArchive(staging: File): LibraryBackupResult = withContext(Dispatchers.IO) {
        require(staging.length() <= ARCHIVE_LIMIT) { "备份文件超过 512 MiB。" }
        ZipFile(staging).use { zip ->
            val manifestBytes = zip.readEntry(MANIFEST, 1024 * 1024)
            val index = Json.decodeFromString<LibraryIndex>(manifestBytes.toString(Charsets.UTF_8))
            require(index.version in 1..6) { "此版本暂不能恢复该备份格式。" }
            val metadata = zip.readEntry(LIBRARY, METADATA_LIMIT)
            require(digest(metadata) == index.dataHash) { "备份清单校验失败。" }
            val data = Json.decodeFromString<LibraryData>(metadata.toString(Charsets.UTF_8))
            validateIndex(zip, index, data, metadata.size)
            val preferences = data.settings?.toSettings()
            val prepared = mutableMapOf<Int, String>()
            var committed = false
            try {
                for (entry in index.originals) {
                    val bytes = zip.readEntry(entry.entryName, entry.length)
                    val document = data.documents[entry.index]
                    require(bytes.size == entry.length && digest(bytes) == entry.hash &&
                        (document.contentDigest.isBlank() || document.contentDigest == entry.hash)) {
                        "备份原件校验失败 ${document.name}。"
                    }
                    prepared[entry.index] = checkNotNull(originals.store(bytes).parentFile).name
                }

                documents.withStableFiles {
                    withContext(NonCancellable) {
                        val restored = merge(data, digest(manifestBytes), prepared, index.originals.associateBy { it.index })
                        committed = true
                        for (unused in restored.unused) originals.remove(unused)
                        val positionEditor = formatPositions.edit()
                        for ((key, value) in data.formatPositions) {
                            val fields = key.split(':', limit = 3)
                            val migratedId = fields.getOrNull(1)?.let(restored.ids::get) ?: continue
                            val destination = fields.toMutableList().apply { this[1] = migratedId }.joinToString(":")
                            if (migratedId in restored.updatedFormatProgress || !formatPositions.contains(destination)) {
                                positionEditor.putInt(destination, value)
                            }
                        }
                        val preferencesSaved = preferences == null || runCatching { settings.save(preferences) }.isSuccess
                        val readerSaved = data.reader?.let { readerSettings.restore(it, restored.ids) } ?: true
                        LibraryBackupResult(restored.documentCount, restored.annotationCount, positionEditor.commit() && preferencesSaved && readerSaved)
                    }
                }
            } finally {
                if (!committed) for (directory in prepared.values) originals.remove(directory)
            }
        }
    }

    private fun validateIndex(zip: ZipFile, index: LibraryIndex, data: LibraryData, metadataSize: Int) {
        require(data.documents.size <= MAX_DOCUMENTS && index.originals.size <= data.documents.size) { "备份中的文件过多。" }
        val ids = data.documents.map { it.id }.toSet()
        if (index.version == 5) {
            require(ids.isNotEmpty() && data.settings == null && data.reader?.styles.isNullOrEmpty() &&
                data.formatPositions.keys.all { formatPositionDocumentId(it) in ids } &&
                data.documents.all { it.revisionOfId == null || it.revisionOfId in ids }
            ) { "所选文件备份包含超出范围的数据。" }
        } else {
            requireNotNull(data.settings) { "整库备份缺少设置。" }
        }
        data.reader?.let { reader ->
            require(index.version >= 4 && ids.containsAll(reader.bookmarks.keys) && ids.containsAll(reader.modes.keys) &&
                reader.bookmarks.values.all { offsets -> offsets.all { it >= 0 } } &&
                reader.styles.values.all { it.size in 12..48 && (it.brightness == -1f || it.brightness in 0f..1f) }
            ) { "静读书签或阅读设置无效。" }
        }
        require(ids.size == data.documents.size && ids.all { it.isNotBlank() && it.length <= 128 && ':' !in it }) { "文档身份不完整。" }
        require(data.documents.all {
            normalizedShelfGroup(it.shelfGroup) == it.shelfGroup &&
            it.originalDir.isBlank() && it.bundleDir.isBlank() && it.kind in SUPPORTED_KINDS && it.name.isNotBlank()
        }) { "备份含无效的文档记录。" }
        require(data.annotations.map { it.id }.toSet().size == data.annotations.size &&
            data.annotations.all { it.docId in ids } && data.progress.all { it.docId in ids }) { "批注或进度关联不完整。" }
        require(index.originals.all { it.index in data.documents.indices && it.length in 1..MAX_FILE_BYTES } &&
            metadataSize + index.originals.sumOf { it.length.toLong() } <= ARCHIVE_LIMIT) { "备份原件超过容量或未列入书架。" }
        val expected = setOf(MANIFEST, LIBRARY) + index.originals.map { it.entryName }
        require(expected.size == index.originals.size + 2 && zip.size() == expected.size &&
            zip.entries().asSequence().map { it.name }.toSet() == expected) { "备份条目和清单不符。" }
    }

    private data class Restored(
        val ids: Map<String, String>,
        val unused: List<String>,
        val documentCount: Int,
        val annotationCount: Int,
        val updatedFormatProgress: Set<String>,
    )

    private suspend fun merge(
        data: LibraryData,
        archiveId: String,
        files: Map<Int, String>,
        index: Map<Int, OriginalEntry>,
    ): Restored = database.withTransaction {
        val docDao = database.docs()
        val ids = LinkedHashMap<String, String>()
        val unused = ArrayList<String>()
        var documentCount = 0
        var annotationCount = 0
        for (document in data.documents) {
            val existing = docDao.byId(document.id)
            ids[document.id] = if (existing == null || sameContent(document, existing)) {
                document.id
            } else {
                stableId("$archiveId:document:${document.id}")
            }
        }

        data.documents.forEachIndexed { i, document ->
            val id = ids.getValue(document.id)
            val original = files[i].orEmpty()
            val existing = docDao.byId(id)
            if (existing == null) {
                docDao.upsert(document.copy(
                    id = id,
                    name = restoredName(document.name),
                    revisionOfId = document.revisionOfId?.let { ids[it] ?: it },
                    originalDir = original,
                    contentDigest = index[i]?.hash ?: document.contentDigest,
                ))
                documentCount++
            } else if (original.isNotEmpty()) {
                if (documents.originalFile(existing) == null && sameContent(document, existing)) {
                    docDao.upsert(existing.copy(originalDir = original, contentDigest = index.getValue(i).hash))
                } else {
                    unused += original
                }
            }
        }

        for (annotation in data.annotations) {
            val mark = annotation.copy(docId = ids.getValue(annotation.docId))
            val saved = database.marks().byId(mark.id)
            if (saved == mark) continue
            val id = if (saved == null) mark.id else stableId("$archiveId:annotation:${mark.id}")
            if (database.marks().byId(id) == null) {
                database.marks().upsert(mark.copy(id = id))
                annotationCount++
            }
        }
        val updatedFormatProgress = HashSet<String>()
        for (progress in data.progress) {
            val translated = progress.copy(docId = ids.getValue(progress.docId))
            val saved = database.progress().forDoc(translated.docId)
            if (saved == null || saved.updatedAt < translated.updatedAt) {
                database.progress().upsert(translated)
                if (translated.formatLocation != null) updatedFormatProgress += translated.docId
            }
        }
        Restored(ids, unused, documentCount, annotationCount, updatedFormatProgress)
    }

    private suspend fun restoredName(name: String): String {
        if (database.docs().byName(name) == null) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.take(dot)
        val ext = name.drop(dot)
        var suffix = 1
        while (true) {
            val candidate = "$stem（恢复 $suffix）$ext"
            if (database.docs().byName(candidate) == null) return candidate
            suffix++
        }
    }

    private fun sameContent(saved: DocEntity, existing: DocEntity): Boolean =
        saved.kind == existing.kind && saved.source == existing.source && saved.plainText == existing.plainText &&
            (saved.contentDigest.isBlank() || existing.contentDigest.isBlank() || saved.contentDigest == existing.contentDigest)

    private fun stableId(seed: String) = UUID.nameUUIDFromBytes(seed.toByteArray()).toString()

    companion object {
        private const val MANIFEST = "manifest.json"
        private const val LIBRARY = "library.json"
        private const val MAX_DOCUMENTS = 5_000
        private const val METADATA_LIMIT = 64 * 1024 * 1024
        private const val ARCHIVE_LIMIT = 512L * 1024 * 1024
        private val SUPPORTED_KINDS = DocKind.entries.map { it.name }.toSet()
    }
}

private fun digest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun ZipOutputStream.writeEntry(name: String, bytes: ByteArray) {
    putNextEntry(ZipEntry(name))
    write(bytes)
    closeEntry()
}

private fun ZipFile.readEntry(name: String, limit: Int): ByteArray {
    val entry = checkNotNull(getEntry(name)) { "备份缺少 $name。" }
    require(!entry.isDirectory && entry.size in 0..limit.toLong()) { "备份条目大小超限。" }
    return getInputStream(entry).use { it.readBounded(limit) }.also {
        require(it.size.toLong() == entry.size) { "备份条目长度不符。" }
    }
}

private fun InputStream.readBounded(limit: Int): ByteArray =
    ByteArrayOutputStream().also { copyBounded(it, limit.toLong()) }.toByteArray()

private fun InputStream.copyBounded(target: OutputStream, limit: Long) {
    val buffer = ByteArray(32 * 1024)
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) return
        total += read
        require(total <= limit) { "备份内容超过允许容量。" }
        target.write(buffer, 0, read)
    }
}
