package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Ctx
import com.kyriedevles.turtleboxgx.DataDef
import com.kyriedevles.turtleboxgx.Expr
import com.kyriedevles.turtleboxgx.Layout
import com.kyriedevles.turtleboxgx.text.TagEdit
import com.kyriedevles.turtleboxgx.text.parseHexColor

/**
 * The edit panel for a tapped element or tile, built from the layout's own `<data>` entries, like the Android app's
 * Editor: sections, choices, sliders, colours, text with Photoshop-style character tools, fit status, text boxes.
 * Changes show on the card at once; Cancel puts the old values back.
 */
object Menu {
    var current: String? = null
    /** Called on every selection change in the page (the text field's highlight). */
    var selHook: (() -> Unit)? = null
    private val openSections = HashSet<String>()
    private var restores = ArrayList<() -> Unit>()
    private var tracked = HashSet<String>()
    private val alignKinds = setOf("ragleft", "hcenter", "right", "left", "justcenter", "justright", "justall")

    private val layout: Layout get() = App.layout!!
    private val values get() = App.state.values

    private fun find(name: String): DataDef? =
        layout.datas[name] ?: layout.datas.values.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun cur(name: String): String = values[name] ?: Ctx(layout, values).value(name)

    private fun entryShown(d: DataDef, value: String): Boolean {
        val w = d.itemWhen[value] ?: return true
        return try { Expr.eval(w, Ctx(layout, values)) } catch (e: Throwable) { true }
    }

    private val builtInSwitch = mapOf("extgroup" to "extended", "overgroup" to "overframe")
    private fun switchOf(g: DataDef): String? = (g.switch ?: g.masterSwitch ?: builtInSwitch[g.name])?.takeIf { find(it)?.offOn() != null }

    fun fmt(v: Float): String = fmtNum(v)

    /** Nothing open: a short note. */
    fun idle() {
        current = null
        selHook = null
        Layers.panelClosed()
        App.setHighlight(null, 0, 0)
        App.afterRender = null
        val p = App.panel
        clear(p)
        p.classList.remove("open")
        App.applyZoom()
        p.appendChild(h("div", "panel-bar"))
        val e = h("div", "panel-empty")
        e.appendChild(h("h1", "panel-title", "EDIT"))
        e.appendChild(h("p", "muted", "Click a part of the card, or a button on the left, to edit it."))
        p.appendChild(e)
        App.refreshTiles()
    }

    /** Closes the menu, keeping its changes. */
    fun close() {
        if (current != null) done()
    }

    private fun done() {
        restores = ArrayList()
        tracked = HashSet()
        idle()
        App.changed()
    }

    private fun cancel() {
        for (r in restores.reversed()) r()
        restores = ArrayList()
        tracked = HashSet()
        idle()
        App.changed()
    }

    private fun track(name: String) {
        if (!tracked.add(name)) return
        val old = values[name]
        restores.add { if (old == null) values.remove(name) else values[name] = old }
    }

    /** Remembers the card's files too (Cancel puts deleted fonts back). */
    fun trackFiles() {
        val before = LinkedHashMap(App.state.files)
        restores.add { App.state.files.clear(); App.state.files.putAll(before) }
    }

    private var liveTimer = 0
    private var dimRules = ArrayList<() -> Unit>()

    /** Thumbnails beside "Choose image…" rows, by data name. */
    private val thumbs = HashMap<String, dynamic>()

    /** The ✕ beside each "Choose image…" row, shown while the card holds its own picture for that row. */
    private val clears = HashMap<String, dynamic>()

    /** The text fields of the open menu by setting name, so a preset can fill one in. */
    private val editTexts = HashMap<String, dynamic>()

    /** Removes a row's saved picture from the card (its own file only) and empties the slot. */
    private fun clearPicture(name: String) {
        val path = App.state.values[name]?.takeIf { it.isNotBlank() } ?: return
        trackFiles()
        track(name)
        // Only the card's own copy goes; another row pointing at the same file keeps it.
        if (App.state.values.none { (k, v) -> k != name && v == path }) App.state.files.remove(path)
        // Back to the layout's default (usually empty).
        App.state.values[name] = layout.datas[name]?.default ?: ""
        refreshThumb(name)
        live()
    }

    /** Redraws the thumbnail of image row [key] from the card's saved picture (blank when none). */
    fun refreshThumb(key: String) {
        val th: dynamic = thumbs[key] ?: return
        val own = App.state.values[key]?.takeIf { it.isNotBlank() }?.let { App.state.files[it] != null } == true
        val cx: dynamic = clears[key]
        if (cx != null) cx.style.display = if (own) "" else "none"
        val size = 48
        th.width = size * 2
        th.height = size * 2
        th.style.width = "${size}px"
        th.style.height = "${size}px"
        val g = th.getContext("2d")
        g.clearRect(0, 0, size * 2, size * 2)
        val file = App.state.values[key] ?: return
        if (file.isBlank() || App.state.files[file] == null) return
        val bmp: dynamic = App.assets?.image(file) ?: return
        val bw = (bmp.width as Number).toDouble()
        val bh = (bmp.height as Number).toDouble()
        if (bw <= 0.0 || bh <= 0.0) return
        val k = minOf(size * 2 / bw, size * 2 / bh)
        g.imageSmoothingQuality = "high"
        g.drawImage(bmp, (size * 2 - bw * k) / 2, (size * 2 - bh * k) / 2, bw * k, bh * k)
    }

    private fun live() {
        window.clearTimeout(liveTimer)
        liveTimer = later(60) { dimRules.forEach { it() }; App.changed() }
    }

    private fun setVal(n: String, x: String) { if ((values[n] ?: "") != x) { track(n); values[n] = x } }

    /** Artwork: Extended and Overframe are exclusive, and Art Type goes to Normal while either is on. */
    private fun exclusive(name: String, v: String) {
        when {
            name == "extended" && v == "on" -> { setVal("overframe", ""); setVal("image_type", "") }
            name == "overframe" && v == "on" -> { setVal("extended", ""); setVal("image_type", "") }
            name == "image_type" && v != "" -> { setVal("extended", ""); setVal("overframe", "") }
        }
        val all = ImageLayers.read(values)
        val ov = all.firstOrNull { it.id == "overframe" }
        if (ov != null && ov.vis != (values["overframe"] == "on")) {
            track(ImageLayers.KEY)
            ov.vis = values["overframe"] == "on"
            ImageLayers.write(values, all)
        }
    }

    // ---- Fit steps (auto / manual) ----

