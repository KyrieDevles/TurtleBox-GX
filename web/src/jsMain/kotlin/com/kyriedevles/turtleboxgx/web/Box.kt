package com.kyriedevles.turtleboxgx.web

/** Moving and resizing a layout text box (type="box": "left,top,width,height" in card px) on the card. */
object Box {
    var active = false
    private var name = ""
    private var rect = Rect(0f, 0f, 0f, 0f)
    private var natural: Rect? = null
    private var old: String? = null
    private var after: () -> Unit = {}
    private var el: dynamic = null

    fun start(key: String, then: () -> Unit) {
        if (key.startsWith("box_tl")) {
            // A box text layer's box is the layer itself: its frame resizes it.
            Menu.close()
            val id = key.removePrefix("box_tl")
            val v = App.state.values
            val t = "tl$id"
            if (TextLayers.isPoint(v, id) && v["squeeze_$t"] == "on") {
                // Point text with Squeeze to width: the layer's box becomes the squeeze width, on its anchored side.
                val list = ImageLayers.read(v)
                list.firstOrNull { it.id == id }?.let { l ->
                    val sw = v["squeezew_$t"]?.toFloatOrNull()?.takeIf { it > 0f } ?: l.w
                    val anchor = when ((v["halign_$t"] ?: "").lowercase()) { "hcenter", "center", "justcenter" -> 1; "right", "justright" -> 2; else -> 0 }
                    val shift = when (anchor) { 0 -> (sw - l.w) / 2f; 2 -> (l.w - sw) / 2f; else -> 0f }
                    val a = l.rot * kotlin.math.PI / 180.0
                    l.cx += (shift * kotlin.math.cos(a)).toFloat()
                    l.cy += (shift * kotlin.math.sin(a)).toFloat()
                    l.w = sw
                    v["squeezew_$t"] = "0"
                    ImageLayers.write(v, list)
                    App.changed()
                }
            }
            Layers.select(id)
            Ui.toast("Drag the frame's corners to resize the text box.")
            return
        }
        val st = App.state
        old = st.values[key]
        natural = App.boxes[key]?.let { Rect(it.left, it.top, it.right, it.bottom) }
        val cur = old?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }?.takeIf { it.size == 4 && it[2] > 0f && it[3] > 0f }
            ?.let { Rect(it[0], it[1], it[0] + it[2], it[1] + it[3]) } ?: natural?.let { Rect(it.left, it.top, it.right, it.bottom) }
        if (cur == null) { Ui.toast("This card has no text box to move."); return }
        Menu.close()
        Layers.select(null)
        name = key
        rect = cur
        after = then
        active = true
        place()
        val p = App.panel
        clear(p)
        p.classList.add("open")
        p.appendChild(h("div", "panel-bar"))
        val head = h("div", "panel-head")
        head.appendChild(h("h1", "panel-title", "TEXT BOX"))
        val plate = h("div", "plate")
        plate.appendChild(btn("CLOSE", "plate-btn") { cancel() })
        plate.appendChild(h("span", "plate-sep"))
        plate.appendChild(btn("SAVE", "plate-btn hot") { finish() })
        head.appendChild(plate)
        p.appendChild(head)
        val body = h("div", "panel-scroll")
        body.appendChild(h("p", "muted", "Drag inside the box to move it. Drag a corner or edge handle to resize it."))
        body.appendChild(btn("Reset to the layout's place", "hot-btn") {
            App.state.values.remove(name)
            natural?.let { rect = Rect(it.left, it.top, it.right, it.bottom) }
            place(); App.changed()
        })
        p.appendChild(body)
    }

    private fun write() {
        App.state.values[name] = listOf(rect.left, rect.top, rect.width, rect.height).joinToString(",") { kotlin.math.round(it).toInt().toString() }
        App.scheduleRender()
    }

    fun cancel() {
        if (!active) return
        if (old == null) App.state.values.remove(name) else App.state.values[name] = old!!
        end()
    }

    private fun finish() { end() }

    private fun end() {
        active = false
        el?.remove(); el = null
        App.changed()
        after()
    }

    fun place() {
        if (!active || App.overlay == null) return
        val ov = App.overlay
        val cv = App.cardCanvas
        ov.style.left = "${cv.offsetLeft}px"; ov.style.top = "${cv.offsetTop}px"
        ov.style.width = "${cv.offsetWidth}px"; ov.style.height = "${cv.offsetHeight}px"
        val s = 1.0 / App.cardPerPx()
        if (el == null) {
            val f = h("div", "frame box")
            on(f, "pointerdown") { ev -> drag(ev, "m") }
            for (c in listOf("nw", "n", "ne", "e", "se", "s", "sw", "w")) {
                val hd = h("div", "handle $c")
                on(hd, "pointerdown") { ev -> drag(ev, c) }
                f.appendChild(hd)
            }
            ov.appendChild(f)
            el = f
        }
        val f = el
        f.style.width = "${rect.width * s}px"; f.style.height = "${rect.height * s}px"
        f.style.transform = "translate(${rect.left * s}px, ${rect.top * s}px)"
    }

    private fun drag(ev: dynamic, kind: String) {
        ev.stopPropagation(); ev.preventDefault()
        val (x0, y0) = App.toCard(ev.clientX as Double, ev.clientY as Double)
        val r0 = Rect(rect.left, rect.top, rect.right, rect.bottom)
        val l = App.layout ?: return
        val u = l.unit
        val target: dynamic = ev.currentTarget
        target.setPointerCapture(ev.pointerId)
        val move: (dynamic) -> Unit = move@{ e ->
            val (x, y) = App.toCard(e.clientX as Double, e.clientY as Double)
            val dx = x - x0; val dy = y - y0
            val r = Rect(r0.left, r0.top, r0.right, r0.bottom)
            if (kind == "m") { r.left += dx; r.right += dx; r.top += dy; r.bottom += dy }
            if ('w' in kind) r.left = minOf(r0.left + dx, r.right - 4f * u)
            if ('e' in kind) r.right = maxOf(r0.right + dx, r.left + 4f * u)
            if ('n' in kind) r.top = minOf(r0.top + dy, r.bottom - 4f * u)
            if ('s' in kind) r.bottom = maxOf(r0.bottom + dy, r.top + 4f * u)
            if (r.left < -l.width || r.top < -l.height) return@move
            rect = r
            place()
            write()
        }
        lateinit var up: (dynamic) -> Unit
        up = { _ ->
            target.removeEventListener("pointermove", move)
            target.removeEventListener("pointerup", up)
            Layers.dragged = true
            later(50) { Layers.dragged = false }
        }
        target.addEventListener("pointermove", move)
        target.addEventListener("pointerup", up)
    }
}
