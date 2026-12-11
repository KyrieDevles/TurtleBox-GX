package com.kyriedevles.turtleboxgx.web

/** Crops a picture to the shape of its box: drag to move, slider or wheel to zoom. */
object Crop {
    fun show(bmp: dynamic, aspect: Float, onCrop: (ByteArray) -> Unit, onWhole: () -> Unit) {
        val bw = (bmp.width as Number).toDouble()
        val bh = (bmp.height as Number).toDouble()
        val maxW = minOf(520.0, (window.innerWidth as Number).toDouble() - 80)
        val maxH = minOf(480.0, (window.innerHeight as Number).toDouble() - 300)
        var vw = maxW
        var vh = vw / aspect
        if (vh > maxH) { vh = maxH; vw = vh * aspect }
        val cover = maxOf(vw / bw, vh / bh)
        var zoom = 1.0
        var ox = (vw - bw * cover) / 2
        var oy = (vh - bh * cover) / 2
        val box = h("div", "crop")
        val cv = h("canvas", "crop-canvas")
        val dpr = (window.devicePixelRatio as? Number)?.toDouble() ?: 1.0
        cv.width = kotlin.math.round(vw * dpr).toInt(); cv.height = kotlin.math.round(vh * dpr).toInt()
        cv.style.width = "${vw}px"; cv.style.height = "${vh}px"
        val g = cv.getContext("2d")
        fun s() = cover * zoom
        fun clamp() {
            ox = ox.coerceIn(vw - bw * s(), 0.0)
            oy = oy.coerceIn(vh - bh * s(), 0.0)
        }
        fun draw() {
            g.setTransform(dpr, 0, 0, dpr, 0, 0)
            g.clearRect(0, 0, vw, vh)
            g.imageSmoothingQuality = "high"
            g.drawImage(bmp, ox, oy, bw * s(), bh * s())
            g.strokeStyle = "rgba(255,255,255,0.35)"
            g.lineWidth = 1
            for (i in 1..2) {
                g.beginPath(); g.moveTo(vw * i / 3, 0); g.lineTo(vw * i / 3, vh); g.stroke()
                g.beginPath(); g.moveTo(0, vh * i / 3); g.lineTo(vw, vh * i / 3); g.stroke()
            }
        }
        fun zoomTo(z: Double, cx: Double = vw / 2, cy: Double = vh / 2) {
            val ix = (cx - ox) / s(); val iy = (cy - oy) / s()
            zoom = z.coerceIn(1.0, 8.0)
            ox = cx - ix * s(); oy = cy - iy * s()
            clamp(); draw()
        }
        var dragging = false
        var lx = 0.0; var ly = 0.0
        on(cv, "pointerdown") { ev -> dragging = true; lx = ev.clientX as Double; ly = ev.clientY as Double; cv.setPointerCapture(ev.pointerId) }
        on(cv, "pointermove") { ev ->
            if (!dragging) return@on
            ox += (ev.clientX as Double) - lx; oy += (ev.clientY as Double) - ly
            lx = ev.clientX as Double; ly = ev.clientY as Double
            clamp(); draw()
        }
        on(cv, "pointerup") { dragging = false }
        val slider = h("input", "range")
        slider.type = "range"; slider.min = 1; slider.max = 8; slider.step = 0.01; slider.value = 1
        on(cv, "wheel") { ev ->
            ev.preventDefault()
            val r: dynamic = cv.getBoundingClientRect()
            zoomTo(zoom * (if ((ev.deltaY as Double) < 0) 1.1 else 1 / 1.1), (ev.clientX as Double) - (r.left as Double), (ev.clientY as Double) - (r.top as Double))
            slider.value = zoom
        }
        on(slider, "input") { zoomTo((slider.value as String).toDouble()) }
        box.appendChild(cv)
        val zr = h("div", "row-line")
        zr.appendChild(h("span", "lbl", "Zoom"))
        zr.appendChild(slider)
        box.appendChild(zr)
        box.appendChild(h("p", "muted small", "Drag the picture to place it in the box."))
        draw()
        Ui.modal("Crop artwork", box, listOf(
            Triple("Cancel", false) { true },
            Triple("Use whole picture", false) { onWhole(); true },
            Triple("Crop", true) {
                // The chosen part at the picture's own resolution (at most 3000 px wide).
                val sx = -ox / s(); val sy = -oy / s(); val sw = vw / s(); val sh = vh / s()
                val k = minOf(1.0, 3000.0 / sw)
                val outW = kotlin.math.round(sw * k).toInt().coerceAtLeast(1)
                val outH = kotlin.math.round(sh * k).toInt().coerceAtLeast(1)
                Pick.canvasPng(outW, outH) { gg, w, hh -> gg.drawImage(bmp, sx, sy, sw, sh, 0, 0, w, hh) }.then { onCrop(it) }
                true
            },
        ), wide = true)
    }
}
