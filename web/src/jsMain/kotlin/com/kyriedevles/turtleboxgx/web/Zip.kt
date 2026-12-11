package com.kyriedevles.turtleboxgx.web

import kotlin.js.Promise

/** A zip file read in the browser: the central directory is read at once, entries are inflated on demand. */
class ZipReader(private val data: ByteArray) {
    class Entry(val name: String, val method: Int, val compSize: Int, val size: Int, val localOffset: Int)

    val entries = LinkedHashMap<String, Entry>()

    private fun u16(o: Int) = (data[o].toInt() and 0xff) or ((data[o + 1].toInt() and 0xff) shl 8)
    private fun u32(o: Int) = u16(o) or (u16(o + 2) shl 16)

    init {
        // End of central directory: search back from the end.
        var eocd = -1
        var i = data.size - 22
        val stop = maxOf(0, data.size - 22 - 65535)
        while (i >= stop) {
            if (u32(i) == 0x06054b50) { eocd = i; break }
            i--
        }
        if (eocd < 0) throw IllegalArgumentException("Not a zip file")
        val count = u16(eocd + 10)
        var p = u32(eocd + 16)
        for (n in 0 until count) {
            if (u32(p) != 0x02014b50) break
            val method = u16(p + 10)
            val comp = u32(p + 20)
            val size = u32(p + 24)
            val nameLen = u16(p + 28)
            val extraLen = u16(p + 30)
            val commentLen = u16(p + 32)
            val local = u32(p + 42)
            val nameBytes = data.copyOfRange(p + 46, p + 46 + nameLen)
            val name = utf8(nameBytes)
            if (!name.endsWith("/")) entries[name] = Entry(name, method, comp, size, local)
            p += 46 + nameLen + extraLen + commentLen
        }
    }

    fun read(e: Entry): Promise<ByteArray> {
        val lo = e.localOffset
        val start = lo + 30 + u16(lo + 26) + u16(lo + 28)
        val raw = data.copyOfRange(start, start + e.compSize)
        return when (e.method) {
            0 -> Promise.resolve(raw)
            8 -> inflateRaw(raw)
            else -> Promise.reject(IllegalStateException("Unsupported zip method ${e.method} for ${e.name}"))
        }
    }
}

/** Writes a zip (deflated where it helps). */
object ZipWriter {
    private val crcTable = IntArray(256).also { t ->
        for (n in 0 until 256) {
            var c = n
            for (k in 0 until 8) c = if (c and 1 != 0) (0xEDB88320.toInt() xor (c ushr 1)) else (c ushr 1)
            t[n] = c
        }
    }

    fun crc32(b: ByteArray): Int {
        var c = -1
        for (x in b) c = crcTable[(c xor x.toInt()) and 0xff] xor (c ushr 8)
        return c.inv()
    }

    fun write(files: List<Pair<String, ByteArray>>): Promise<ByteArray> =
        allOf(files.map { (_, b) -> deflateRaw(b) }).then { comps -> build(files, comps) }

    private fun build(files: List<Pair<String, ByteArray>>, comps: List<ByteArray>): ByteArray {
        val out = ArrayList<ByteArray>()
        val central = ArrayList<ByteArray>()
        var offset = 0
        fun le16(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
        fun le32(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte())
        for ((i, f) in files.withIndex()) {
            val (name, data) = f
            val nb = utf8Bytes(name)
            val crc = crc32(data)
            val deflated = comps[i].size < data.size
            val body = if (deflated) comps[i] else data
            val method = if (deflated) 8 else 0
            val local = le32(0x04034b50) + le16(20) + le16(0x0800) + le16(method) + le16(0) + le16(0x21) + le32(crc) +
                le32(body.size) + le32(data.size) + le16(nb.size) + le16(0) + nb
            out.add(local); out.add(body)
            central.add(
                le32(0x02014b50) + le16(20) + le16(20) + le16(0x0800) + le16(method) + le16(0) + le16(0x21) + le32(crc) +
                    le32(body.size) + le32(data.size) + le16(nb.size) + le16(0) + le16(0) + le16(0) + le16(0) + le32(0) + le32(offset) + nb,
            )
            offset += local.size + body.size
        }
        val cd = central.fold(ByteArray(0)) { a, b -> a + b }
        val end = le32(0x06054b50) + le16(0) + le16(0) + le16(files.size) + le16(files.size) + le32(cd.size) + le32(offset) + le16(0)
        val total = ArrayList<ByteArray>(out); total.add(cd); total.add(end)
        var size = 0
        for (b in total) size += b.size
        val res = ByteArray(size)
        var p = 0
        for (b in total) { b.copyInto(res, p); p += b.size }
        return res
    }
}
