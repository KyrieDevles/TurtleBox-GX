package com.kyriedevles.turtleboxgx

/**
 * The card's undo and redo steps: copies of its settings and files. Files are replaced, never changed in place, so a
 * step shares every file that stayed the same and costs memory only for the ones that changed.
 */
class History(private val limit: Int = 40, private val maxBytes: Long = 96L * 1024 * 1024) {
    class Snap(val values: Map<String, String>, val files: Map<String, ByteArray>)

    private val back = ArrayList<Snap>()
    private val forward = ArrayList<Snap>()
    private var now: Snap? = null

    val canUndo: Boolean get() = back.isNotEmpty()
    val canRedo: Boolean get() = forward.isNotEmpty()

    /** A different card: forget everything. */
    fun reset(values: Map<String, String>, files: Map<String, ByteArray>) {
        back.clear()
        forward.clear()
        now = Snap(HashMap(values), HashMap(files))
    }

    /** Records the card as it is now, if anything changed since the last step. */
    fun mark(values: Map<String, String>, files: Map<String, ByteArray>) {
        val was = now ?: return reset(values, files)
        if (was.values == values && was.files.size == files.size && files.all { was.files[it.key] === it.value }) return
        back.add(was)
        now = Snap(LinkedHashMap(values), LinkedHashMap(files))
        forward.clear()
        trim()
    }

    fun undo(): Snap? = step(back, forward)

    fun redo(): Snap? = step(forward, back)

    private fun step(from: ArrayList<Snap>, to: ArrayList<Snap>): Snap? {
        if (from.isEmpty()) return null
        val s = from.removeAt(from.size - 1)
        now?.let { to.add(it) }
        now = s
        return s
    }

    /** Drops the oldest steps past [limit], or while the pictures only the history holds are too big. */
    private fun trim() {
        while (back.size > limit) back.removeAt(0)
        while (back.size > 1 && heldBytes() > maxBytes) back.removeAt(0)
    }

    private fun heldBytes(): Long {
        val seen = java.util.IdentityHashMap<ByteArray, Boolean>()
        now?.files?.values?.forEach { seen[it] = true }
        var total = 0L
        for (s in back) for (b in s.files.values) if (seen.put(b, true) == null) total += b.size
        return total
    }
}