    private fun groupFor(name: String): FitGroup? = App.fitGroups.firstOrNull { name in it.names() }
    private fun sizeSet(g: FitGroup): Boolean = (g.size?.let { cur(it).trim().toFloatOrNull() } ?: 0f) > 0f
    private fun autoOf(name: String): FitGroup? = groupFor(name)?.takeIf { it.auto && !sizeSet(it) }

    private fun freeze(g: FitGroup, name: String, v: Float) {
        for (n in g.names()) {
            track(n)
            values[n] = if (n == name) fmt(v) else g.values[n]?.let { fmt(it) } ?: cur(n)
        }
    }

    private fun backToAuto(sizeName: String) {
        val g = groupFor(sizeName) ?: return
        for (n in g.names()) { track(n); values[n] = find(n)?.default ?: "" }
        live()
    }

    // ---- Sliders ----

    private fun boxFontSize(name: String): Float {
        if (TextLayers.ownerOf(name) != null) return TextLayers.DEFAULT_SIZE * layout.unit
        val ref = Regex("^\\s*\\{\\{\\s*" + Regex.escape(name) + "\\s*\\}\\}\\s*$")
        return layout.elements.firstOrNull { e -> e.options["sizepx"]?.let { ref.matches(it) } == true }?.fonts?.firstOrNull()?.value?.size ?: (20f * layout.unit)
    }

    private fun baseSliderRange(name: String): Pair<Int, Int>? {
        val n = name.lowercase()
        // Ranges in card px were set for a 421-wide card.
        fun u(v: Int) = kotlin.math.round(v * layout.unit).toInt()
        return when {
            n.startsWith("extopacity") || n.startsWith("overopacity") -> 0 to 100
            n.startsWith("condense") -> 30 to 100
            n.startsWith("maxsize") -> 50 to 120
            n.startsWith("minsize") -> 0 to 100
            n.startsWith("fontscale") -> 0 to 200
            n.startsWith("tracking") -> -1000 to 1000
            n.startsWith("leadingpx") -> 0 to u(100)
            n.startsWith("leading") -> 50 to 200
            n.startsWith("hscale") || n.startsWith("vscale") -> 30 to 200
            n.startsWith("baseline") -> -u(50) to u(50)
            n.startsWith("wordspace") -> 0 to 300
            n.startsWith("weight") -> 0 to 100
            n.startsWith("justifylast") || n.startsWith("justifyflow") -> 0 to 100
            n.startsWith("sizepx") -> 0 to maxOf(u(40), kotlin.math.ceil(boxFontSize(name) * 2.0).toInt())
            n.startsWith("indentfirst") -> -u(50) to u(100)
            n.startsWith("indentleft") || n.startsWith("indentright") -> 0 to u(100)
            n.startsWith("spacebefore") || n.startsWith("spaceafter") -> 0 to u(50)
            n.startsWith("materials") && n != "materials" -> 50 to 150
            else -> null
        }
    }

    fun sliderRange(name: String): Pair<Int, Int>? {
        val r = baseSliderRange(name) ?: return null
        val c = (values[name] ?: layout.datas[name]?.default)?.trim()?.toFloatOrNull() ?: return r
        return minOf(r.first, kotlin.math.floor(c.toDouble()).toInt()) to maxOf(r.second, kotlin.math.ceil(c.toDouble()).toInt())
    }

    /** A slider row: name, typed value, reset, slider. show(value, auto, note) sets it without reporting. */
    class SliderRow(val el: dynamic, val show: (Float?, Boolean, String?) -> Unit, val reset: () -> Unit)

    fun sliderRow(label: String, lo: Float, hi: Float, step: Float, start: Float, def: Float?, onValue: (Float) -> Unit, onReset: (() -> Boolean)? = null): SliderRow {
        val box = h("div", "slider-row")
        val head = h("div", "slider-head")
        val name = h("label", "lbl", label)
        head.appendChild(name)
        val num = h("input", "num")
        num.type = "text"
        num.inputMode = "decimal"
        num.value = fmtNum(start)
        head.appendChild(num)
        var autoNow = false
        val range = h("input", "range")
        val reset = btn("↺", "sq reset") {
            if (onReset?.invoke() == true) return@btn
            if (!autoNow) { val d = def ?: 100f; num.value = fmtNum(d); range.value = d; onValue(d) }
        }
        reset.title = "Reset this option"
        head.appendChild(reset)
        box.appendChild(head)
        range.type = "range"
        range.min = lo; range.max = hi; range.step = step
        range.value = start
        box.appendChild(range)
        on(range, "input") {
            val v = (range.value as String).toFloat()
            num.value = fmtNum(v)
            onValue(v)
        }
        on(num, "input") {
            val v = (num.value as String).trim().toFloatOrNull() ?: return@on
            range.value = v
            onValue(v)
        }
        on(num, "focus") { num.select() }
        val base = label
        val show: (Float?, Boolean, String?) -> Unit = { v, auto, note ->
            autoNow = auto
            if (auto || document.activeElement !== num) {
                num.value = v?.let { fmtNum(it) } ?: ""
                if (v != null) range.value = v
            }
            if (auto) box.classList.add("auto") else box.classList.remove("auto")
            name.textContent = when {
                note != null -> "$base  $note"
                auto -> "$base  · auto"
                else -> base
            }
        }
        return SliderRow(box, show) { val d = def ?: 100f; num.value = fmtNum(d); range.value = d; onValue(d) }
    }

    // ---- Opening ----

    /** Opens the menu for [click] (a data name). */
    fun open(click: String) {
        if (App.layout == null) return
        val d = find(click) ?: return
        if (current != null && current != click) done()
        if (!click.startsWith("layermenu_")) Layers.select(null)
        if (d.type == "image" || d.type == "fontfile") { Pick.forField(d.name); return }
        current = click
        selHook = null
        restores = ArrayList()
        tracked = HashSet()
        dimRules = ArrayList()
        App.refreshTiles()
        if (d.type == "togglegrid") return toggleGrid(d)
        buildMenu(click, d)
    }

    private fun shell(title: String): dynamic {
        val p = App.panel
        clear(p)
        p.classList.add("open")
        App.applyZoom()
        p.appendChild(h("div", "panel-bar"))
        val head = h("div", "panel-head")
        head.appendChild(h("h1", "panel-title", title.uppercase()))
        val plate = h("div", "plate")
        plate.appendChild(btn("CLOSE", "plate-btn") { cancel() })
        plate.appendChild(h("span", "plate-sep"))
        plate.appendChild(btn("SAVE", "plate-btn hot") { done() })
        head.appendChild(plate)
        p.appendChild(head)
        val scroll = h("div", "panel-scroll")
        p.appendChild(scroll)
        return scroll
    }

