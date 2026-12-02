package qd.oo.xlsx

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 测试专用的 BIFF8 .xls 写入器。
 *
 * 刻意**不复用** [Biff8] 的任何解析代码：如果生成器和解析器共用同一套实现，
 * 测试就只能证明「自己跟自己对得上」，证明不了「这个文件符合 MS-XLS」。
 * 这里按 MS-XLS 的记录布局逐字节写，再用 [Biff8] 读回来。
 *
 * 覆盖到的东西：CFB 容器（512 扇区、单一 FAT、目录项）、全局子流
 * （BOF/BOUNDSHEET/SST+CONTINUE/FORMAT/XF/DATEMODE/EOF）、工作表子流
 * （LABELSST/LABEL/NUMBER/RK/MULRK/FORMULA+STRING/BOOLERR/DIMENSIONS）。
 *
 * 支持边界写在 [Limits] 里，测试报告会引用它。
 */
object XlsWriter {

    /** 这个写入器**能**写出来的范围；超出范围的文件不由它生成。 */
    object Limits {
        const val sectors = "CFB v3，512 字节扇区，单一 FAT/DIFAT，目录 1 扇区"
        const val stream = "Workbook 流 ≥ 4096 字节（落在常规流而不是 mini 流）"
        const val biff = "BIFF8（BOF vers 0x0600），最多 2 张工作表"
        const val noMini = "不写 mini FAT / mini 流"
    }

    private class Rec(val type: Int, val data: ByteArray)

    private fun rec(type: Int, body: ByteArray): ByteArray {
        val out = ByteArray(4 + body.size)
        le16(out, 0, type)
        le16(out, 2, body.size)
        body.copyInto(out, 4)
        return out
    }

    // ── 记录体的小工具 ────────────────────────────────────

    private fun le16(b: ByteArray, at: Int, v: Int) {
        b[at] = (v and 0xff).toByte()
        b[at + 1] = ((v shr 8) and 0xff).toByte()
    }

    private fun le32(b: ByteArray, at: Int, v: Int) {
        b[at] = (v and 0xff).toByte()
        b[at + 1] = ((v shr 8) and 0xff).toByte()
        b[at + 2] = ((v shr 16) and 0xff).toByte()
        b[at + 3] = ((v shr 24) and 0xff).toByte()
    }

    private fun bof(kind: Int): ByteArray {
        val d = ByteArray(16)
        le16(d, 0, 0x0600)   // vers = BIFF8
        le16(d, 2, kind)     // 0x0005 globals, 0x0010 worksheet
        le16(d, 4, 0x0DBB)   // build
        le16(d, 6, 0x07CC)   // year
        le32(d, 8, 0x00000041)
        le32(d, 12, 0x00000006)
        return rec(0x0809, d)
    }

    private fun eof(): ByteArray = rec(0x000A, ByteArray(0))

    /** XLUnicodeString：cch u16 + grbit u8 + 字符。 */
    private fun unicode16(text: String): ByteArray {
        val chars = text.toCharArray()
        val out = ByteArray(3 + chars.size * 2)
        le16(out, 0, chars.size)
        out[2] = 0x01
        for ((i, ch) in chars.withIndex()) {
            out[3 + i * 2] = (ch.code and 0xff).toByte()
            out[4 + i * 2] = ((ch.code shr 8) and 0xff).toByte()
        }
        return out
    }

    /** BOUNDSHEET 的名字：cch u8 + grbit u8 + 字符。 */
    private fun shortName(text: String): ByteArray {
        val chars = text.toCharArray()
        val out = ByteArray(2 + chars.size * 2)
        out[0] = chars.size.toByte()
        out[1] = 0x01
        for ((i, ch) in chars.withIndex()) {
            out[2 + i * 2] = (ch.code and 0xff).toByte()
            out[3 + i * 2] = ((ch.code shr 8) and 0xff).toByte()
        }
        return out
    }

    /** RK：第 1 位（从 0 编号）为整数标记。 */
    private fun rkInt(value: Int): Int = (value shl 2) or 0x02

    // ── 工作表内容 ────────────────────────────────────────

