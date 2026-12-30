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
    /**
     * A frame (kind "frame"): the box is fixed and its picture fits into it. [fit] is "fit" (all of it shows, one side
     * touching the box), "fill" (covers the box, the rest trimmed) or "stretch" (fills it exactly). [px], [py] (−1…1)
     * say which part shows in "fill": 0 is the middle, −1 the left / top edge, 1 the right / bottom edge.
     */
    var fit: String = "fill",
    var px: Float = 0f,
    var py: Float = 0f,
    /**
     * The id of the canvas (kind "canvas") this layer is inside, or "". A layer in a canvas keeps its centre and turn
     * in the canvas's own frame (centre 0, 0, unturned), so it moves and turns with the canvas and is trimmed at its edge.
     */
    var parent: String = "",
    /** A clipping mask: shows only where the first unclipped layer behind it (on the card, or in its canvas) has pixels. */
    var clip: Boolean = false,
    /** Blend mode on the card ("multiply", "screen"…; "" = Normal). Android 10 or newer. */
    var blend: String = "",
    /** A built-in card part (its Card parts name) this layer is clipped to, or "". Layers on the card only. */
    var clipPart: String = "",
    /** Fill opacity (Photoshop's): fades the layer's own pixels, not its Layer Effects. Not used by canvases. */
    var fill: Float = 1f,
) {
    fun copy() = Layer(id, name, z, vis, opacity, cx, cy, w, h, rot, mx, fy, kind, skx, sky, fit, px, py, parent, clip, blend, clipPart, fill)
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
    val isFrame: Boolean get() = kind == "frame"
    val isCanvas: Boolean get() = kind == "canvas"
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
                out.add(Layer(p[0], p[1], p[2].toFloat(), p[3] == "1", p[4].toFloat(), p[5].toFloat(), p[6].toFloat(), p[7].toFloat(), p[8].toFloat(), p[9].toFloat(), p[10] == "1", p[11] == "1", p.getOrNull(12)?.ifBlank { null } ?: "image", p.getOrNull(13)?.toFloatOrNull() ?: 0f, p.getOrNull(14)?.toFloatOrNull() ?: 0f,
                    p.getOrNull(15)?.ifBlank { null } ?: "fill", p.getOrNull(16)?.toFloatOrNull() ?: 0f, p.getOrNull(17)?.toFloatOrNull() ?: 0f,
                    p.getOrNull(18) ?: "", p.getOrNull(19) == "1", p.getOrNull(20) ?: "", p.getOrNull(21) ?: "", p.getOrNull(22)?.toFloatOrNull() ?: 1f))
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
            listOf(l.id, l.name.replace('\t', ' ').replace('\n', ' '), f(l.z), if (l.vis) "1" else "0", f(l.opacity), f(l.cx), f(l.cy), f(l.w), f(l.h), f(l.rot), if (l.mx) "1" else "0", if (l.fy) "1" else "0", l.kind).let {
                when {
                    l.fill < 1f -> it + listOf(f(l.skx), f(l.sky), l.fit, f(l.px), f(l.py), l.parent, if (l.clip) "1" else "0", l.blend, l.clipPart.replace('\t', ' ').replace('\n', ' '), f(l.fill))
                    l.blend.isNotEmpty() || l.clipPart.isNotEmpty() -> it + listOf(f(l.skx), f(l.sky), l.fit, f(l.px), f(l.py), l.parent, if (l.clip) "1" else "0", l.blend, l.clipPart.replace('\t', ' ').replace('\n', ' '))
                    l.clip -> it + listOf(f(l.skx), f(l.sky), l.fit, f(l.px), f(l.py), l.parent, "1")
                    l.parent.isNotEmpty() -> it + listOf(f(l.skx), f(l.sky), l.fit, f(l.px), f(l.py), l.parent)
                    l.isFrame -> it + listOf(f(l.skx), f(l.sky), l.fit, f(l.px), f(l.py))
                    l.skewed -> it + listOf(f(l.skx), f(l.sky))
                    else -> it
                }
            }.joinToString("\t")
        }
    }

    /**
     * Turns a frame back into a plain picture layer: its box becomes the box the picture was drawn in, so what
     * showed stays where it was (parts a "fill" frame trimmed off show again).
     */
    fun unframe(l: Layer, bw: Int, bh: Int) {
        val r = picRect(l, bw, bh)
        val c = floatArrayOf(r.centerX(), r.centerY())
        l.matrix().mapPoints(c)
        l.cx = c[0]
        l.cy = c[1]
        l.w = r.width()
        l.h = r.height()
        l.kind = "image"
        l.fit = "fill"
        l.px = 0f
        l.py = 0f
    }

    /**
     * Gives layers their new stacking, [frontFirst]: they swap the index numbers they had between them, so they keep
     * their places among the card's own parts. Equal numbers are nudged apart.
     */
    fun restack(frontFirst: List<Layer>) {
        val zs = frontFirst.map { it.z }.sortedDescending().toMutableList()
        for (i in zs.size - 2 downTo 0) if (zs[i] <= zs[i + 1]) zs[i] = zs[i + 1] + 0.01f
        frontFirst.forEachIndexed { i, l -> l.z = zs[i] }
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

    /**
     * Where layer [l]'s picture ([bw] × [bh] px) goes in the layer's own frame (the box centred on 0, 0), at [k] times
     * card size. A plain layer's picture fills its box; a frame's follows its fit (it is then clipped to the box).
     */
    fun picRect(l: Layer, bw: Int, bh: Int, k: Float = 1f): android.graphics.RectF {
        val w = l.w * k
        val h = l.h * k
        val box = android.graphics.RectF(-w / 2f, -h / 2f, w / 2f, h / 2f)
        if (!l.isFrame || bw <= 0 || bh <= 0 || l.fit == "stretch") return box
        val s = if (l.fit == "fit") minOf(w / bw, h / bh) else maxOf(w / bw, h / bh)
        val pw = bw * s
        val ph = bh * s
        if (l.fit == "fit") return android.graphics.RectF(-pw / 2f, -ph / 2f, pw / 2f, ph / 2f)
        val left = -w / 2f - (pw - w) * (1f + l.px.coerceIn(-1f, 1f)) / 2f
        val top = -h / 2f - (ph - h) * (1f + l.py.coerceIn(-1f, 1f)) / 2f
        return android.graphics.RectF(left, top, left + pw, top + ph)
    }

    /** The canvas [l] is inside, if any (a missing canvas means the layer is on the card). */
    fun parentOf(l: Layer, all: List<Layer>): Layer? =
        if (l.parent.isEmpty()) null else all.firstOrNull { it.id == l.parent && it.isCanvas }

    /** Layers on the card itself (not inside a canvas). */
    fun topLevel(all: List<Layer>): List<Layer> = all.filter { parentOf(it, all) == null }

    /** The layers inside canvas [c], back to front. */
    fun childrenOf(c: Layer, all: List<Layer>): List<Layer> = all.filter { it.parent == c.id && !it.isCanvas }.sortedBy { it.z }

    /**
     * What [l] is clipped to: the nearest unclipped layer behind it among [siblings] (its own included, back to front).
     * Null when [l] is not clipped or nothing is behind it.
     */
    fun clipBase(l: Layer, siblings: List<Layer>): Layer? {
        if (!l.clip) return null
        val i = siblings.indexOfFirst { it.id == l.id }
        return if (i <= 0) null else siblings.subList(0, i).lastOrNull { !it.clip }
    }

    /** A copy of [l] (inside canvas [p]) with its centre and turn on the card. Canvases only move and turn. */
    fun toWorld(l: Layer, p: Layer): Layer {
        val a = Math.toRadians(p.rot.toDouble())
        val cs = Math.cos(a).toFloat()
        val sn = Math.sin(a).toFloat()
        return l.copy().apply {
            cx = p.cx + l.cx * cs - l.cy * sn
            cy = p.cy + l.cx * sn + l.cy * cs
            rot = p.rot + l.rot
        }
    }

    /** Puts card centre and turn ([wx], [wy], [wrot]) into canvas [p]'s frame on [l]. */
    fun setLocal(l: Layer, p: Layer, wx: Float, wy: Float, wrot: Float) {
        val a = Math.toRadians(p.rot.toDouble())
        val cs = Math.cos(a).toFloat()
        val sn = Math.sin(a).toFloat()
        val dx = wx - p.cx
        val dy = wy - p.cy
        l.cx = dx * cs + dy * sn
        l.cy = -dx * sn + dy * cs
        l.rot = wrot - p.rot
    }

    fun size(bytes: ByteArray): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return o.outWidth.coerceAtLeast(1) to o.outHeight.coerceAtLeast(1)
    }
}