    private fun buildMenu(click: String, d: DataDef) {
        // Every entry is built; one whose <item> has a `when` shows and hides live as values change (below).
        val fields = if (d.type == "multi_select") d.items.mapNotNull { find(it.second) } else listOf(d)
        val entryKey = HashMap<String, String>()
        if (d.type == "multi_select") for ((_, v) in d.items) find(v)?.let { entryKey[it.name] = v }
        if (fields.isEmpty()) { idle(); return }
        val headings = HashMap<String, String>()
        val seenGroups = HashSet<String>()
        fun collectHeadings(g: DataDef) {
            if (!seenGroups.add(g.name)) return
            var pending: String? = null
            for ((nm, v) in g.items) {
                if (v.startsWith("#")) { pending = nm; continue }
                val f = find(v) ?: continue
                if (pending != null) { headings[f.name] = pending; pending = null }
                if (f.type == "multi_select") collectHeadings(f)
            }
        }
        if (d.type == "multi_select") collectHeadings(d)

        val box = shell(d.desc?.takeIf { it.isNotBlank() } ?: d.name)
        val autoRows = HashMap<String, SliderRow>()
        val fitRefreshers = ArrayList<() -> Unit>()

        // ---- Highlighted text: Characters then edits only the highlighted letters, as inline tags ----
        val probeName = fields.firstOrNull {
            it.items.isEmpty() && it.type != "image" && it.type != "fontfile" && it.type != "fontchoice" && it.type != "box" && it.type != "fitstatus" && sliderRange(it.name) == null &&
                (it.name.endsWith("text", ignoreCase = true) || it.name.startsWith("text_tl") ||
                    layout.elements.any { el -> el.options.containsKey("textmenu") && el.text.contains("{{${it.name}}}") })
        }?.name
        var textEt: dynamic = null
        var selA = 0
        var selB = 0
        fun selActive() = probeName != null && selB > selA
        class SelRow(val name: String, val tag: String, val row: SliderRow)
        val selRows = ArrayList<SelRow>()
        val selNames = HashSet<String>()
        val boxOnly = ArrayList<dynamic>()
        val selTools = ArrayList<dynamic>()
        class ChipState(val view: dynamic, val tag: String, val on: String?)
        val chipStates = ArrayList<ChipState>()
        val selRefreshers = ArrayList<() -> Unit>()
        val selStatus = h("span", "sel-status")
        fun rawText(): String = probeName?.let { cur(it) } ?: ""
        fun tagFor(name: String): String? {
            val n = name.lowercase()
            return when {
                n.startsWith("sizepx") -> "size"
                n.startsWith("tracking") -> "tracking"
                n.startsWith("leadingpx") -> "leading"
                n.startsWith("hscale") -> "scale"
                n.startsWith("vscale") -> "vscale"
                n.startsWith("baseline") -> "baseline"
                n.startsWith("weight") -> "fauxbold"
                n.startsWith("indentleft") -> "para.left"
                n.startsWith("indentright") -> "para.right"
                n.startsWith("indentfirst") -> "para.first"
                n.startsWith("spacebefore") -> "para.before"
                n.startsWith("spaceafter") -> "para.after"
                else -> null
            }
        }
        fun isBoxOnly(name: String): Boolean { val n = name.lowercase(); return n.startsWith("allcaps") || n.startsWith("italic") }
        fun boxValue(name: String) = cur(name).trim().toFloatOrNull()
        fun refreshFit() {
            for ((n, r) in autoRows) {
                if (selActive() && n in selNames) continue
                val g = autoOf(n)
                if (g != null) r.show(g.values[n] ?: 0f, true, null)
                else r.show(cur(n).trim().toFloatOrNull() ?: 0f, false, null)
            }
            fitRefreshers.forEach { it() }
        }
        fun refreshSel() {
            val raw = rawText()
            val active = selActive()
            // The highlighted letters are marked on the card too.
            App.setHighlight(if (active) probeName else null, selA, selB)
            for (sr in selRows) {
                if (!active) {
                    val g = autoOf(sr.name)
                    val differ = sr.tag.startsWith("para.") && TagEdit.valueOf(raw, 0, TagEdit.plain(raw).length, sr.tag).let { !(it is TagEdit.Value.Same && it.v == null) }
                    val note = if (differ) "· box (a paragraph has its own)" else null
                    if (g != null) sr.row.show(g.values[sr.name] ?: 0f, true, note) else sr.row.show(boxValue(sr.name) ?: 0f, false, note)
                    continue
                }
                when (val v = TagEdit.valueOf(raw, selA, selB, sr.tag)) {
                    is TagEdit.Value.Same -> {
                        val vv: String? = v.v
                        val own = vv?.removeSuffix("%")?.removeSuffix("px")?.trim()?.toFloatOrNull()
                        if (own != null) sr.row.show(own, false, if (vv?.endsWith("%") == true) "· selection (%)" else "· selection")
                        else sr.row.show(autoOf(sr.name)?.values?.get(sr.name) ?: boxValue(sr.name) ?: 0f, true, "· box")
                    }
                    else -> sr.row.show(null, false, "· mixed")
                }
            }
            for (v in boxOnly) { if (active) v.classList.add("dim") else v.classList.remove("dim") }
            for (t in selTools) t.disabled = !active
            selRefreshers.forEach { it() }
            for (cs in chipStates) {
                val v = if (active) TagEdit.valueOf(raw, selA, selB, cs.tag) else null
                val s = when (v) {
                    is TagEdit.Value.Same -> { val vv: String? = v.v; if (vv != null && (cs.on == null || vv.equals(cs.on, true))) 2 else 0 }
                    TagEdit.Value.Mixed -> 1
                    else -> 0
                }
                cs.view.classList.remove("on"); cs.view.classList.remove("part")
                if (s == 2) cs.view.classList.add("on") else if (s == 1) cs.view.classList.add("part")
            }
            val n = selB - selA
            selStatus.textContent = if (active) "Selection · $n character${if (n == 1) "" else "s"}" else "Whole box · select letters in the text to style them"
        }
        fun syncFieldSelection() {
            val et = textEt ?: return
            val raw = et.value as String
            val rr = TagEdit.rawRange(raw, selA, selB)
            et.setSelectionRange(rr.first.coerceIn(0, raw.length), (rr.last + 1).coerceIn(0, raw.length))
        }
        fun writeRaw(newRaw: String) {
            val pn = probeName ?: return
            track(pn)
            values[pn] = newRaw
            if (textEt != null) textEt.value = newRaw
            syncFieldSelection()
            live()
        }
        fun clearParaKey(tag: String) {
            val raw = rawText()
            val n = TagEdit.plain(raw).length
            val c = TagEdit.valueOf(raw, 0, n, tag)
            if (c is TagEdit.Value.Same && c.v == null) return
            writeRaw(TagEdit.set(raw, 0, n, tag, null))
        }
        fun applySel(tag: String, value0: String?, boxName: String?, boxV: Float?) {
            val value = if (tag.startsWith("para.") && value0 != null && boxName != null &&
                value0.toFloatOrNull()?.let { it == (boxValue(boxName) ?: 0f) } == true) null else value0
            val raw = rawText()
            val n = TagEdit.plain(raw).length
            if (selA <= 0 && selB >= n && boxName != null && boxV != null) {
                writeRaw(TagEdit.set(raw, 0, n, tag, null))
                val g = autoOf(boxName)
                if (g != null) freeze(g, boxName, boxV) else { track(boxName); values[boxName] = fmt(boxV) }
                live()
            } else {
                writeRaw(TagEdit.set(raw, selA, selB, tag, value))
            }
            refreshSel()
        }

        fun changedIn(g: DataDef): Boolean = g.items.mapNotNull { find(it.second) }.any { m ->
            if (m.type == "multi_select") changedIn(m)
            else if (m.type == "box") (values[m.name] ?: "").isNotBlank()
            else {
                val v = cur(m.name)
                val def = m.default ?: ""
                v.toFloatOrNull()?.let { a -> def.toFloatOrNull()?.let { b -> a != b } ?: false } ?: (v != def && def.isNotEmpty() && m.items.isNotEmpty())
            }
        }

        var into: dynamic = box
        var depth = 0

        fun label(t: String) = h("div", "lbl", t)

        fun build(f: DataDef) {
            if (f.type == "multi_select") {
                val card = h("div", "section")
                val body = h("div", "section-body")
                val title = f.desc?.takeIf { it.isNotBlank() } ?: f.name
                val head = h("button", "section-head")
                head.type = "button"
                fun paintHead() {
                    val open = f.name in openSections
                    head.textContent = (if (open) "▾   " else "▸   ") + title.uppercase() + if (changedIn(f)) "   ●" else ""
                    body.style.display = if (open) "" else "none"
                }
                on(head, "click") { if (!openSections.remove(f.name)) openSections.add(f.name); paintHead() }
                val switchKey = switchOf(f)
                if (switchKey == null) card.appendChild(head) else {
                    val (offV, onV) = find(switchKey)!!.offOn()!!
                    val row = h("div", "section-head-row")
                    val t = h("button", "skew-toggle")
                    t.type = "button"
                    on(t, "click") { ev ->
                        ev.stopPropagation()
                        val isOn = cur(switchKey) == onV
                        track(switchKey)
                        values[switchKey] = if (isOn) offV else onV
                        exclusive(switchKey, if (isOn) offV else onV)
                        dimRules.forEach { it() }
                        live()
                    }
                    dimRules.add {
                        val isOn = cur(switchKey) == onV
                        if (isOn) t.classList.add("on") else t.classList.remove("on")
                        if (isOn) body.classList.remove("dim") else body.classList.add("dim")
                    }
                    row.appendChild(t)
                    row.appendChild(head)
                    card.appendChild(row)
                }
                card.appendChild(body)
                into.appendChild(card)
                val saved = into
                into = body
                depth++
                for (m in f.items.mapNotNull { find(it.second) }.filter { m -> m.name != switchKey }) {
                    val n0 = into.childNodes.length as Int
                    build(m)
                    val views = ArrayList<dynamic>()
                    for (i in n0 until (into.childNodes.length as Int)) views.add(into.childNodes[i])
                    if (probeName != null && isBoxOnly(m.name)) boxOnly.addAll(views)
                    if (f.itemWhen[m.name] != null) {
                        val rule = { val shown = entryShown(f, m.name); views.forEach { it.style.display = if (shown) "" else "none" } }
                        dimRules.add(rule)
                        rule()
                    }
                }
                depth--
                into = saved
                paintHead()
                if (switchKey != null) dimRules.forEach { it() }
                return
            }
            headings[f.name]?.takeIf { depth > 0 }?.let { into.appendChild(h("div", "sub-heading", it.uppercase())) }
            headings[f.name]?.takeIf { depth == 0 }?.let { hd ->
                box.appendChild(h("div", "heading", hd.uppercase()))
                val sec = h("div", "section flat")
                box.appendChild(sec)
                into = sec
            }
            val desc = f.desc?.takeIf { it.isNotBlank() } ?: f.name
            when (f.type) {
                "namestyle" -> {
                    val mode = cur(f.name).substringBefore('|').ifBlank { "auto" }
                    into.appendChild(btn("Layer Effects   ●  $mode", "hot-btn") { Effects.open(f.name) { open(click) } })
                    return
                }
                "box" -> {
                    into.appendChild(btn((f.desc?.takeIf { it.isNotBlank() } ?: "Move / resize text box…") + if ((values[f.name] ?: "").isNotBlank()) "   ●  moved" else "", "hot-btn") {
                        Box.start(f.name) { open(click) }
                    })
                    return
                }
                "button" -> {
                    val grp = f.gear?.let { find(it) } ?: return
                    val members = grp.items.mapNotNull { find(it.second) }.filter { it.type != "multi_select" }
                    val changed = members.any { m -> val v = cur(m.name).toFloatOrNull(); val df = m.default?.toFloatOrNull(); v != null && df != null && v != df }
                    into.appendChild(btn(desc + if (changed) "   ●  changed" else "", "hot-btn") { panelFields(grp, click) })
                    return
                }
                "fitstatus" -> {
                    val sizeName = f.default?.takeIf { it.isNotBlank() } ?: return
                    val line = h("div", "row-line")
                    line.appendChild(label(f.desc?.takeIf { it.isNotBlank() } ?: "Status"))
                    val chip = h("span", "fit-chip")
                    line.appendChild(chip)
                    into.appendChild(line)
                    val sub = h("div", "muted small")
                    into.appendChild(sub)
                    val back = btn("Back to auto fit", "hot-btn") { backToAuto(sizeName) }
                    into.appendChild(back)
                    fun paintStatus() {
                        val g = groupFor(sizeName)
                        val auto = autoOf(sizeName) != null
                        chip.textContent = when { g == null -> "—"; !g.on -> "OFF"; auto -> "AUTO"; else -> "MANUAL" }
                        if (auto) chip.classList.add("on") else chip.classList.remove("on")
                        sub.textContent = when {
                            g == null -> "Shows once the card has been drawn."
                            !g.on -> "Smooth fit: the text shrinks and squeezes freely, within the limits under When Fit steps is off."
                            auto -> (if (g.step >= 0) "Step ${g.step + 1} of ${g.steps}" else "Below the last step: shrunk to fit") +
                                (if (g.squeeze < 0.995f) " · squeezed to ${kotlin.math.round(g.squeeze * 100f).toInt()}%" else "") +
                                ". Edit any value in Characters to take over."
                            else -> "Your Characters values are used. Back to auto fit lets the steps size the text again."
                        }
                        back.style.display = if (g != null && g.on && !auto) "" else "none"
                    }
                    fitRefreshers.add { paintStatus() }
                    paintStatus()
                    return
                }
                "layerpanel" -> {
                    val b2 = h("div", "layer-inline")
                    Layers.overframeRow(b2)
                    into.appendChild(b2)
                    return
                }
                "image" -> {
                    // A thumbnail of the saved picture beside the button.
                    into.appendChild(label(desc))
                    val line = h("div", "img-line")
                    val th = h("canvas", "img-thumb")
                    thumbs[f.name] = th
                    line.appendChild(th)
                    line.appendChild(btn("Choose image…", "hot-btn") { Pick.forField(f.name) })
                    // ✕: removes this row's picture from the card.
                    val x = btn("✕", "img-clear") { clearPicture(f.name) }
                    x.title = "Remove " + (f.desc ?: f.name)
                    clears[f.name] = x
                    line.appendChild(x)
                    into.appendChild(line)
                    refreshThumb(f.name)
                    return
                }
                "fontfile" -> { into.appendChild(label(desc)); into.appendChild(btn("Import font…", "hot-btn") { Pick.forField(f.name) }); return }
                "fontchoice" -> {
                    into.appendChild(label(desc))
                    track(f.name)
                    val b = btn("", "hot-btn") {}
                    fun nameOf(v: String): String {
                        val all = Fonts.items()
                        return if (v.isBlank()) "Default" else all.firstOrNull { it.second == v || it.first == v }?.first ?: v.substringAfterLast('/').substringBeforeLast('.')
                    }
                    b.textContent = nameOf(cur(f.name)) + "  ▾"
                    on(b, "click") {
                        Fonts.chooser(desc, cur(f.name), allowDefault = f.default.isNullOrBlank(), onImport = { Pick.forField(f.name) }) { v ->
                            track(f.name)
                            values[f.name] = v
                            b.textContent = nameOf(v) + "  ▾"
                            live()
                        }
                    }
                    into.appendChild(b)
                    return
                }
            }
            val current = cur(f.name)
            when {
                f.presetsFor != null && f.items.isNotEmpty() -> {
                    // Ready-made texts for another field: picking one writes it there (still editable afterwards).
                    val target = f.presetsFor!!
                    val title = f.desc?.takeIf { it.isNotBlank() } ?: "Presets"
                    into.appendChild(btn("$title  ▾", "hot-btn") {
                        val list = h("div", "choice-list")
                        var close: () -> Unit = {}
                        for ((nm, v) in f.items) {
                            val line = h("button", "choice")
                            line.type = "button"
                            line.appendChild(h("span", null, nm))
                            on(line, "click") {
                                track(target)
                                values[target] = v
                                val et: dynamic = editTexts[target]
                                if (et != null) et.value = v
                                live()
                                close()
                            }
                            list.appendChild(line)
                        }
                        close = Ui.modal(title, list, listOf(Triple("Close", false) { true }))
                    })
                }
                f.items.isNotEmpty() && f.items.size <= 8 && f.items.all { it.first.length <= 34 } -> {
                    into.appendChild(label(desc))
                    var chosen = current
                    val icons = f.items.size >= 4 && f.items.all { it.second in alignKinds }
                    val joined = icons || (f.items.size <= 3 && f.items.all { it.first.length <= 12 })
                    val iconName = if (icons) h("div", "muted small") else null
                    val flow = h("div", if (joined) "seg" else "choices")
                    val chips = ArrayList<Pair<dynamic, String>>()
                    var shown: String? = chosen
                    var suffix = ""
                    fun paint() {
                        if (!(icons && probeName != null && selActive())) { shown = chosen; suffix = "" }
                        for ((tv, v) in chips) { if (v == shown) tv.classList.add("on") else tv.classList.remove("on") }
                        iconName?.textContent = (f.items.firstOrNull { it.second == shown }?.first ?: if (shown == null) "Mixed" else "") + suffix
                    }
                    if (icons) selRefreshers.add {
                        if (probeName != null && selActive()) {
                            when (val pv = TagEdit.valueOf(rawText(), selA, selB, "para.align")) {
                                is TagEdit.Value.Same -> if (pv.v != null) { shown = pv.v; suffix = " · paragraph" } else { shown = chosen; suffix = " · box" }
                                else -> { shown = null; suffix = " · paragraphs differ" }
                            }
                        }
                        paint()
                    }
                    for ((nm, v) in f.items) {
                        val tv = h("button", if (joined) "seg-btn" else "choice")
                        tv.type = "button"
                        if (icons) { tv.innerHTML = alignSvg(v); tv.title = nm } else tv.textContent = nm
                        on(tv, "click") {
                            var whole = false
                            if (icons && probeName != null && selActive()) {
                                val raw = rawText()
                                val n = TagEdit.plain(raw).length
                                if (selA > 0 || selB < n) { applySel("para.align", if (v == chosen) null else v, null, null); return@on }
                                writeRaw(TagEdit.set(raw, 0, n, "para.align", null))
                                whole = true
                            } else if (icons && probeName != null) {
                                clearParaKey("para.align")
                                whole = true
                            }
                            chosen = v
                            track(f.name)
                            values[f.name] = chosen
                            exclusive(f.name, chosen)
                            paint()
                            if (f.name == "overframe" && chosen == "on" && ImageLayers.read(values).none { it.id == "overframe" }) Pick.layerImage("overframe")
                            live()
                            if (whole) refreshSel()
                        }
                        chips.add(Pair(tv, v))
                        flow.appendChild(tv)
                    }
                    dimRules.add { chosen = cur(f.name); paint() }
                    paint()
                    into.appendChild(flow)
                    if (iconName != null) into.appendChild(iconName)
                }
                f.items.isNotEmpty() -> {
                    into.appendChild(label(desc))
                    val sel = h("select", "select")
                    for ((nm, v) in f.items) {
                        val o = h("option", null, nm)
                        o.value = v
                        sel.appendChild(o)
                    }
                    sel.value = current
                    on(sel, "change") { track(f.name); values[f.name] = sel.value as String; exclusive(f.name, sel.value as String); live() }
                    dimRules.add { sel.value = cur(f.name) }
                    into.appendChild(sel)
                }
                sliderRange(f.name) != null -> {
                    val (lo, hi) = sliderRange(f.name)!!
                    val start = (current.toFloatOrNull() ?: f.default?.toFloatOrNull() ?: lo.toFloat()).coerceIn(lo.toFloat(), hi.toFloat())
                    val tag = if (probeName != null) tagFor(f.name) else null
                    val r = sliderRow(f.desc?.takeIf { it.isNotBlank() }?.substringBefore(" (") ?: f.name, lo.toFloat(), hi.toFloat(), 0.1f, start, f.default?.toFloatOrNull(), { v ->
                        if (tag != null && selActive()) applySel(tag, fmt(v), f.name, v)
                        else {
                            if (tag != null && tag.startsWith("para.")) clearParaKey(tag)
                            val g = autoOf(f.name)
                            if (g != null) freeze(g, f.name, v) else { track(f.name); values[f.name] = fmt(v) }
                            live()
                        }
                    }, onReset = { if (tag != null && selActive()) { applySel(tag, null, null, null); true } else false })
                    into.appendChild(r.el)
                    if (tag != null) { selRows.add(SelRow(f.name, tag, r)); selNames.add(f.name) }
                    if (f.name == "extopacity") dimRules.add { if ((values["extended"] ?: "") != "on" || (values["extstyle"] ?: "normal") == "normal") r.el.classList.add("dim") else r.el.classList.remove("dim") }
                    if (groupFor(f.name) != null || f.name.lowercase().let { it.startsWith("sizepx") || it.startsWith("leadingpx") || it.startsWith("tracking") || it.startsWith("hscale") }) {
                        autoRows[f.name] = r
                        autoOf(f.name)?.let { g -> r.show(g.values[f.name] ?: start, true, null) }
                    }
                }
                isColorField(f, current) -> {
                    into.appendChild(label(desc))
                    track(f.name)
                    into.appendChild(colorRow(current, allowNone = false) { hex -> values[f.name] = hex ?: ""; live() })
                }
                else -> {
                    into.appendChild(label(desc))
                    val multi = f.name.endsWith("text", ignoreCase = true) || f.name.startsWith("text_tl") || current.contains('\n')
                    val et = h(if (multi) "textarea" else "input", if (multi) "field area" else "field")
                    if (!multi) et.type = "text"
                    et.value = current
                    editTexts[f.name] = et
                    et.spellcheck = false
                    on(et, "input") {
                        track(f.name)
                        values[f.name] = et.value as String
                        if (f.name == probeName && selActive()) { selA = 0; selB = 0; refreshSel() }
                        live()
                    }
                    if (f.name == probeName) {
                        textEt = et
                        fun selFromField() {
                            if (document.activeElement !== et) return
                            val raw = et.value as String
                            val a = minOf(et.selectionStart as Int, et.selectionEnd as Int)
                            val b = maxOf(et.selectionStart as Int, et.selectionEnd as Int)
                            val va = TagEdit.visibleAt(raw, a)
                            val vb = TagEdit.visibleAt(raw, b)
                            if (vb > va || selActive()) { selA = va; selB = maxOf(va, vb); refreshSel() }
                        }
                        on(et, "select") { selFromField() }
                        on(et, "mouseup") { selFromField() }
                        on(et, "keyup") { selFromField() }
                        selHook = { selFromField() }
                    }
                    val gearName = f.gear
                    if (gearName != null && find(gearName) != null) {
                        val line = h("div", "row-line")
                        line.appendChild(et)
                        line.appendChild(btn("⚙", "gear") { panelFields(find(gearName)!!, click) })
                        into.appendChild(line)
                    } else into.appendChild(et)
                }
            }
        }

        // A joined row of picture cells, one per field (Evolve Factor slots).
        fun buildIconRow(group: List<DataDef>) {
            group.first().rowLabel?.takeIf { it.isNotBlank() }?.let { into.appendChild(label(it)) }
            val bar = h("div", "seg pics")
            for (f in group) {
                val cell = h("button", "seg-btn pic-cell")
                cell.type = "button"
                fun paintCell() {
                    clear(cell)
                    val v = cur(f.name)
                    val pic = iconFor(f, v)
                    if (pic != null) cell.appendChild(pic)
                    cell.appendChild(h("span", "pic-cap", if (pic == null) (f.items.firstOrNull { it.second == v }?.first ?: v) else (f.desc ?: f.name)))
                }
                paintCell()
                on(cell, "click") {
                    val list = h("div", "choice-list")
                    var close: () -> Unit = {}
                    for ((nm, v) in f.items) {
                        val line = h("button", if (v == cur(f.name)) "choice on pic-line" else "choice pic-line")
                        line.type = "button"
                        val pic = iconFor(f, v); if (pic != null) line.appendChild(pic)
                        line.appendChild(h("span", null, nm))
                        on(line, "click") { track(f.name); values[f.name] = v; paintCell(); live(); close() }
                        list.appendChild(line)
                    }
                    close = Ui.modal(f.desc ?: f.name, list, listOf(Triple("Close", false) { true }))
                }
                dimRules.add { paintCell() }
                bar.appendChild(cell)
            }
            into.appendChild(bar)
        }

        run {
            var i = 0
            while (i < fields.size) {
                val f = fields[i]
                val rid = f.row
                // Rows of entries with a `when`: shown while any of their entries holds, re-checked on every change.
                fun liveRows(group: List<DataDef>, block: () -> Unit) {
                    val keys = group.map { entryKey[it.name] ?: it.name }
                    if (keys.none { d.itemWhen[it] != null }) { block(); return }
                    val t = into
                    val n0 = t.childNodes.length as Int
                    block()
                    val tgt = if (into !== t) into else t
                    val from = if (into !== t) 0 else n0
                    val views = ArrayList<dynamic>()
                    val nodes = tgt.childNodes
                    for (k in from until (nodes.length as Int)) views.add(nodes[k])
                    val rule = { val shown = keys.any { entryShown(d, it) }; views.forEach { it.style.display = if (shown) "" else "none" } }
                    dimRules.add(rule)
                    rule()
                }
                if (rid != null && f.icon != null && f.items.isNotEmpty()) {
                    var j = i
                    while (j < fields.size && fields[j].row == rid && fields[j].icon != null && fields[j].items.isNotEmpty()) j++
                    val group = fields.subList(i, j)
                    liveRows(group) { buildIconRow(group) }
                    i = j
                } else { liveRows(listOf(f)) { build(f) }; i++ }
            }
        }

        // Character tools for the highlighted letters, above the scrolling menu.
        if (probeName != null) {
            val tools = h("div", "sel-tools")
            val row1 = h("div", "chip-row")
            row1.appendChild(selStatus)
            fun chip(t: String, cls: String = "", always: Boolean = false, click: () -> Unit): dynamic {
                val c = btn(t, "chip $cls") { click() }
                if (!always) selTools.add(c)
                return c
            }
            row1.appendChild(chip("All", always = true) {
                selA = 0; selB = TagEdit.plain(rawText()).length
                textEt?.focus(); syncFieldSelection(); refreshSel()
            })
            fun toggle(tag: String) {
                val isOn = (TagEdit.valueOf(rawText(), selA, selB, tag) as? TagEdit.Value.Same)?.v == ""
                applySel(tag, if (isOn) null else "", null, null)
            }
            fun script(v: String) {
                val c = (TagEdit.valueOf(rawText(), selA, selB, "script") as? TagEdit.Value.Same)?.v
                applySel("script", if (c == v) null else v, null, null)
            }
            fun addChip(row: dynamic, t: String, cls: String, tag: String, onV: String?, click: () -> Unit) {
                val c = chip(t, cls, click = click)
                chipStates.add(ChipState(c, tag, onV))
                row.appendChild(c)
            }
            addChip(row1, "B", "b", "b", "") { toggle("b") }
            addChip(row1, "I", "i", "i", "") { toggle("i") }
            addChip(row1, "U", "u", "u", "") { toggle("u") }
            addChip(row1, "Colour", "", "color", null) {
                val c = (TagEdit.valueOf(rawText(), selA, selB, "color") as? TagEdit.Value.Same)?.v ?: ""
                colorDialog("Colour of the highlight", c.ifEmpty { null }, allowNone = true) { hex -> if (hex != c.ifEmpty { null }) applySel("color", hex, null, null) }
            }
            val row2 = h("div", "chip-row")
            addChip(row2, "S", "s", "s", "") { toggle("s") }
            addChip(row2, "x²", "", "script", "sup") { script("sup") }
            addChip(row2, "x₂", "", "script", "sub") { script("sub") }
            addChip(row2, "Sc", "", "sc", "") { toggle("sc") }
            addChip(row2, "TT", "", "caps", "") { toggle("caps") }
            addChip(row2, "FI", "i", "fauxitalic", "") { toggle("fauxitalic") }
            addChip(row2, "Font", "", "font", null) {
                val named = layout.datas["namefonts"]?.items ?: emptyList()
                val all = Fonts.items()
                val labels = listOf("Box font") + all.map { it.first }
                val vals = listOf<String?>(null) + all.mapIndexed { i, it -> if (i < named.size) it.first else it.second }
                val c = (TagEdit.valueOf(rawText(), selA, selB, "font") as? TagEdit.Value.Same)?.v
                Ui.choose("Font of the highlight", labels, vals.indexOf(c).coerceAtLeast(0)) { w -> applySel("font", vals[w], null, null) }
            }
            addChip(row2, "Kern", "", "kern", null) {
                val c = (TagEdit.valueOf(rawText(), selA, selB, "kern") as? TagEdit.Value.Same)?.v ?: ""
                Ui.ask("Kerning", "Space after each highlighted letter, in 1/1000 em (−20 tighter, 20 looser). Empty or 0 removes it.", c) { t ->
                    val s = t.trim()
                    if (s.isEmpty() || s.toFloatOrNull() == 0f) applySel("kern", null, null, null) else if (s.toFloatOrNull() != null) applySel("kern", s, null, null)
                }
            }
            tools.appendChild(row1)
            tools.appendChild(row2)
            box.parentElement.insertBefore(tools, box)
            refreshSel()
        }

        App.afterRender = {
            refreshFit()
            if (probeName != null) refreshSel()
        }
        dimRules.forEach { it() }
        refreshFit()
    }

