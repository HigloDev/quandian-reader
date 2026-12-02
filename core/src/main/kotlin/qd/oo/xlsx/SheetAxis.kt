package qd.oo.xlsx

/** A view of an original sheet axis. Display indexes are zero-based, source coordinates start at one. */
class SheetAxis(private val last: Int, hidden: Set<Int>) {
    private val excluded: IntArray = hidden.asSequence().filter { it in 1..last }.sorted().toList().toIntArray()
    val count: Int get() = last - excluded.size

    fun index(source: Int): Int? {
        if (source !in 1..last) return null
        val position = excluded.binarySearch(source)
        if (position >= 0) return null
        return source + position
    }

    /** Number of displayed coordinates through this source coordinate, inclusive. */
    fun through(source: Int): Int {
        val safe = source.coerceIn(0, last)
        val found = excluded.binarySearch(safe)
        val skipped = if (found >= 0) found + 1 else -found - 1
        return safe - skipped
    }

    fun source(index: Int): Int {
        require(index in 0 until count)
        var first = index + 1
        var lastPossible = first + excluded.size
        while (first < lastPossible) {
            val midpoint = first + (lastPossible - first) / 2
            if (through(midpoint) > index) lastPossible = midpoint else first = midpoint + 1
        }
        return first
    }
}