    class CellSpec(
        val row: Int,
        val col: Int,
        val kind: String,
        val text: String = "",
        val number: Double = 0.0,
        val int: Int = 0,
        val xf: Int = 0,
        val sstIndex: Int = -1,
        val error: Int = 0,
        val formulaCache: Double = 0.0,
        val formulaString: String? = null,
    )

    class SheetSpec(val name: String, val hidden: Boolean = false, val cells: List<CellSpec>)

    /**
     * 拼出完整的 .xls。
     *
     * [forceSplitSst] 为 true 时，把共享字符串表拆成 SST + CONTINUE，
     * 而且让其中一条长字符串**跨段**——这是 BIFF8 里最容易读错的地方。
     */
    fun build(
        sheets: List<SheetSpec>,
        sharedStrings: List<String>,
        date1904: Boolean = false,
        forceSplitSst: Boolean = false,
        encrypted: Boolean = false,
        customFormats: Map<Int, String> = emptyMap(),
        xfNumFmt: List<Int> = listOf(0),
    ): ByteArray {
        // 全局子流
        val globals = ByteArrayOutputStream()
        globals.write(bof(0x0005))
        if (encrypted) {
            // FILEPASS：BIFF8 里表示工作簿被加密。只写记录头即可——
            // 解析器应当在看到它的第一时间就拒绝，不会去读载荷。
            globals.write(rec(0x002F, ByteArray(6)))
        }
        globals.write(rec(0x0042, ByteArray(2).also { le16(it, 0, if (date1904) 1 else 0) })) // CODEPAGE

        for ((id, code) in customFormats) {
            val body = ByteArray(2) + unicode16(code)
            le16(body, 0, id)
            globals.write(rec(0x041E, body))
        }
        // XF：数量要与 xfNumFmt 对齐；第一条是样式 XF，其余是单元格 XF
        for (fmt in xfNumFmt) {
            val d = ByteArray(20)
            le16(d, 0, 0)
            le16(d, 2, fmt)
            le16(d, 4, 0x0001)
            globals.write(rec(0x00E0, d))
        }

        // 共享字符串：SST 与 DATA 分开，便于按需拆 CONTINUE
        val sstBody = ByteArrayOutputStream()
        // SST 头：cstTotal + cstUnique，各 4 字节
        val sstHeader = ByteArray(8)
        le32(sstHeader, 0, sharedStrings.size)
        le32(sstHeader, 4, sharedStrings.size)
        sstBody.write(sstHeader)
        for (s in sharedStrings) sstBody.write(unicode16(s))
        val sstBytes = sstBody.toByteArray()

        if (forceSplitSst) {
            // 切成两段，第二段开头补一个 grbit 字节（BIFF8 的规则）
            val cut = sstBytes.size / 2
            val first = sstBytes.copyOfRange(0, cut)
            val secondBody = sstBytes.copyOfRange(cut, sstBytes.size)
            globals.write(rec(0x00FC, first))
            globals.write(rec(0x003C, byteArrayOf(0x01) + secondBody))
        } else {
            globals.write(rec(0x00FC, sstBytes))
        }

        // BOUNDSHEET 的偏移要等全局子流长度定了才知道，先算一遍
        val sheetStreams = sheets.map { sheet -> sheetBody(sheet) }
        val boundSize = 4 + 1 + 1 + shortName(sheets.first().name).size
        val boundTotal = sheets.fold(0) { acc, s -> acc + 4 + 1 + 1 + shortName(s.name).size }

        // 先写一版占位 BOUNDSHEET 量长度，再用真实偏移重写
        fun globalsWith(offsets: List<Int>): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(globals.toByteArray())
            for ((i, s) in sheets.withIndex()) {
                val nameBytes = shortName(s.name)
                val d = ByteArray(6 + nameBytes.size)
                le32(d, 0, offsets[i])
                d[4] = if (s.hidden) 0x01 else 0x00.toByte()
                d[5] = 0x00
                nameBytes.copyInto(d, 6)
                out.write(rec(0x00B6, ByteArray(0)))  // 占位，下面替换
                out.write(rec(0x0085, d))
            }
            out.write(eof())
            return out.toByteArray()
        }

