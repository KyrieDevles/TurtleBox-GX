package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Ctx
import com.kyriedevles.turtleboxgx.Expr
import kotlin.js.Promise

/** Picture and font files chosen from the computer: card pictures (cropped to their box), layers, fonts, patterns. */
object Pick {
    /** An image or font setting of the layout. */
    fun forField(key: String) {
        val l = App.layout ?: return
        if (key == "overframe") return layerImage("overframe")
        val d = l.datas[key]
        val font = d?.type == "fontfile" || d?.type == "fontchoice"
        if (font) {
            Ui.pickFiles(".ttf,.otf,font/ttf,font/otf") { fs ->
                storeFont(fs[0]).then { file ->
                    if (file == null) return@then
                    val target = key.replaceFirst("fontimport_", "font_")
                    App.state.values[target] = file
                    App.changed()
                    Ui.toast("Imported ${file.substringAfterLast('/').substringBeforeLast('.')}")
                    // Reopen the menu the font belongs to.
                    TextLayers.ownerOf(key)?.let { Menu.open("layermenu_" + TextLayers.tm(it)); return@then }
                    Menu.current?.let { Menu.open(it) }
                }
            }
            return
        }
        Ui.pickFiles("image/*") { fs ->
            Ui.readFile(fs[0]).then { bytes ->
                val def = d?.default ?: ""
                var fileName = Ctx(l, App.state.values).sub(def).ifBlank { "$key.png" }
                if (!fileName.contains('.')) fileName += ".png"
                fun store(png: ByteArray) {
                    App.assets?.forget(fileName)
                    App.state.files[fileName] = png
                    App.state.values[key] = fileName
                    App.changed()
                    Menu.refreshThumb(key)
                }
                val aspect = artAspect(key)
                decode(bytes).then { bmp: dynamic ->
                    if (bmp == null) { Ui.toast("That file is not a picture."); return@then }
                    if (aspect == null) toPng(bytes, bmp).then { store(it) }
                    else Crop.show(bmp, aspect, onCrop = { png -> store(png) }, onWhole = { toPng(bytes, bmp).then { store(it) } })
                }
            }
        }
    }

    /** Width / height of the box this picture is drawn in now, or null. */
    private fun artAspect(key: String): Float? {
        val l = App.layout ?: return null
        // crop="w/h" (or a number) on the data: always that shape.
        l.datas[key]?.crop?.let { return it }
        val ctx = Ctx(l, App.state.values)
        for (e in l.elements) {
            if (e.kind != "image" || e.resolve("click", ctx) != key) continue
            for (c in e.sizes) {
                val w = c.whenExpr
                if (w == null || Expr.eval(w, ctx)) {
                    val r = c.value
                    if (r.width > 0f && r.height > 0f) return r.width / r.height
                }
            }
        }
        return null
    }

    fun decode(bytes: ByteArray): Promise<dynamic> {
        val f: dynamic = js("(function(u){ return createImageBitmap(new Blob([u])).then(function(b){ return b; }, function(){ return null; }); })")
        return f(bytes.toUint8()).unsafeCast<Promise<dynamic>>()
    }

    /** PNG bytes: a PNG is kept as it is; anything else is redrawn (at most 2000 px on its long side when huge). */
    fun toPng(bytes: ByteArray, bmp: dynamic): Promise<ByteArray> {
        if (bytes.size > 8 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) return Promise.resolve(bytes)
        val bw = bmp.width as Int; val bh = bmp.height as Int
        val k = minOf(1.0, 4000.0 / maxOf(bw, bh))
        return canvasPng(kotlin.math.round(bw * k).toInt(), kotlin.math.round(bh * k).toInt()) { g, w, hh -> g.drawImage(bmp, 0, 0, w, hh) }
    }

    fun canvasPng(w: Int, hh: Int, draw: (dynamic, Int, Int) -> Unit): Promise<ByteArray> {
        val c = h("canvas")
        c.width = w; c.height = hh
        val g = c.getContext("2d")
        g.imageSmoothingQuality = "high"
        draw(g, w, hh)
        return Promise { res, _ ->
            c.toBlob({ blob: dynamic -> (blob.arrayBuffer() as Promise<ArrayBuffer>).then { res(it.toBytes()) } }, "image/png")
        }
    }