    private fun alignSvg(kind: String): String {
        // Five lines; the last one shows how the paragraph's last line sits.
        val full = listOf(2 to 22, 2 to 22, 2 to 22)
        val last = when (kind) {
            "ragleft" -> listOf(2 to 22, 2 to 16, 2 to 19, 2 to 14)
            "hcenter" -> listOf(2 to 22, 5 to 19, 3 to 21, 7 to 17)
            "right" -> listOf(2 to 22, 8 to 22, 5 to 22, 10 to 22)
            "left" -> full + listOf(2 to 14)
            "justcenter" -> full + listOf(7 to 17)
            "justright" -> full + listOf(10 to 22)
            else -> full + listOf(2 to 22)
        }
        val lines = last.mapIndexed { i, (a, b) -> "<line x1='$a' y1='${5 + i * 5}' x2='$b' y2='${5 + i * 5}'/>" }.joinToString("")
        return "<svg width='24' height='24' viewBox='0 0 24 24' fill='none' stroke='currentColor' stroke-width='2' stroke-linecap='round' aria-hidden='true'>$lines</svg>"
    }

    private fun isColorField(f: DataDef, current: String): Boolean {
        if (f.type == "color") return true
        if (f.type != null && f.type != "text") return false
        fun hexish(s: String?) = s != null && s.length == 7 && parseHexColor(s) != null
        return hexish(f.default) && (current.isEmpty() || hexish(current))
    }

