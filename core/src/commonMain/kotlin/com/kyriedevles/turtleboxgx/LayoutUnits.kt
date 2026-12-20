package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.XElement
import com.kyriedevles.turtleboxgx.xml.XText

/**
 * Layout units. Every position, size and font size in a layout is measured against the root's `width` (the Series 10
 * layout was 421 wide; written in pixels it is 813). Exports only care about proportions, so a layout can be rewritten
 * at another width; what has to follow are the things measured in the old units:
 *  - a card saved before ([migrateValues]): picture/text layers, moved text boxes, text sizes, inline <size=..> tags…
 *  - a template written for the old width ([scaleTree], used by [Templates.apply]).
 *
 * The base layout says what its cards and templates were made for with `legacywidth="421"` on its root; a card records
 * the width it was last shown at in [KEY]; a template can say what it was written for with `unitwidth="813"`.
 */
object LayoutUnits {
    /** The card value holding the layout width the card's values are measured in. */
    const val KEY = "_layoutw"

    /** Text option tags / settings measured in layout units (the rest are %, em/1000, multipliers or counts). */
    val UNIT_KEYS = listOf("sizepx", "leadingpx", "baseline", "indentleft", "indentright", "indentfirst", "spacebefore", "spaceafter", "squeezew")

    private val inlineRx = Regex("<(size|leading|baseline)=\\s*(-?[0-9]*\\.?[0-9]+)\\s*(%?)\\s*>")
    private val refRx = Regex("^\\s*\\{\\{\\s*([A-Za-z0-9_]+)\\s*\\}\\}\\s*$")

    fun num(v: Float): String {
        val r = kotlin.math.round(v * 1000.0) / 1000.0
        var s = r.toString()
        if (s.contains('.')) s = s.trimEnd('0').trimEnd('.')
        if (s == "-0") s = "0"
        return s
    }

    private fun scaleNum(v: String, k: Float): String = v.trim().toFloatOrNull()?.let { num(it * k) } ?: v

    /** Inline tags measured in units: <size=12.5> (not <size=60%>), <leading=..>, <baseline=..>. */
    fun scaleInline(text: String, k: Float): String {
        if (!text.contains('<')) return text
        return inlineRx.replace(text) { m ->
            if (m.groupValues[3] == "%") m.value else "<${m.groupValues[1]}=${num(m.groupValues[2].toFloat() * k)}>"
        }
    }

    /** "size / leading / tracking": the first two are units. */
    fun scaleFitStep(v: String, k: Float): String {
        val p = v.split('/').map { it.trim() }
        if (p.size < 2 || p.any { it.isNotEmpty() && it.toFloatOrNull() == null }) return v
        return p.mapIndexed { i, s -> if (i < 2 && s.isNotEmpty()) num(s.toFloat() * k) else s }.joinToString(" / ")
    }

    /** "left,top,width,height" of a moved box. */
    fun scaleBox(v: String, k: Float): String {
        val p = v.split(',')
        if (p.size != 4 || p.any { it.trim().toFloatOrNull() == null }) return v
        return p.joinToString(",") { num(it.trim().toFloat() * k) }
    }

    private fun isUnitName(n: String) = UNIT_KEYS.any { n.startsWith(it + "_") }

