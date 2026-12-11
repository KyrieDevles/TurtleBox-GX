package com.kyriedevles.turtleboxgx.web

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Image and text layers: the list on the left, a frame on the card to move, size and turn the chosen layer, its
 * settings (opacity, mirror, skew, order, effects, eraser...) in the panel.
 */
object Layers {
    var selected: String? = null
    /** True right after a drag on the card, so the click that ends it does not pick something else. */
    var dragged = false
    private var frame: dynamic = null
    private var erasing = false
    private var brush = 18f
    private var hardness = 0.6f

    private val values get() = App.state.values
    private fun all() = ImageLayers.read(values)
    private fun save(list: List<Layer>) = ImageLayers.write(values, list)

    fun select(id: String?) {
        if (selected == id) return
        selected = id
        erasing = false
        placeOverlay()
        refresh()
    }

    // ---- Adding ----

    fun addImage() = Pick.layerImage(null)

    fun addText() {
        val l = App.layout ?: return
        val list = all()
        val id = ImageLayers.newId()
        val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, list.maxOfOrNull { it.z } ?: 0f)
        val n = list.count { it.isText } + 1
        val layer = Layer(id, "Text $n", top + 1f, kind = "text")
        layer.cx = l.width / 2f; layer.cy = l.height / 2f; layer.w = 120f; layer.h = 30f
        list.add(layer)
        save(list)
        TextLayers.newValues(values, l, id, "Text")
        TextLayers.sync(l, values)
        App.changed()
        selected = id
        Menu.open("layermenu_" + TextLayers.tm(id))
        placeOverlay()
    }

    /** Adds a picture layer (or replaces the picture of [replaceId]), fitted to the whole card. */
    fun store(png: ByteArray, bw: Int, bh: Int, replaceId: String?) {
        val l = App.layout ?: return
        val list = all()
        val existing = list.firstOrNull { it.id == replaceId }
        if (existing != null) {
            App.state.files[existing.file] = png
            App.state.files.remove(origFile(existing))
            App.assets?.forget(existing.file)
            ImageLayers.fit(existing, bw, bh, l.width, l.height)
        } else {
            val overframe = replaceId == "overframe"
            val id = if (overframe) "overframe" else ImageLayers.newId()
            val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, list.maxOfOrNull { it.z } ?: 0f)
            val layer = if (overframe) Layer(id, "Overframe", -4f) else Layer(id, "Layer ${list.size + 1}", top + 1f)
            ImageLayers.fit(layer, bw, bh, l.width, l.height)
            App.state.files[layer.file] = png
            App.assets?.forget(layer.file)
            list.add(layer)
            if (!overframe) selected = id
        }
        save(list)
        App.changed()
        placeOverlay()
        if (replaceId == null) edit(selected ?: return)
    }

    private fun origFile(l: Layer) = "layers/${l.id}.orig.png"

    // ---- The list ----

    private var listKey = ""

    fun refresh() {
        if (App.layersBox == null) return
        val list = all().sortedByDescending { it.z }
        val key = list.joinToString("|") { it.id + it.name + it.vis + it.opacity + (values["text_${TextLayers.tm(it.id)}"] ?: "") } + "#" + selected
        if (key == listKey) return
        listKey = key
        val box = App.layersBox
        clear(box)
        if (list.isEmpty()) box.appendChild(h("div", "muted small", "No layers yet."))
        for (l in list) {
            val row = h("div", if (l.id == selected) "layer-row on" else "layer-row")
            row.appendChild(h("span", "layer-kind", if (l.isText) "T" else "▣"))
            val name = h("span", "layer-name", if (l.isText) (values["text_${TextLayers.tm(l.id)}"]?.replace(Regex("<[^>]*>"), "")?.take(24)?.let { "“$it”" } ?: l.name) else l.name)
            row.appendChild(name)
            val eye = btn(if (l.vis) "●" else "○", "layer-eye") {
                val ls = all(); ls.firstOrNull { it.id == l.id }?.let { it.vis = !it.vis }; save(ls); App.changed()
            }
            eye.title = if (l.vis) "Hide" else "Show"
            row.appendChild(eye)
            on(row, "click") {
                select(l.id)
                if (l.isText) Menu.open("layermenu_" + TextLayers.tm(l.id)) else edit(l.id)
            }
            box.appendChild(row)
        }
    }

    // ---- On the card ----

    /** The layer at a card point (topmost visible), or null. */
    fun hitTest(x: Float, y: Float): Layer? {
        for (l in all().filter { it.vis }.sortedByDescending { it.z }) {
            val (lx, ly) = toLayer(l, x, y)
            if (kotlin.math.abs(lx) <= l.w / 2 && kotlin.math.abs(ly) <= l.h / 2) return l
        }
        return null
    }

    /** A card point in the layer's own frame (centred, unrotated, unskewed, unmirrored). */
    private fun toLayer(l: Layer, x: Float, y: Float): Pair<Float, Float> {
        val dx = x - l.cx; val dy = y - l.cy
        val a = -l.rot * PI / 180.0
        var rx = (dx * cos(a) - dy * sin(a)).toFloat()
        var ry = (dx * sin(a) + dy * cos(a)).toFloat()
        if (l.skewed) {
            val det = 1f - l.kx * l.ky
            if (kotlin.math.abs(det) > 1e-4f) { val nx = (rx - l.kx * ry) / det; val ny = (ry - l.ky * rx) / det; rx = nx; ry = ny }
        }
        if (l.mx) rx = -rx
        if (l.fy) ry = -ry
        return rx to ry
    }

    private var frameKey = ""

    fun placeOverlay() {
        if (App.overlay == null) return
        val ov = App.overlay
        val id = selected
        val l = id?.let { i -> all().firstOrNull { it.id == i } }
        if (l == null) {
            if (!Box.active) clear(ov)
            frame = null; frameKey = ""
            return
        }
        val cv = App.cardCanvas
        ov.style.left = "${cv.offsetLeft}px"; ov.style.top = "${cv.offsetTop}px"
        ov.style.width = "${cv.offsetWidth}px"; ov.style.height = "${cv.offsetHeight}px"
        val s = 1.0 / App.cardPerPx()
        val key = "$id|$erasing"
        if (frame == null || frameKey != key) {
            clear(ov)
            val f = h("div", if (erasing) "frame erasing" else "frame")
            ov.appendChild(f)
            frame = f
            frameKey = key
            on(f, "pointerdown") { ev -> startDrag(ev, if (erasing) "erase" else "move") }
            if (!erasing) {
                for (c in listOf("nw", "ne", "sw", "se")) {
                    val hd = h("div", "handle $c")
                    on(hd, "pointerdown") { ev -> startDrag(ev, "scale") }
                    f.appendChild(hd)
                }
                val rot = h("div", "handle rot")
                on(rot, "pointerdown") { ev -> startDrag(ev, "rotate") }
                f.appendChild(rot)
            }
        }
        val f = frame
        f.style.width = "${l.w * s}px"; f.style.height = "${l.h * s}px"
        f.style.transform = "translate(${l.cx * s}px, ${l.cy * s}px) rotate(${l.rot}deg) matrix(1, ${l.ky}, ${l.kx}, 1, 0, 0) scale(${if (l.mx) -1 else 1}, ${if (l.fy) -1 else 1}) translate(-50%, -50%)"
    }

    private fun startDrag(ev: dynamic, kind: String) {
        ev.stopPropagation()
        ev.preventDefault()
        val id = selected ?: return
        val start = all().firstOrNull { it.id == id } ?: return
        val (px0, py0) = App.toCard(ev.clientX as Double, ev.clientY as Double)
        val (lx0, ly0) = toLayer(start, px0, py0)
        val d0 = hypot(lx0.toDouble(), ly0.toDouble()).coerceAtLeast(1.0)
        val target: dynamic = ev.currentTarget
        target.setPointerCapture(ev.pointerId)
        var moved = false
        val eraser = if (kind == "erase") Eraser.begin(start) else null
        eraser?.stroke(lx0, ly0, brush, hardness)
        val onMove: (dynamic) -> Unit = { e ->
            val (px, py) = App.toCard(e.clientX as Double, e.clientY as Double)
            moved = true
            if (eraser != null) {
                val (lx, ly) = toLayer(start, px, py)
                eraser.stroke(lx, ly, brush, hardness)
            } else {
                val list = all()
                val l = list.firstOrNull { it.id == id }
                if (l != null) {
                    when (kind) {
                        "move" -> { l.cx = start.cx + (px - px0); l.cy = start.cy + (py - py0) }
                        "scale" -> {
                            val (lx, ly) = toLayer(start, px, py)
                            if (l.isText) {
                                l.w = (kotlin.math.abs(lx) * 2).coerceAtLeast(8f); l.h = (kotlin.math.abs(ly) * 2).coerceAtLeast(6f)
                            } else {
                                val k = (hypot(lx.toDouble(), ly.toDouble()) / d0).toFloat().coerceAtLeast(0.02f)
                                l.w = (start.w * k).coerceAtLeast(4f); l.h = (start.h * k).coerceAtLeast(4f)
                            }
                        }
                        "rotate" -> {
                            var deg = (atan2((py - l.cy).toDouble(), (px - l.cx).toDouble()) * 180 / PI + 90).toFloat()
                            if (e.shiftKey == true) deg = kotlin.math.round(deg / 15f) * 15f
                            else listOf(0f, 90f, 180f, -90f, 270f).firstOrNull { kotlin.math.abs(deg - it) < 2f }?.let { deg = it }
                            l.rot = ((deg + 540f) % 360f) - 180f
                        }
                    }
                    save(list)
                    placeOverlay()
                    App.scheduleRender()
                }
            }
        }
        lateinit var onUp: (dynamic) -> Unit
        onUp = { _ ->
            target.removeEventListener("pointermove", onMove)
            target.removeEventListener("pointerup", onUp)
            target.removeEventListener("pointercancel", onUp)
            if (eraser != null) eraser.finish()
            if (moved) { dragged = true; later(50) { dragged = false }; App.changed(); if (editing == id) edit(id) }
        }
        target.addEventListener("pointermove", onMove)
        target.addEventListener("pointerup", onUp)
        target.addEventListener("pointercancel", onUp)
    }

    // ---- The layer's settings ----

    private var editing: String? = null

    fun edit(id: String) {
        val l0 = all().firstOrNull { it.id == id } ?: return
        if (l0.isText) { Menu.open("layermenu_" + TextLayers.tm(id)); return }
        Menu.close()
        editing = id
        selected = id
        placeOverlay()
        refresh()
        val beforeValues = LinkedHashMap(values)
        val beforeFiles = LinkedHashMap(App.state.files)
        val p = App.panel
        clear(p)
        p.classList.add("open")
        p.appendChild(h("div", "panel-bar"))
        val head = h("div", "panel-head")
        head.appendChild(h("h1", "panel-title", l0.name.uppercase()))
        val plate = h("div", "plate")
        fun leave() { editing = null; erasing = false; placeOverlay(); Menu.idle() }
        plate.appendChild(btn("CANCEL", "plate-btn") {
            values.clear(); values.putAll(beforeValues)
            App.state.files.clear(); App.state.files.putAll(beforeFiles)
            App.assets?.forget(l0.file)
            App.changed(); leave()
        })
        plate.appendChild(h("span", "plate-sep"))
        plate.appendChild(btn("DONE", "plate-btn hot") { App.changed(); leave() })
        head.appendChild(plate)
        p.appendChild(head)
        val box = h("div", "panel-scroll")
        p.appendChild(box)

        fun update(f: (Layer, MutableList<Layer>) -> Unit) {
            val list = all()
            val l = list.firstOrNull { it.id == id } ?: return
            f(l, list)
            save(list)
            placeOverlay()
            App.changed()
        }
        val l = l0
        // Mode: move or erase.
        val mode = h("div", "seg")
        mode.appendChild(btn("MOVE", if (!erasing) "seg-btn on" else "seg-btn") { erasing = false; edit(id) })
        mode.appendChild(btn("ERASE", if (erasing) "seg-btn on" else "seg-btn") { erasing = true; edit(id) })
        box.appendChild(mode)
        if (erasing) {
            box.appendChild(h("p", "muted small", "Drag on the picture to erase. Restore brings the whole picture back."))
            box.appendChild(Menu.sliderRow("Brush size", 1f, 120f, 1f, brush, 18f, { brush = it }).el)
            box.appendChild(Menu.sliderRow("Hardness %", 0f, 100f, 1f, hardness * 100f, 60f, { hardness = it / 100f }).el)
            if (App.state.files.containsKey(origFile(l))) box.appendChild(btn("Restore picture", "hot-btn") {
                App.state.files[origFile(l)]?.let { App.state.files[l.file] = it }
                App.state.files.remove(origFile(l))
                App.assets?.forget(l.file)
                App.changed()
                edit(id)
            })
        }
        box.appendChild(h("div", "lbl", "Name"))
        val nameIn = h("input", "field")
        nameIn.value = l.name
        on(nameIn, "change") { update { x, _ -> x.name = (nameIn.value as String).ifBlank { x.name } } }
        box.appendChild(nameIn)
        box.appendChild(Menu.sliderRow("Opacity %", 0f, 100f, 1f, l.opacity * 100f, 100f, { v -> update { x, _ -> x.opacity = v / 100f } }).el)
        box.appendChild(Menu.sliderRow("Rotation", -180f, 180f, 0.5f, l.rot, 0f, { v -> update { x, _ -> x.rot = v } }).el)
        val shape = h("div", "grid4")
        fun numField(label: String, v: Float, set: (Layer, Float) -> Unit) {
            val c = h("label", "mini")
            c.appendChild(h("span", null, label))
            val i = h("input", "num")
            i.value = fmtNum(v)
            on(i, "change") { (i.value as String).toFloatOrNull()?.let { n -> update { x, _ -> set(x, n) } } }
            c.appendChild(i)
            shape.appendChild(c)
        }
        numField("X", l.cx) { x, n -> x.cx = n }
        numField("Y", l.cy) { x, n -> x.cy = n }
        numField("W", l.w) { x, n -> val k = n / x.w; x.w = n; if (!x.isText) x.h *= k }
        numField("H", l.h) { x, n -> val k = n / x.h; x.h = n; if (!x.isText) x.w *= k }
        box.appendChild(shape)
        val tools = h("div", "seg")
        tools.appendChild(btn("Mirror", if (l.mx) "seg-btn on" else "seg-btn") { update { x, _ -> x.mx = !x.mx }; edit(id) })
        tools.appendChild(btn("Flip", if (l.fy) "seg-btn on" else "seg-btn") { update { x, _ -> x.fy = !x.fy }; edit(id) })
        tools.appendChild(btn("Centre", "seg-btn") { val lay = App.layout!!; update { x, _ -> x.cx = lay.width / 2; x.cy = lay.height / 2 }; edit(id) })
        tools.appendChild(btn("Fit", "seg-btn") {
            val png = App.state.files[l.file] ?: return@btn
            Pick.decode(png).then { bmp: dynamic -> if (bmp != null) { val lay = App.layout!!; update { x, _ -> ImageLayers.fit(x, bmp.width as Int, bmp.height as Int, lay.width, lay.height) }; edit(id) } }
        })
        box.appendChild(tools)
        box.appendChild(Menu.sliderRow("Skew H", -60f, 60f, 0.5f, l.skx, 0f, { v -> update { x, _ -> x.skx = v } }).el)
        box.appendChild(Menu.sliderRow("Skew V", -60f, 60f, 0.5f, l.sky, 0f, { v -> update { x, _ -> x.sky = v } }).el)
        val order = h("div", "seg")
        order.appendChild(btn("To front", "seg-btn") { update { x, list -> x.z = (list.maxOf { it.z }) + 1f } })
        order.appendChild(btn("Up", "seg-btn") { update { x, list -> list.filter { it.z > x.z }.minByOrNull { it.z }?.let { o -> val t = o.z; o.z = x.z; x.z = t } } })
        order.appendChild(btn("Down", "seg-btn") { update { x, list -> list.filter { it.z < x.z }.maxByOrNull { it.z }?.let { o -> val t = o.z; o.z = x.z; x.z = t } } })
        order.appendChild(btn("To back", "seg-btn") { update { x, list -> x.z = (list.minOf { it.z }) - 1f } })
        box.appendChild(h("div", "lbl", "Order (the layout's parts have their own places: a layer can sit between them)"))
        box.appendChild(order)
        box.appendChild(Menu.sliderRow("Place among the card's parts (index)", -20f, 60f, 0.5f, l.z, l.z, { v -> update { x, _ -> x.z = v } }).el)
        val fxOn = (values["style_il${l.id}"] ?: "auto").substringBefore('|').let { it != "auto" && it.isNotBlank() }
        box.appendChild(btn("Layer Effects" + if (fxOn) "   ●" else "", "hot-btn") { Effects.open("style_il${l.id}") { edit(id) } })
        val more = h("div", "seg")
        more.appendChild(btn("Replace…", "seg-btn") { Pick.layerImage(id) })
        more.appendChild(btn("Duplicate", "seg-btn") {
            update { x, list ->
                val c = x.copy(); c.id = ImageLayers.newId(); c.name = x.name + " copy"; c.z = list.maxOf { it.z } + 1f; c.cx += 10f; c.cy += 10f
                App.state.files[x.file]?.let { App.state.files[c.file] = it }
                values["style_il${x.id}"]?.let { values["style_il${c.id}"] = it }
                list.add(c)
                selected = c.id
            }
            edit(selected!!)
        })
        more.appendChild(btn("Delete", "seg-btn danger") {
            Ui.confirm("Delete ${l.name}?", "The layer and its picture are removed from this card.", "Delete") {
                update { x, list -> list.remove(x); App.state.files.remove(x.file); App.state.files.remove(origFile(x)); values.remove("style_il${x.id}") }
                selected = null
                leave()
            }
        })
        box.appendChild(more)
    }

    // ---- Overframe row (inside the Artwork menu) ----

    fun overframeRow(box: dynamic) {
        val ov = all().firstOrNull { it.id == "overframe" }
        if (ov == null) box.appendChild(btn("Choose overframe picture…", "hot-btn") { Pick.layerImage("overframe") })
        else {
            val row = h("div", "seg")
            row.appendChild(btn("Move / size", "seg-btn") { Menu.close(); select("overframe"); edit("overframe") })
            row.appendChild(btn("Erase", "seg-btn") { Menu.close(); select("overframe"); erasing = true; edit("overframe") })
            row.appendChild(btn("Replace…", "seg-btn") { Pick.layerImage("overframe") })
            box.appendChild(row)
        }
    }

    // ---- Eraser ----

    private class Eraser(val layer: Layer, val cv: dynamic, val g: dynamic) {
        fun stroke(lx: Float, ly: Float, size: Float, hard: Float) {
            val bw = (cv.width as Int).toDouble(); val bh = (cv.height as Int).toDouble()
            val ix = (lx + layer.w / 2) / layer.w * bw
            val iy = (ly + layer.h / 2) / layer.h * bh
            val r = size / 2 * bw / layer.w
            val grad = g.createRadialGradient(ix, iy, r * hard, ix, iy, r.coerceAtLeast(0.5))
            grad.addColorStop(0, "rgba(0,0,0,1)")
            grad.addColorStop(1, "rgba(0,0,0,0)")
            g.globalCompositeOperation = "destination-out"
            g.fillStyle = grad
            g.beginPath(); g.arc(ix, iy, r.coerceAtLeast(0.5), 0, 2 * PI); g.fill()
            App.assets?.override(layer.file, cv)
            App.scheduleRender()
        }

        fun finish() {
            val file = layer.file
            val orig = "layers/${layer.id}.orig.png"
            if (!App.state.files.containsKey(orig)) App.state.files[file]?.let { App.state.files[orig] = it }
            Pick.canvasPng(cv.width as Int, cv.height as Int) { gg, _, _ -> gg.drawImage(cv, 0, 0) }.then { png ->
                App.state.files[file] = png
                App.changed()
            }
        }

        companion object {
            fun begin(layer: Layer): Eraser? {
                val bmp = App.assets?.image(layer.file) ?: return null
                val c = h("canvas")
                c.width = bmp.width; c.height = bmp.height
                val g = c.getContext("2d")
                g.drawImage(bmp, 0, 0)
                return Eraser(layer, c, g)
            }
        }
    }
}