    private val iconCache = HashMap<String, dynamic>()

    /** The picture for a choice (icon="evfactor/evfactor-{v}.png", optional iconcrop), as a small canvas. */
    private fun iconFor(f: DataDef, v: String): dynamic {
        val path = f.icon?.replace("{v}", v) ?: return null
        val bmp = App.assets?.image(path, false) ?: return null
        val c = f.iconCrop
        val bw = (bmp.width as Number).toDouble(); val bh = (bmp.height as Number).toDouble()
        val sx = c?.get(0)?.toDouble()?.coerceIn(0.0, bw - 1) ?: 0.0
        val sy = c?.get(1)?.toDouble()?.coerceIn(0.0, bh - 1) ?: 0.0
        val sw = c?.get(2)?.toDouble()?.coerceIn(1.0, bw - sx) ?: bw
        val sh = c?.get(3)?.toDouble()?.coerceIn(1.0, bh - sy) ?: bh
        val cv = h("canvas", "pic")
        cv.width = 80; cv.height = 80
        val k = minOf(80 / sw, 80 / sh)
        cv.getContext("2d").drawImage(bmp, sx, sy, sw, sh, (80 - sw * k) / 2, (80 - sh * k) / 2, sw * k, sh * k)
        return cv
    }

    // ---- Colours ----

