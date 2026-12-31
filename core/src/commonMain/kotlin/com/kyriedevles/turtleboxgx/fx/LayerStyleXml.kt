package com.kyriedevles.turtleboxgx.fx

/**
 * The readable form of a Layer Effects style in the layout XML:
 *
 * ```
 * <layerstyle>
 *   <stroke size="5" color="#ff0000" blend="multiply"/>
 *   <dropshadow angle="120" distance="4" size="6" opacity="75"/>
 * </layerstyle>
 * ```
 *
 * It becomes the same "custom|key=value;..." text that `<namestyle>` uses, so both draw the same way. Each effect tag
 * turns its effect on; repeating a tag (shadows, strokes, inner shadows, overlays) adds a copy, the first on top.
 */
object LayerStyleXml {
    private class Kind(val flag: String?, val countKey: String?, val attrs: Map<String, String>)

    private fun kind(flag: String?, count: String?, vararg a: Pair<String, String>) = Kind(flag, count, mapOf(*a))

    private val kinds: Map<String, Kind> = mapOf(
        "fill" to kind(null, null, "color" to "fill", "opacity" to "fillopacity"),
        "dropshadow" to kind(
            "shadow", "shcount", "blend" to "shblend", "color" to "shcolor", "opacity" to "shopacity", "angle" to "shang",
            "distance" to "shdist", "x" to "shx", "y" to "shy", "size" to "shblur", "spread" to "shspread",
            "contour" to "shcontour", "noise" to "shnoise",
        ),
        "innershadow" to kind(
            "ishadow", "iscount", "blend" to "isblend", "color" to "iscolor", "opacity" to "isopacity", "angle" to "isang",
            "distance" to "isdist", "x" to "isx", "y" to "isy", "size" to "isblur", "choke" to "ischoke",
            "contour" to "iscontour", "noise" to "isnoise",
        ),
        "outerglow" to kind(
            "glow", null, "blend" to "glblend", "color" to "glcolor", "opacity" to "glopacity", "size" to "glblur",
            "spread" to "glspread", "technique" to "gltech", "contour" to "glcontour", "range" to "glrange",
            "noise" to "glnoise", "gradient" to "glstops", "jitter" to "gljitter",
        ),
        "innerglow" to kind(
            "iglow", null, "blend" to "igblend", "color" to "igcolor", "opacity" to "igopacity", "size" to "igblur",
            "choke" to "igchoke", "source" to "igsource", "technique" to "igtech", "contour" to "igcontour",
            "range" to "igrange", "noise" to "ignoise", "gradient" to "igstops", "jitter" to "igjitter",
        ),
        "stroke" to kind(
            "outline", "olcount", "position" to "olpos", "blend" to "olblend", "color" to "olcolor", "opacity" to "olopacity",
            "x" to "olx", "y" to "oly", "gradient" to "olgstops", "style" to "olgstyle", "angle" to "olgangle",
            "scale" to "olgscale", "reverse" to "olgrev", "pattern" to "olpattern", "patternscale" to "olpscale",
        ),
        "coloroverlay" to kind("coverlay", "cocount", "blend" to "coblend", "color" to "cocolor", "opacity" to "coopacity"),
        "gradientoverlay" to kind(
            "grad", "gcount", "blend" to "gblend", "gradient" to "gstops", "opacity" to "gopacity", "style" to "gstyle",
            "angle" to "gangle", "scale" to "gscale", "reverse" to "grev", "align" to "galign", "dither" to "gdither",
            "x" to "gox", "y" to "goy",
        ),
        "patternoverlay" to kind(
            null, null, "pattern" to "pattern", "blend" to "pblend", "opacity" to "popacity", "fit" to "pfit",
            "scale" to "pscale", "angle" to "pangle", "x" to "pox", "y" to "poy",
        ),
        "satin" to kind(
            "satin", null, "blend" to "satblend", "color" to "satcolor", "opacity" to "satopacity", "angle" to "satangle",
            "distance" to "satdist", "size" to "satsize", "invert" to "satinvert", "contour" to "satcontour",
        ),
        "bevel" to kind(
            "bevel", null, "style" to "bvstyle", "technique" to "bvtech", "depth" to "bvdepth", "direction" to "bvdir",
            "size" to "bvsize", "soften" to "bvsoft", "angle" to "bvang", "altitude" to "bvalt", "gloss" to "bvgloss",
            "highlightblend" to "bvhiblend", "highlightcolor" to "bvhicolor", "highlightopacity" to "bvhiopacity",
            "shadowblend" to "bvshblend", "shadowcolor" to "bvshcolor", "shadowopacity" to "bvshopacity",
            "contour" to "bvcontour", "range" to "bvrange", "texture" to "bvtexture", "texturescale" to "bvtexscale",
            "texturedepth" to "bvtexdepth", "textureinvert" to "bvtexinvert",
        ),
    )

    /** Effect tags that may be written in `<layerstyle>`. */
    val tags: Set<String> get() = kinds.keys

    /** Attributes each tag accepts (for the reference and the tests). */
    fun attributes(tag: String): Set<String> = kinds[tag]?.attrs?.keys.orEmpty() + if (tag == "stroke") setOf("size") else emptySet()

    private fun clean(v: String) = v.trim().replace(';', ',')

    /**
     * [effects] are the child tags in order with their attributes; [light] is the `light` attribute of `<layerstyle>`
     * (the shared light angle). Unknown tags and attributes are left out.
     */
    fun toStyle(effects: List<Pair<String, Map<String, String>>>, light: String? = null): String {
        val out = LinkedHashMap<String, String>()
        light?.let { out["light"] = clean(it) }
        val counts = HashMap<String, Int>()
        for ((rawTag, attrs) in effects) {
            val tag = rawTag.lowercase()
            val k = kinds[tag] ?: continue
            var suffix = ""
            if (k.countKey != null) {
                val n = (counts[tag] ?: 0) + 1
                if (n > MAX_COPIES) continue
                counts[tag] = n
                if (n > 1) { suffix = n.toString(); out[k.countKey] = n.toString() }
            }
            k.flag?.let { out[it] = "1" }
            for ((a, v) in attrs) {
                val name = a.lowercase()
                if (tag == "stroke" && name == "size") {
                    // The style's own width is twice what an outside stroke shows.
                    v.trim().toFloatOrNull()?.let { out["olw$suffix"] = trim(it * 2f) }
                    continue
                }
                val key = k.attrs[name] ?: continue
                var value = clean(v)
                if (value.equals("true", ignoreCase = true)) value = "1"
                if (value.equals("false", ignoreCase = true)) value = "0"
                if (name == "position") value = when (value.lowercase()) { "inside" -> "in"; "centre", "center" -> "center"; "outside" -> "out"; else -> value }
                out[key + suffix] = value
            }
        }
        return "custom|" + out.entries.joinToString(";") { it.key + "=" + it.value }
    }

    private fun trim(f: Float) = if (f == f.toInt().toFloat()) f.toInt().toString() else f.toString()

    const val MAX_COPIES = 5
}
