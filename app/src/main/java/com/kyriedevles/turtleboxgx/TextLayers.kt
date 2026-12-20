package com.kyriedevles.turtleboxgx

/**
 * Text layers: a [Layer] with kind "text". Its geometry (centre, size, rotation, order, opacity) is the layer's, like an
 * image layer. Its text and settings live in the card's values under names ending in `_tl<layer id>`:
 * `text_`, `mode_` (point / box), `font_`, `color_`, `style_` (Name Style), plus everything the `<textmenu>` panel makes
 * (`sizepx_`, `tracking_`, ...). Nothing is needed in the layout XML, so text layers work with any layout.
 *
 * - Point text: one line, drawn at Size px around the layer centre; scaling it on the card changes Size px.
 * - Box text: wraps inside the layer's box with the New text engine, like the Effect text (Fit, Characters, Paragraph).
 */
/** Every font file in the loaded layout (set by MainActivity), for lists that cannot open the layout's files. */
object FontCatalog {
    @Volatile var layoutFonts: List<String> = emptyList()
}

object TextLayers {
    fun tm(id: String) = "tl$id"

    const val DEFAULT_SIZE = 24f

    private val ownKeys = listOf("text", "mode", "font", "color", "style")

    /** Folder (inside the card's files) that imported fonts are kept in. */
    const val FONT_DIR = "fonts/"

    /**
     * The Font choices: the layout's namefonts first (by their labels), then every other font file in the layout and
     * the card (imported ones), by file name.
     */
    fun fontItems(layout: Layout, files: List<String>): List<Pair<String, String>> {
        val named = layout.datas["namefonts"]?.items ?: emptyList()
        val out = ArrayList(named)
        val seen = named.map { it.second.lowercase() }.toHashSet()
        for (f in files) {
            if (!seen.add(f.lowercase())) continue
            val label = f.substringAfterLast('/').substringBeforeLast('.')
            out.add((if (f.startsWith(FONT_DIR, true)) "$label (imported)" else label) to f)
        }
        return out
    }

    /** Values for a new text layer. */
    fun newValues(values: MutableMap<String, String>, layout: Layout, id: String, text: String) {
        val t = tm(id)
        values["text_$t"] = text
        values["mode_$t"] = "point"
        values["font_$t"] = defaultFont(layout)
        values["color_$t"] = "#000000"
        values["style_$t"] = "auto"
        values["sizepx_$t"] = LayoutUnits.num(DEFAULT_SIZE * layout.unit)
    }

    fun defaultFont(layout: Layout): String {
        val items = layout.datas["namefonts"]?.items ?: emptyList()
        return items.firstOrNull { it.second.contains("MatrixBook", ignoreCase = true) }?.second ?: items.firstOrNull()?.second ?: ""
    }

    fun isPoint(values: Map<String, String>, id: String) = (values["mode_${tm(id)}"] ?: "point") != "box"

    fun fontFile(layout: Layout, values: Map<String, String>, id: String): String {
        val f = values["font_${tm(id)}"]?.takeIf { it.isNotBlank() } ?: defaultFont(layout)
        // A namefonts label also works (as in <font=..> tags).
        return layout.datas["namefonts"]?.items?.firstOrNull { it.first == f }?.second ?: f
    }

    /** The `<text>` element a box text layer draws as, centred on (0, 0) and unrotated (the renderer moves the canvas). */
    fun boxElement(l: Layer, layout: Layout, values: Map<String, String>, datas: MutableMap<String, DataDef> = HashMap()): Element {
        val t = tm(l.id)
        val e = Element("text", hashMapOf("click" to "layermenu_$t", "boxdata" to "-", "keepWord" to "true"), 0)
        e.sizes.add(Cond(null, Rect4(-l.w / 2f, -l.h / 2f, l.w, l.h)))
        e.fonts.add(Cond(null, FontSpec(fontFile(layout, values, l.id), "", DEFAULT_SIZE * layout.unit)))
        e.colors.add(Cond(null, "{{color_$t}}"))
        e.text = "{{text_$t}}"
        e.options["textmenu"] = t
        e.options["firstbaseline"] = "photoshop"
        e.options["overflow"] = "hide"
        e.options["autoleading"] = "photoshop"
        e.options["trackingside"] = "after"
        e.options["namestyle"] = "{{style_$t}}"
        TextMenu.expand(datas, listOf(e))
        // The layer handles taps and moving itself.
        e.attrs.remove("click")
        e.attrs.remove("boxdata")
        return e
    }

