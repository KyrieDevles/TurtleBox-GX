package com.kyriedevles.turtleboxgx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File

/** `field.xml` and its pictures from the TurtleBox folder, or the built-in field. Reads files: call off the main thread. */
class FieldFiles private constructor(
    val set: FieldLayout.Arrangement,
    private val pictures: Map<String, Bitmap>,
    val problem: String?,
    /** The name of the saved field in use, "" for `field.xml` or the built-in one. */
    val name: String = "",
) {
    private val added = HashMap<String, Bitmap>()

    fun picture(name: String): Bitmap? = added[name] ?: pictures[name]

    /** Reads a picture just put into the app, so the editor can show it. */
    fun add(context: Context, name: String): Boolean {
        val file = File(pictureDir(context), name)
        val bmp = decode(context, Uri.fromFile(file)) ?: return false
        added[name] = bmp
        return true
    }

    companion object {
        const val NAME = "field.xml"

        private fun dir(context: Context) = File(context.filesDir, "field")

        /** Pictures picked in the app or brought in with a shared field. */
        fun pictureDir(context: Context) = File(dir(context), "pic")

        private fun file(context: Context, name: String) = File(dir(context), "$name.xml")

        /** A name that is safe as a file name. */
        fun clean(name: String): String = name.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]"), " ").trim().trimStart('.').take(60)

        fun saved(context: Context): List<String> =
            dir(context).listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }?.map { it.name.removeSuffix(".xml") }?.sorted() ?: emptyList()

        /** The saved field in use. Before fields had names, the one saved field was `field.xml`. */
        fun current(context: Context): String {
            val mark = File(dir(context), "current")
            val name = if (mark.isFile) mark.readText().trim() else "field"
            return if (name.isNotEmpty() && file(context, name).isFile) name else ""
        }

        /** "" goes back to the folder's `field.xml` or the built-in field; saved fields stay. */
        fun use(context: Context, name: String) {
            dir(context).mkdirs()
            File(dir(context), "current").writeText(name)
        }

        /** Saves the field under [name] and uses it. */
        fun save(context: Context, field: FieldLayout, name: String) {
            val file = file(context, name)
            file.parentFile?.mkdirs()
            val next = File(file.parentFile, "$name.tmp")
            next.writeText(field.write())
            if (!next.renameTo(file)) throw java.io.IOException("could not save the field")
            use(context, name)
        }

        fun delete(context: Context, name: String) {
            val used = current(context)
            file(context, name).delete()
            if (used == name) use(context, "")
        }

        /** [wanted], or it with a number, not taken by a saved field. */
        fun freeName(context: Context, wanted: String): String {
            val base = clean(wanted).ifEmpty { "My field" }
            return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { !file(context, it).exists() }
        }

        private fun folderFiles(context: Context, folder: Uri?) =
            folder?.let { DocumentFile.fromTreeUri(context, it) }?.listFiles()?.filter { it.isFile }.orEmpty()

        fun load(context: Context, folder: Uri?): FieldFiles {
            fun builtIn(problem: String?) =
                FieldFiles(FieldLayout.parse(context.assets.open("field/field.xml").bufferedReader().use { it.readText() }), emptyMap(), problem)
            return try {
                val files = folderFiles(context, folder)
                val name = current(context)
                val text = (if (name.isNotEmpty()) file(context, name).readText() else null)
                    ?: files.firstOrNull { it.name.equals(NAME, true) }?.let { doc ->
                        context.contentResolver.openInputStream(doc.uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    } ?: return builtIn(null)
                val set = FieldLayout.parse(text)
                val notes = ArrayList(set.notes)
                val pictures = HashMap<String, Bitmap>()
                for (picture in set.files()) {
                    val own = File(pictureDir(context), File(picture).name)
                    val uri = if (own.isFile) Uri.fromFile(own) else files.firstOrNull { it.name.equals(picture, true) }?.uri
                    val bmp = uri?.let { decode(context, it) }
                    if (bmp == null) notes.add("picture “$picture” not found") else pictures[picture] = bmp
                }
                FieldFiles(set, pictures, notes.takeIf { it.isNotEmpty() }?.let { "$NAME: ${it.joinToString(", ")}" }, name)
            } catch (e: Throwable) {
                builtIn("$NAME not used: ${e.message ?: e.javaClass.simpleName}")
            }
        }

        /** A zip of the field and its pictures, to share. */
        fun export(context: Context, folder: Uri?, field: FieldLayout, to: java.io.OutputStream) {
            val files = folderFiles(context, folder)
            java.util.zip.ZipOutputStream(to).use { zip ->
                fun put(name: String, bytes: ByteArray) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                put(NAME, field.write().toByteArray())
                for (picture in FieldLayout.Arrangement(field, null, emptyList()).files()) {
                    val own = File(pictureDir(context), File(picture).name)
                    val bytes = if (own.isFile) own.readBytes()
                    else files.firstOrNull { it.name.equals(picture, true) }?.let { d -> context.contentResolver.openInputStream(d.uri)?.use { it.readBytes() } }
                    if (bytes != null) put(File(picture).name, bytes)
                }
            }
        }

        /** Saves a shared zip (or a lone field.xml) as a new field called [wanted]; returns its name. */
        fun import(context: Context, bytes: ByteArray, wanted: String): String {
            var xml: String? = null
            val pictures = LinkedHashMap<String, ByteArray>()
            if (bytes.size > 1 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
                var total = 0L
                java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        // Only the file's own name is used, never a path from inside the zip.
                        val name = clean(File(entry.name).name)
                        if (entry.isDirectory || name.isEmpty()) continue
                        val out = java.io.ByteArrayOutputStream()
                        val part = ByteArray(1 shl 16)
                        while (true) {
                            val n = zip.read(part)
                            if (n < 0) break
                            total += n
                            require(total <= 60L * 1024 * 1024) { "the file is too large" }
                            out.write(part, 0, n)
                        }
                        if (name.equals(NAME, true)) xml = out.toString("UTF-8") else pictures[name] = out.toByteArray()
                    }
                }
            } else xml = bytes.toString(Charsets.UTF_8)
            var field = FieldLayout.parse(requireNotNull(xml) { "there is no $NAME in it" }).upright
            // A picture that would write over a different one of the same name gets a new name.
            val renamed = HashMap<String, String>()
            pictureDir(context).mkdirs()
            for ((name, data) in pictures) {
                var free = name
                var i = 1
                while (File(pictureDir(context), free).let { it.exists() && !it.readBytes().contentEquals(data) }) free = "${i++}-$name"
                File(pictureDir(context), free).writeBytes(data)
                if (free != name) renamed[name] = free
            }
            if (renamed.isNotEmpty()) field = field.with(
                zones = field.zones.map { it.copy(src = renamed[it.src] ?: it.src) },
                images = field.images.map { FieldLayout.Picture(renamed[it.src] ?: it.src, it.x, it.y, it.width, it.height) },
                back = renamed[field.back] ?: field.back,
            )
            val name = freeName(context, wanted)
            save(context, field, name)
            return name
        }

        private fun decode(context: Context, uri: Uri): Bitmap? {
            fun open(o: BitmapFactory.Options) = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
            return open(BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
}
