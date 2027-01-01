package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.fx.LayerStyleXml
import com.kyriedevles.turtleboxgx.xml.XPull
import com.kyriedevles.turtleboxgx.xml.XmlError

class Rect4(val left: Float, val top: Float, val width: Float, val height: Float)
class FontSpec(val name: String, val style: String, val size: Float)
class Cond<T>(val whenExpr: String?, val value: T)
class DataDef(val name: String, val default: String?, val type: String?, val desc: String?) {
    /** Dropdown choices as (label, value). */
    val items = ArrayList<Pair<String, String>>()

    /** `<item when="...">` conditions for a multi_select entry, keyed by the entry's value (shown only while true). */
    val itemWhen = HashMap<String, String>()

    /** Name of a multi_select entry opened by a gear button beside this field (its settings panel). */
    var gear: String? = null

    /**
     * Picture choices: `icon` is a picture path where {v} stands for the choice's value (evfactor/evfactor-{v}.png), `iconcrop`
     * the part of that picture to show as x,y,width,height in its own pixels. Fields that follow each other in a menu and
     * share a `row` id are shown as one joined row of pictures, under `rowlabel`.
     */
    var icon: String? = null
    var iconCrop: FloatArray? = null

    /** A multi_select section's header switch: the name of a two-state field (`switch="effbg"`). Off greys the section out. */
    var switch: String? = null

    /**
     * Like [switch], and also a master switch for the card: while it is off, every setting inside the section (nested
     * sections included) counts as its default on the card. The values are kept for when it is turned back on.
     * XML: `masterswitch="field"` (`master` already names a togglegrid's master cell).
     */
    var masterSwitch: String? = null
    var row: String? = null
    var rowLabel: String? = null

    /** type="image": `crop="1"` opens the crop screen at that shape (width / height) when a picture is chosen. */
    var crop: Float? = null

    /**
     * `presets="cardcopy"`: this field's choices are ready-made texts for another field. Picking one writes it into that
     * field (where it can still be edited); this field itself keeps no value.
     */
    var presetsFor: String? = null

    /** type="togglegrid": number of columns, and an optional cell that switches on when any other cell does. */
    var columns: Int = 0
    var master: String? = null

    /**
     * The values of a two-state field as (off, on). Off is the default when it is one of the choices, otherwise the
     * first choice (a default like "off" with a choice whose value is empty still means that empty choice). On is the first other choice.
     */
    fun offOn(): Pair<String, String>? {
        val vals = items.map { it.second }
        val off = if (default != null && default in vals) default else vals.firstOrNull() ?: return null
        val on = vals.firstOrNull { it != off } ?: return null
        return off to on
    }
}

/** One `<image>` or `<text>` element of the layout. Children with a `when` attribute are tried in order. */
class Element(val kind: String, val attrs: MutableMap<String, String>, val order: Int) {
    val sizes = ArrayList<Cond<Rect4>>()
    val srcs = ArrayList<Cond<String>>()
    val colors = ArrayList<Cond<String>>()
    val aligns = ArrayList<Cond<String>>()
    val fonts = ArrayList<Cond<FontSpec>>()
    /** `<index when="...">N</index>` children: the first one whose condition holds sets the index on this card. */
    val indexes = ArrayList<Cond<String>>()
    /** `<name when="...">value</name>` children for the other per-card settings (see [resolve]). */
    val conds = HashMap<String, ArrayList<Cond<String>>>()
    val options = HashMap<String, String>()
    var visible: String? = null
    /** `<layerstyle>` without `when`: the element's effects while the card's own style choice is Auto (or it has none). */
    var layerStyle: String? = null

    /** The `<layerstyle>` for this card: the first conditional one that holds, else the unconditional one. */
    fun layerStyleFor(ctx: Ctx): String? = resolve("layerstyle", ctx, null) ?: layerStyle?.let { ctx.sub(it) }

    /** The XML comment written just before this element (e.g. `<!-- artwork frame -->`), used as its name in lists. */
    var label: String? = null
    var text: String = ""
    val index: Float get() = attrs["index"]?.toFloatOrNull() ?: 0f