    /**
     * Adds the settings and menus of every text layer to the layout (they are what the edit menu and the defaults read).
     * Call on the main thread before drawing or opening a menu; it only adds what is missing and refreshes each menu.
     */
    fun sync(layout: Layout, values: MutableMap<String, String>, fontFiles: List<String> = emptyList()) {
        @Suppress("UNCHECKED_CAST")
        val datas = layout.datas as? MutableMap<String, DataDef> ?: return
        convertToBox(values, layout.unit)
        for (l in ImageLayers.read(values).filter { it.isText }) {
            val t = tm(l.id)
            boxElement(l, layout, values, datas)
            fun def(name: String, default: String, type: String?, desc: String, items: List<Pair<String, String>> = emptyList()) {
                if (name in datas) return
                val d = DataDef(name, default, type, desc)
                d.items.addAll(items)
                datas[name] = d
            }
            def("text_$t", "Text", "text", "Text")
            def("mode_$t", "point", null, "Type", listOf("Point text" to "point", "Box text" to "box"))
            // One Font row: a list of the layout's and the card's fonts with Import font… at its top (type "fontchoice").
            datas.remove("font_$t")
            def("font_$t", defaultFont(layout), "fontchoice", "Font")
            def("color_$t", "#000000", "color", "Colour")
            def("style_$t", "auto", "namestyle", "Layer Effects")
            def("box_$t", "", "box", "Move / resize text box…")
            // Point text: one line, so only the character settings that apply to it.
            val pc = DataDef("pointchars_$t", null, "multi_select", "Character")
            for (k in listOf("allcaps", "italic", "sizepx", "tracking", "leadingpx", "hscale", "vscale", "baseline", "weight")) pc.items.add("${k}_$t" to "${k}_$t")
            datas[pc.name] = pc
            // Point text: Alignment (which side stays put, and how lines line up).
            val pp = DataDef("pointpara_$t", null, "multi_select", "Paragraph")
            pp.items.add("halign_$t" to "halign_$t")
            // Squeeze to width: one line that narrows sideways once it is wider than the width (like the card name).
            def("squeeze_$t", "off", null, "Squeeze to width", listOf("Off" to "off", "On" to "on"))
            def("squeezew_$t", "0", "text", "Squeeze width (px, 0 = current)")
            pp.items.add("squeeze_$t" to "squeeze_$t")
            pp.items.add("squeezew_$t" to "squeezew_$t")
            pp.itemWhen["squeezew_$t"] = "'{{squeeze_$t}}' == 'on'"
            // The squeeze box on the card (only its width counts), like box text's.
            pp.items.add("box_$t" to "box_$t")
            pp.itemWhen["box_$t"] = "'{{squeeze_$t}}' == 'on'"
            datas[pp.name] = pp
            val m = DataDef("layermenu_$t", null, "multi_select", l.name)
            for (k in ownKeys) m.items.add("${k}_$t" to "${k}_$t")
            val sections = if (isPoint(values, l.id)) listOf("pointchars_$t", "pointpara_$t") else listOf("box_$t", "fitmenu_$t", "advancedmenu_$t", "paragraphmenu_$t")
            for (s in sections) m.items.add(s to s)
            datas[m.name] = m
        }
    }

    /**
     * A layer just switched to box text gets a box big enough to read (at least 240 × 90 card px, same centre) and
     * Size px 0, so the text fits itself to the box instead of spilling out at its point size. Switching back to point
     * text arms this again.
     */
    private fun convertToBox(values: MutableMap<String, String>, u: Float) {
        val all = ImageLayers.read(values)
        var changed = false
        // Point and box text each keep their own character sizes (box text's fitting changes Size, Scale…), so
        // switching back gives the text as it was in that mode. Saved as "a|b|…" in the order of [modeKeys]; "" = unset.
        fun snap(t: String) = modeKeys.joinToString("|") { k -> values["${k}_$t"] ?: "" }
        fun restore(t: String, saved: String) {
            saved.split('|').forEachIndexed { i, v ->
                val k = modeKeys.getOrNull(i) ?: return@forEachIndexed
                if (v.isEmpty()) values.remove("${k}_$t") else values["${k}_$t"] = v
            }
        }
        for (l in all.filter { it.isText }) {
            val t = tm(l.id)
            val key = "boxinit_$t"
            if (isPoint(values, l.id)) {
                if (values[key] == "1") {
                    // Back to point text: keep the box's settings and box for later, bring back the point ones.
                    values["boxsave_$t"] = snap(t) + "|" + l.w + "|" + l.h
                    values.remove("pointsave_$t")?.let { restore(t, it) }
                    values.remove(key)
                }
                continue
            }
            if (values[key] == "1") continue
            values[key] = "1"
            values["pointsave_$t"] = snap(t)
            val box = values["boxsave_$t"]
            if (box != null) {
                restore(t, box)
                val parts = box.split('|')
                parts.getOrNull(modeKeys.size)?.toFloatOrNull()?.let { l.w = it }
                parts.getOrNull(modeKeys.size + 1)?.toFloatOrNull()?.let { l.h = it }
            } else {
                values["sizepx_$t"] = "0"
                l.w = maxOf(l.w, 240f * u)
                l.h = maxOf(l.h, 90f * u)
            }
            changed = true
        }
        if (changed) ImageLayers.write(values, all)
    }

    /** Character settings point and box text keep apart (see [convertToBox]). */
    private val modeKeys = listOf("sizepx", "hscale", "vscale", "tracking", "leadingpx", "baseline")

    private val ownerRx = Regex("_tl([0-9a-z]+)$")

    /** The layer id a text layer setting belongs to. */
    fun ownerOf(name: String): String? = ownerRx.find(name)?.groupValues?.get(1)

    /** True for a setting of a text layer that no longer exists (left out when saving). */
    fun isOrphan(name: String, values: Map<String, String>): Boolean {
        val id = ownerRx.find(name)?.groupValues?.get(1) ?: return false
        return ImageLayers.read(values).none { it.id == id && it.isText }
    }

    fun removeValues(values: MutableMap<String, String>, id: String) {
        val suffix = "_" + tm(id)
        values.keys.filter { it.endsWith(suffix) }.forEach { values.remove(it) }
    }

    fun copyValues(values: MutableMap<String, String>, from: String, to: String) {
        val a = "_" + tm(from)
        val b = "_" + tm(to)
        for ((k, v) in values.entries.filter { it.key.endsWith(a) }.map { it.key to it.value }) values[k.removeSuffix(a) + b] = v
    }
}
