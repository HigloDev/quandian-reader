package app.quandian.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/**
 * 文档表。
 *
 * [blocksJson] 存的是解析后的 Block 列表（kotlinx.serialization），
 * 打开文件时不必重新解析——这是几十毫秒的差别，但滚动列表时会感觉到。
 */
@Entity(tableName = "docs", indices = [Index("addedAt"), Index(value = ["kind", "contentDigest"])])
@Serializable
data class DocEntity(
    @PrimaryKey val id: String,
    val name: String,
    val title: String,
    val kind: String,
    val sizeBytes: Long,
    val addedAt: Long,
    /** 原文（HTML / Markdown 源码），用于「原样预览」档 */
    @ColumnInfo(typeAffinity = ColumnInfo.TEXT) val source: String,
    /** 纯文本，检索与锚点定位用 */
    @ColumnInfo(typeAffinity = ColumnInfo.TEXT) val plainText: String,
    /** Block 列表的 JSON */
    @ColumnInfo(typeAffinity = ColumnInfo.TEXT) val blocksJson: String,
    /** ZIP 网页包的虚拟站点资源清单（JSON），非 ZIP 时为空串 */
    /** 网页包落盘目录（优先）。空串 = 非 zip，或退回了 JSON。 */
    val bundleDir: String = "",
    /** 旧方案的兜底：整包 base64 塞一列。bundleDir 非空时不再读它。 */
    @ColumnInfo(typeAffinity = ColumnInfo.TEXT) val bundleJson: String = "",
    @ColumnInfo(defaultValue = "''") val originalDir: String = "",
    @ColumnInfo(defaultValue = "''") val contentDigest: String = "",
    val revisionOfId: String? = null,
    @ColumnInfo(defaultValue = "''") val shelfGroup: String = "",
)

internal fun normalizedShelfGroup(input: String): String {
    require(input.none { it == '\r' || it == '\n' || it == '\u0085' || it == '\u2028' || it == '\u2029' }) {
        "分组名不能换行。"
    }
    val group = input.trim()
    require(group.codePointCount(0, group.length) <= 32) { "分组名最多 32 个字。" }
    return group
}

/**
 * 墨迹表。anchor 的四个字段摊平存——它们是查询条件（比如「找同一句的第 n 次出现」）。
 */
