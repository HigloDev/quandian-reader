package app.quandian.core.anchor

import app.quandian.core.model.Anchor
import app.quandian.core.model.Mark
import app.quandian.core.model.Resolved

/**
 * 全文纯文本的索引：把「字符偏移」和「块」对上。
 *
 * 解析出来的每个 [app.quandian.core.model.Block] 在 [plain] 里占一段连续区间，
 * 块与块之间用一个换行符隔开（保证「这一段末」和「下一段首」不会被误当成相邻文本）。
 */
class TextIndex(val plain: String, private val blockRanges: List<IntRange>) {

    fun blockAt(char: Int): Int {
        if (blockRanges.isEmpty()) return -1
        var lo = 0
        var hi = blockRanges.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            val r = blockRanges[mid]
            when {
                char < r.first -> hi = mid - 1
                char > r.last -> lo = mid + 1
                else -> return mid
            }
        }
        // 落在块间换行上：归给前一块
        return blockRanges.indexOfLast { it.first <= char }.coerceAtLeast(0)
    }

    fun rangeOf(block: Int): IntRange? = blockRanges.getOrNull(block)

    companion object {
        fun of(blocks: List<app.quandian.core.model.Block>): TextIndex {
            val sb = StringBuilder()
            val ranges = ArrayList<IntRange>(blocks.size)
            blocks.forEachIndexed { i, b ->
                if (i > 0) sb.append('\n')
                val start = sb.length
                sb.append(b.plain)
                ranges.add(start until start + b.plain.length)
            }
            return TextIndex(sb.toString(), ranges)
        }
    }
}

/**
 * 锚点解析：三级回退。
 *
 * 1. exact   引文精确命中（可能多处，按前后文相似度 + 位置距离挑最优）
 * 2. trim    引文两头各截若干字再试（原文被局部改过）
 * 3. context 前缀尾 + 后缀首夹逼（引文中段被改得认不出）
 *
 * 都失败返回 null —— 由调用方塞进「待认领」，不许悄悄丢掉。
 */
object AnchorResolver {

    private const val CTX = 32

    fun makeAnchor(plain: String, start: Int, end: Int): Anchor {
        val s = start.coerceIn(0, plain.length)
        val e = end.coerceIn(s, plain.length)
        val quote = plain.substring(s, e)
        val prefix = plain.substring(maxOf(0, s - CTX), s)
        val suffix = plain.substring(e, minOf(plain.length, e + CTX))
        val ordinal = occurrences(plain, quote).count { it < s }
        return Anchor(
            quote = squash(quote),
            prefix = squash(prefix),
            suffix = squash(suffix),
            ordinal = ordinal,
            atChar = s,
        )
    }

    fun makeAnchor(mark: Mark): Anchor = mark.anchor

