package app.quandian.data.repo

import app.quandian.core.anchor.AnchorResolver
import app.quandian.core.model.Anchor
import app.quandian.core.model.Mark
import app.quandian.core.model.Pen
import app.quandian.core.model.Resolved
import app.quandian.data.db.MarkDao
import app.quandian.data.db.MarkEntity
import app.quandian.data.model.toEntity
import app.quandian.data.model.toMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 一条墨迹在某一版正文里的落点。
 *
 * [resolved] 为 null 就是「待认领」——原文被改得认不出这段引文了。
 * 这不是错误状态：文件本来就该允许被修改，墨迹不该因此消失。
 */
data class AnchoredMark(
    val mark: Mark,
    val resolved: Resolved?,
) {
    val dangling: Boolean get() = resolved == null
}

/**
 * 墨迹仓库。
 *
 * 写路径上唯一需要小心的是**同区间只留一条**（`docs/ARCHITECTURE.md` 的取舍 1）：
 * 同一句再划一次是换笔色，不是并存。这条规则放在仓库里而不是 UI 里，
 * 否则「从搜索页落笔」和「从阅读台落笔」会走出两种行为。
 */
class MarkRepository(
    private val marks: MarkDao,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    fun observeForDoc(docId: String): Flow<List<Mark>> =
        marks.observeForDoc(docId).map { list -> list.map { it.toMark() } }
            .flowOn(Dispatchers.Default)

    val all: Flow<List<Mark>> =
        marks.observeAll().map { list -> list.map { it.toMark() } }
            .flowOn(Dispatchers.Default)

    val total: Flow<Int> = marks.observeTotal()

    suspend fun allOnce(): List<Mark> = withContext(Dispatchers.IO) { marks.all().map { it.toMark() } }

    suspend fun forDoc(docId: String): List<Mark> = withContext(Dispatchers.IO) {
        marks.forDoc(docId).map { it.toMark() }
    }

    suspend fun forDocs(docIds: List<String>): List<Mark> = withContext(Dispatchers.IO) {
        if (docIds.isEmpty()) emptyList() else marks.forDocs(docIds).map { it.toMark() }
    }

    suspend fun byId(id: String): Mark? = withContext(Dispatchers.IO) { marks.byId(id)?.toMark() }

    suspend fun countForDoc(docId: String): Int = withContext(Dispatchers.IO) { marks.countForDoc(docId) }

    // ── 落笔 ──────────────────────────────────────────────

    /**
     * 新建一条墨迹。
     *
     * [plainText] 是当前的全文纯文本：`AnchorResolver.makeAnchor` 要用它算
     * quote / prefix / suffix / ordinal。让仓库来做这件事而不是调用方，
     * 是因为「锚点必须由正文算出来」这条不该靠调用方自觉。
     */
    suspend fun ink(
        docId: String,
        pen: Pen,
        plainText: String,
        start: Int,
        end: Int,
        note: String = "",
    ): Mark = withContext(Dispatchers.IO) {
        val s = start.coerceIn(0, plainText.length)
        val e = end.coerceIn(s, plainText.length)
        val anchor = AnchorResolver.makeAnchor(plainText, s, e)
        val existing = marks.forDoc(docId).firstOrNull { sameSpan(it, anchor) }
        val mark = Mark(
            id = existing?.id ?: newId(),
            docId = docId,
            pen = pen,
            note = note.ifBlank { existing?.note.orEmpty() },
            anchor = anchor,
            createdAt = existing?.createdAt ?: now(),
        )
        marks.upsert(mark.toEntity())
        mark
    }

    suspend fun saveReview(docId: String, plain: String, change: app.quandian.core.model.ReviewChange) =
        withContext(Dispatchers.IO) {
            require(change.text.isNotBlank())
            if (change.editing) {
                check(marks.updateReview(docId, change.id, change.scope.name, change.text) == 1) { "这条意见已移除" }
            } else {
                val row = change.newMark(docId, plain, now()).toEntity()
                if (marks.insertReview(row) == -1L)
                    check(marks.updateReview(docId, change.id, change.scope.name, change.text) == 1)
            }
        }

    /** 直接用现成锚点落一笔（跨设备迁移、从旧版本带过来的墨迹）。 */
    suspend fun upsert(mark: Mark) = withContext(Dispatchers.IO) { marks.upsert(mark.toEntity()) }

    /**
     * 存一条专用格式批注（PDF / PPTX / XLSX）。
     *
     * 不经过正文锚点：格式批注没有 plainText，也没有「第几段」。
     * 锚点字段留空，坐标只走 [mark.format]。
     */
    suspend fun annotate(
        docId: String,
        pen: Pen,
        note: String,
        format: app.quandian.core.format.FormatAnchor,
        now: Long = System.currentTimeMillis(),
    ): Mark = withContext(Dispatchers.IO) {
        val mark = Mark(
            id = newId(),
            docId = docId,
            pen = pen,
            note = note,
            anchor = Anchor(quote = format.value.take(120), prefix = "", suffix = "", ordinal = 0, atChar = 0),
            createdAt = now,
            format = format,
        )
        marks.upsert(mark.toEntity())
        mark
    }

    /** 这份文件上所有**格式批注**，按页/格排序。正文批注不在里面。 */
    fun observeFormat(docId: String): Flow<List<Mark>> =
        observeForDoc(docId).map { list -> list.filter { it.format != null }.sortedBy { it.format?.page ?: 0 } }

    /** Edit the note and optional pen in place so a concurrent deletion stays deleted. */
    suspend fun note(id: String, note: String, pen: Pen? = null): Mark? = withContext(Dispatchers.IO) {
        if (marks.updateNote(id, note, pen?.name) == 0) return@withContext null
        marks.byId(id)?.toMark()
    }

    /** 换笔色。同一句再划一次走的就是这里。 */
    suspend fun repen(id: String, pen: Pen): Mark? = withContext(Dispatchers.IO) {
        val cur = marks.byId(id) ?: return@withContext null
        val next = cur.copy(pen = pen.name)
        marks.upsert(next)
        next.toMark()
    }

    /** 整体替换（编辑器里改引文与批注一起改）。 */
    suspend fun update(mark: Mark) = withContext(Dispatchers.IO) { marks.upsert(mark.toEntity()) }

    suspend fun erase(markId: String) = withContext(Dispatchers.IO) { marks.delete(markId) }

    suspend fun eraseAllFor(docId: String) = withContext(Dispatchers.IO) { marks.deleteForDoc(docId) }

    // ── 定位 ──────────────────────────────────────────────

    /**
     * 把一批墨迹落到当前正文的坐标上。
     *
     * 在渲染路径上跑（见 ARCHITECTURE 的数据流），不是在保存时算——所以
     * 同一篇文档换了个版本重新导入后，旧墨迹仍然按**新内容**重新找位。
     */
    fun anchor(marks: List<Mark>, plainText: String): List<AnchoredMark> =
        marks.map { AnchoredMark(it, AnchorResolver.resolve(plainText, it.anchor)) }

    suspend fun anchoredForDoc(docId: String, plainText: String): List<AnchoredMark> {
        val list = forDoc(docId)
        return withContext(Dispatchers.Default) { anchor(list, plainText) }
    }

    // ── 内部 ──────────────────────────────────────────────

    /**
     * 「同一句」的判定：引文相同且序号相同。
     *
     * 不比 atChar——坐标会漂，而且真正决定「是不是这处」的正是
     * 「同样的引文、第几次出现」这两个字段。
     */
    private fun sameSpan(existing: MarkEntity, anchor: Anchor): Boolean =
        existing.reviewScope == null && existing.formatKind == null &&
            existing.quote == anchor.quote && existing.ordinal == anchor.ordinal
}
