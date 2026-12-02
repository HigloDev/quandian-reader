package app.quandian.data.repo

import app.quandian.core.model.Mark
import app.quandian.core.search.DocIndex
import app.quandian.core.search.Hit
import app.quandian.core.search.Searcher
import app.quandian.core.search.Where
import app.quandian.data.codec.BlocksCodec
import app.quandian.data.db.DocDao
import app.quandian.data.db.DocEntity
import app.quandian.data.db.MarkDao
import app.quandian.data.db.SearchDao
import app.quandian.data.model.toMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.database.sqlite.SQLiteException

/**
 * 一次检索的全部产出。
 *
 * [bootstrapped] 说明这一轮是「FTS/LIKE 找候选 + core 排序」还是
 * 「库太小，直接全量排」——出问题时要能看出来是索引的问题还是排序的问题。
 */
data class SearchResult(
    val query: String,
    val hits: List<Hit>,
    val viaFts: Int,
    val viaLike: Int,
) {
    val isEmpty: Boolean get() = hits.isEmpty()

    fun count(where: Where): Int = hits.count { it.where == where }
}

/**
 * 检索。
 *
 * 分工是刻意的：
 * - **FTS 负责找候选**：`docs_fts` / `marks_fts` 是 external content 表，
 *   Room 的 `@Fts4` 自动建了同步触发器（实测 upsert / update / delete 后都能立刻查到，
 *   见 `DataLayerTest.ftsTracksUpsertAndDelete`），拿 rowid 换回实体。
 * - **core 的 [Searcher] 负责排序与摘要**：它给的分数、截断窗口、`Where` 标注是
 *   UI 已经按着写好的，不能让两条路径给出两种排序。
 *
 * 中文的坑：FTS4 的 simple 分词器把一整段连续中文当成一个 token。
 * 实测 `"这是一段中文正文"` 能命中，`"中文"` 命中不了——所以**必须**并一条
 * `LIKE '%q%'` 的子串检索，否则搜「中文」这个动作在中文文档上是失灵、
 * 而不是「没有结果」。这条 fallback 是产品正确性的一部分，不是优化。
 */
class SearchService(
    private val docs: DocDao,
    private val marks: MarkDao,
    private val fts: SearchDao,
) {

    /**
     * 检索。[query] 是用户原样输入的字符串——这里负责把它变成合法的 FTS 表达式，
     * 因为 `MATCH` 遇到 `"`、`a OR`、`NEAR(` 会直接抛 `SQLiteException`（实测）。
     */
    suspend fun search(query: String, limit: Int = 60): SearchResult = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext SearchResult(q, emptyList(), 0, 0)

        val ftsDocs = runFts { fts.docRows(toMatchExpression(q), limit) }
            .mapNotNull { row -> docs.byRowId(row.rowid) }
        val ftsMarks = runFts { fts.markRows(toMatchExpression(q), limit) }
            .mapNotNull { row -> marks.byRowId(row.rowid) }

        // 子串兜底：中文短词、以及 FTS 分词切不中的情况
        val terms = q.split(Regex("\\s+"))
        val seed = terms.maxByOrNull { it.length }?.takeIf { it != q }
        val likeDocs = docs.like(q, limit) + (seed?.let { docs.like(it, limit) } ?: emptyList())
        val likeMarks = marks.like(q, limit) + (seed?.let { marks.like(it, limit) } ?: emptyList())

        val docMap = LinkedHashMap<String, DocEntity>()
        (ftsDocs + likeDocs).forEach { docMap[it.id] = it }
        val markMap = LinkedHashMap<String, Mark>()
        (ftsMarks.map { it.toMark() } + likeMarks.map { it.toMark() }).forEach { markMap[it.id] = it }

        // 墨迹命中时把它的文档也带进来：结果要点得开
        val missingDocIds = markMap.values.map { it.docId }.filter { it !in docMap }.distinct()
        if (missingDocIds.isNotEmpty()) {
            docs.byIds(missingDocIds).forEach { docMap[it.id] = it }
        }

        val indices = docMap.values.map { it.toIndex() }
        val hits = Searcher.search(q, indices, markMap.values.toList(), limit)

        // 兜底：FTS 与 LIKE 都没命中时，用 core 的 Searcher 全量扫一遍。
        // 小库（几十篇）里这一步比「给用户一个空结果」诚实得多。
        val finalHits = if (hits.isEmpty()) {
            val all = docs.all().map { it.toIndex() }
            val allMarks = marks.all().map { it.toMark() }
            Searcher.search(q, all, allMarks, limit)
        } else {
            hits
        }

        SearchResult(
            query = q,
            hits = finalHits,
            viaFts = ftsDocs.size + ftsMarks.size,
            viaLike = likeDocs.size + likeMarks.size,
        )
    }

    /** 只要文档命中（检索页的「文件」分组）。 */
    suspend fun searchDocs(query: String, limit: Int = 40): List<Hit> =
        search(query, limit).hits.filter { it.where != Where.MARK }

    /** 只要墨迹命中（检索页的「圈点」分组）。 */
    suspend fun searchMarks(query: String, limit: Int = 40): List<Hit> =
        search(query, limit).hits.filter { it.where == Where.MARK }

    /**
     * 用户输入 → 合法的 FTS4 MATCH 表达式。
     *
     * 做法：按空白切词，每个词剥掉 FTS 的语法字符（`" * ( ) - : ^`），
     * 再整体用双引号包成短语，词之间用空格连接（FTS4 里空格就是隐式 AND，
     * 实测比写 `AND` 可靠——`room AND android` 反而命中 0）。
     *
     * 剥干净之后如果什么都不剩，返回 `""`，调用方会跳过 FTS 只走 LIKE。
     */
    fun toMatchExpression(query: String): String {
        val terms = query.split(Regex("\\s+"))
            .map { it.replace(FTS_UNSAFE, "") }
            .filter { it.isNotEmpty() }
        if (terms.isEmpty()) return ""
        return terms.joinToString(" ") { "\"$it\"" }
    }

    // ── 内部 ──────────────────────────────────────────────

    /**
     * MATCH 语法错误不往上抛。
     *
     * 用户随手输入一个 `"` 或者粘贴一段带引号的句子，SQLite 会抛
     * `malformed MATCH expression`。这条路径的失败语义应该是「没搜到」，
     * 不是「应用崩了」——LIKE 那一趟会把该找到的找回来。
     */
    private inline fun <T> runFts(block: () -> List<T>): List<T> = try {
        block()
    } catch (_: SQLiteException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private fun DocEntity.toIndex(): DocIndex = DocIndex(
        id = id,
        name = name,
        title = title,
        plain = plainText,
        blocks = BlocksCodec.decode(blocksJson),
    )

    companion object {
        /** FTS4 的语法字符。留着它们会让 MATCH 直接抛异常。 */
        private val FTS_UNSAFE = Regex("[\"'*():^\\-+{}<>~\\\\]")
    }
}