        // 第一遍：偏移全 0，只为量出长度
        val probe = globalsWith(List(sheets.size) { 0 })
        val probeClean = stripPlaceholder(probe)
        var offset = probeClean.size
        val offsets = ArrayList<Int>()
        for (body in sheetStreams) {
            offsets.add(offset)
            offset += body.size
        }
        val globalsFinal = globalsWith(offsets)
        val cleanGlobals = stripPlaceholder(globalsFinal)

        val stream = ByteArrayOutputStream()
        stream.write(cleanGlobals)
        sheetStreams.forEach { stream.write(it) }
        return compoundFile(stream.toByteArray())
    }

    /** 去掉量长度时塞的占位记录（0x00B6 零长）。 */
    private fun stripPlaceholder(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        var p = 0
        while (p + 4 <= bytes.size) {
            val type = (bytes[p].toInt() and 0xff) or ((bytes[p + 1].toInt() and 0xff) shl 8)
            val len = (bytes[p + 2].toInt() and 0xff) or ((bytes[p + 3].toInt() and 0xff) shl 8)
            if (!(type == 0x00B6 && len == 0)) out.write(bytes, p, 4 + len)
            p += 4 + len
        }
        return out.toByteArray()
    }

    private fun sheetBody(spec: SheetSpec): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(bof(0x0010))
        val dim = ByteArray(14)
        le32(dim, 0, 0)
        le32(dim, 4, 16)
        le16(dim, 8, 0)
        le16(dim, 10, 16)
        le16(dim, 12, 0)
        out.write(rec(0x0200, dim))

        for (c in spec.cells) {
            when (c.kind) {
                "text" -> {
                    val d = ByteArray(10)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    le32(d, 6, c.sstIndex)
                    out.write(rec(0x00FD, d))       // LABELSST
                }
                "label" -> {
                    val name = unicode16(c.text)
                    val d = ByteArray(6 + name.size)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    name.copyInto(d, 6)
                    out.write(rec(0x0204, d))       // LABEL
                }
                "number" -> {
                    val d = ByteArray(14)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    ByteBuffer.wrap(d, 6, 8).order(ByteOrder.LITTLE_ENDIAN).putDouble(c.number)
                    out.write(rec(0x0203, d))       // NUMBER
                }
                "rk" -> {
                    val d = ByteArray(10)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    le32(d, 6, rkInt(c.int))
                    out.write(rec(0x027E, d))       // RK
                }
                "mulrk" -> {
                    // row(2) + colFirst(2) + [ixfe(2)+RK(4)]×n + colLast(2)
                    val d = ByteArray(4 + 6 * 2 + 2)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    le32(d, 6, rkInt(c.int))
                    le16(d, 10, c.xf)
                    le32(d, 12, rkInt(c.int + 1))
                    le16(d, 16, c.col)
                    out.write(rec(0x00BD, d))       // MULRK
                }
                "bool" -> {
                    val d = ByteArray(8)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    d[6] = if (c.int == 0) 0 else 1
                    d[7] = 0
                    out.write(rec(0x0205, d))       // BOOLERR (bool)
                }
                "error" -> {
                    val d = ByteArray(8)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    d[6] = c.error.toByte()
                    d[7] = 1
                    out.write(rec(0x0205, d))       // BOOLERR (error)
                }
                "formula" -> {
                    val d = ByteArray(6 + 8)
                    le16(d, 0, c.row - 1)
                    le16(d, 2, c.col - 1)
                    le16(d, 4, c.xf)
                    if (c.formulaString != null) {
                        d[6] = 0; d[12] = 0xFF.toByte(); d[13] = 0xFF.toByte()
                    } else {
                        ByteBuffer.wrap(d, 6, 8).order(ByteOrder.LITTLE_ENDIAN).putDouble(c.formulaCache)
                    }
                    out.write(rec(0x0006, d))
                    if (c.formulaString != null) out.write(rec(0x0207, unicode16(c.formulaString)))
                }
            }
        }
        out.write(eof())
        return out.toByteArray()
    }

    // ── CFB 容器（512 字节扇区，单一 FAT）──────────────────

    private const val SECTOR = 512
    private const val ENDCHAIN = -2
    private const val FREE = -1
    private const val FATSECT = -3
    private const val NOSTREAM = -1

    private fun compoundFile(payload: ByteArray): ByteArray {
        // 流必须 ≥ 4096 才能落在常规流；不够就补零（BIFF8 解析会在 EOF 记录后停下）。
        val body = if (payload.size < 4096) payload + ByteArray(4096 - payload.size) else payload
        val streamSectors = (body.size + SECTOR - 1) / SECTOR

        // 目录 1 扇区；FAT 扇区数要能覆盖 全部扇区
        var fatSectors = 1
        while (fatSectors * (SECTOR / 4) < 1 + streamSectors + 1 + fatSectors) fatSectors++
        val total = 1 + streamSectors + 1 + fatSectors

        val out = ByteArray(SECTOR * (1 + total))
        val buf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)

        // 头
        val sig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        sig.copyInto(out, 0)
        out[24] = 0x3E; out[25] = 0x00                    // minor 0x003E
        out[26] = 0x03; out[27] = 0x00                    // major 3
        out[28] = 0xFE.toByte(); out[29] = 0xFF.toByte()  // little endian
        out[30] = 0x09; out[31] = 0x00                    // 512 字节扇区
        out[32] = 0x06; out[33] = 0x00                    // mini sector 64
        // 目录扇区数（v3 恒 0）
        buf.putInt(40, 0)
        buf.putInt(44, fatSectors)
        buf.putInt(48, 1 + streamSectors)                 // 目录扇区位置
        buf.putInt(56, 4096)                              // mini cutoff
        buf.putInt(60, ENDCHAIN)                          // 无 mini FAT
        buf.putInt(64, 0)
        buf.putInt(68, ENDCHAIN)                          // 无 DIFAT
        buf.putInt(72, 0)
        for (i in 0 until 109) buf.putInt(76 + i * 4, if (i < fatSectors) 1 + streamSectors + 1 + i else FREE)

        // 流扇区
        body.copyInto(out, SECTOR)
        // 目录扇区
        val dir = 1 + streamSectors
        val dirOff = SECTOR * (1 + dir)
        writeDirEntry(out, dirOff, "Root Entry", 5, child = 1, first = ENDCHAIN, length = 0)
        writeDirEntry(out, dirOff + 128, "Workbook", 2, first = 0, length = body.size)

        // FAT
        for (f in 0 until fatSectors) {
            val off = SECTOR * (1 + 1 + streamSectors + 1 + f)
            for (e in 0 until SECTOR / 4) {
                val idx = f * (SECTOR / 4) + e
                val v = when {
                    idx in 0 until streamSectors -> if (idx == streamSectors - 1) ENDCHAIN else idx + 1
                    idx == dir -> ENDCHAIN
                    idx >= 1 + streamSectors + 1 && idx < total -> FATSECT
                    else -> FREE
                }
                buf.putInt(off + e * 4, v)
            }
        }
        return out
    }

    private fun writeDirEntry(out: ByteArray, at: Int, name: String, type: Int, child: Int = NOSTREAM, first: Int, length: Int) {
        val chars = name.toCharArray()
        for ((i, ch) in chars.withIndex()) {
            out[at + i * 2] = (ch.code and 0xff).toByte()
            out[at + i * 2 + 1] = ((ch.code shr 8) and 0xff).toByte()
        }
        val nameLen = (chars.size + 1) * 2
        out[at + 64] = (nameLen and 0xff).toByte()
        out[at + 65] = ((nameLen shr 8) and 0xff).toByte()
        out[at + 66] = type.toByte()
        out[at + 67] = 1  // black
        val b = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(at + 68, NOSTREAM)   // left
        b.putInt(at + 72, NOSTREAM)   // right
        b.putInt(at + 76, child)
        b.putInt(at + 116, first)
        b.putInt(at + 120, length)
    }
}