    /** A setting for this card: the first `<name>` child whose condition holds, else [fallback] (the attribute). Placeholders are filled in. */
    fun resolve(name: String, ctx: Ctx, fallback: String? = attrs[name]): String? {
        conds[name]?.let { list ->
            for (c in list) if (c.whenExpr == null || Expr.eval(c.whenExpr, ctx)) return ctx.sub(c.value)
        }
        return fallback?.let { ctx.sub(it) }
    }

    /** The index for this card: the first `<index>` child that holds (its value may use {{placeholders}}), else the index attribute. */
    fun indexFor(ctx: Ctx): Float {
        for (c in indexes) {
            if (c.whenExpr == null || Expr.eval(c.whenExpr, ctx)) return ctx.sub(c.value).trim().toFloatOrNull() ?: index
        }
        return index
    }
}

/** One tile of the Card page's edit dock: opens the menu `menu` (or `@layers`). `status` may hold {{names}}. */
class Tile(val menu: String, val label: String, val icon: String, val status: String?, val fromTemplate: Boolean, val whenExpr: String? = null)

class Layout(
    val width: Float,
    val height: Float,
    val datas: Map<String, DataDef>,
    val bools: Map<String, String>,
    val elements: List<Element>,
    val styleInfo: Map<String, String>,
    val tiles: List<Tile> = emptyList(),
) {
    /** Root `legacywidth`: the width cards and templates without a recorded one were made for (see [LayoutUnits]). */
    var legacyWidth: Float = 0f

    /** The `<spread>` rules (extra cards), when the layout or its template has them; the first that holds is used. */
    var spreads: List<Spread> = emptyList()

    /** The `<spread>` whose condition holds, with all its cards, or null. */
    fun spreadRuleFor(ctx: Ctx): Spread? = spreads.firstOrNull { it.active(ctx) }

    /** The spread this card is drawn as (the cards of its current mode), or null. */
    fun spreadFor(ctx: Ctx): Spread? = spreadRuleFor(ctx)?.let { it.inMode(ctx.value(Spread.MODE_KEY)) }

    /** Sizes the app picks itself (a new text layer, snap distances…) were set for a 421-wide card; this scales them. */
    val unit: Float get() = width / 421f

    /** For each setting inside a section with `masterswitch="field"`: the master fields that turn it off (outermost first). */
    val mutedBy: Map<String, List<String>> by lazy {
        val m = HashMap<String, MutableList<String>>()
        fun walk(g: DataDef, master: String, seen: HashSet<String>) {
            for (v in g.items.map { it.second }) {
                if (!seen.add(v)) continue
                val f = datas[v] ?: continue
                if (v != master) m.getOrPut(v) { ArrayList() }.add(master)
                if (f.type == "multi_select") walk(f, master, seen)
            }
        }
        for (g in datas.values) {
            val ms = g.masterSwitch ?: continue
            if (g.type == "multi_select") walk(g, ms, HashSet())
        }
        m
    }
}

object LayoutParser {
    class ParseError(message: String, val line: Int, val column: Int) : Exception(message)

