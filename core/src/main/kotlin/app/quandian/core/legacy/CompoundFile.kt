package app.quandian.core.legacy

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Compound Binary File directory and stream reader for a bounded, in-memory source. */
class CompoundFile(private val bytes: ByteArray) {
    companion object {
        private val signature = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        private const val END = -2
        private const val FREE = -1
        private const val MINI_SIZE = 64
        private const val MINI_CUTOFF = 4096
        private const val MAX = 48 * 1024 * 1024

        private fun verify(ok: Boolean) = require(ok) { "旧版 Office 的复合文件结构无效。" }

        fun looksLike(data: ByteArray): Boolean = data.size >= signature.size && signature.indices.all { data[it] == signature[it] }

        private fun buffer(bytes: ByteArray): ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    }

    private val header = buffer(bytes)
    private val major: Int
    private val sectorSize: Int
    private val sectorCount: Int
    private val fat: IntArray
    private val directory: ByteArray
    private val entries: Map<String, Entry>
    private val root: Entry
    private val miniFat by lazy {
        val count = header.getInt(64)
        verify(count in 0..sectorCount)
        val data = regular(header.getInt(60), count * sectorSize)
        val view = buffer(data)
        IntArray(data.size / 4) { view.getInt() }
    }
    private val miniStream by lazy { regular(root.first, root.length) }

    init {
        verify(bytes.size in 512..MAX && looksLike(bytes))
        major = header.getShort(26).toInt()
        val shift = header.getShort(30).toInt()
        verify(major == 3 && shift == 9 || major == 4 && shift == 12)
        verify(header.getShort(28).toInt() and 0xffff == 0xfffe)
        verify(header.getShort(32).toInt() == 6 && header.getInt(56) == MINI_CUTOFF)
        sectorSize = 1 shl shift
        sectorCount = bytes.size / sectorSize - 1
        verify(sectorCount >= 1 && bytes.size % sectorSize == 0)
        fat = buildFat()
        val folders = ArrayList<Int>()
        follow(header.getInt(48), fat, sectorCount) { folders.add(it) }
        verify(folders.isNotEmpty() && folders.size <= 4096)
        if (major == 4) verify(folders.size == header.getInt(40))
        directory = ByteArray(folders.size * sectorSize)
        folders.forEachIndexed { i, sector ->
            val offset = disk(sector)
            bytes.copyInto(directory, i * sectorSize, offset, offset + sectorSize)
        }
        root = entry(0)
        verify(root.type == 5)
        val pending = ArrayDeque<Int>()
        val visited = HashSet<Int>()
        fun add(id: Int) { if (id != FREE) pending.addLast(id) }
        add(root.child)
        val items = linkedMapOf<String, Entry>()
        while (pending.isNotEmpty()) {
            val id = pending.removeLast()
            verify(id > 0 && visited.add(id))
            val node = entry(id)
            add(node.left)
            add(node.right)
            if (node.type == 2) {
                verify(items.put(node.name.lowercase(), node) == null)
            }
        }
        entries = items
    }

    fun hasStream(name: String): Boolean = name.lowercase() in entries

    fun stream(name: String): ByteArray? {
        val stream = entries[name.lowercase()] ?: return null
        if (stream.length == 0) return ByteArray(0)
        if (stream.length >= MINI_CUTOFF) return regular(stream.first, stream.length)
        val pool = miniStream
        val result = ByteArray(stream.length)
        var offset = 0
        follow(stream.first, miniFat, pool.size / MINI_SIZE) { id ->
            verify(offset < result.size)
            val start = id * MINI_SIZE
            val count = minOf(MINI_SIZE, result.size - offset)
            pool.copyInto(result, offset, start, start + count)
            offset += count
        }
        verify(offset == result.size)
        return result
    }

    private fun buildFat(): IntArray {
        val size = header.getInt(44)
        verify(size in 1..sectorCount)
        val ids = LinkedHashSet<Int>(size)
        fun insert(id: Int) {
            if (id == FREE) return
            verify(id in 0 until sectorCount && ids.size < size && ids.add(id))
        }
        repeat(109) { insert(header.getInt(76 + 4 * it)) }
        var chained = header.getInt(68)
        val count = header.getInt(72)
        verify(count in 0..sectorCount)
        val seen = HashSet<Int>()
        repeat(count) {
            verify(seen.add(chained))
            val start = disk(chained)
            repeat(sectorSize / 4 - 1) { idx -> insert(header.getInt(start + 4 * idx)) }
            chained = header.getInt(start + sectorSize - 4)
        }
        verify(ids.size == size && (chained == END || count == 0 && chained == FREE))
        val fat = IntArray(sectorCount) { FREE }
        var i = 0
        for (sector in ids) {
            val start = disk(sector)
            repeat(sectorSize / 4) { idx ->
                if (i < fat.size) fat[i++] = header.getInt(start + 4 * idx)
            }
        }
        verify(i == fat.size)
        return fat
    }

    private fun regular(first: Int, length: Int): ByteArray {
        verify(length in 0..bytes.size)
        if (length == 0) return ByteArray(0)
        val result = ByteArray(length)
        var filled = 0
        follow(first, fat, sectorCount) { sector ->
            verify(filled < length)
            val start = disk(sector)
            val count = minOf(sectorSize, length - filled)
            bytes.copyInto(result, filled, start, start + count)
            filled += count
        }
        verify(filled == length)
        return result
    }

    private fun follow(start: Int, allocation: IntArray, limit: Int, read: (Int) -> Unit) {
        verify(limit in 0..MAX / MINI_SIZE)
        val seen = BooleanArray(minOf(limit, allocation.size))
        var next = start
        while (next != END) {
            verify(next in seen.indices && !seen[next])
            seen[next] = true
            read(next)
            next = allocation[next]
        }
    }

    private fun disk(id: Int): Int {
        verify(id in 0 until sectorCount)
        return (id + 1) * sectorSize
    }

    private data class Entry(val name: String, val type: Int, val left: Int, val right: Int, val child: Int, val first: Int, val length: Int)

    private fun entry(id: Int): Entry {
        verify(id in 0 until directory.size / 128)
        val off = id * 128
        val view = buffer(directory)
        val nameLength = view.getShort(off + 64).toInt()
        verify(nameLength in 2..64 && nameLength % 2 == 0)
        val len = if (major == 3) view.getInt(off + 120).toLong() and 0xffffffffL else view.getLong(off + 120)
        verify(len in 0L..bytes.size.toLong())
        return Entry(
            String(directory, off, nameLength - 2, Charsets.UTF_16LE), directory[off + 66].toInt(),
            view.getInt(off + 68), view.getInt(off + 72), view.getInt(off + 76), view.getInt(off + 116), len.toInt(),
        )
    }
}
