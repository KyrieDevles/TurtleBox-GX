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

    /** Snap moves to the card's (and the canvas's) edges and centre. */
    var snap = true
    /** Image frames: a drag moves the picture inside the frame (Fill) instead of the frame. */
    private var pan = false
    /** Canvases whose layers are folded away in the list. */
    private val folded = HashSet<String>()

    /** [l] with its centre and turn on the card (a layer inside a canvas keeps them in the canvas's frame). */
    private fun world(l: Layer, list: List<Layer> = all()): Layer = ImageLayers.parentOf(l, list)?.let { ImageLayers.toWorld(l, it) } ?: l

    fun select(id: String?) {
        if (selected == id) return
        selected = id
        erasing = false
        pan = false
        placeOverlay()
        refresh()
    }

    // ---- Adding ----

    fun addImage() = Pick.layerImage(null)

    /** "+ Frame": an Image frame (one picture fitted into it) or a Canvas (layers inside it). */
    fun addFrame() {
        Ui.choose("Add a frame", listOf("Image frame: holds one picture (Fit, Fill or Stretch)", "Canvas: holds layers, trimmed at its edge"), -1) { i ->
            addFrameLayer(if (i == 0) "frame" else "canvas")
        }
    }

    private fun addFrameLayer(kind: String) {
        val l = App.layout ?: return
        val list = all()
        val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, list.maxOfOrNull { it.z } ?: 0f)
        val n = list.count { it.kind == kind } + 1
        val layer = Layer(ImageLayers.newId(), (if (kind == "canvas") "Canvas " else "Frame ") + n, top + 1f, kind = kind)
        layer.cx = l.width / 2f; layer.cy = l.height / 2f
        layer.w = l.width * (if (kind == "canvas") 0.6f else 0.45f); layer.h = layer.w
        list.add(layer)
        save(list)
        App.changed()
        selected = layer.id
        edit(layer.id)
    }

    fun addText(parent: String = "") {
        val l = App.layout ?: return
        val list = all()
        val id = ImageLayers.newId()
        val top = maxOf(l.elements.maxOfOrNull { it.index } ?: 0f, list.maxOfOrNull { it.z } ?: 0f)
        val n = list.count { it.isText } + 1
        val canvas = list.firstOrNull { it.id == parent && it.isCanvas }
        val layer = Layer(id, "Text $n", if (canvas != null) (ImageLayers.childrenOf(canvas, list).maxOfOrNull { it.z } ?: 0f) + 1f else top + 1f, kind = "text")
        if (canvas != null) { layer.parent = canvas.id; layer.cx = 0f; layer.cy = 0f } else { layer.cx = l.width / 2f; layer.cy = l.height / 2f }
        layer.w = 120f; layer.h = 30f
        list.add(layer)
        save(list)
        TextLayers.newValues(values, l, id, "Text")
        TextLayers.sync(l, values)
        App.changed()
        selected = id
        Menu.open("layermenu_" + TextLayers.tm(id))
        placeOverlay()
    }

    /** Adds a picture layer (or replaces the picture of [replaceId]; "canvas:<id>" adds one into that canvas). */
    fun store(png: ByteArray, bw: Int, bh: Int, replaceId: String?) {
        val l = App.layout ?: return
        val list = all()
        val existing = list.firstOrNull { it.id == replaceId }
        val canvas = replaceId?.takeIf { it.startsWith("canvas:") }?.let { id -> list.firstOrNull { it.id == id.removePrefix("canvas:") && it.isCanvas } }
        if (canvas != null) {
            // Into a canvas: fitted inside it, in its middle, in front of its other layers.
            val layer = Layer(ImageLayers.newId(), "Layer ${list.size + 1}", (ImageLayers.childrenOf(canvas, list).maxOfOrNull { it.z } ?: 0f) + 1f)
            val k = minOf(canvas.w / bw, canvas.h / bh)
            layer.w = bw * k; layer.h = bh * k; layer.parent = canvas.id
            App.state.files[layer.file] = png
            App.assets?.forget(layer.file)
            list.add(layer)
            selected = layer.id
        } else if (existing != null) {
            App.state.files[existing.file] = png
            App.state.files.remove(origFile(existing))
            App.assets?.forget(existing.file)
            // An image frame keeps its box; the new picture snaps into it.
            if (existing.isFrame) { existing.px = 0f; existing.py = 0f } else ImageLayers.fit(existing, bw, bh, l.width, l.height)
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
        if (replaceId == null || canvas != null) edit(selected ?: return)
        else if (existing != null && editing == existing.id) edit(existing.id)
    }

    private fun origFile(l: Layer) = "layers/${l.id}.orig.png"

    // ---- The list ----

    private var listKey = ""

    private fun extras(l: Layer, list: List<Layer>): String {
        val out = ArrayList<String>()
        when {
            l.isFrame -> out.add(if (App.state.files[l.file] == null) "Empty frame" else "Frame · " + l.fit.replaceFirstChar { it.uppercase() })
            l.isCanvas -> ImageLayers.childrenOf(l, list).size.let { n -> out.add("Canvas · $n layer" + if (n == 1) "" else "s") }
        }
        if (l.opacity < 0.995f) out.add("${(l.opacity * 100).toInt()}%")
        return out.joinToString(" · ")
    }

    fun refresh() {
        if (App.layersBox == null) return
        val list = all()
        val key = list.joinToString("|") { it.id + it.name + it.vis + it.opacity + it.kind + it.parent + it.fit + it.z + (values["text_${TextLayers.tm(it.id)}"] ?: "") + App.state.files.containsKey(it.file) } + "#" + selected + folded.joinToString(",")
        if (key == listKey) return
        listKey = key
        val box = App.layersBox
        clear(box)
        if (list.isEmpty()) box.appendChild(h("div", "muted small", "No layers yet."))
        fun row(l: Layer, order: Int) {
            val child = l.parent.isNotEmpty() && ImageLayers.parentOf(l, list) != null
            val row = h("div", (if (l.id == selected) "layer-row on" else "layer-row") + if (child) " child" else "")
            if (child) row.appendChild(h("span", "layer-order", order.toString()))
            if (l.isCanvas) {
                val fold = h("span", "layer-fold", if (l.id in folded) "▸" else "▾")
                on(fold, "click") { ev -> ev.stopPropagation(); if (!folded.remove(l.id)) folded.add(l.id); refresh() }
                row.appendChild(fold)
            }
            row.appendChild(h("span", "layer-kind", when { l.isText -> "T"; l.isCanvas -> "▦"; l.isFrame -> "▢"; else -> "▣" }))
            val label = if (l.isText) (values["text_${TextLayers.tm(l.id)}"]?.replace(Regex("<[^>]*>"), "")?.take(24)?.let { "“$it”" } ?: l.name) else l.name
            val nm = h("span", "layer-name", label)
            val ex = extras(l, list)
            if (ex.isNotEmpty()) nm.appendChild(h("span", "layer-extra", "  · $ex"))
            row.appendChild(nm)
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
        for (l in ImageLayers.topLevel(list).sortedByDescending { it.z }) {
            row(l, 0)
            if (l.isCanvas && l.id !in folded) {
                val kids = ImageLayers.childrenOf(l, list)
                for ((i, k) in kids.withIndex().reversed()) row(k, i + 1)
            }
        }
    }

    // ---- On the card ----

    /** The layer at a card point (topmost visible), or null. Inside a canvas, its layers come before it. */
    fun hitTest(x: Float, y: Float): Layer? {
        val list = all()
        for (l in ImageLayers.topLevel(list).filter { it.vis }.sortedByDescending { it.z }) {
            if (l.isCanvas) {
                for (k in ImageLayers.childrenOf(l, list).filter { it.vis }.reversed()) {
                    val w = ImageLayers.toWorld(k, l)
                    val (lx, ly) = toLayer(w, x, y)
                    val (cx, cy) = toLayer(l, x, y)
                    if (kotlin.math.abs(lx) <= w.w / 2 && kotlin.math.abs(ly) <= w.h / 2 && kotlin.math.abs(cx) <= l.w / 2 && kotlin.math.abs(cy) <= l.h / 2) return k
                }
            }
            val (lx, ly) = toLayer(l, x, y)
            if (kotlin.math.abs(lx) <= l.w / 2 && kotlin.math.abs(ly) <= l.h / 2) return l
        }
        return null
    }

    /** A card point in the layer's own frame (centred, unrotated, unskewed, unmirrored). [l] is on the card. */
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

    private fun transformOf(l: Layer, s: Double) =
        "translate(${l.cx * s}px, ${l.cy * s}px) rotate(${l.rot}deg) matrix(1, ${l.ky}, ${l.kx}, 1, 0, 0) scale(${if (l.mx) -1 else 1}, ${if (l.fy) -1 else 1}) translate(-50%, -50%)"

    /** Dashed outlines of canvases and empty image frames (only while the layer list shows; never in the picture). */
    private fun drawOutlines(sel: Layer?) {
        val ov = App.overlay ?: return
        val old = ov.querySelectorAll(".frame-outline")
        for (i in 0 until (old.length as Int)) old[i].remove()
        val lb = App.layersBox
        if (lb == null || lb.offsetParent == null) return
        val s = 1.0 / App.cardPerPx()
        val list = all()
        val selParent = sel?.let { ImageLayers.parentOf(it, list) }
        for (l in ImageLayers.topLevel(list).filter { it.vis && it.id != sel?.id && (it.isCanvas || (it.isFrame && App.state.files[it.file] == null)) || it.id == selParent?.id }) {
            val d = h("div", if (l.isCanvas) "frame-outline canvas" else "frame-outline")
            d.style.width = "${l.w * s}px"; d.style.height = "${l.h * s}px"
            d.style.transform = transformOf(l, s)
            ov.appendChild(d)
        }
    }

    fun placeOverlay() {
        if (App.overlay == null) return
        val ov = App.overlay
        val id = selected
        val list = all()
        val raw = id?.let { i -> list.firstOrNull { it.id == i } }
        val cv = App.cardCanvas
        ov.style.left = "${cv.offsetLeft}px"; ov.style.top = "${cv.offsetTop}px"
        ov.style.width = "${cv.offsetWidth}px"; ov.style.height = "${cv.offsetHeight}px"
        if (raw == null) {
            if (!Box.active) clear(ov)
            frame = null; frameKey = ""
            drawOutlines(null)
            return
        }
        val l = world(raw, list)
        val s = 1.0 / App.cardPerPx()
        val key = "$id|$erasing|$pan"
        if (frame == null || frameKey != key) {
            clear(ov)
            val f = h("div", if (erasing) "frame erasing" else if (pan) "frame panning" else "frame")
            ov.appendChild(f)
            frame = f
            frameKey = key
            on(f, "pointerdown") { ev -> startDrag(ev, if (erasing) "erase" else if (pan) "pan" else "move") }
            if (!erasing && !pan) {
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
        f.style.transform = transformOf(l, s)
        drawOutlines(raw)
    }

    /** Snap a moving box's left / centre / right (or top / middle / bottom) to the card's and the canvas's lines. */
    private fun snapped(v: Float, half: Float, horizontal: Boolean, canvas: Layer?): Float {
        val lay = App.layout ?: return v
        val thr = (8.0 * App.cardPerPx()).toFloat()
        val t = ArrayList<Float>()
        if (horizontal) t.addAll(listOf(0f, lay.width / 2f, lay.width)) else t.addAll(listOf(0f, lay.height / 2f, lay.height))
        if (canvas != null && canvas.rot == 0f) {
            if (horizontal) t.addAll(listOf(canvas.cx - canvas.w / 2f, canvas.cx, canvas.cx + canvas.w / 2f))
            else t.addAll(listOf(canvas.cy - canvas.h / 2f, canvas.cy, canvas.cy + canvas.h / 2f))
        }
        var best = 0f
        var bestD = thr
        for (target in t) for (edge in listOf(-half, 0f, half)) {
            val d = target - (v + edge)
            if (kotlin.math.abs(d) < kotlin.math.abs(bestD)) { bestD = d; best = d }
        }
        return if (kotlin.math.abs(bestD) < thr) v + best else v
    }

    private fun startDrag(ev: dynamic, kind: String) {
        ev.stopPropagation()
        ev.preventDefault()
        val id = selected ?: return
        val list0 = all()
        val raw0 = list0.firstOrNull { it.id == id } ?: return
        val parent0 = ImageLayers.parentOf(raw0, list0)
        val start = world(raw0, list0)
        val (px0, py0) = App.toCard(ev.clientX as Double, ev.clientY as Double)
        val (lx0, ly0) = toLayer(start, px0, py0)
        val d0 = hypot(lx0.toDouble(), ly0.toDouble()).coerceAtLeast(1.0)
        val target: dynamic = ev.currentTarget
        target.setPointerCapture(ev.pointerId)
        var moved = false
        val eraser = if (kind == "erase") Eraser.begin(raw0) else null
        eraser?.stroke(lx0, ly0, brush, hardness)
        val picBmp: dynamic = if (kind == "pan") App.assets?.image(raw0.file) else null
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
                    val nw = start.copy()
                    when (kind) {
                        "move" -> {
                            nw.cx = start.cx + (px - px0); nw.cy = start.cy + (py - py0)
                            if (snap && e.altKey != true && nw.rot == 0f) {
                                nw.cx = snapped(nw.cx, nw.w / 2f, true, parent0)
                                nw.cy = snapped(nw.cy, nw.h / 2f, false, parent0)
                            }
                        }
                        "pan" -> if (picBmp != null) {
                            // Moving the picture inside an image frame (Fill).
                            val (ax, ay) = toLayer(start, px0, py0)
                            val (bx, by) = toLayer(start, px, py)
                            val pr = ImageLayers.picRect(start, picBmp.width as Int, picBmp.height as Int)
                            val ox = pr.width - start.w
                            val oy = pr.height - start.h
                            if (ox > 0.5f) nw.px = (start.px - 2f * (bx - ax) / ox).coerceIn(-1f, 1f)
                            if (oy > 0.5f) nw.py = (start.py - 2f * (by - ay) / oy).coerceIn(-1f, 1f)
                        }
                        "scale" -> {
                            val (lx, ly) = toLayer(start, px, py)
                            if (l.isText || l.isFrame || l.isCanvas) {
                                // Areas: each side follows (a canvas's layers stay where they are).
                                nw.w = (kotlin.math.abs(lx) * 2).coerceAtLeast(8f); nw.h = (kotlin.math.abs(ly) * 2).coerceAtLeast(6f)
                            } else {
                                val k = (hypot(lx.toDouble(), ly.toDouble()) / d0).toFloat().coerceAtLeast(0.02f)
                                nw.w = (start.w * k).coerceAtLeast(4f); nw.h = (start.h * k).coerceAtLeast(4f)
                            }
                        }
                        "rotate" -> {
                            var deg = (atan2((py - start.cy).toDouble(), (px - start.cx).toDouble()) * 180 / PI + 90).toFloat()
                            if (e.shiftKey == true) deg = kotlin.math.round(deg / 15f) * 15f
                            else listOf(0f, 90f, 180f, -90f, 270f).firstOrNull { kotlin.math.abs(deg - it) < 2f }?.let { deg = it }
                            nw.rot = ((deg + 540f) % 360f) - 180f
                        }
                    }
                    l.w = nw.w; l.h = nw.h; l.px = nw.px; l.py = nw.py
                    val p = ImageLayers.parentOf(l, list)
                    if (p != null) ImageLayers.setLocal(l, p, nw.cx, nw.cy, nw.rot) else { l.cx = nw.cx; l.cy = nw.cy; l.rot = nw.rot }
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

    /** Puts a layer into a canvas, where it stays where it is on the card (in front of the canvas's other layers). */
    private fun moveInto(id: String) {
        val canvases = all().filter { it.isCanvas }
        fun go(c: Layer) {
            val list = all()
            val l = list.firstOrNull { it.id == id } ?: return
            ImageLayers.setLocal(l, c, l.cx, l.cy, l.rot)
            l.parent = c.id
            l.z = (ImageLayers.childrenOf(c, list).maxOfOrNull { it.z } ?: 0f) + 1f
            save(list)
            folded.remove(c.id)
            App.changed()
            edit(id)
        }
        if (canvases.size == 1) go(canvases[0]) else Ui.choose("Move into which canvas?", canvases.map { it.name }, -1) { i -> go(canvases[i]) }
    }

    private fun removeLayer(list: MutableList<Layer>, x: Layer) {
        list.removeAll { it.id == x.id }
        if (x.isText) TextLayers.removeValues(values, x.id) else values.remove("style_il${x.id}")
        App.state.files.remove(x.file)
        App.state.files.remove(origFile(x))
    }

    fun edit(id: String) {
        val l0 = all().firstOrNull { it.id == id } ?: return
        if (l0.isText) { Menu.open("layermenu_" + TextLayers.tm(id)); return }
        Menu.close()
        editing = id
        selected = id
        if (!l0.isFrame) pan = false
        if (l0.isCanvas) erasing = false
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
        fun leave() { editing = null; erasing = false; pan = false; placeOverlay(); Menu.idle() }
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
        val list0 = all()
        val parent = ImageLayers.parentOf(l, list0)
        val emptyFrame = l.isFrame && App.state.files[l.file] == null
        // Mode: move or erase (pictures only); Snap.
        val mode = h("div", "seg")
        mode.appendChild(btn("MOVE", if (!erasing) "seg-btn on" else "seg-btn") { erasing = false; edit(id) })
        if (!l.isCanvas && !emptyFrame) mode.appendChild(btn("ERASE", if (erasing) "seg-btn on" else "seg-btn") { erasing = true; pan = false; edit(id) })
        mode.appendChild(btn("SNAP", if (snap) "seg-btn on" else "seg-btn") { snap = !snap; edit(id) })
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
        if (l.isFrame) {
            // Image frame: its picture and how it sits in the box.
            box.appendChild(btn(if (emptyFrame) "Choose picture…" else "Replace picture…", "hot-btn") { Pick.layerImage(id) })
            if (!emptyFrame) {
                val fits = h("div", "seg")
                for ((m, t) in listOf("fit" to "Fit", "fill" to "Fill", "stretch" to "Stretch")) {
                    fits.appendChild(btn(t, if (l.fit == m) "seg-btn on" else "seg-btn") { update { x, _ -> x.fit = m }; if (m != "fill") pan = false; edit(id) })
                }
                fits.appendChild(btn("Pan", if (pan) "seg-btn on" else "seg-btn") {
                    pan = !pan
                    erasing = false
                    if (pan && l.fit != "fill") update { x, _ -> x.fit = "fill" }
                    edit(id)
                })
                box.appendChild(fits)
                if (pan) box.appendChild(h("p", "muted small", "Drag on the frame to move the picture inside it."))
            }
        }
        if (l.isCanvas) {
            box.appendChild(h("p", "muted small", "Layers inside a canvas move and turn with it and are trimmed at its edge. Resizing it keeps them where they are."))
            val adds = h("div", "seg")
            adds.appendChild(btn("+ Image inside", "seg-btn") { Pick.layerImage("canvas:$id") })
            adds.appendChild(btn("+ Text inside", "seg-btn") { addText(id) })
            box.appendChild(adds)
        }
        box.appendChild(h("div", "lbl", "Name"))
        val nameIn = h("input", "field")
        nameIn.value = l.name
        on(nameIn, "change") { update { x, _ -> x.name = (nameIn.value as String).ifBlank { x.name } } }
        box.appendChild(nameIn)
        box.appendChild(Menu.sliderRow("Opacity %", 0f, 100f, 1f, l.opacity * 100f, 100f, { v -> update { x, _ -> x.opacity = v / 100f } }).el)
        box.appendChild(Menu.sliderRow("Rotation", -180f, 180f, 0.5f, world(l, list0).rot, 0f, { v -> update { x, ls -> val pp = ImageLayers.parentOf(x, ls); if (pp != null) x.rot = v - pp.rot else x.rot = v } }).el)
        val shape = h("div", "grid4")
        val wl = world(l, list0)
        fun numField(label: String, v: Float, set: (Layer, Float) -> Unit) {
            val c = h("label", "mini")
            c.appendChild(h("span", null, label))
            val i = h("input", "num")
            i.value = fmtNum(v)
            on(i, "change") { (i.value as String).toFloatOrNull()?.let { n -> update { x, _ -> set(x, n) } } }
            c.appendChild(i)
            shape.appendChild(c)
        }
        // X / Y on the card, also for a layer inside a canvas.
        fun setWorld(x: Layer, cx: Float?, cy: Float?) {
            val ls = all()
            val pp = ImageLayers.parentOf(x, ls)
            if (pp == null) { cx?.let { x.cx = it }; cy?.let { x.cy = it }; return }
            val w = ImageLayers.toWorld(x, pp)
            ImageLayers.setLocal(x, pp, cx ?: w.cx, cy ?: w.cy, w.rot)
        }
        val area = l.isText || l.isFrame || l.isCanvas
        numField("X", wl.cx) { x, n -> setWorld(x, n, null) }
        numField("Y", wl.cy) { x, n -> setWorld(x, null, n) }
        numField("W", l.w) { x, n -> val k = n / x.w; x.w = n; if (!area) x.h *= k }
        numField("H", l.h) { x, n -> val k = n / x.h; x.h = n; if (!area) x.w *= k }
        box.appendChild(shape)
        val tools = h("div", "seg")
        if (!l.isCanvas) {
            tools.appendChild(btn("Mirror", if (l.mx) "seg-btn on" else "seg-btn") { update { x, _ -> x.mx = !x.mx }; edit(id) })
            tools.appendChild(btn("Flip", if (l.fy) "seg-btn on" else "seg-btn") { update { x, _ -> x.fy = !x.fy }; edit(id) })
        }
        tools.appendChild(btn("Centre", "seg-btn") {
            val lay = App.layout!!
            update { x, ls -> val pp = ImageLayers.parentOf(x, ls); if (pp != null) { x.cx = 0f; x.cy = 0f } else { x.cx = lay.width / 2; x.cy = lay.height / 2 } }
            edit(id)
        })
        if (!l.isCanvas && !l.isFrame) tools.appendChild(btn("Fit", "seg-btn") {
            val png = App.state.files[l.file] ?: return@btn
            Pick.decode(png).then { bmp: dynamic -> if (bmp != null) { val lay = App.layout!!; update { x, _ -> ImageLayers.fit(x, bmp.width as Int, bmp.height as Int, lay.width, lay.height) }; edit(id) } }
        })
        box.appendChild(tools)
        if (!l.isCanvas) {
            box.appendChild(Menu.sliderRow("Skew H", -60f, 60f, 0.5f, l.skx, 0f, { v -> update { x, _ -> x.skx = v } }).el)
            box.appendChild(Menu.sliderRow("Skew V", -60f, 60f, 0.5f, l.sky, 0f, { v -> update { x, _ -> x.sky = v } }).el)
        }
        // Order: among the canvas's layers for a layer inside one, else among all.
        fun siblings(x: Layer, ls: List<Layer>) = if (x.parent.isNotEmpty() && ImageLayers.parentOf(x, ls) != null) ls.filter { it.parent == x.parent } else ImageLayers.topLevel(ls)
        val order = h("div", "seg")
        order.appendChild(btn("To front", "seg-btn") { update { x, ls -> x.z = (siblings(x, ls).maxOf { it.z }) + 1f } })
        order.appendChild(btn("Up", "seg-btn") { update { x, ls -> siblings(x, ls).filter { it.z > x.z }.minByOrNull { it.z }?.let { o -> val t = o.z; o.z = x.z; x.z = t } } })
        order.appendChild(btn("Down", "seg-btn") { update { x, ls -> siblings(x, ls).filter { it.z < x.z }.maxByOrNull { it.z }?.let { o -> val t = o.z; o.z = x.z; x.z = t } } })
        order.appendChild(btn("To back", "seg-btn") { update { x, ls -> x.z = (siblings(x, ls).minOf { it.z }) - 1f } })
        if (parent != null) {
            box.appendChild(h("div", "lbl", "Order in canvas"))
            box.appendChild(order)
        } else {
            box.appendChild(h("div", "lbl", "Order (the layout's parts have their own places: a layer can sit between them)"))
            box.appendChild(order)
            box.appendChild(Menu.sliderRow("Place among the card's parts (index)", -20f, 60f, 0.5f, l.z, l.z, { v -> update { x, _ -> x.z = v } }).el)
        }
        if (!l.isCanvas && !emptyFrame) {
            val fxOn = (values["style_il${l.id}"] ?: "auto").substringBefore('|').let { it != "auto" && it.isNotBlank() }
            box.appendChild(btn("Layer Effects" + if (fxOn) "   ●" else "", "hot-btn") { Effects.open("style_il${l.id}") { edit(id) } })
        }
        // Canvas membership and Make frame.
        val canvasRow = h("div", "seg")
        if (parent != null) canvasRow.appendChild(btn("Move out of canvas", "seg-btn") {
            update { x, ls ->
                val pp = ImageLayers.parentOf(x, ls)
                if (pp != null) { val w = ImageLayers.toWorld(x, pp); x.cx = w.cx; x.cy = w.cy; x.rot = w.rot; x.parent = ""; x.z = pp.z + 0.5f }
            }
            edit(id)
        }) else if (!l.isCanvas && l.id != "overframe" && list0.any { it.isCanvas }) canvasRow.appendChild(btn("Move into canvas…", "seg-btn") { moveInto(id) })
        if (l.kind == "image" && parent == null && l.id != "overframe") canvasRow.appendChild(btn("Make frame", "seg-btn") {
            // The picture's box becomes an image frame, looking the same (Fit if its shape is unchanged, else Stretch).
            val bmp: dynamic = App.assets?.image(l.file)
            update { x, _ ->
                var same = true
                if (bmp != null) same = kotlin.math.abs((x.w / x.h) / ((bmp.width as Int).toFloat() / (bmp.height as Int)) - 1f) < 0.01f
                x.kind = "frame"; x.fit = if (same) "fit" else "stretch"; x.px = 0f; x.py = 0f
            }
            edit(id)
        })
        if ((canvasRow.childElementCount as Int) > 0) box.appendChild(canvasRow)
        val more = h("div", "seg")
        if (!l.isCanvas && !l.isFrame) more.appendChild(btn("Replace…", "seg-btn") { Pick.layerImage(id) })
        more.appendChild(btn("Duplicate", "seg-btn") {
            update { x, ls ->
                val c = x.copy(); c.id = ImageLayers.newId(); c.name = x.name + " copy"; c.z = siblings(x, ls).maxOf { it.z } + 1f; c.cx += 10f; c.cy += 10f
                App.state.files[x.file]?.let { App.state.files[c.file] = it }
                values["style_il${x.id}"]?.let { values["style_il${c.id}"] = it }
                ls.add(c)
                if (x.isCanvas) for (k in ImageLayers.childrenOf(x, ls)) {
                    val kc = k.copy(); kc.id = ImageLayers.newId(); kc.parent = c.id
                    if (k.isText) TextLayers.copyValues(values, k.id, kc.id) else {
                        App.state.files[k.file]?.let { App.state.files[kc.file] = it }
                        values["style_il${k.id}"]?.let { values["style_il${kc.id}"] = it }
                    }
                    ls.add(kc)
                }
                selected = c.id
            }
            App.layout?.let { TextLayers.sync(it, values) }
            edit(selected!!)
        })
        more.appendChild(btn("Delete", "seg-btn danger") {
            val kids = if (l.isCanvas) ImageLayers.childrenOf(l, all()) else emptyList()
            if (kids.isNotEmpty()) {
                Ui.choose("Delete ${l.name}? It has ${kids.size} layer${if (kids.size == 1) "" else "s"} inside.", listOf("Delete all", "Keep the layers on the card"), -1) { i ->
                    update { x, ls ->
                        if (i == 0) for (k in ImageLayers.childrenOf(x, ls)) removeLayer(ls, k)
                        else for (k in ls.filter { it.parent == x.id }) { val w = ImageLayers.toWorld(k, x); k.cx = w.cx; k.cy = w.cy; k.rot = w.rot; k.parent = ""; k.z = x.z + 0.5f + k.z / 1000f }
                        removeLayer(ls, x)
                    }
                    selected = null
                    leave()
                }
            } else Ui.confirm("Delete ${l.name}?", "The layer and its picture are removed from this card.", "Delete") {
                update { x, ls -> removeLayer(ls, x) }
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
            // Through the picture's place (an image frame's picture may be bigger than, or inside, its box).
            val pr = ImageLayers.picRect(layer, bw.toInt(), bh.toInt())
            val ix = (lx - pr.left) / pr.width * bw
            val iy = (ly - pr.top) / pr.height * bh
            val r = size / 2 * bw / pr.width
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
