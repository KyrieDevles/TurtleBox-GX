package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Cond
import com.kyriedevles.turtleboxgx.DataDef
import com.kyriedevles.turtleboxgx.Element
import com.kyriedevles.turtleboxgx.FontSpec
import com.kyriedevles.turtleboxgx.Layout
import com.kyriedevles.turtleboxgx.Rect4
import com.kyriedevles.turtleboxgx.TextMenu
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.tan

// The card formats are the Android app's, so sets move between the two apps unchanged.

class Layer(
    var id: String, var name: String, var z: Float, var vis: Boolean = true, var opacity: Float = 1f,
    var cx: Float = 0f, var cy: Float = 0f, var w: Float = 100f, var h: Float = 100f, var rot: Float = 0f,
    var mx: Boolean = false, var fy: Boolean = false, var kind: String = "image", var skx: Float = 0f, var sky: Float = 0f,
) {
    fun copy() = Layer(id, name, z, vis, opacity, cx, cy, w, h, rot, mx, fy, kind, skx, sky)
    val kx: Float get() = -tan(skx * PI / 180.0).toFloat()
    val ky: Float get() = -tan(sky * PI / 180.0).toFloat()
    val skewed: Boolean get() = skx != 0f || sky != 0f
    val isText: Boolean get() = kind == "text"
    val file: String get() = "layers/$id.png"

    /** Canvas transform into the layer's own frame (centre, rotation, skew, mirror / flip). */
    fun applyTo(c: dynamic) {
        c.translate(cx.toDouble(), cy.toDouble())
        c.rotate(rot * PI / 180.0)
        if (skewed) c.transform(1.0, ky.toDouble(), kx.toDouble(), 1.0, 0.0, 0.0)
        c.scale(if (mx) -1.0 else 1.0, if (fy) -1.0 else 1.0)
    }
}

object ImageLayers {
    const val KEY = "imglayers"

    fun newId(): String {
        val f: dynamic = js("(function(){ return Date.now().toString(36) + Math.floor(Math.random() * 1296).toString(36); })")
        return f() as String
    }

    fun f(v: Float): String {
        val r = floor(v * 1000.0 + 0.5) / 1000.0
        var s = r.toString()
        if (s.contains('e') || s.contains('E')) s = fmt(r.toFloat(), 3)
        if (s.contains('.')) s = s.trimEnd('0').trimEnd('.')
        return if (s == "-0") "0" else s
    }

    fun read(values: Map<String, String>): MutableList<Layer> {
        val out = ArrayList<Layer>()
        for (line in (values[KEY] ?: "").split('\n')) {
            val p = line.split('\t')
            if (p.size < 12) continue
            try {
                out.add(
                    Layer(
                        p[0], p[1], p[2].toFloat(), p[3] == "1", p[4].toFloat(), p[5].toFloat(), p[6].toFloat(), p[7].toFloat(),
                        p[8].toFloat(), p[9].toFloat(), p[10] == "1", p[11] == "1", p.getOrNull(12)?.ifBlank { null } ?: "image",
                        p.getOrNull(13)?.toFloatOrNull() ?: 0f, p.getOrNull(14)?.toFloatOrNull() ?: 0f,
                    ),
                )
            } catch (e: NumberFormatException) {
            }
        }
        return out
    }

    fun write(values: MutableMap<String, String>, list: List<Layer>) {
        if (list.isEmpty()) { values.remove(KEY); return }
        values[KEY] = list.joinToString("\n") { l ->
            listOf(l.id, l.name.replace('\t', ' ').replace('\n', ' '), f(l.z), if (l.vis) "1" else "0", f(l.opacity), f(l.cx), f(l.cy), f(l.w), f(l.h), f(l.rot), if (l.mx) "1" else "0", if (l.fy) "1" else "0", l.kind)
                .let { if (l.skewed) it + listOf(f(l.skx), f(l.sky)) else it }.joinToString("\t")
        }
    }

