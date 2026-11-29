package com.kyriedevles.turtleboxgx

import android.graphics.BitmapFactory

/**
 * One extra picture on the card (an overframe, a glow, a sticker). Geometry is in layout pixels:
 * centre ([cx], [cy]), size ([w], [h]) before rotation, [rot] in degrees, optional mirror / flip.
 * [z] is compared with the `index` of the layout's own elements, so a layer can sit between them.
 */
class Layer(
    var id: String,
    var name: String,
    var z: Float,
    var vis: Boolean = true,
    var opacity: Float = 1f,
    var cx: Float = 0f,
    var cy: Float = 0f,
    var w: Float = 100f,
    var h: Float = 100f,
    var rot: Float = 0f,
    var mx: Boolean = false,
    var fy: Boolean = false,
    /** "image", or "text" for a text layer (its text and settings live in the card's values, see [TextLayers]). */
    var kind: String = "image",
    /**
     * Skew in degrees: [skx] slants the sides (positive leans the top to the right, like italics), [sky] the top and
     * bottom (positive lifts the right side).
     */
    var skx: Float = 0f,
    var sky: Float = 0f,
) {
    fun copy() = Layer(id, name, z, vis, opacity, cx, cy, w, h, rot, mx, fy, kind, skx, sky)
    /** The skew as matrix factors (x' = x + kx·y, y' = y + ky·x; y points down). */
    val kx: Float get() = -Math.tan(Math.toRadians(skx.toDouble())).toFloat()
    val ky: Float get() = -Math.tan(Math.toRadians(sky.toDouble())).toFloat()
    val skewed: Boolean get() = skx != 0f || sky != 0f

    /** Draws in the layer's own frame from here on: centre, rotation, skew, then mirror / flip. */
    fun applyTo(c: android.graphics.Canvas, k: Float = 1f) {
        c.translate(cx * k, cy * k)
        c.rotate(rot)
        if (skewed) c.skew(kx, ky)
        c.scale(if (mx) -1f else 1f, if (fy) -1f else 1f)
    }

    /** The same as [applyTo], as a matrix from the layer's own frame to the card. */
    fun matrix(k: Float = 1f): android.graphics.Matrix = android.graphics.Matrix().apply {
        postScale(if (mx) -1f else 1f, if (fy) -1f else 1f)
        if (skewed) postSkew(kx, ky)
        postRotate(rot)
        postTranslate(cx * k, cy * k)
    }
    val isText: Boolean get() = kind == "text"
    val file: String get() = ImageLayers.file(id)

    /** The picture as it was before the first erasing, kept so the eraser's Restore brush can bring pixels back. */
    val origFile: String get() = "layers/$id.orig.png"
}

/** Layers live in the card's values (key `imglayers`) and their pictures in the card's files (`layers/<id>.png`), so a saved set carries both. */
object ImageLayers {
    const val KEY = "imglayers"

    fun file(id: String) = "layers/$id.png"

    fun newId(): String = java.lang.Long.toString(System.currentTimeMillis(), 36) + java.lang.Integer.toString((Math.random() * 1296).toInt(), 36)

    private fun f(v: Float) = String.format(java.util.Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

    fun read(values: Map<String, String>): MutableList<Layer> {
        val out = ArrayList<Layer>()
        for (line in (values[KEY] ?: "").split('\n')) {
            val p = line.split('\t')
            if (p.size < 12) continue
            try {
                out.add(Layer(p[0], p[1], p[2].toFloat(), p[3] == "1", p[4].toFloat(), p[5].toFloat(), p[6].toFloat(), p[7].toFloat(), p[8].toFloat(), p[9].toFloat(), p[10] == "1", p[11] == "1", p.getOrNull(12)?.ifBlank { null } ?: "image", p.getOrNull(13)?.toFloatOrNull() ?: 0f, p.getOrNull(14)?.toFloatOrNull() ?: 0f))
            } catch (e: NumberFormatException) {
            }
        }
        return out
    }

    fun write(values: MutableMap<String, String>, list: List<Layer>) {
        if (list.isEmpty()) {
            values.remove(KEY)
            return
        }
        values[KEY] = list.joinToString("\n") { l ->
            listOf(l.id, l.name.replace('\t', ' ').replace('\n', ' '), f(l.z), if (l.vis) "1" else "0", f(l.opacity), f(l.cx), f(l.cy), f(l.w), f(l.h), f(l.rot), if (l.mx) "1" else "0", if (l.fy) "1" else "0", l.kind).let { if (l.skewed) it + listOf(f(l.skx), f(l.sky)) else it }.joinToString("\t")
        }
    }

    /** Fits a picture inside the whole card, centred, keeping its shape. A card-shaped overframe covers the card exactly. */
    fun fit(l: Layer, bw: Int, bh: Int, cardW: Float, cardH: Float) {
        val k = minOf(cardW / bw, cardH / bh)
        l.w = bw * k
        l.h = bh * k
        l.cx = cardW / 2f
        l.cy = cardH / 2f
        l.rot = 0f
        l.skx = 0f
        l.sky = 0f
    }

    fun size(bytes: ByteArray): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return o.outWidth.coerceAtLeast(1) to o.outHeight.coerceAtLeast(1)
    }
}
