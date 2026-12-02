package qd.oo.xlsx

import app.quandian.core.legacy.CompoundFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.math.BigDecimal

/**
 * 旧版 Excel（BIFF8 .xls）只读解析。
 *
 * 边界写死在这几行里，宁可拒绝也不猜：
 *
 *  - 只认 **BIFF8**（BOF vers 0x0600）。BIFF5/7（Excel 95 及更早）的字符串是
 *    ANSI 且记录号不同，强行按 BIFF8 读会得到乱码——遇到就明确拒绝。
 *  - 加密（FILEPASS）直接拒绝：不尝试解密，也不把密文当数据读。
 *  - 不执行公式、不解析宏、不跟随外链、不联网。公式只取**文件里缓存的**结果；
 *    没有缓存就标成「空缓存」，绝不显示成 0。
 *  - 缺值不补 0：只有真实存在的单元格记录才会生成 Cell。
 *  - 截断、长度越界、记录错位一律抛 [Refused]，不静默改写。
 *
 * 坐标沿用 XLSX 的 [Workbook] / [Sheet] / [Cell]，所以网格、A1 选中、
 * 批注回跳这些上层能力不需要为 .xls 再写一套。
 */
object Biff8 {

    /** 明确的拒绝原因。消息会原样展示给用户，不包一层「解析失败」。 */
    class Refused(message: String) : Exception(message)

    private fun refuse(why: String): Nothing = throw Refused(why)

    // ── 记录号（MS-XLS）──────────────────────────────────
    private const val BOF = 0x0809
    private const val EOF = 0x000A
    private const val FILEPASS = 0x002F
    private const val BOUNDSHEET = 0x0085
    private const val SST = 0x00FC
    private const val CONTINUE = 0x003C
    private const val FORMAT = 0x041E
    private const val XF = 0x00E0
    private const val DATEMODE = 0x0022
    private const val LABELSST = 0x00FD
    private const val LABEL = 0x0204
    private const val NUMBER = 0x0203
    private const val RK = 0x027E
    private const val MULRK = 0x00BD
    private const val FORMULA = 0x0006
    private const val STRING = 0x0207
    private const val BOOLERR = 0x0205
    private const val DIMENSIONS = 0x0200

    /** 一个记录：类型 + 数据 + 紧跟其后的 CONTINUE 段。 */
    private class Record(
        val offset: Int,
        val type: Int,
        val data: ByteArray,
        val continues: List<ByteArray>,
    )

    fun looksLike(bytes: ByteArray): Boolean = CompoundFile.looksLike(bytes)

    fun parse(bytes: ByteArray): Workbook {
        if (!CompoundFile.looksLike(bytes)) refuse("这不是旧版 Excel 的复合文件（缺 OLE2 头）。")
        val container = runCatching { CompoundFile(bytes) }
            .getOrElse { refuse("旧版 Excel 的复合文件结构损坏或已截断。") }
        // BIFF8 的流名叫 Workbook；BIFF5 叫 Book。
        val stream = container.stream("Workbook")
            ?: container.stream("Book")?.let { refuse("这是 Excel 95 及更早的文件（BIFF5/7），本版本只支持 BIFF8 .xls。") }
            ?: refuse("复合文件里没有 Workbook 流，不是 Excel 工作簿。")

        if (stream.size < 8) refuse("Workbook 流过短，文件可能已截断。")
        val records = readRecords(stream)
        if (records.isEmpty()) refuse("Workbook 流里没有任何记录。")

        val bof = records.first()
        if (bof.type != BOF || u16(bof.data, 2) != 0x0005) refuse("Workbook 流缺少有效的全局 BOF。")
        val vers = u16(bof.data, 0)
        if (vers != 0x0600) {
            refuse(
                when (vers) {
                    0x0500 -> "这是 Excel 95 或更早的文件（BIFF5/7），本版本只支持 BIFF8 .xls。"
                    else -> "Workbook 版本 0x${vers.toString(16)} 不受支持，本版本只读 BIFF8。"
                }
            )
        }

        // ── 全局子流：绑定表、字符串池、格式、样式 ─────────────
        val bounds = ArrayList<BoundSheet>()
        var sst: List<String> = emptyList()
        var date1904 = false
        val numFmts = HashMap<Int, String>()
        val xfFmt = ArrayList<Int>()

        var i = 1
        while (i < records.size) {
            val r = records[i]
            when (r.type) {
                FILEPASS -> refuse("这个 .xls 已加密，本版本不读加密工作簿。")
                EOF -> break
                BOUNDSHEET -> {
                    val offset = i32(r.data, 0)
                    val visibility = r.data[4].toInt() and 0x03
                    val sheetType = r.data[5].toInt() and 0xff
                    val name = readShortString(r.data, 6)
                    bounds.add(BoundSheet(name, offset, visibility, sheetType))
                }
                SST -> sst = readSst(r)
                DATEMODE -> date1904 = u16(r.data, 0) == 1
                FORMAT -> {
                    val id = u16(r.data, 0)
                    numFmts[id] = readString16(r.data, 2)
                }
                XF -> xfFmt.add(u16(r.data, 2))
            }
            i++
        }
        if (records.getOrNull(i)?.type != EOF) refuse("Workbook 的全局子流没有结束记录。")
        if (bounds.isEmpty()) refuse("这个工作簿里没有工作表。")

        // ── 逐表：只读工作表（type 0），跳过图表的 BOF ─────────
        val sheets = ArrayList<Sheet>()
        for (b in bounds) {
            if (b.type != 0 || b.visibility != 0) continue
            val start = records.binarySearchBy(b.offset) { it.offset }
            if (start <= i) refuse("工作表「${b.name}」的子流偏移越界，文件可能已截断。")
            val sheet = readSheet(records, start, b.name, sst)
            sheets.add(sheet)
        }
        if (sheets.isEmpty()) refuse("这个工作簿没有可见工作表（只有图表或已全部隐藏）。")

        return Workbook(
            sheets = sheets,
            date1904 = date1904,
            numFmts = BUILTIN_FMT + numFmts,
            xfNumFmt = xfFmt,
            sharedCount = sst.size,
        )
    }

