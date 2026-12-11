package com.kyriedevles.turtleboxgx.web

/**
 * Layer Effects (name styles), like Photoshop's Layer Style and the Android app's style editor: Auto, a preset, or
 * custom effects (colour, font, outline, shadows, glows, gradient, overlay, satin, pattern, emboss). The card shows
 * every change at once.
 */
object Effects {
    const val PATTERN_DIR = "patterns/"
    private const val USER_KEY = "namepresets_user"
    private const val MAX_COPIES = 5

    private class Sec(val name: String, val onKey: String?)
    private val sections = listOf(
        Sec("Color", null), Sec("Font", null), Sec("Outline", "outline"), Sec("Shadow", "shadow"), Sec("Glow", "glow"),
        Sec("Inner Shadow", "ishadow"), Sec("Inner Glow", "iglow"), Sec("Gradient", "grad"), Sec("Colour Overlay", "coverlay"),
        Sec("Satin", "satin"), Sec("Pattern", null), Sec("Emboss", "emboss"),
    )

    private var openSec = "Color"
    private val copySel = HashMap<String, Int>()

    private fun userPresets(): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in (App.state.values[USER_KEY] ?: "").split('\n')) {
            val i = line.indexOf('\t')
            if (i > 0) m[line.substring(0, i)] = line.substring(i + 1)
        }
        return m
    }

    private fun saveUserPresets(m: Map<String, String>) {
        App.state.values[USER_KEY] = m.entries.joinToString("\n") { it.key + "\t" + it.value }
    }

    private fun presetValues(name: String): Map<String, String> {
        userPresets()[name]?.let { return NameStyle.kv(it) }
        return App.layout?.datas?.get("namepresets")?.items?.firstOrNull { it.first == name }?.let { NameStyle.kv(it.second) } ?: emptyMap()
    }

    fun open(key: String, back: () -> Unit) {
        val l = App.layout ?: return
        val values = App.state.values
        val before = values[key]
        val beforeUser = values[USER_KEY]
        var st = NameStyle.parse(values[key] ?: l.datas[key]?.default ?: "auto")
        Menu.selHook = null
        App.afterRender = null
        val p = App.panel
        clear(p)
        p.classList.add("open")
        p.appendChild(h("div", "panel-bar"))
        val head = h("div", "panel-head")
        head.appendChild(btn("‹", "sq back") { back() })
        head.appendChild(h("h1", "panel-title", "LAYER EFFECTS"))
        val plate = h("div", "plate")
        plate.appendChild(btn("CANCEL", "plate-btn") {
            if (before == null) values.remove(key) else values[key] = before
            if (beforeUser == null) values.remove(USER_KEY) else values[USER_KEY] = beforeUser
            App.changed()
            back()
        })
        plate.appendChild(h("span", "plate-sep"))
        plate.appendChild(btn("DONE", "plate-btn hot") { App.changed(); back() })
        head.appendChild(plate)
        p.appendChild(head)
        val scroll = h("div", "panel-scroll")
        p.appendChild(scroll)

        fun commit() { values[key] = st.serialize(); App.changed() }
        lateinit var rebuild: () -> Unit
        fun setV(k: String, v: String?) { if (v == null) st.v.remove(k) else st.v[k] = v; commit() }
        fun num(k: String, def: Float) = st.v[k]?.toFloatOrNull() ?: def

        fun slider(into: dynamic, name: String, k: String, lo: Float, hi: Float, def: Float, int: Boolean = false) {
            val r = Menu.sliderRow(name, lo, hi, if (int) 1f else 0.1f, num(k, def).coerceIn(lo, hi), def, { v -> setV(k, if (int) kotlin.math.round(v).toInt().toString() else fmtNum(v)) })
            into.appendChild(r.el)
        }
        fun color(into: dynamic, title: String?, k: String, def: String) {
            if (title != null) into.appendChild(h("div", "lbl", title))
            into.appendChild(Menu.colorRow(st.v[k] ?: def, allowNone = false) { hex -> setV(k, hex ?: def) })
        }
        fun choice(into: dynamic, title: String?, k: String, opts: List<Pair<String, String>>, def: String) {
            if (title != null) into.appendChild(h("div", "lbl", title))
            val seg = h("div", "seg")
            val now = st.v[k] ?: def
            for ((label, v) in opts) seg.appendChild(btn(label, if (v == now) "seg-btn on" else "seg-btn") { setV(k, v); rebuild() })
            into.appendChild(seg)
        }
        fun pad(into: dynamic, range: Int, kx: String, ky: String) {
            slider(into, "X", kx, -range.toFloat(), range.toFloat(), 0f)
            slider(into, "Y", ky, -range.toFloat(), range.toFloat(), 0f)
        }
        fun copyBar(into: dynamic, countKey: String, keys: List<String>): String {
            val n = (st.v[countKey]?.toIntOrNull() ?: 1).coerceIn(1, MAX_COPIES)
            val sel = (copySel[countKey] ?: 0).coerceIn(0, n - 1)
            copySel[countKey] = sel
            fun sfx(i: Int) = if (i == 0) "" else (i + 1).toString()
            fun move(a: Int, b: Int) {
                for (k in keys) {
                    val va = st.v[k + sfx(a)]; val vb = st.v[k + sfx(b)]
                    if (vb == null) st.v.remove(k + sfx(a)) else st.v[k + sfx(a)] = vb
                    if (va == null) st.v.remove(k + sfx(b)) else st.v[k + sfx(b)] = va
                }
            }
            into.appendChild(h("div", "lbl", "Copies · the first is drawn on top"))
            val seg = h("div", "seg")
            for (i in 0 until n) seg.appendChild(btn("${i + 1}", if (i == sel) "seg-btn on" else "seg-btn") { copySel[countKey] = i; rebuild() })
            if (n < MAX_COPIES) seg.appendChild(btn("+ Add", "seg-btn") {
                for (k in keys) st.v[k + sfx(sel)]?.let { st.v[k + sfx(n)] = it }
                st.v[countKey] = (n + 1).toString()
                copySel[countKey] = n
                commit(); rebuild()
            })
            into.appendChild(seg)
            if (n > 1) {
                val tools = h("div", "seg")
                tools.appendChild(btn("Move up", "seg-btn") { if (sel > 0) { move(sel, sel - 1); copySel[countKey] = sel - 1; commit(); rebuild() } })
                tools.appendChild(btn("Move down", "seg-btn") { if (sel < n - 1) { move(sel, sel + 1); copySel[countKey] = sel + 1; commit(); rebuild() } })
                tools.appendChild(btn("Remove", "seg-btn") {
                    for (i in sel until n - 1) move(i, i + 1)
                    for (k in keys) st.v.remove(k + sfx(n - 1))
                    st.v[countKey] = (n - 1).toString()
                    copySel[countKey] = minOf(sel, n - 2)
                    commit(); rebuild()
                })
                into.appendChild(tools)
            }
            return sfx(sel)
        }
        fun tileList(into: dynamic, items: List<Pair<String, String>>, current: String, pick: (String) -> Unit) {
            val list = h("div", "fx-tiles")
            for ((label, v) in items) list.appendChild(btn(label, if (v == current) "fx-tile on" else "fx-tile") { pick(v); rebuild() })
            into.appendChild(list)
        }
        fun gradient(into: dynamic) {
            class Stop(var pos: Float, var color: String)
            val stops = ArrayList<Stop>()
            for (part in (st.v["gstops"] ?: "").split(',')) {
                val q = part.split('|')
                if (q.size == 2) stops.add(Stop(q[0].trim().toFloatOrNull()?.coerceIn(0f, 1f) ?: continue, q[1].trim()))
            }
            if (stops.size < 2) { stops.clear(); stops.add(Stop(0f, st.v["fill"] ?: "#000000")); stops.add(Stop(1f, "#ffffff")) }
            fun save() { st.v["gstops"] = stops.sortedBy { it.pos }.joinToString(",") { fmtNum3(it.pos) + "|" + it.color }; commit() }
            if (st.v["gstops"] == null) save()
            val bar = h("div", "grad-bar")
            fun paintBar() { bar.style.background = "linear-gradient(90deg," + stops.sortedBy { it.pos }.joinToString(",") { "${cssColor(it.color)} ${it.pos * 100}%" } + ")" }
            paintBar()
            into.appendChild(h("div", "lbl", "Colour stops"))
            into.appendChild(bar)
            for ((i, s) in stops.sortedBy { it.pos }.withIndex()) {
                val row = h("div", "stop-row")
                row.appendChild(Menu.colorRow(s.color, allowNone = false) { hex -> if (hex != null) { s.color = hex; paintBar(); save() } })
                val posIn = h("input", "num")
                posIn.value = fmtNum(s.pos * 100f)
                posIn.title = "Position %"
                on(posIn, "change") { (posIn.value as String).toFloatOrNull()?.let { v -> s.pos = (v / 100f).coerceIn(0f, 1f); paintBar(); save() } }
                row.appendChild(posIn)
                row.appendChild(h("span", "muted small", "%"))
                if (stops.size > 2) row.appendChild(btn("✕", "sq") { stops.remove(s); save(); rebuild() })
                into.appendChild(row)
                if (i > 20) break
            }
            into.appendChild(btn("+ Add stop", "hot-btn") {
                val sorted = stops.sortedBy { it.pos }
                var gap = 0; var best = -1f
                for (k in 0 until sorted.size - 1) { val g = sorted[k + 1].pos - sorted[k].pos; if (g > best) { best = g; gap = k } }
                stops.add(Stop((sorted[gap].pos + sorted[gap + 1].pos) / 2f, sorted[gap].color))
                save(); rebuild()
            })
            slider(into, "Angle", "gangle", 0f, 359f, 0f, true)
        }

        fun sectionBody(sec: String, into: dynamic) {
            when (sec) {
                "Color" -> color(into, "Fill colour", "fill", "#000000")
                "Shadow" -> {
                    val sf = copyBar(into, "shcount", listOf("shx", "shy", "shblur", "shcolor", "shspread", "shopacity"))
                    pad(into, 15, "shx$sf", "shy$sf")
                    slider(into, "Blur", "shblur$sf", 0f, 20f, 0f)
                    slider(into, "Spread", "shspread$sf", 0f, 10f, 0f)
                    slider(into, "Opacity %", "shopacity$sf", 0f, 100f, 100f, true)
                    color(into, "Shadow colour", "shcolor$sf", "#000000")
                }
                "Inner Shadow" -> {
                    val sf = copyBar(into, "iscount", listOf("isx", "isy", "isblur", "iscolor", "isopacity"))
                    pad(into, 10, "isx$sf", "isy$sf")
                    slider(into, "Blur", "isblur$sf", 0f, 20f, 4f)
                    slider(into, "Opacity %", "isopacity$sf", 0f, 100f, 75f, true)
                    color(into, "Shadow colour", "iscolor$sf", "#000000")
                }
                "Inner Glow" -> {
                    slider(into, "Size", "igblur", 0f, 30f, 6f)
                    slider(into, "Opacity %", "igopacity", 0f, 100f, 75f, true)
                    color(into, "Glow colour", "igcolor", "#ffffff")
                }
                "Outline" -> {
                    val sf = copyBar(into, "olcount", listOf("olw", "olx", "oly", "olcolor", "olpos", "olopacity"))
                    choice(into, "Stroke position", "olpos$sf", listOf("Outside" to "out", "Inside" to "in", "Centre" to "center"), "out")
                    pad(into, 10, "olx$sf", "oly$sf")
                    slider(into, "Thickness", "olw$sf", 0f, 30f, 0f)
                    slider(into, "Opacity %", "olopacity$sf", 0f, 100f, 100f, true)
                    color(into, "Outline colour", "olcolor$sf", "#000000")
                }
                "Gradient" -> {
                    gradient(into)
                    choice(into, "Style", "gstyle", listOf("Linear" to "linear", "Radial" to "radial"), "linear")
                    slider(into, "Opacity %", "gopacity", 0f, 100f, 100f, true)
                }
                "Colour Overlay" -> {
                    slider(into, "Opacity %", "coopacity", 0f, 100f, 100f, true)
                    color(into, "Overlay colour", "cocolor", "#ff0000")
                }
                "Satin" -> {
                    slider(into, "Angle", "satangle", 0f, 359f, 19f, true)
                    slider(into, "Distance", "satdist", 0f, 50f, 11f)
                    slider(into, "Size", "satsize", 0f, 50f, 14f)
                    slider(into, "Opacity %", "satopacity", 0f, 100f, 50f, true)
                    choice(into, "Invert", "satinvert", listOf("Off" to "0", "On" to "1"), "0")
                    color(into, "Satin colour", "satcolor", "#000000")
                }
                "Pattern" -> {
                    val named = l.datas["namepatterns"]?.items ?: emptyList()
                    val items = ArrayList<Pair<String, String>>()
                    items.add("None" to "")
                    for (it in named) items.add(it.first to it.first)
                    for (f in App.state.files.keys.filter { it.startsWith(PATTERN_DIR, true) }.sorted()) items.add(f.substringAfterLast('/').substringBeforeLast('.') + " (imported)" to f)
                    into.appendChild(btn("+  Import pattern…", "hot-btn") { Pick.pattern { f -> if (f != null) { setV("pattern", f); rebuild() } } })
                    tileList(into, items, st.v["pattern"] ?: "") { v -> setV("pattern", v.ifEmpty { null }) }
                    if (!st.v["pattern"].isNullOrEmpty()) {
                        choice(into, "Fit", "pfit", listOf("Stretch" to "stretch", "Tile" to "tile"), "stretch")
                        slider(into, "Scale %", "pscale", 10f, 400f, 100f, true)
                        slider(into, "Angle", "pangle", 0f, 359f, 0f, true)
                        slider(into, "Offset X", "pox", -300f, 300f, 0f)
                        slider(into, "Offset Y", "poy", -300f, 300f, 0f)
                        into.appendChild(btn("Snap to Origin", "hot-btn") { st.v.remove("pox"); st.v.remove("poy"); commit(); rebuild() })
                    }
                }
                "Font" -> {
                    val named = l.datas["namefonts"]?.items ?: emptyList()
                    val all = Fonts.items()
                    val items = ArrayList<Pair<String, String>>()
                    items.add("Auto" to "")
                    for ((i, it) in all.withIndex()) items.add(it.first to if (i < named.size) it.first else it.second)
                    into.appendChild(btn("+  Import font…", "hot-btn") {
                        Ui.pickFiles(".ttf,.otf") { fs -> Pick.storeFont(fs[0]).then { f -> if (f != null) { setV("font", f); rebuild() } } }
                    })
                    tileList(into, items, st.v["font"] ?: "") { v -> setV("font", v.ifEmpty { null }) }
                }
                "Glow" -> {
                    slider(into, "Size", "glblur", 0f, 30f, 8f)
                    slider(into, "Spread", "glspread", 0f, 10f, 0f)
                    slider(into, "Opacity %", "glopacity", 0f, 100f, 100f, true)
                    color(into, "Glow colour", "glcolor", "#ffffff")
                }
                "Emboss" -> {
                    into.appendChild(h("p", "muted small", "Emboss overrides some text features. Change the colour in the Color row."))
                    slider(into, "Thickness", "ethick", 0f, 10f, 0f)
                    slider(into, "Pitch", "epitch", 0f, 90f, 90f, true)
                    slider(into, "Light direction (yaw)", "eyaw", 0f, 359f, 90f, true)
                }
            }
        }

        fun used(s: Sec): Boolean = when (s.name) {
            "Pattern" -> !st.v["pattern"].isNullOrEmpty()
            "Font" -> !st.v["font"].isNullOrEmpty()
            "Color" -> !st.v["fill"].isNullOrEmpty()
            else -> st.v[s.onKey] == "1"
        }

        rebuild = {
            clear(scroll)
            val mode = h("div", "seg")
            for ((label, m) in listOf("Auto" to "auto", "Preset" to "predefined", "Custom" to "custom")) {
                mode.appendChild(btn(label.uppercase(), if (st.mode == m) "seg-btn on" else "seg-btn") {
                    if (st.mode != m) {
                        val old = st
                        st = NameStyle(m)
                        if (m == "custom") st.v = LinkedHashMap(if (old.mode == "predefined") presetValues(old.preset) else old.v)
                        if (m == "predefined") st.preset = l.datas["namepresets"]?.items?.firstOrNull()?.first ?: ""
                        commit(); rebuild()
                    }
                })
            }
            scroll.appendChild(mode)
            when (st.mode) {
                "auto" -> scroll.appendChild(h("p", "muted", "The layout's own style for this card."))
                "predefined" -> {
                    val mine = userPresets()
                    val items = ArrayList<Pair<String, String>>()
                    for (it in l.datas["namepresets"]?.items ?: emptyList()) items.add(it.first to it.first)
                    for (k in mine.keys) items.add("$k (yours)" to k)
                    tileList(scroll, items, st.preset) { v -> st.preset = v; commit() }
                    if (mine.containsKey(st.preset)) scroll.appendChild(btn("Delete “${st.preset}”", "hot-btn") {
                        val m = userPresets(); m.remove(st.preset); saveUserPresets(m)
                        st.preset = l.datas["namepresets"]?.items?.firstOrNull()?.first ?: ""
                        commit(); rebuild()
                    })
                }
                else -> {
                    for (s in sections) {
                        val card = h("div", "section")
                        val row = h("div", "section-head-row")
                        if (s.onKey != null) {
                            val t = h("button", if (st.v[s.onKey] == "1") "skew-toggle on" else "skew-toggle")
                            t.type = "button"
                            on(t, "click") { ev -> ev.stopPropagation(); setV(s.onKey, if (st.v[s.onKey] == "1") null else "1"); rebuild() }
                            row.appendChild(t)
                        }
                        val n = st.v[when (s.name) { "Shadow" -> "shcount"; "Outline" -> "olcount"; "Inner Shadow" -> "iscount"; else -> "-" }]?.toIntOrNull() ?: 1
                        val headB = btn((if (openSec == s.name) "▾   " else "▸   ") + s.name.uppercase() + (if (n > 1) "  ×$n" else "") + if (used(s)) "   ●" else "", "section-head") {
                            openSec = if (openSec == s.name) "" else s.name
                            rebuild()
                        }
                        row.appendChild(headB)
                        card.appendChild(row)
                        if (openSec == s.name) {
                            val body = h("div", "section-body")
                            sectionBody(s.name, body)
                            card.appendChild(body)
                        }
                        scroll.appendChild(card)
                    }
                    scroll.appendChild(btn("SAVE PRESET", "hot-btn") {
                        Ui.ask("Save preset", "A name for this style. It is kept in this card.", "") { name ->
                            val nm = name.trim().replace('\t', ' ').replace('\n', ' ')
                            if (nm.isNotEmpty()) { val m = userPresets(); m[nm] = st.serialize().substringAfter('|'); saveUserPresets(m); Ui.toast("Saved preset “$nm”.") }
                        }
                    })
                }
            }
        }
        rebuild()
    }

    private fun fmtNum3(v: Float): String { val r = kotlin.math.round(v * 1000f) / 1000f; return r.toString() }
}