    /**
     * Rescales a layout or template tree by [k]: `<size>` boxes, `<font size>`, unit option tags and fit steps, the
     * defaults of settings they use (and of box settings), inline tags in texts, defaults and choices. With
     * [rootSize] the root's own width/height (a template that changes the card size) follow too.
     */
    fun scaleTree(root: XElement, k: Float, rootSize: Boolean) {
        if (k == 1f) return
        if (rootSize) for (a in listOf("width", "height")) if (root.hasAttribute(a)) root.setAttribute(a, scaleNum(root.getAttribute(a), k))
        // Settings used by a unit option tag ({{name}}), so their defaults follow.
        val unitRefs = HashSet<String>()
        fun collect(e: XElement) {
            if (e.tagName in UNIT_KEYS) refRx.find(e.textContent())?.let { unitRefs.add(it.groupValues[1]) }
            e.kids().forEach { collect(it) }
        }
        collect(root)
        fun setText(e: XElement, v: String) {
            e.children.clear()
            e.appendChild(XText(v))
        }
        fun walk(e: XElement) {
            when (e.tagName) {
                "size" -> for (a in listOf("left", "top", "width", "height")) if (e.hasAttribute(a)) e.setAttribute(a, scaleNum(e.getAttribute(a), k))
                "font" -> if (e.hasAttribute("size")) e.setAttribute("size", scaleNum(e.getAttribute("size"), k))
                "data" -> {
                    val n = e.getAttribute("name")
                    if (e.hasAttribute("default")) {
                        val d = e.getAttribute("default")
                        e.setAttribute("default", when {
                            e.getAttribute("type") == "box" -> scaleBox(d, k)
                            n in unitRefs || isUnitName(n) -> scaleNum(d, k)
                            else -> scaleInline(d, k)
                        })
                    }
                }
                "item", "default" -> if (e.hasAttribute("value")) e.setAttribute("value", scaleInline(e.getAttribute("value"), k))
                else -> {
                    val t = e.tagName
                    if (e.kids().isEmpty()) {
                        val v = e.textContent()
                        when {
                            t in UNIT_KEYS && refRx.find(v) == null -> setText(e, scaleNum(v, k))
                            Regex("^fitstep[0-9]+$").matches(t) && refRx.find(v) == null -> setText(e, scaleFitStep(v, k))
                            t == "text" && v.contains('<') -> setText(e, scaleInline(v, k))
                        }
                    }
                }
            }
            e.kids().forEach { walk(it) }
        }
        walk(root)
    }

    /**
     * Rescales a card's saved values by [k] in place (a card made with the layout at another width). [unitRefs] are
     * the setting names the layout uses in unit option tags, [boxes] its box settings.
     */
    fun migrateValues(values: MutableMap<String, String>, k: Float, unitRefs: Set<String>, boxes: Set<String>) {
        if (k == 1f) return
        for (key in values.keys.toList()) {
            val v = values[key] ?: continue
            values[key] = when {
                key == KEY -> v
                key == "imglayers" -> v.split('\n').joinToString("\n") { line ->
                    val p = line.split('\t').toMutableList()
                    if (p.size >= 12) for (i in 5..8) p[i].toFloatOrNull()?.let { p[i] = num(it * k) }
                    p.joinToString("\t")
                }
                key in boxes || key.startsWith("box_") -> scaleBox(v, k)
                key.startsWith("pointsave_") || key.startsWith("boxsave_") -> v.split('|').mapIndexed { i, s ->
                    // sizepx, hscale, vscale, tracking, leadingpx, baseline, then the box width and height
                    if (i in setOf(0, 4, 5, 6, 7) && s.toFloatOrNull() != null) num(s.toFloat() * k) else s
                }.joinToString("|")
                key in unitRefs || isUnitName(key) -> scaleNum(v, k)
                else -> scaleInline(v, k)
            }
        }
    }

    /** The settings a parsed layout uses in unit option tags, and its box settings. */
    fun refsOf(layout: Layout): Pair<Set<String>, Set<String>> {
        val refs = HashSet<String>()
        for (e in layout.elements) for (key in UNIT_KEYS) e.options[key]?.let { v -> refRx.find(v)?.let { refs.add(it.groupValues[1]) } }
        val boxes = layout.datas.values.filter { it.type == "box" }.map { it.name }.toSet() +
            layout.elements.mapNotNull { it.attrs["boxdata"] }
        return refs to boxes
    }

    /**
     * Brings a card's values to [layout]'s width: from the width it recorded, or the layout's `legacywidth` for a card
     * saved before it recorded one. Returns true when something was rescaled.
     */
    fun ensure(values: MutableMap<String, String>, layout: Layout): Boolean {
        val from = values[KEY]?.toFloatOrNull()?.takeIf { it > 0f } ?: layout.legacyWidth.takeIf { it > 0f } ?: layout.width
        val to = layout.width
        values[KEY] = num(to)
        if (kotlin.math.abs(from - to) < 0.01f) return false
        val (refs, boxes) = refsOf(layout)
        migrateValues(values, to / from, refs, boxes)
        return true
    }
}