    /** A swatch and hex field; [onLive] gets "#rrggbb" (or null for none). */
    fun colorRow(start: String, allowNone: Boolean, onLive: (String?) -> Unit): dynamic {
        val row = h("div", "color-row")
        val pick = h("input", "swatch")
        pick.type = "color"
        val hex = h("input", "field hex")
        hex.type = "text"
        fun norm(s: String): String? = s.trim().let { t -> val v = if (t.startsWith("#")) t else "#$t"; if (parseHexColor(v) != null) v else null }
        fun show(v: String?) {
            hex.value = v ?: ""
            val six = v?.let { if (it.length == 9) "#" + it.substring(3) else it }
            if (six != null && six.length == 7) pick.value = six
        }
        show(start.ifEmpty { null })
        on(pick, "input") { val v = pick.value as String; hex.value = v; onLive(v) }
        on(hex, "input") { norm(hex.value as String)?.let { v -> if (v.length == 7) pick.value = v; onLive(v) } }
        row.appendChild(pick)
        row.appendChild(hex)
        if (allowNone) row.appendChild(btn("None", "sq wide") { show(null); onLive(null) })
        return row
    }

    fun colorDialog(title: String, start: String?, allowNone: Boolean, done: (String?) -> Unit) {
        var chosen = start
        val row = colorRow(start ?: "", allowNone) { chosen = it }
        Ui.modal(title, row, listOf(Triple("Close", false) { true }, Triple("Save", true) { done(chosen); true }))
    }