    private class BoundSheet(val name: String, val offset: Int, val visibility: Int, val type: Int)

    private fun readRecords(stream: ByteArray): List<Record> {
        val out = ArrayList<Record>()
        var p = 0
        while (p + 4 <= stream.size) {
            val type = u16(stream, p)
            val len = u16(stream, p + 2)
            if (type == 0 && len == 0 && out.lastOrNull()?.type == EOF) break
            if (out.size >= 750_000) refuse("旧工作簿包含过多记录，超出可读范围。")
            val body = p + 4
            if (body + len > stream.size) refuse("记录在偏移 $p 处被截断（需要 $len 字节，只剩 ${stream.size - body}）。")
            val data = stream.copyOfRange(body, body + len)
            val cont = ArrayList<ByteArray>()
            var next = body + len
            while (next + 4 <= stream.size && u16(stream, next) == CONTINUE) {
                val cl = u16(stream, next + 2)
                val cb = next + 4
                if (cb + cl > stream.size) refuse("CONTINUE 记录在偏移 $next 处被截断。")
                cont.add(stream.copyOfRange(cb, cb + cl))
                next = cb + cl
            }
            out.add(Record(p, type, data, cont))
            p = next
        }
        return out
    }

    // ── 工作表子流 ────────────────────────────────────────

