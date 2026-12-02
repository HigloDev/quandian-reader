package app.quandian.core.legacy

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Word 97–2003 main story, from the original piece table. No Office code is executed. */
object BinaryWord {
    fun text(bytes: ByteArray): String {
        val compound = CompoundFile(bytes)
        require(compound.stream("EncryptedPackage") == null) { "这个 Word 文件有密码保护。" }
        val source = compound.stream("WordDocument") ?: error("这个旧版文件缺少 Word 正文。")
        val fib = source.buffer()
        require(fib.size >= 34 && fib.u16(0) == 0xA5EC && fib.u16(2) >= 0x00C1) {
            "这个 .doc 使用不兼容的旧版 Word 格式。"
        }
        val flags = fib.u16(10)
        require(flags and 0x8100 == 0) { "这个 Word 文件有密码保护。" }
        val tableName = if (flags and 0x0200 != 0) "1Table" else "0Table"
        val table = (compound.stream(tableName) ?: error("这个 Word 文件缺少正文位置表。")).buffer()
        val longs = 34 + 2 * fib.u16(32)
        val longCount = fib.u16(longs)
        require(longCount >= 4) { "Word 文件的正文索引不完整。" }
        val textLength = fib.i32(longs + 14)
        require(textLength in 1..4_000_000) { "Word 正文为空或超过可读长度。" }
        val pairs = longs + 2 + longCount * 4
        require(fib.u16(pairs) > 33) { "找不到 Word 正文位置索引。" }
        val offset = fib.i32(pairs + 2 + 33 * 8)
        val length = fib.i32(pairs + 6 + 33 * 8)
        table.check(offset, length)
        val end = offset + length
        var cursor = offset
        while (cursor < end && table.u8(cursor) == 1) {
            require(end - cursor >= 3) { "Word 正文索引不完整。" }
            cursor += 3 + table.u16(cursor + 1)
        }
        require(cursor <= end - 5 && table.u8(cursor) == 2) { "找不到 Word 正文分段表。" }
        val size = table.i32(cursor + 1)
        val first = cursor + 5
        require(size >= 16 && size <= end - first && (size - 4) % 12 == 0) {
            "Word 正文分段表格式有误。"
        }
        val count = (size - 4) / 12
        val descriptors = first + (count + 1) * 4
        require(table.i32(first) == 0 && table.i32(first + count * 4) >= textLength) {
            "Word 正文分段表未覆盖正文。"
        }
        val content = StringBuilder(textLength)
        for (i in 0 until count) {
            val start = table.i32(first + i * 4)
            if (start >= textLength) break
            val next = table.i32(first + (i + 1) * 4)
            require(start >= 0 && next >= start) { "Word 正文分段顺序有误。" }
            val characters = minOf(next, textLength) - start
            val fc = table.i32(descriptors + 8 * i + 2)
            val compressed = fc and 0x40000000 != 0
            val position = fc and 0x3FFFFFFF
            val byteOffset = if (compressed) position / 2 else position
            val byteCount = if (compressed) characters else 2 * characters
            fib.check(byteOffset, byteCount)
            content.append(source.toString(byteOffset, byteCount, compressed))
        }
        require(content.length == textLength) { "Word 正文读取不完整。" }
        return visibleText(content)
    }

    private fun visibleText(content: CharSequence): String = buildString {
        val fields = ArrayList<Boolean>()
        for (character in content) {
            when (character) {
                '\u0013' -> fields.add(false)
                '\u0014' -> if (fields.isNotEmpty()) fields[fields.lastIndex] = true
                '\u0015' -> if (fields.isNotEmpty()) fields.removeAt(fields.lastIndex)
                else -> if (fields.all { it }) when (character) {
                    '\r', '\u000B', '\u000C', '\u0007' -> append('\n')
                    '\t', '\n' -> append(character)
                    else -> if (!character.isISOControl()) append(character)
                }
            }
        }
    }.trim()

    private fun ByteArray.toString(start: Int, len: Int, compressed: Boolean): String =
        String(this, start, len, if (compressed) java.nio.charset.Charset.forName("windows-1252") else Charsets.UTF_16LE)

    private fun ByteArray.buffer() = WordBytes(this)

    private class WordBytes(private val storage: ByteArray) {
        val size get() = storage.size
        private val view = ByteBuffer.wrap(storage).order(ByteOrder.LITTLE_ENDIAN)
        fun check(offset: Int, length: Int) {
            require(offset >= 0 && length >= 0 && offset <= size - length) { "Word 文件的数据范围无效。" }
        }
        fun u8(offset: Int): Int { check(offset, 1); return storage[offset].toInt() and 255 }
        fun u16(offset: Int): Int { check(offset, 2); return view.getShort(offset).toInt() and 65535 }
        fun i32(offset: Int): Int { check(offset, 4); return view.getInt(offset) }
    }
}