    fun parse(xml: String): Layout {
        val p = try { XPull(xml) } catch (e: XmlError) { throw ParseError(e.message ?: "XML error", e.line, e.column) }
        var width = 421f
        var height = 613f
        var legacy = 0f
        val datas = LinkedHashMap<String, DataDef>()
        val bools = LinkedHashMap<String, String>()
        val elements = ArrayList<Element>()
        val styleInfo = LinkedHashMap<String, String>()
        val tiles = ArrayList<Tile>()
        var curData: DataDef? = null
        var inStyleInfo = false
        var inSpread = false
        var spreadWhen = ""
        var spreadShared: List<String> = emptyList()
        var spreadLabel = ""
        var spreadButton = ""
        var spreadAnimate = true
        var spreadTime = ""
        var spreadCards = ArrayList<Spread.Card>()
        var spreadModes = ArrayList<Spread.Mode>()
        var spreadFlip: Spread.Flip? = null
        val spreads = ArrayList<Spread>()
        var inLayout = false
        var cur: Element? = null
        var curDepth = 0
        try {
            var event = p.eventType
            while (event != XPull.END_DOCUMENT) {
                if (event == XPull.START_TAG) {
                    val n = p.name
                    val c = cur
                    if (c != null) {
                        child(c, p)
                    } else when {
                        n == "style" && p.depth == 1 -> {
                            width = p.getAttributeValue(null, "width")?.toFloatOrNull() ?: width
                            height = p.getAttributeValue(null, "height")?.toFloatOrNull() ?: height
                            legacy = p.getAttributeValue(null, "legacywidth")?.toFloatOrNull() ?: 0f
                        }
                        (n == "spread" || n == "flip") && !inLayout -> {
                            inSpread = true
                            spreadFlip = if (n != "flip") null else Spread.Flip(
                                p.getAttributeValue(null, "style") ?: "", p.getAttributeValue(null, "drag") ?: "",
                                p.getAttributeValue(null, "spin") ?: "", p.getAttributeValue(null, "time") ?: "",
                                p.getAttributeValue(null, "revolution") ?: "",
                            )
                            spreadWhen = p.getAttributeValue(null, "when") ?: ""
                            spreadShared = (p.getAttributeValue(null, "shared") ?: "").split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
                            spreadLabel = p.getAttributeValue(null, "label") ?: ""
                            spreadCards = ArrayList()
                            spreadModes = ArrayList()
                            spreadButton = p.getAttributeValue(null, "button")?.trim()?.lowercase() ?: ""
                            spreadAnimate = p.getAttributeValue(null, "animate")?.trim()?.lowercase() != "off"
                            // A flip's time is how long a flip takes, not this.
                            spreadTime = if (n == "spread") p.getAttributeValue(null, "time") ?: "" else ""
                        }
                        inSpread && n == "mode" -> {
                            val label = p.getAttributeValue(null, "label")?.trim() ?: ""
                            val names = p.getAttributeValue(null, "cards")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
                            if (label.isNotEmpty()) spreadModes.add(Spread.Mode(label, names, p.getAttributeValue(null, "main")?.trim()?.lowercase() != "off"))
                        }
                        inSpread && spreadFlip != null && n == "card" -> {
                            // A flip has one extra card, the back.
                            if (spreadCards.isEmpty()) spreadCards.add(Spread.Card(0, 1, p.getAttributeValue(null, "label") ?: "Back", isBack = true).also {
                                it.copiesMain = p.getAttributeValue(null, "copy")?.trim()?.lowercase() == "main"
                            })
                        }
                        inSpread && n == "card" -> {
                            val at = (p.getAttributeValue(null, "at") ?: "").split(',').mapNotNull { it.trim().toIntOrNull() }
                            if (at.size == 2) spreadCards.add(Spread.Card(at[0], at[1], p.getAttributeValue(null, "label") ?: "${at[0]},${at[1]}").also {
                                it.copiesMain = p.getAttributeValue(null, "copy")?.trim()?.lowercase() == "main"
                            })
                        }
                        inSpread && n == "default" -> {
                            val name = p.getAttributeValue(null, "name")
                            val value = p.getAttributeValue(null, "value")
                            if (name != null && value != null) spreadCards.lastOrNull()?.defaults?.put(name, value)
                        }
                        n == "styleinfo" -> inStyleInfo = true
                        inStyleInfo -> styleInfo[n] = p.nextText().trim()
                        n == "data" && !inLayout -> {
                            val name = p.getAttributeValue(null, "name")
                            if (name != null) {
                                val d = DataDef(
                                    name,
                                    p.getAttributeValue(null, "default"),
                                    p.getAttributeValue(null, "type"),
                                    p.getAttributeValue(null, "desc"),
                                )
                                d.gear = p.getAttributeValue(null, "gear")
                                d.columns = p.getAttributeValue(null, "columns")?.toIntOrNull() ?: 0
                                d.master = p.getAttributeValue(null, "master")
                                d.icon = p.getAttributeValue(null, "icon")?.takeIf { it.isNotBlank() }
                                d.switch = p.getAttributeValue(null, "switch")?.trim()?.takeIf { it.isNotEmpty() }
                                d.masterSwitch = p.getAttributeValue(null, "masterswitch")?.trim()?.takeIf { it.isNotEmpty() }
                                d.iconCrop = p.getAttributeValue(null, "iconcrop")?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 4 }?.toFloatArray()
                                d.row = p.getAttributeValue(null, "row")?.takeIf { it.isNotBlank() }
                                d.rowLabel = p.getAttributeValue(null, "rowlabel")
                                d.crop = p.getAttributeValue(null, "crop")?.trim()?.toFloatOrNull()?.takeIf { it > 0f }
                                d.presetsFor = p.getAttributeValue(null, "presets")?.trim()?.takeIf { it.isNotEmpty() }
                                datas[name] = d
                                curData = if (p.isEmptyElementTag) null else d
                            }
                        }
                        n == "item" && curData != null -> {
                            val label = p.getAttributeValue(null, "name") ?: ""
                            val value = p.getAttributeValue(null, "value") ?: label
                            curData?.items?.add(Pair(label, value))
                            p.getAttributeValue(null, "when")?.let { w -> curData?.itemWhen?.put(value, w) }
                        }
                        n == "bool" && !inLayout -> {
                            val name = p.getAttributeValue(null, "name")
                            val value = p.getAttributeValue(null, "value")
                            if (name != null && value != null) bools[name] = value
                        }
                        n == "tile" && !inLayout -> {
                            val menu = p.getAttributeValue(null, "menu")
                            if (menu != null) {
                                tiles.add(
                                    Tile(
                                        menu,
                                        p.getAttributeValue(null, "label") ?: menu,
                                        p.getAttributeValue(null, "icon") ?: "dot",
                                        p.getAttributeValue(null, "status"),
                                        p.getAttributeValue(null, "tpl") == "1",
                                        p.getAttributeValue(null, "when")?.takeIf { it.isNotBlank() },
                                    ),
                                )
                            }
                        }
                        n == "layout" -> inLayout = true
                        inLayout && (n == "image" || n == "text") -> {
                            cur = Element(n, attrsOf(p), elements.size)
                            curDepth = p.depth
                        }
                    }
                } else if (event == XPull.END_TAG) {
                    val c = cur
                    if (c != null && p.depth == curDepth && p.name == c.kind) {
                        elements.add(c)
                        cur = null
                    } else if (c == null && p.name == "layout") {
                        inLayout = false
                    } else if (c == null && p.name == "data") {
                        curData = null
                    } else if (c == null && (p.name == "spread" || p.name == "flip")) {
                        inSpread = false
                        val label = if (spreadFlip != null) spreadLabel.ifBlank { "Front" } else spreadLabel
                        spreads.add(Spread(spreadWhen, spreadShared, label, spreadCards, flip = spreadFlip).also {
                            it.modes = spreadModes
                            it.animate = spreadAnimate
                            it.time = spreadTime
                            if (spreadButton.isNotEmpty()) it.button = spreadButton
                        })
                    } else if (c == null && p.name == "styleinfo") {
                        inStyleInfo = false
                    }
                }
                event = p.next()
            }
        } catch (e: XmlError) {
            throw ParseError(e.message ?: "XML error", p.lineNumber, p.columnNumber)
        }
        try {
            val start = xml.indexOf("<layout")
            if (start >= 0) {
                val labels = ArrayList<String?>()
                var last: String? = null
                var depth = 0
                // Only top-level <image>/<text> tags are elements; a <text> inside a <text> element is its content tag.
                for (m in Regex("<!--([\\s\\S]*?)-->|<(/?)([A-Za-z][A-Za-z0-9]*)[^>]*?(/?)>").findAll(xml, start)) {
                    val com = m.groups[1]?.value
                    val closing = m.groups[2]?.value == "/"
                    val tag = m.groups[3]?.value
                    val selfClosed = m.groups[4]?.value == "/"
                    if (com != null) {
                        last = com.replace(Regex("\\s+"), " ").trim().ifBlank { null }
                    } else if (tag == "image" || tag == "text") {
                        if (closing) {
                            depth--
                        } else {
                            if (depth == 0) {
                                labels.add(last)
                                last = null
                            }
                            if (!selfClosed) depth++
                        }
                    } else {
                        last = null
                    }
                }
                for ((i, e) in elements.withIndex()) e.label = labels.getOrNull(i)
            }
        } catch (e: Exception) {
        }
        // <textmenu>id</textmenu> on a text element builds its settings and menu (after labels: the menu title uses it).
        // Fit presets are written for a card 421 wide.
        TextMenu.expand(datas, elements, if (width > 0f) width / 421f else 1f)
        return Layout(width, height, datas, bools, elements, styleInfo, tiles).also {
            it.legacyWidth = legacy
            it.spreads = spreads
        }
    }

    private fun attrsOf(p: XPull): MutableMap<String, String> {
        val m = HashMap<String, String>()
        for (i in 0 until p.attributeCount.coerceAtLeast(0)) m[p.getAttributeName(i)] = p.getAttributeValue(i)
        return m
    }

    private fun child(e: Element, p: XPull) {
        val whenExpr = p.getAttributeValue(null, "when")
        when (val n = p.name) {
            "size" -> e.sizes.add(
                Cond(
                    whenExpr,
                    Rect4(
                        p.getAttributeValue(null, "left")?.toFloatOrNull() ?: 0f,
                        p.getAttributeValue(null, "top")?.toFloatOrNull() ?: 0f,
                        p.getAttributeValue(null, "width")?.toFloatOrNull() ?: 0f,
                        p.getAttributeValue(null, "height")?.toFloatOrNull() ?: 0f,
                    ),
                ),
            )
            "font" -> e.fonts.add(
                Cond(
                    whenExpr,
                    FontSpec(
                        p.getAttributeValue(null, "name") ?: "",
                        p.getAttributeValue(null, "style") ?: "",
                        p.getAttributeValue(null, "size")?.toFloatOrNull() ?: 12f,
                    ),
                ),
            )
            "src" -> e.srcs.add(Cond(whenExpr, p.nextText().trim()))
            "color" -> e.colors.add(Cond(whenExpr, p.nextText().trim()))
            "align" -> e.aligns.add(Cond(whenExpr, p.nextText().trim()))
            "index" -> e.indexes.add(Cond(whenExpr, p.nextText().trim()))
            "visible" -> e.visible = p.nextText().trim()
            "text" -> {
                val t = p.nextText()
                if (whenExpr == null) e.text = t else e.conds.getOrPut("text") { ArrayList() }.add(Cond(whenExpr, t))
            }
            "click", "background", "opacity", "singleline", "line-space-scale", "keepWord", "scaleType", "crop" ->
                e.conds.getOrPut(n) { ArrayList() }.add(Cond(whenExpr, p.nextText().trim()))
            // Image blend list, clipping to another part, tint, and a text's Layer Effects; a child without `when` also stays
            // in options, as before.
            "blend", "clipto", "tint", "namestyle" -> {
                val v = p.nextText().trim()
                e.conds.getOrPut(n) { ArrayList() }.add(Cond(whenExpr, v))
                if (whenExpr == null && n !in e.options) e.options[n] = v
            }
            "layerstyle" -> {
                val style = layerStyle(p)
                if (whenExpr == null) e.layerStyle = style else e.conds.getOrPut("layerstyle") { ArrayList() }.add(Cond(whenExpr, style))
            }
            else -> if (p.isEmptyElementTag.not()) e.options[n] = p.nextText().trim()
        }
    }

    /** Reads `<layerstyle>` and its effect tags, leaving [p] on its end tag, and returns the style as `<namestyle>` text. */
    private fun layerStyle(p: XPull): String {
        val light = p.getAttributeValue(null, "light")
        val depth = p.depth
        val effects = ArrayList<Pair<String, Map<String, String>>>()
        var ev = p.next()
        while (ev != XPull.END_DOCUMENT && !(ev == XPull.END_TAG && p.depth == depth)) {
            if (ev == XPull.START_TAG && p.depth == depth + 1) effects.add(p.name to attrsOf(p))
            ev = p.next()
        }
        return LayerStyleXml.toStyle(effects, light)
    }
}