    fun fit(l: Layer, bw: Int, bh: Int, cardW: Float, cardH: Float) {
        val k = minOf(cardW / bw, cardH / bh)
        l.w = bw * k; l.h = bh * k; l.cx = cardW / 2f; l.cy = cardH / 2f; l.rot = 0f; l.skx = 0f; l.sky = 0f
    }
}

object TextLayers {
    fun tm(id: String) = "tl$id"
    const val DEFAULT_SIZE = 24f
    private val ownKeys = listOf("text", "mode", "font", "color", "style")
    const val FONT_DIR = "fonts/"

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

    fun newValues(values: MutableMap<String, String>, layout: Layout, id: String, text: String) {
        val t = tm(id)
        values["text_$t"] = text
        values["mode_$t"] = "point"
        values["font_$t"] = defaultFont(layout)
        values["color_$t"] = "#000000"
        values["style_$t"] = "auto"
        values["sizepx_$t"] = "24"
    }

    fun defaultFont(layout: Layout): String {
        val items = layout.datas["namefonts"]?.items ?: emptyList()
        return items.firstOrNull { it.second.contains("MatrixBook", ignoreCase = true) }?.second ?: items.firstOrNull()?.second ?: ""
    }

    fun isPoint(values: Map<String, String>, id: String) = (values["mode_${tm(id)}"] ?: "point") != "box"

    fun fontFile(layout: Layout, values: Map<String, String>, id: String): String {
        val f = values["font_${tm(id)}"]?.takeIf { it.isNotBlank() } ?: defaultFont(layout)
        return layout.datas["namefonts"]?.items?.firstOrNull { it.first == f }?.second ?: f
    }

    fun boxElement(l: Layer, layout: Layout, values: Map<String, String>, datas: MutableMap<String, DataDef> = HashMap()): Element {
        val t = tm(l.id)
        val e = Element("text", hashMapOf("click" to "layermenu_$t", "boxdata" to "-", "keepWord" to "true"), 0)
        e.sizes.add(Cond(null, Rect4(-l.w / 2f, -l.h / 2f, l.w, l.h)))
        e.fonts.add(Cond(null, FontSpec(fontFile(layout, values, l.id), "", DEFAULT_SIZE)))
        e.colors.add(Cond(null, "{{color_$t}}"))
        e.text = "{{text_$t}}"
        e.options["textmenu"] = t
        e.options["firstbaseline"] = "photoshop"
        e.options["overflow"] = "hide"
        e.options["autoleading"] = "photoshop"
        e.options["trackingside"] = "after"
        e.options["namestyle"] = "{{style_$t}}"
        TextMenu.expand(datas, listOf(e))
        e.attrs.remove("click")
        e.attrs.remove("boxdata")
        return e
    }

    fun sync(layout: Layout, values: MutableMap<String, String>) {
        @Suppress("UNCHECKED_CAST")
        val datas = layout.datas as? MutableMap<String, DataDef> ?: return
        convertToBox(values)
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
            datas.remove("font_$t")
            def("font_$t", defaultFont(layout), "fontchoice", "Font")
            def("color_$t", "#000000", "color", "Colour")
            def("style_$t", "auto", "namestyle", "Layer Effects")
            def("box_$t", "", "box", "Move / resize text box…")
            val pc = DataDef("pointchars_$t", null, "multi_select", "Character")
            for (k in listOf("allcaps", "italic", "sizepx", "tracking", "leadingpx", "hscale", "vscale", "baseline", "weight")) pc.items.add("${k}_$t" to "${k}_$t")
            datas[pc.name] = pc
            val pp = DataDef("pointpara_$t", null, "multi_select", "Paragraph")
            pp.items.add("halign_$t" to "halign_$t")
            datas[pp.name] = pp
            val m = DataDef("layermenu_$t", null, "multi_select", l.name)
            for (k in ownKeys) m.items.add("${k}_$t" to "${k}_$t")
            val sections = if (isPoint(values, l.id)) listOf("pointchars_$t", "pointpara_$t") else listOf("box_$t", "fitmenu_$t", "advancedmenu_$t", "paragraphmenu_$t")
            for (s in sections) m.items.add(s to s)
            datas[m.name] = m
        }
    }

    private fun convertToBox(values: MutableMap<String, String>) {
        val all = ImageLayers.read(values)
        var changed = false
        for (l in all.filter { it.isText }) {
            val key = "boxinit_${tm(l.id)}"
            if (isPoint(values, l.id)) { values.remove(key); continue }
            if (values[key] == "1") continue
            values[key] = "1"
            values["sizepx_${tm(l.id)}"] = "0"
            l.w = maxOf(l.w, 240f)
            l.h = maxOf(l.h, 90f)
            changed = true
        }
        if (changed) ImageLayers.write(values, all)
    }

    private val ownerRx = Regex("_tl([0-9a-z]+)$")
    fun ownerOf(name: String): String? = ownerRx.find(name)?.groupValues?.get(1)
    fun isOrphan(name: String, values: Map<String, String>): Boolean {
        val id = ownerRx.find(name)?.groupValues?.get(1) ?: return false
        return ImageLayers.read(values).none { it.id == id && it.isText }
    }

    fun removeValues(values: MutableMap<String, String>, id: String) {
        val suffix = "_" + tm(id)
        values.keys.filter { it.endsWith(suffix) }.toList().forEach { values.remove(it) }
    }

    fun copyValues(values: MutableMap<String, String>, from: String, to: String) {
        val a = "_" + tm(from)
        val b = "_" + tm(to)
        for ((k, v) in values.entries.filter { it.key.endsWith(a) }.map { it.key to it.value }) values[k.removeSuffix(a) + b] = v
    }
}