@Entity(
    tableName = "marks",
    foreignKeys = [
        ForeignKey(
            entity = DocEntity::class,
            parentColumns = ["id"],
            childColumns = ["docId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("docId"), Index("docId", "createdAt")],
)
@Serializable
data class MarkEntity(
    @PrimaryKey val id: String,
    val docId: String,
    /** JU / DIAN / SONG */
    val pen: String,
    val note: String,
    val quote: String,
    val prefix: String,
    val suffix: String,
    val ordinal: Int,
    val atChar: Int,
    val createdAt: Long,

    /*
      专用格式（PDF / PPTX / XLSX）的坐标。
      正文批注这六列全为 null——两条路各有各的定位单位，不共用「第几段」。
      升级到 v4 时这张表不动一行，只加列。
    */
    /** PDF / PPTX / XLSX。null = 正文批注。 */
    val formatKind: String? = null,
    /** PDF 页号；PPTX 源页序号（1 起）。 */
    val formatPage: Int? = null,
    /** PPTX：presentation.xml 里的原始 sldId，跨保存稳定。 */
    val formatSlideId: Long? = null,
    /** XLSX：工作表名。 */
    val formatSheet: String? = null,
    /** XLSX：A1 记法单元格。 */
    val formatCell: String? = null,
    /** 批注当时的显示值（原值优先）。 */
    val formatValue: String? = null,
    /** 坐标是否可信。null 按 true 读——老数据里没有格式批注。 */
    val formatConfirmed: Boolean? = null,
    val formatObjectId: Long? = null,
    val formatParagraph: Int? = null,
    val reviewScope: String? = null,
)

/** 书架共用阅读时间。正文保留字符偏移，原页阅读器提供位置说明。 */
@Entity(tableName = "progress")
@Serializable
data class ProgressEntity(
    @PrimaryKey val docId: String,
    val charOffset: Int,
    val updatedAt: Long,
    val formatLocation: String? = null,
)

/**
 * FTS4 全文索引。
 *
 * 两张虚表分开：文档正文与墨迹是两个检索面，
 * 合并成一张会让「搜批注」这个动作失去意义。
 */
@Fts4(contentEntity = DocEntity::class)
@Entity(tableName = "docs_fts")
data class DocFts(
    val title: String,
    val plainText: String,
)

@Fts4(contentEntity = MarkEntity::class)
@Entity(tableName = "marks_fts")
data class MarkFts(
    val note: String,
    val quote: String,
)

/** Storage references only, so deleting a selection never loads whole manuscripts into memory. */
data class DocumentStorage(val id: String, val originalDir: String, val bundleDir: String)

@Dao
interface DocDao {

    @Query("SELECT * FROM docs ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<DocEntity>>

    @Query("SELECT * FROM docs ORDER BY addedAt DESC")
    suspend fun all(): List<DocEntity>

    @Query("SELECT * FROM docs WHERE id = :id")
    suspend fun byId(id: String): DocEntity?

    @Query("SELECT * FROM docs WHERE id = :id")
    fun observeById(id: String): Flow<DocEntity?>

    @Upsert
    suspend fun upsert(doc: DocEntity)

    @Query("DELETE FROM docs WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT id, originalDir, bundleDir FROM docs")
    suspend fun storageReferences(): List<DocumentStorage>

    @Query("DELETE FROM progress WHERE docId IN (:ids)")
    suspend fun deleteProgressFor(ids: List<String>)

    @Query("DELETE FROM docs WHERE id IN (:ids)")
    suspend fun deleteRows(ids: List<String>)

    @Query("UPDATE docs SET shelfGroup = :group WHERE id IN (:ids) AND shelfGroup != :group")
    suspend fun updateGroupFor(ids: List<String>, group: String): Int

    @Transaction
    suspend fun groupSelected(ids: Set<String>, group: String): Int {
        var affected = 0
        for (chunk in ids.chunked(900)) affected += updateGroupFor(chunk, group)
        return affected
    }

    @Transaction
    suspend fun deleteSelectedAndSnapshotFiles(ids: Set<String>): List<DocumentStorage> {
        val references = storageReferences()
        // Older SQLite builds limit each statement to 999 parameters.
        ids.chunked(900).forEach { chunk ->
            deleteProgressFor(chunk)
            deleteRows(chunk)
        }
        return references
    }

    @Query("SELECT COUNT(*) FROM docs")
    suspend fun count(): Int

    // ── 数据层补充（只加方法，不动表） ──────────────────────
    // FTS4 是 external content 表，行号与 docs.rowid 一一对应，
    // 命中行号再换回实体，是「FTS → 文档」唯一可靠的桥。

    @Query("SELECT * FROM docs WHERE rowid = :rowId")
    suspend fun byRowId(rowId: Long): DocEntity?

    @Query("SELECT * FROM docs WHERE id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<DocEntity>

    /** 中文在 FTS4 的 simple 分词器里是一整句一个 token，只能靠 LIKE 补子串。 */
    @Query(
        "SELECT * FROM docs WHERE name LIKE '%' || :q || '%' " +
            "OR title LIKE '%' || :q || '%' OR plainText LIKE '%' || :q || '%' " +
            "ORDER BY addedAt DESC LIMIT :limit"
    )
    suspend fun like(q: String, limit: Int): List<DocEntity>

    @Query("SELECT * FROM docs WHERE name = :name ORDER BY addedAt DESC LIMIT 1")
    suspend fun byName(name: String): DocEntity?

    @Query("SELECT * FROM docs WHERE kind = :kind AND contentDigest = :digest ORDER BY addedAt, id")
    suspend fun byContent(kind: String, digest: String): List<DocEntity>

    @Query("SELECT * FROM docs WHERE revisionOfId = :id ORDER BY addedAt DESC, id LIMIT 1")
    suspend fun latestRevision(id: String): DocEntity?
}

@Dao
interface MarkDao {

    @Query("SELECT * FROM marks WHERE docId = :docId ORDER BY createdAt ASC")
    suspend fun forDoc(docId: String): List<MarkEntity>

    @Query("SELECT * FROM marks WHERE docId = :docId ORDER BY createdAt ASC")
    fun observeForDoc(docId: String): Flow<List<MarkEntity>>

    @Query("SELECT * FROM marks ORDER BY createdAt ASC")
    suspend fun all(): List<MarkEntity>

    @Query("SELECT * FROM marks ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<MarkEntity>>

    @Query("SELECT * FROM marks WHERE id = :id")
    suspend fun byId(id: String): MarkEntity?

    @Query("SELECT COUNT(*) FROM marks WHERE docId = :docId")
    suspend fun countForDoc(docId: String): Int

    @Query("SELECT COUNT(*) FROM marks")
    fun observeTotal(): Flow<Int>

    @Upsert
    suspend fun upsert(mark: MarkEntity)

    @Query("UPDATE marks SET note = :note, pen = COALESCE(:pen, pen) WHERE id = :id")
    suspend fun updateNote(id: String, note: String, pen: String?): Int

    @androidx.room.Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertReview(mark: MarkEntity): Long

    @Query("UPDATE marks SET note = :text WHERE id = :id AND docId = :docId AND reviewScope = :scope")
    suspend fun updateReview(docId: String, id: String, scope: String, text: String): Int

    @Query("DELETE FROM marks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM marks WHERE docId = :docId")
    suspend fun deleteForDoc(docId: String)

    // ── 数据层补充（只加方法，不动表） ──────────────────────

    @Query("SELECT * FROM marks WHERE rowid = :rowId")
    suspend fun byRowId(rowId: Long): MarkEntity?

    @Query("SELECT * FROM marks WHERE docId IN (:docIds) ORDER BY createdAt ASC")
    suspend fun forDocs(docIds: List<String>): List<MarkEntity>

    @Query(
        "SELECT * FROM marks WHERE note LIKE '%' || :q || '%' " +
            "OR quote LIKE '%' || :q || '%' ORDER BY createdAt ASC LIMIT :limit"
    )
    suspend fun like(q: String, limit: Int): List<MarkEntity>
}

@Dao
interface ProgressDao {

    @Query("SELECT EXISTS(SELECT 1 FROM docs WHERE id = :docId)")
    suspend fun documentExists(docId: String): Boolean

    @Query("SELECT * FROM progress WHERE docId = :docId")
    suspend fun forDoc(docId: String): ProgressEntity?

    /** 书架要按「最后一次翻到哪儿」排序，所以整表 observes。 */
    @Query("SELECT * FROM progress")
    fun observeAll(): Flow<List<ProgressEntity>>

    @Query("SELECT * FROM progress")
    suspend fun all(): List<ProgressEntity>

    @Upsert
    suspend fun upsert(p: ProgressEntity)

    @Transaction
    suspend fun record(docId: String, charOffset: Int?, formatLocation: String?, updatedAt: Long) {
        // An activity can deliver its final position after the user removes the document.
        if (!documentExists(docId)) return
        val previous = forDoc(docId)
        if (previous != null && previous.updatedAt > updatedAt) return
        upsert(ProgressEntity(docId, charOffset ?: previous?.charOffset ?: 0, updatedAt, formatLocation))
    }

    /** progress 没有外键，删文档时得自己清，否则同名重导入会带出旧位置。 */
    @Query("DELETE FROM progress WHERE docId = :docId")
    suspend fun clear(docId: String)

    @Query("SELECT COUNT(*) FROM progress")
    suspend fun count(): Int
}

/**
 * FTS 命中行。
 *
 * 为什么不直接用 [DocFts]：`@Fts4(contentEntity=…)` 的查询投影里没有 `rowid`，
 * 而 external content 表的 `docid` 与 `docs.rowid` 一一对应——这是「FTS 命中」
 * 换回「是哪篇文档」唯一可靠的桥。拿不到 rowid，命中就只是一段无主的文字。
 */
data class DocFtsRow(
    val rowid: Long,
    val title: String,
    val plainText: String,
)

data class MarkFtsRow(
    val rowid: Long,
    val note: String,
    val quote: String,
)

@Dao
interface SearchDao {

    @Query("SELECT * FROM docs_fts WHERE docs_fts MATCH :q LIMIT :limit")
    suspend fun searchDocs(q: String, limit: Int = 40): List<DocFts>

    @Query("SELECT * FROM marks_fts WHERE marks_fts MATCH :q LIMIT :limit")
    suspend fun searchMarks(q: String, limit: Int = 40): List<MarkFts>

    /**
     * 带 rowid 的命中。
     *
     * 注意 `MATCH` 对语法错误会直接抛 `SQLiteException`（实测：`"`、`a OR`、
     * `NEAR(` 都会抛），所以**调用方必须先把用户输入转成合法的 FTS 表达式**。
     * 这件事由 `SearchService.toMatchExpression` 做，不放这里——DAO 只负责查。
     */
    @Query("SELECT rowid, title, plainText FROM docs_fts WHERE docs_fts MATCH :q LIMIT :limit")
    suspend fun docRows(q: String, limit: Int = 40): List<DocFtsRow>

    @Query("SELECT rowid, note, quote FROM marks_fts WHERE marks_fts MATCH :q LIMIT :limit")
    suspend fun markRows(q: String, limit: Int = 40): List<MarkFtsRow>
}

@Database(
    entities = [
        DocEntity::class, MarkEntity::class, ProgressEntity::class,
        DocFts::class, MarkFts::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class QuandianDb : RoomDatabase() {
    abstract fun docs(): DocDao
    abstract fun marks(): MarkDao
    abstract fun progress(): ProgressDao
    abstract fun search(): SearchDao

    companion object {
        const val NAME = "quandian.db"
    }
}

val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE docs ADD COLUMN shelfGroup TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE marks ADD COLUMN reviewScope TEXT")
    }
}

val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE progress ADD COLUMN formatLocation TEXT")
    }
}

/** v1 → v2：网页包从「一列 base64」改成「落盘目录 + 兼容旧列」。 */
val MIGRATION_1_2: androidx.room.migration.Migration =
    object : androidx.room.migration.Migration(1, 2) {
        override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE docs ADD COLUMN bundleDir TEXT NOT NULL DEFAULT ''")
        }
    }

/**
 * v3 → v4：给墨迹表加一组可空的格式坐标。
 *
 * 只加列、不改行：v3 已有的正文批注六列全为 NULL，读回时按「正文批注」处理，
 * 用户资料一条都不动。新列全部可空，因此不需要回填默认值。
 */
val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE marks ADD COLUMN formatObjectId INTEGER")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatParagraph INTEGER")
    }
}

val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE marks ADD COLUMN formatKind TEXT")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatPage INTEGER")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatSlideId INTEGER")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatSheet TEXT")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatCell TEXT")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatValue TEXT")
        db.execSQL("ALTER TABLE marks ADD COLUMN formatConfirmed INTEGER")
    }
}

val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
    override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE docs ADD COLUMN originalDir TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE docs ADD COLUMN contentDigest TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE docs ADD COLUMN revisionOfId TEXT")
        db.execSQL(
            "UPDATE docs SET contentDigest = substr(source, 8) " +
                "WHERE kind IN ('DOCX', 'DOC', 'PDF', 'EPUB', 'PPTX', 'XLSX', 'CSV') " +
                "AND source LIKE 'sha256:%' AND length(source) = 71"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_docs_kind_contentDigest ON docs (kind, contentDigest)")
    }
}
