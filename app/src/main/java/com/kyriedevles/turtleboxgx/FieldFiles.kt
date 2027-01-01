package com.kyriedevles.turtleboxgx

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

/** `field.xml` and its pictures from the TurtleBox folder, or the built-in field. Reads files: call off the main thread. */
class FieldFiles private constructor(val set: FieldLayout.Arrangement, private val pictures: Map<String, Bitmap>, val problem: String?) {
    fun picture(name: String): Bitmap? = pictures[name]

    companion object {
        const val NAME = "field.xml"

        fun load(context: Context, folder: Uri?): FieldFiles {
            fun builtIn(problem: String?) =
                FieldFiles(FieldLayout.parse(context.assets.open("field/field.xml").bufferedReader().use { it.readText() }), emptyMap(), problem)
            return try {
                val files = folder?.let { DocumentFile.fromTreeUri(context, it) }?.listFiles()?.filter { it.isFile }
                val xml = files?.firstOrNull { it.name.equals(NAME, true) } ?: return builtIn(null)
                val set = FieldLayout.parse(context.contentResolver.openInputStream(xml.uri)!!.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val notes = ArrayList(set.notes)
                val pictures = HashMap<String, Bitmap>()
                for (name in set.files()) {
                    val doc = files.firstOrNull { it.name.equals(name, true) }
                    val bmp = doc?.let { decode(context, it.uri) }
                    if (bmp == null) notes.add("picture “$name” not found") else pictures[name] = bmp
                }
                FieldFiles(set, pictures, notes.takeIf { it.isNotEmpty() }?.let { "$NAME: ${it.joinToString(", ")}" })
            } catch (e: Throwable) {
                builtIn("$NAME not used: ${e.message ?: e.javaClass.simpleName}")
            }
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
