package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/** Decks kept in the app's own storage: one text file each, with their card pictures in `img/`. */
class DeckStore(filesDir: File) {
    private val dir = File(filesDir, "decks").apply { mkdirs() }
    private val img = File(dir, "img").apply { mkdirs() }
    private var serial = 0

    fun ids(): List<String> = dir.listFiles()?.filter { it.name.endsWith(".deck") }?.map { it.name.removeSuffix(".deck") }?.sorted() ?: emptyList()

    fun load(id: String): Deck = try {
        Deck.read(File(dir, "$id.deck").readText())
    } catch (e: Exception) {
        Deck("My deck")
    }

    fun save(id: String, deck: Deck) {
        val tmp = File(dir, "$id.tmp")
        tmp.writeText(deck.write())
        tmp.renameTo(File(dir, "$id.deck"))
    }

    fun newId(): String = "d${System.currentTimeMillis()}"

    fun delete(id: String) {
        val gone = load(id).entries.flatMap { listOf(it.file, it.back) }
        File(dir, "$id.deck").delete()
        drop(gone)
    }

    /** Deletes the pictures no deck uses any more. */
    fun drop(files: List<String>) {
        val used = ids().flatMap { load(it).entries }.flatMap { listOf(it.file, it.back) }.toSet()
        files.filter { it.isNotEmpty() && it !in used }.forEach { File(img, it).delete() }
    }

    /** Stores a card picture, at most [MAX_SIDE] pixels on its long side, and returns its file name. */
    @Synchronized
    fun addPicture(bmp: Bitmap): String {
        val scale = MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        val name = "c${System.currentTimeMillis()}_${serial++}.png"
        File(img, name).outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }

    fun addPicture(bytes: ByteArray): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalArgumentException("That file is not a picture.")
        return addPicture(bmp)
    }

    private val cache = object : android.util.LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    /** The picture for drawing small (thumbnails and the field); [large] for looking at one card. */
    fun picture(file: String, large: Boolean = false): Bitmap? {
        if (file.isEmpty()) return null
        if (!large) cache.get(file)?.let { return it }
        val bmp = BitmapFactory.decodeFile(File(img, file).path, BitmapFactory.Options().apply { inSampleSize = if (large) 1 else 3 }) ?: return null
        if (!large) cache.put(file, bmp)
        return bmp
    }

    companion object {
        const val MAX_SIDE = 900
    }
}