    // ---- A settings panel (gear) ----

    private fun panelFields(g: DataDef, back: String) {
        val fields = g.items.mapNotNull { find(it.second) }.filter { it.type != "multi_select" }
        val before = fields.associate { it.name to values[it.name] }
        val box = h("div", "panel-fields")
        val resets = ArrayList<() -> Unit>()
        for (f in fields) {
            val (lo, hi) = sliderRange(f.name) ?: (0 to 200)
            val start = cur(f.name).toFloatOrNull() ?: f.default?.toFloatOrNull() ?: lo.toFloat()
            val r = sliderRow(f.desc?.takeIf { it.isNotBlank() }?.substringBefore(" (") ?: f.name, lo.toFloat(), hi.toFloat(), 0.1f, start, f.default?.toFloatOrNull(), { v -> values[f.name] = fmt(v); App.changed() })
            resets.add(r.reset)
            box.appendChild(r.el)
        }
        Ui.modal(g.desc?.takeIf { it.isNotBlank() } ?: g.name, box, listOf(
            Triple("Reset", false) { resets.forEach { it() }; false },
            Triple("Close", false) { for ((k, v) in before) if (v == null) values.remove(k) else values[k] = v; App.changed(); open(back); true },
            Triple("Save", true) { App.changed(); open(back); true },
        ))
    }

