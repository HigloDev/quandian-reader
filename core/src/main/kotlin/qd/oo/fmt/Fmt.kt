package qd.oo.fmt

import qd.oo.xlsx.Cell
import qd.oo.xlsx.CellKind
import qd.oo.xlsx.Workbook
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 数值/日期显示格式化（离线、确定性）。
 * 支持子集：General、纯0补零（如 000000）、#,##0(.00…)、yyyy-mm-dd（1900/1904 双纪元，
 * 含 1900 伪闰日 serial60 与零日 serial0）、百分比、格式码中的引号字面量（如 #,##0.00" 元"，
 * Excel 16.0 实测保留）。未知格式：显示原值（不猜测）。
 */
object Fmt {

    /** 格式码引号段：字面量原样保留，其余为数值/日期模式段（引号内 "" 转义为单个 "）。 */
    private sealed class FSeg
    private class FLit(val text: String) : FSeg()
    private class FPat(val code: String) : FSeg()

    private fun splitQuoted(code: String): List<FSeg> {
        val out = ArrayList<FSeg>()
        val sb = StringBuilder()
        var inQuote = false
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            if (inQuote) {
                when {
                    ch == '"' && i + 1 < code.length && code[i + 1] == '"' -> { sb.append('"'); i += 2 }
                    ch == '"' -> { out.add(FLit(sb.toString())); sb.setLength(0); inQuote = false; i++ }
                    else -> { sb.append(ch); i++ }
                }
            } else {
                when {
                    ch == '"' -> {
                        if (sb.isNotEmpty()) { out.add(FPat(sb.toString())); sb.setLength(0) }
                        inQuote = true; i++
                    }
                    else -> { sb.append(ch); i++ }
                }
            }
        }
        if (inQuote || sb.isNotEmpty()) {
            out.add(if (inQuote) FLit(sb.toString()) else FPat(sb.toString()))
        }
        return out
    }

    fun display(cell: Cell?, wb: Workbook): String {
        if (cell == null) return ""
        return when (cell.kind) {
            CellKind.NUMBER, CellKind.FORMULA_CACHE -> cell.raw?.let { formatNumber(it, wb.fmtCodeOf(cell), wb.date1904) } ?: ""
            CellKind.TEXT, CellKind.INLINE_TEXT -> cell.raw ?: ""
            CellKind.BOOL -> if (cell.raw == "1") "TRUE" else "FALSE"
            CellKind.ERROR -> cell.raw ?: "（错误）"
            CellKind.EMPTY_STRING -> ""
            CellKind.FORMULA_NOCACHE -> "（空缓存）"
            CellKind.MISSING -> ""
        }
    }

    /** 详情页的“类型”标注。 */
    fun typeTag(cell: Cell?): String =
        if (cell == null) CellKind.MISSING.label else cell.kind.label

    fun formatNumber(raw: String, code: String?, date1904: Boolean): String {
        val c = code ?: "General"
        if (!c.contains('"')) return formatCore(raw, c, date1904)
        // 含引号字面量：字面量原样保留，模式段逐段格式化后按原顺序拼接
        val segs = splitQuoted(c)
        val pats = segs.filterIsInstance<FPat>().map { it.code }.filter { it.isNotEmpty() }
        if (pats.isEmpty()) return segs.joinToString("") { (it as FLit).text }
        val joined = pats.joinToString("")
        if (joined.any { it == 'y' || it == 'Y' } || (joined.any { it == 'd' || it == 'D' } && !joined.contains('#'))) {
            return formatDateSegs(raw, segs, date1904)
        }
        return buildString {
            for (seg in segs) when (seg) {
                is FLit -> append(seg.text)
                is FPat -> if (seg.code.isNotEmpty()) append(formatCore(raw, seg.code, date1904))
            }
        }
    }

    /** 日期格式 + 引号字面量：模式段做日期 token 替换（如 yyyy"年"mm"月"dd"日"）。 */
    private fun formatDateSegs(raw: String, segs: List<FSeg>, date1904: Boolean): String {
        val ymd = dateValue(raw, date1904) ?: return plain(raw)
        return buildString {
            for (seg in segs) when (seg) {
                is FLit -> append(seg.text)
                is FPat -> if (seg.code.isNotEmpty()) append(
                    if (DATE_PATTERN.matches(seg.code)) replaceDateTokens(ymd, seg.code)
                    else ymd
                )
            }
        }
    }

    private fun formatCore(raw: String, code: String, date1904: Boolean): String {
        if (code == "General" || code == "@") {
            return plain(raw)
        }
        if (code.any { it == 'y' || it == 'Y' } ) {
            return dateFmt(raw, code, date1904)
        }
        if (code.any { it == 'd' || it == 'D' } && !code.contains('#')) {
            // 形如 m/d/yyyy
            return dateFmt(raw, code, date1904)
        }
        if (code.contains('%')) {
            val decimals = code.substringAfter('.', "").count { it == '0' }
            val v = BigDecimal(raw).multiply(BigDecimal(100)).setScale(decimals, RoundingMode.HALF_UP)
            return v.toPlainString() + "%"
        }
        // 纯 0 串补零
        if (code.matches(Regex("0+"))) {
            val pad = code.length
            val v = BigDecimal(raw).setScale(0, RoundingMode.HALF_UP)
            val neg = v.signum() < 0
            val digits = v.abs().toBigInteger().toString().padStart(pad, '0')
            return (if (neg) "-" else "") + digits
        }
        // #,##0 / #,##0.00 / 0.00 等分组小数格式
        if (code.contains('#') || code.matches(Regex("0(\\.0+)?"))) {
            val decimals = code.substringAfter('.', "").count { it == '0' }
            val v = BigDecimal(raw).setScale(decimals, RoundingMode.HALF_UP)
            val plain = v.abs().toPlainString()
            val (intPart, decPart) = if (plain.contains('.')) plain.split('.', limit = 2) else listOf(plain, "")
            val grouped = if (',' in code.substringBefore('.')) group3(intPart) else intPart
            val out = grouped + (if (decPart.isNotEmpty()) ".$decPart" else "")
            return if (v.signum() < 0) "-$out" else out
        }
        // 未知格式：原值
        return plain(raw)
    }

    fun plain(raw: String): String = try {
        BigDecimal(raw).stripTrailingZeros().toPlainString()
    } catch (_: NumberFormatException) { raw }

    private fun group3(intStr: String): String {
        val sb = StringBuilder()
        for ((i, ch) in intStr.withIndex()) {
            if (i > 0 && (intStr.length - i) % 3 == 0) sb.append(',')
            sb.append(ch)
        }
        return sb.toString()
    }

    /** Excel serial -> 日期串。1900 含伪闰日（serial 60 = 1900-02-29）与零日（serial 0 = 1900-01-00）。 */
    fun serialToDate(serial: Long, date1904: Boolean): String {
        if (date1904) {
            return LocalDate.of(1904, 1, 1).plusDays(serial).toString()
        }
        return when {
            serial <= 0L -> "1900-01-00"
            serial < 60L -> LocalDate.of(1899, 12, 31).plusDays(serial).toString()
            serial == 60L -> "1900-02-29"
            else -> LocalDate.of(1899, 12, 30).plusDays(serial).toString()
        }
    }

    private val DATE_PATTERN = Regex("[yYmMdD /.: -]+")

    private fun dateValue(raw: String, date1904: Boolean): String? {
        val number = raw.toBigDecimalOrNull() ?: return null
        if (number.signum() < 0 || number > BigDecimal.valueOf(3_000_000)) return null
        return serialToDate(number.toLong(), date1904)
    }

    private fun dateFmt(raw: String, code: String, date1904: Boolean): String {
        val ymd = dateValue(raw, date1904) ?: return plain(raw)
        return if (DATE_PATTERN.matches(code)) replaceDateTokens(ymd, code) else ymd
    }

    private fun replaceDateTokens(ymd: String, code: String): String {
        val (y, m, d) = ymd.split("-").map { it.filter { c -> c.isDigit() } }
        val yv = y
        val mv = if (ymd == "1900-01-00") "01" else if (ymd == "1900-02-29") "02" else m
        val dv = if (ymd == "1900-01-00") "00" else if (ymd == "1900-02-29") "29" else d
        var out = code.lowercase()
        out = out.replace("yyyy", yv).replace("yy", yv.takeLast(2))
        // 先替换较长 token，防止 mm 被当成分钟——这里只处理纯日期模式
        out = out.replace("mm", mv).replace("m", mv.toInt().toString())
        out = out.replace("dd", dv).replace("d", dv.toInt().toString())
        return out
    }
}