    fun resolve(plain: String, anchor: Anchor): Resolved? {
        if (plain.isEmpty()) return null
        val quote = squash(anchor.quote)
        if (quote.isEmpty()) return null

        val originalStart = anchor.atChar
        val rawEnd = originalStart.toLong() + anchor.quote.length
        if (originalStart >= 0 && rawEnd <= plain.length && plain.startsWith(anchor.quote, originalStart)) {
            val end = rawEnd.toInt()
            val before = plain.substring((originalStart - CTX).coerceAtLeast(0), originalStart)
            val after = plain.substring(end, (end + CTX).coerceAtMost(plain.length))
            if (squash(before) == anchor.prefix && squash(after) == anchor.suffix)
                return Resolved(originalStart, end, "exact")
        }

        val flat = squash(plain)
        val map = buildMapping(plain)          // 归一化位置 → 原文位置

        fun toRaw(s: Int, e: Int): Resolved {
            val rs = map.getOrElse(s) { plain.length }
            val re = if (e >= map.size) plain.length else map[e]
            return Resolved(rs, re, "exact")
        }

        val pre = squash(anchor.prefix)
        val post = squash(anchor.suffix)

        fun score(at: Int, len: Int): Double {
            var s = 0.0
            if (pre.isNotEmpty()) {
                val left = flat.substring(maxOf(0, at - pre.length), at)
                s += tailSimilarity(left, pre) * 2.0
            }
            if (post.isNotEmpty()) {
                val right = flat.substring(minOf(flat.length, at + len), minOf(flat.length, at + len + post.length))
                s += headSimilarity(right, post) * 2.0
            }
            val dist = kotlin.math.abs(at - anchor.atChar).toDouble() / maxOf(200, flat.length)
            s -= minOf(1.0, dist) * 0.5
            return s
        }

        fun best(hits: List<Int>, len: Int): Int =
            hits.maxByOrNull { score(it, len) } ?: hits.first()

        // ① 精确
        val exact = occurrences(flat, quote)
        if (exact.isNotEmpty()) {
            val at = best(exact, quote.length)
            return toRaw(at, at + quote.length).copy(via = "exact")
        }

        // ② 两头截断。窗口随引文长度自适应——短引文（七字以内）也要能兜住「删了一个字」。
        val windows = ArrayList<Pair<Int, Int>>()
        for (t in intArrayOf(6, 10, 3)) {
            if (quote.length > 2 * t + 4) windows.add(t to t)
        }
        // 兜底窗口：保证核心至少剩 2 字
        val floor = maxOf(1, (quote.length - 2) / 2)
        if (quote.length - 2 * floor >= 2 && windows.none { it.first == floor }) {
            windows.add(floor to floor)
        }
        for ((a, b) in windows) {
            if (quote.length <= a + b) continue
            val core = quote.substring(a, quote.length - b)
            if (core.length < 2) continue
            val hits = occurrences(flat, core)
            if (hits.isNotEmpty()) {
                val at = best(hits, core.length)
                val st = maxOf(0, at - a)
                val en = minOf(flat.length, at + core.length + b)
                return toRaw(st, en).copy(via = "trim")
            }
        }

        // ③ 前后文夹逼：优先两头都命中；只有一头也能定一个可用的区间
        if (pre.length > 6 && post.length > 6) {
            val p = flat.indexOf(pre.takeLast(14))
            val q = flat.indexOf(post.take(14))
            if (p != -1 && q > p) return toRaw(p + 14, q).copy(via = "context")
        }
        if (pre.length > 6) {
            val p = flat.indexOf(pre.takeLast(14))
            if (p != -1) {
                val st = p + 14
                return toRaw(st, minOf(flat.length, st + quote.length)).copy(via = "context")
            }
        }
        if (post.length > 6) {
            val q = flat.indexOf(post.take(14))
            if (q != -1) {
                val en = q
                return toRaw(maxOf(0, en - quote.length), en).copy(via = "context")
            }
        }
        return null
    }

    // ── 工具 ──────────────────────────────────────────────

    private fun occurrences(hay: String, needle: String): List<Int> {
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var i = hay.indexOf(needle)
        while (i != -1) {
            out.add(i)
            i = hay.indexOf(needle, i + maxOf(1, needle.length))
        }
        return out
    }

    /** 连续空白压成一个空格；返回归一化文本，长度可能与原文不同。 */
    fun squash(s: String): String {
        val sb = StringBuilder(s.length)
        var prevSpace = false
        for (ch in s) {
            if (ch.isWhitespace()) {
                if (!prevSpace) { sb.append(' '); prevSpace = true }
            } else {
                sb.append(ch); prevSpace = false
            }
        }
        while (sb.isNotEmpty() && sb.last() == ' ') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    /** 归一化文本每个下标 → 原文本下标。 */
    private fun buildMapping(raw: String): IntArray {
        val out = ArrayList<Int>(raw.length)
        var prevSpace = false
        for (i in raw.indices) {
            val ch = raw[i]
            if (ch.isWhitespace()) {
                if (!prevSpace) { out.add(i); prevSpace = true }
            } else {
                out.add(i); prevSpace = false
            }
        }
        while (out.isNotEmpty() && raw[out.last()].isWhitespace()) out.removeAt(out.size - 1)
        return out.toIntArray()
    }

    private fun headSimilarity(a: String, b: String): Double {
        val n = minOf(a.length, b.length)
        if (n == 0) return 0.0
        var k = 0
        while (k < n && a[k] == b[k]) k++
        return k.toDouble() / n
    }

    private fun tailSimilarity(a: String, b: String): Double {
        val n = minOf(a.length, b.length)
        if (n == 0) return 0.0
        var k = 0
        while (k < n && a[a.length - 1 - k] == b[b.length - 1 - k]) k++
        return k.toDouble() / n
    }
}