    // ---- Toggle grid ----

    private fun toggleGrid(d: DataDef) {
        val box = shell(d.desc?.takeIf { it.isNotBlank() } ?: d.name)
        val cells = d.items.map { (lab, v) -> Triple(lab, v, find(v)?.offOn()) }
        val cols = if (d.columns > 0) d.columns else 3
        val grid = h("div", "tgrid")
        grid.style.gridTemplateColumns = "repeat($cols, 1fr)"
        fun isOn(v: String): Boolean { val oo = find(v)?.offOn() ?: return false; return cur(v) == oo.second }
        val views = ArrayList<Pair<dynamic, String>>()
        fun paint() { for ((tv, v) in views) if (isOn(v)) tv.classList.add("on") else tv.classList.remove("on") }
        // With pictures: a square board, every picture at one shared scale (their sizes relative to each other as on
        // the card), pushed to the outer side of its cell so the set sits around the middle like on the card.
        val pics = cells.map { (_, v, oo) -> if (v == d.master || oo == null) null else d.icon?.replace("{v}", oo.second)?.let { pth -> App.assets?.image(pth, false) } }
        val square = pics.any { it != null }
        val rows = (cells.size + cols - 1) / cols
        val cellPx = 220 / cols
        var maxDim = 1.0
        for (b in pics) if (b != null) maxDim = maxOf(maxDim, (b.width as Number).toDouble(), (b.height as Number).toDouble())
        if (square) {
            grid.classList.add("square")
            grid.style.gridTemplateColumns = "repeat($cols, ${cellPx}px)"
            grid.style.gridAutoRows = "${cellPx}px"
        }
        for ((idx, cellDef) in cells.withIndex()) {
            val (lab, v, oo) = cellDef
            val bmp: dynamic = pics[idx]
            val cell = h("button", if (oo == null) "tcell empty" else "tcell")
            cell.type = "button"
            cell.title = lab
            if (bmp != null && square) {
                val px = cellPx * 2
                val cv = h("canvas", "tpic board")
                cv.width = px; cv.height = px
                cv.style.width = "${cellPx}px"; cv.style.height = "${cellPx}px"
                val bw = (bmp.width as Number).toDouble(); val bh = (bmp.height as Number).toDouble()
                val k = (px - 16) / maxDim
                val w = bw * k; val hh = bh * k
                val r = idx / cols; val c = idx % cols
                val x = when { cols > 1 && c == 0 -> 8.0; cols > 1 && c == cols - 1 -> px - 8 - w; else -> (px - w) / 2 }
                val y = when { rows > 1 && r == 0 -> 8.0; rows > 1 && r == rows - 1 -> px - 8 - hh; else -> (px - hh) / 2 }
                val g = cv.getContext("2d")
                g.imageSmoothingQuality = "high"
                g.drawImage(bmp, x, y, w, hh)
                cell.appendChild(cv)
                cell.classList.add("has-pic")
            } else if (bmp != null) {
                val cv = h("canvas", "tpic")
                cv.width = 96; cv.height = 96
                val bw = (bmp.width as Number).toDouble(); val bh = (bmp.height as Number).toDouble()
                val k = minOf(96 / bw, 96 / bh)
                cv.getContext("2d").drawImage(bmp, (96 - bw * k) / 2, (96 - bh * k) / 2, bw * k, bh * k)
                cell.appendChild(cv)
                cell.classList.add("has-pic")
            } else {
                cell.textContent = lab
                if (lab.length <= 2) cell.classList.add("big")
            }
            if (oo != null) {
                views.add(Pair(cell, v))
                on(cell, "click") {
                    val turnOn = !isOn(v)
                    track(v)
                    values[v] = if (turnOn) oo.second else oo.first
                    val m = d.master
                    if (turnOn && m != null && m != v) find(m)?.offOn()?.let { track(m); values[m] = it.second }
                    paint()
                    live()
                }
            }
            grid.appendChild(cell)
        }
        paint()
        box.appendChild(grid)
    }
}

fun fmtNum(v: Float): String {
    val r = kotlin.math.round(v * 100f) / 100f
    val s = r.toString()
    return if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s
}