    /** A picture as a layer (or the Overframe picture). */
    fun layerImage(replaceId: String?) {
        Ui.pickFiles("image/*") { fs ->
            Ui.readFile(fs[0]).then { bytes ->
                decode(bytes).then { bmp: dynamic ->
                    if (bmp == null) { Ui.toast("That file is not a picture."); return@then }
                    // The crop screen first, in the frame's or canvas's shape (else the card's); "whole" keeps it all.
                    val l = App.layout
                    val list = ImageLayers.read(App.state.values)
                    val target = list.firstOrNull { (it.id == replaceId && it.isFrame) || ("canvas:" + it.id == replaceId && it.isCanvas) }
                    val aspect = target?.let { it.w / it.h } ?: l?.let { it.width / it.height } ?: 1f
                    fun keep(png: ByteArray) {
                        decode(png).then { b2: dynamic -> if (b2 != null) Layers.store(png, b2.width as Int, b2.height as Int, replaceId) }
                    }
                    if (replaceId == "overframe") toPng(bytes, bmp).then { png -> Layers.store(png, bmp.width as Int, bmp.height as Int, replaceId) }
                    else Crop.show(bmp, aspect, onCrop = { png -> keep(png) }, onWhole = { toPng(bytes, bmp).then { png -> Layers.store(png, bmp.width as Int, bmp.height as Int, replaceId) } })
                }
            }
        }
    }

    /** Stores a font in the card (fonts/...), checking it loads. Resolves to its path, or null. */
    fun storeFont(f: dynamic): Promise<String?> = Ui.readFile(f).then { bytes ->
        var name = (f.name as String).substringAfterLast('/')
        if (!name.endsWith(".ttf", true) && !name.endsWith(".otf", true)) {
            name += if (bytes.size >= 4 && bytes[0] == 'O'.code.toByte() && bytes[1] == 'T'.code.toByte()) ".otf" else ".ttf"
        }
        val file = TextLayers.FONT_DIR + name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        if (FontInfo.parse(bytes) == null) { Ui.toast("That file is not a font."); null }
        else { App.state.files[file] = bytes; file }
    }

    /** A pattern picture for Layer Effects, stored under patterns/. */
    fun pattern(done: (String?) -> Unit) {
        Ui.pickFiles("image/*") { fs ->
            Ui.readFile(fs[0]).then { bytes ->
                decode(bytes).then { bmp: dynamic ->
                    if (bmp == null) { Ui.toast("That file is not a picture."); done(null); return@then }
                    val name = (fs[0].name as String).substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_")
                    val file = Effects.PATTERN_DIR + (if (name.contains('.')) name else "$name.png")
                    App.state.files[file] = bytes
                    App.assets?.forget(file)
                    done(file)
                }
            }
        }
    }
}

/** The fonts offered in menus: the layout's named fonts, every font in the layout files, and the card's own. */
object Fonts {
    fun items(): List<Pair<String, String>> {
        val l = App.layout ?: return emptyList()
        val own = App.state.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
        return TextLayers.fontItems(l, own + (App.assets?.fontFiles() ?: emptyList()))
    }

    fun chooser(title: String, current: String, allowDefault: Boolean, onImport: () -> Unit, pick: (String) -> Unit) {
        val all = items()
        val list = h("div", "choice-list")
        var close: () -> Unit = {}
        list.appendChild(btn("+  Import font…", "hot-btn") { close(); onImport() })
        val chosen = all.firstOrNull { it.first == current }?.second ?: current
        val entries = (if (allowDefault) listOf("Default" to "") else emptyList()) + all
        for ((label, v) in entries) {
            val line = h("div", if (v == chosen) "choice on with-x" else "choice with-x")
            val main = btn(label, "choice-main") { close(); pick(v) }
            line.appendChild(main)
            if (v.startsWith(TextLayers.FONT_DIR, true) && App.state.files.containsKey(v)) {
                line.appendChild(btn("✕", "choice-x") {
                    Ui.confirm("Delete $label?", "It is removed from this card's file. Text that uses it goes back to its usual font.", "Delete") {
                        Menu.trackFiles()
                        App.state.files.remove(v)
                        for (k in App.state.values.filterValues { it == v }.keys.toList()) App.state.values.remove(k)
                        line.remove()
                        App.changed()
                    }
                })
            }
            list.appendChild(line)
        }
        close = Ui.modal(title, list, listOf(Triple("Cancel", false) { true }))
    }
}