    private fun readSheet(
        records: List<Record>,
        start: Int,
        name: String,
        sst: List<String>,
    ): Sheet {
        val first = records[start]
        if (first.type != BOF || u16(first.data, 0) != 0x0600 || u16(first.data, 2) != 0x0010) {
            refuse("工作表「$name」缺少有效的子流。")
        }
        val cells = HashMap<Long, Cell>()
        var pendingFormula: Cell? = null
        var p = start + 1
        while (p < records.size) {
            val r = records[p]
            if (r.type != STRING) pendingFormula = null
            when (r.type) {
                EOF -> break
                BOF -> refuse("工作表「$name」在结束前被截断。")
                DIMENSIONS -> Unit
                0x00D6 -> refuse("工作表「$name」包含本版无法可靠读取的旧式富文本单元格。")
                LABELSST -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    val isst = i32(r.data, 6)
                    val text = sst.getOrNull(isst) ?: refuse("工作表「$name」引用了不存在的共享字符串。")
                    put(cells, row, col, Cell(col, row, CellKind.TEXT, text, null, xfIndex(r.data)))
                }
                LABEL -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    put(cells, row, col, Cell(col, row, CellKind.TEXT, readString16(r.data, 6), null, xfIndex(r.data)))
                }
                NUMBER -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    val v = f64(r.data, 6)
                    put(cells, row, col, Cell(col, row, CellKind.NUMBER, plain(v), null, xfIndex(r.data)))
                }
                RK -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    val v = rk(i32(r.data, 6))
                    put(cells, row, col, Cell(col, row, CellKind.NUMBER, plain(v), null, xfIndex(r.data)))
                }
                MULRK -> {
                    val row = u16(r.data, 0) + 1
                    val first = u16(r.data, 2)
                    // 尾部两字节是 colLast；中间是 (ixfe u16, RK u32) 对
                    val pairs = (r.data.size - 6) / 6
                    if (pairs <= 0 || r.data.size != 6 + pairs * 6 ||
                        u16(r.data, r.data.size - 2) != first + pairs - 1) {
                        refuse("工作表「$name」的连续数字列记录不完整。")
                    }
                    for (k in 0 until pairs) {
                        val off = 4 + k * 6
                        val col = first + k + 1
                        val v = rk(i32(r.data, off + 2))
                        put(cells, row, col, Cell(col, row, CellKind.NUMBER, plain(v), null, u16(r.data, off)))
                    }
                }
                BOOLERR -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    need(r.data, 6, 2)
                    val value = r.data[6].toInt() and 0xff
                    val isError = r.data[7].toInt() and 0xff == 1
                    val cell = if (isError) {
                        Cell(col, row, CellKind.ERROR, errorText(value), null, xfIndex(r.data))
                    } else {
                        Cell(col, row, CellKind.BOOL, if (value == 0) "0" else "1", null, xfIndex(r.data))
                    }
                    put(cells, row, col, cell)
                }
                FORMULA -> {
                    val row = u16(r.data, 0) + 1
                    val col = u16(r.data, 2) + 1
                    need(r.data, 6, 8)
                    val res = r.data.copyOfRange(6, 14)
                    val cached = formulaCell(col, row, res, xfIndex(r.data))
                    put(cells, row, col, cached)
                    if (isStringResult(res)) pendingFormula = cached
                }
                STRING -> {
                    val target = pendingFormula
                    if (target != null) {
                        val text = readString16(r.data, 0)
                        val kind = if (text.isEmpty()) CellKind.EMPTY_STRING else CellKind.TEXT
                        cells[Sheet.key(target.row, target.col)] =
                            Cell(target.col, target.row, kind, text, null, target.style, hasFormula = true)
                        pendingFormula = null
                    }
                }
            }
            p++
        }
        if (records.getOrNull(p)?.type != EOF) refuse("工作表「$name」缺少结束记录。")
        return Sheet(
            name = name,
            cells = cells,
            colWidths = emptyMap(),
            merges = emptyList(),
            coveredByAnchor = emptyMap(),
            anchorSpan = emptyMap(),
        )
    }

    private fun put(cells: HashMap<Long, Cell>, row: Int, col: Int, cell: Cell) {
        if (col !in 1..256 || cells.put(Sheet.key(row, col), cell) != null) {
            refuse("旧工作簿存在重复或越界单元格。")
        }
    }

    private fun xfIndex(data: ByteArray): Int = if (data.size >= 6) u16(data, 4) else -1

    // MS-XLS FormulaValue stores the special marker in the last two bytes.
    private fun formulaCell(col: Int, row: Int, res: ByteArray, xf: Int): Cell {
        val (kind, raw) = if (u16(res, 6) == 0xFFFF) {
            when (res[0].toInt() and 0xff) {
                0 -> CellKind.FORMULA_NOCACHE to null
                1 -> CellKind.BOOL to if (res[2].toInt() == 0) "0" else "1"
                2 -> CellKind.ERROR to errorText(res[2].toInt() and 0xff)
                3 -> CellKind.EMPTY_STRING to ""
                else -> refuse("发现不支持的旧工作簿公式缓存类型。")
            }
        } else {
            CellKind.FORMULA_CACHE to plain(f64(res, 0))
        }
        return Cell(col, row, kind, raw, null, xf, hasFormula = true)
    }

    private fun isStringResult(res: ByteArray): Boolean =
        u16(res, 6) == 0xFFFF && res[0].toInt() == 0

    /** BIFF8 的错误码 → 用户看得懂的说明。不认识的错误码原样给码，不猜成 0。 */
    private fun errorText(code: Int): String = when (code) {
        0x00 -> "#NULL!"
        0x07 -> "#DIV/0!"
        0x0F -> "#VALUE!"
        0x17 -> "#REF!"
        0x1D -> "#NAME?"
        0x24 -> "#NUM!"
        0x2A -> "#N/A"
        else -> "#ERR($code)"
    }

    // ── RK 与数字 ─────────────────────────────────────────

    /**
     * RK 的最低位表示除以 100，次低位表示高 30 位为有符号整数。
     */
    private fun rk(raw: Int): Double {
        val scaled = (raw and 0x01) != 0
        val integer = (raw and 0x02) != 0
        val v = if (integer) {
            (raw shr 2).toDouble()
        } else {
            // 高 30 位是 IEEE double 的高 30 位，低 34 位补零
            java.lang.Double.longBitsToDouble((raw.toLong() and 0xFFFFFFFCL) shl 32)
        }
        return if (scaled) v / 100.0 else v
    }

    /** double → 文本，去掉多余的 .0，但**不舍入、不改值**。 */
    private fun plain(v: Double): String {
        if (!v.isFinite()) refuse("旧工作簿包含无效的数字或公式缓存。")
        val bd = BigDecimal(v.toString())
        return bd.stripTrailingZeros().toPlainString()
    }

    // ── 字符串 ────────────────────────────────────────────

    /**
     * SST + CONTINUE。
     *
     * 字符串可以横跨多个 CONTINUE，而**每个新段的开头都有一个字节的 grbit**，
     * 说明这一段用单字节还是双字节。这是 BIFF8 里最容易读错的地方：
     * 不处理它，长字符串就会整条错位成乱码。
     */
    private fun readSst(record: Record): List<String> {
        val segments = ArrayList<ByteArray>(1 + record.continues.size)
        segments.add(record.data)
        segments.addAll(record.continues)
        var seg = 0
        var pos = 8 // 跳过 cstTotal / cstUnique

        fun ensure() {
            while (seg < segments.size && pos >= segments[seg].size) { seg++; pos = 0 }
        }
        fun u8(): Int {
            ensure()
            if (seg >= segments.size) refuse("共享字符串表被截断。")
            return segments[seg][pos++].toInt() and 0xff
        }
        fun u16v(): Int = u8() or (u8() shl 8)
        fun u32v(): Int {
            val a = u16v(); val b = u16v()
            return a or (b shl 16)
        }

        val unique = i32(record.data, 4)
        val segmentBytes = segments.sumOf { it.size }
        val maximum = minOf(750_000, (segmentBytes - 8) / 3)
        if (unique !in 0..maximum) refuse("旧工作簿的共享字符串数量超出可读范围或与内容不符。")
        val list = ArrayList<String>(unique)
        for (n in 0 until unique) {
            ensure()
            if (seg >= segments.size) refuse("共享字符串表被截断。")
            val cch = u16v()
            val grbit = u8()
            var wide = (grbit and 0x01) != 0
            val rich = (grbit and 0x08) != 0
            val farEast = (grbit and 0x04) != 0
            val cRun = if (rich) u16v() else 0
            val cbExt = if (farEast) u32v() else 0

            val sb = StringBuilder(cch)
            var remaining = cch
            while (remaining > 0) {
                ensure()
                if (seg >= segments.size) refuse("共享字符串表在字符中途被截断。")
                val segBytes = segments[seg]
                val avail = segBytes.size - pos
                if (avail <= 0) { seg++; pos = 0; continue }
                if (wide) {
                    val take = minOf(remaining, avail / 2)
                    if (take <= 0) refuse("共享字符串中的双字节字符不完整。")
                    for (k in 0 until take) {
                        val lo = segBytes[pos + 2 * k].toInt() and 0xff
                        val hi = segBytes[pos + 2 * k + 1].toInt() and 0xff
                        sb.append(((hi shl 8) or lo).toChar())
                    }
                    pos += take * 2
                    remaining -= take
                } else {
                    val take = minOf(remaining, avail)
                    for (k in 0 until take) sb.append((segBytes[pos + k].toInt() and 0xff).toChar())
                    pos += take
                    remaining -= take
                }
                if (remaining > 0) {
                    // 跨段：下一段的第一个字节是新的 grbit
                    seg++
                    pos = 0
                    ensure()
                    if (seg >= segments.size) refuse("共享字符串表在字符中途被截断。")
                    wide = (segments[seg][pos++].toInt() and 0x01) != 0
                }
            }
            repeat(cRun * 4) { u8() }
            if (cbExt < 0 || cbExt > segmentBytes) refuse("共享字符串扩展长度无效。")
            repeat(cbExt) { u8() }
            list.add(sb.toString())
        }
        return list
    }

    private fun readString16(data: ByteArray, at: Int): String =
        unicode(data, at + 2, u16(data, at))

    private fun readShortString(data: ByteArray, at: Int): String {
        need(data, at, 1)
        return unicode(data, at + 1, data[at].toInt() and 0xff)
    }

    private fun unicode(data: ByteArray, flags: Int, length: Int): String {
        need(data, flags, 1)
        val wide = (data[flags].toInt() and 1) != 0
        val charset = if (wide) Charsets.UTF_16LE else Charsets.ISO_8859_1
        val byteCount = if (wide) length * 2 else length
        val body = flags + 1
        need(data, body, byteCount)
        return String(data, body, byteCount, charset)
    }

    // ── 小端读取（越界即拒绝，不返回 0）─────────────────────

    private fun need(data: ByteArray, at: Int, n: Int) {
        if (at < 0 || at + n > data.size) refuse("记录体长度不足，文件可能已截断。")
    }

    private fun u16(data: ByteArray, at: Int): Int {
        need(data, at, 2)
        return (data[at].toInt() and 0xff) or ((data[at + 1].toInt() and 0xff) shl 8)
    }

    private fun i32(data: ByteArray, at: Int): Int {
        need(data, at, 4)
        return ByteBuffer.wrap(data, at, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun f64(data: ByteArray, at: Int): Double {
        need(data, at, 8)
        return ByteBuffer.wrap(data, at, 8).order(ByteOrder.LITTLE_ENDIAN).double
    }
}