/** A name / Layer Effects style: "auto", "predefined|<preset>" or "custom|key=value;…" (as the Android app). */
class NameStyle(var mode: String = "auto", var preset: String = "", var v: LinkedHashMap<String, String> = LinkedHashMap()) {
    fun serialize(): String = when (mode) {
        "predefined" -> "predefined|$preset"
        "custom" -> "custom|" + v.entries.joinToString(";") { it.key + "=" + it.value }
        else -> "auto"
    }

    companion object {
        fun parse(raw: String): NameStyle {
            val s = raw.trim()
            if (s.startsWith("predefined|")) return NameStyle("predefined", s.substringAfter('|'))
            if (s.startsWith("custom")) return NameStyle("custom", "", kv(s.substringAfter('|', "")))
            return NameStyle()
        }

        fun kv(s: String): LinkedHashMap<String, String> {
            val m = LinkedHashMap<String, String>()
            for (part in s.split(';')) {
                val i = part.indexOf('=')
                if (i > 0) m[part.substring(0, i).trim()] = part.substring(i + 1).trim()
            }
            return m
        }

        fun resolve(raw: String, layout: Layout, user: String = ""): Map<String, String>? {
            val st = parse(raw)
            return when (st.mode) {
                "custom" -> st.v
                "predefined" -> user.split('\n').firstOrNull { it.substringBefore('\t') == st.preset && it.contains('\t') }?.let { kv(it.substringAfter('\t')) }
                    ?: layout.datas["namepresets"]?.items?.firstOrNull { it.first == st.preset }?.let { kv(it.second) }
                else -> null
            }
        }
    }
}

/** Reads and writes the `set` entry of a .msoe-set (the card's values). */
object CardSetXml {
    fun read(xml: String): LinkedHashMap<String, String> {
        val values = LinkedHashMap<String, String>()
        val p = com.kyriedevles.turtleboxgx.xml.XPull(xml)
        var key: String? = null
        var inData = false
        var event = p.eventType
        while (event != com.kyriedevles.turtleboxgx.xml.XPull.END_DOCUMENT) {
            if (event == com.kyriedevles.turtleboxgx.xml.XPull.START_TAG) {
                when (p.name) {
                    "data" -> { inData = true; key = null }
                    "key" -> if (inData) key = p.nextText()
                    "value" -> if (inData) {
                        val v = p.nextText()
                        key?.let { values[it] = v }
                    }
                }
            } else if (event == com.kyriedevles.turtleboxgx.xml.XPull.END_TAG && p.name == "data") {
                inData = false
            }
            event = p.next()
        }
        return values
    }
}
