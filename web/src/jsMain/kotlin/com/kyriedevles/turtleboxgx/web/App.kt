package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Ctx
import com.kyriedevles.turtleboxgx.Expr
import com.kyriedevles.turtleboxgx.Layout
import com.kyriedevles.turtleboxgx.LayoutParser
import com.kyriedevles.turtleboxgx.LayoutUnits
import com.kyriedevles.turtleboxgx.NameCheck
import com.kyriedevles.turtleboxgx.Templates
import com.kyriedevles.turtleboxgx.Tile
import kotlin.js.Promise

const val APP_VERSION = "web 1.0"

fun fetchBytes(url: String): Promise<ByteArray?> {
    val f: dynamic = js("(function(u){ return fetch(u).then(function(r){ return r.ok ? r.arrayBuffer() : null; }, function(){ return null; }); })")
    return (f(url) as Promise<ArrayBuffer?>).then { b -> b?.toBytes() }
}

/** Fetches with a progress callback (bytes so far, total or 0). */
fun fetchProgress(url: String, progress: (Double, Double) -> Unit): Promise<ByteArray?> {
    val f: dynamic = js("""(function(u, p){
        return fetch(u).then(function(r){
            if (!r.ok) return null;
            var total = +(r.headers.get('content-length') || 0);
            if (!r.body || !r.body.getReader) return r.arrayBuffer();
            var reader = r.body.getReader(); var chunks = []; var got = 0;
            function pump(){ return reader.read().then(function(x){
                if (x.done) { var out = new Uint8Array(got); var o = 0; for (var i = 0; i < chunks.length; i++) { out.set(chunks[i], o); o += chunks[i].length; } return out.buffer; }
                chunks.push(x.value); got += x.value.length; p(got, total); return pump(); }); }
            return pump();
        }, function(){ return null; });
    })""")
    return (f(url) { a: Double, b: Double -> progress(a, b) } as Promise<ArrayBuffer?>).then { b -> b?.toBytes() }
}

fun fetchText(url: String): Promise<String?> = fetchBytes(url).then { b -> b?.let { utf8(it) } }

external fun decodeURIComponent(s: String): String

fun main() {
    val q = window.location.search as String
    if (q.contains("test=1")) return testRender()
    App.start()
}

/** A template the site offers or the user loaded: its XML and where its pictures are. */
class TplSource(val info: Templates.Info, val zipUrl: String?, val stored: Boolean)

object App {
    var layout: Layout? = null
    var baseXml = ""
    var layoutZip: ZipReader? = null
    var layoutLabel = ""
    var layoutCustom = false
    val templates = LinkedHashMap<String, TplSource>()
    private val tplZips = HashMap<String, ZipReader?>()
    var template = ""
    var templateNotes: List<String> = emptyList()
    var undefinedNames: List<String> = emptyList()
    var state = CardState()
    var assets: WebAssets? = null
    var hits: List<Hit> = emptyList()
    var boxes: Map<String, Rect> = emptyMap()
    var fitGroups: List<FitGroup> = emptyList()
    var lastRenderer: WebRenderer? = null
    var hideLayerId: String? = null
    /** Library id of the card being edited (null = not saved there yet). */
    var libraryId: String? = null

    var root: dynamic = null
    var cardCanvas: dynamic = null
    var cardWrap: dynamic = null
    var overlay: dynamic = null
    var tilesBox: dynamic = null
    var layersBox: dynamic = null
    var panel: dynamic = null
    var statusLine: dynamic = null
    var pageBox: dynamic = null
    var cardPage: dynamic = null
    var zoomLabel: dynamic = null
    var templateBtn: dynamic = null
    var zoom = Prefs.get("zoom")?.toDoubleOrNull() ?: 0.0 // 0 = fit
    var page = "card"

    /** Listeners for the menu panel (fit status) after each drawing. */
    var afterRender: (() -> Unit)? = null

    // ---- Start ----

    fun start() {
        root = document.getElementById("app") ?: document.body
        clear(root)
        val load = h("div", "loading")
        load.appendChild(h("div", "brand big", "TURTLEBOX"))
        val msg = h("div", "muted", "Loading the layout…")
        load.appendChild(msg)
        val bar = h("div", "progress")
        val fill = h("div", "progress-fill")
        bar.appendChild(fill)
        load.appendChild(bar)
        root.appendChild(load)
        fun prog(a: Double, b: Double) {
            if (b > 0) fill.style.width = "${(a / b * 100).toInt()}%"
            msg.textContent = "Loading the layout… ${fmtMb(a)}" + (if (b > 0) " of ${fmtMb(b)}" else "")
        }
        loadLayout(::prog).then { ok ->
            if (!ok) {
                msg.textContent = "Could not load the layout. Check your connection, or load your own layout files on the Layouts page."
                load.appendChild(btn("Open the Layouts page", "btn hot") { buildShell(); showPage("layouts") })
                return@then
            }
            buildShell()
            restore()
        }
    }

    private fun fmtMb(b: Double) = "${(b / 1048576.0 * 10).toInt() / 10.0} MB"

    /** site.json lists the layout and templates the site carries (written by the deploy step). */
    private fun loadLayout(prog: (Double, Double) -> Unit): Promise<Boolean> {
        templates.clear()
        var site: dynamic = null
        return fetchText("site.json").then { sj ->
            site = try { if (sj != null) JSON.parse<dynamic>(sj) else null } catch (e: Throwable) { null }
            Store.get("layout.custom")
        }.flat<Any?>().then { custom ->
            if (custom == "1") Store.get("layout.xml").then { x: Any? ->
                Store.getBytes("layout.zip").then { z ->
                    if (x != null) {
                        layoutCustom = true
                        layoutLabel = Prefs.get("layoutName") ?: "Your layout"
                        setLayoutFiles(x as String, z)
                        loadTemplates(site).then { true }
                    } else loadBuiltIn(site, prog)
                }.flat<Boolean>()
            }.flat<Boolean>() else loadBuiltIn(site, prog)
        }.flat<Boolean>()
    }

    private fun loadBuiltIn(site: dynamic, prog: (Double, Double) -> Unit): Promise<Boolean> {
        val xmlUrl = (site?.layout?.xml as String?) ?: "layout/yugioh-9-en.xml"
        val zipUrl = (site?.layout?.zip as String?) ?: "layout/yugioh-9-en.zip"
        layoutLabel = (site?.layout?.label as String?) ?: "Base layout"
        layoutCustom = false
        return fetchText(xmlUrl).then { x ->
            if (x == null) Promise.resolve(false)
            else fetchProgress(zipUrl, prog).then { z ->
                setLayoutFiles(x, z)
                loadTemplates(site)
            }.flat<Unit>().then { true }
        }.flat<Boolean>()
    }

    private fun setLayoutFiles(xml: String, zip: ByteArray?) {
        baseXml = xml
        layoutZip = zip?.let { try { ZipReader(it) } catch (e: Throwable) { null } }
    }

    private fun loadTemplates(site: dynamic): Promise<Unit> {
        val list = ArrayList<Promise<Unit>>()
        val arr: dynamic = site?.templates
        if (arr != null) for (i in 0 until (arr.length as Int)) {
            val t: dynamic = arr[i]
            val name = t.name as String
            list.add(fetchText(t.xml as String).then { x ->
                if (x != null) try { templates[name] = TplSource(Templates.info(name, x), t.zip as String?, false) } catch (e: Throwable) {}
            })
        }
        list.add(Store.get("tpl.list").then { l: Any? ->
            val names = (l as String?)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()
            allOf(names.map { n -> Store.get("tpl.$n.xml").then { x: Any? -> if (x != null) templates[n] = TplSource(Templates.info(n, x as String), null, true) } })
        }.flat<Unit>())
        return allOf(list).then { }
    }

    fun tplZip(name: String): Promise<ZipReader?> {
        if (tplZips.containsKey(name)) return Promise.resolve(tplZips[name])
        val src = templates[name] ?: return Promise.resolve(null)
        val p: Promise<ByteArray?> = if (src.stored) Store.getBytes("tpl.$name.zip") else src.zipUrl?.let { fetchBytes(it) } ?: Promise.resolve(null)
        return p.then { b -> val z = b?.let { try { ZipReader(it) } catch (e: Throwable) { null } }; tplZips[name] = z; z }
    }

    fun forgetTplZip(name: String) { tplZips.remove(name) }

    /** Builds the layout with the chosen template, and new assets for it. */
    fun buildLayout(): Promise<Unit> {
        val name = template
        val src = templates[name]
        // The templates it builds on (base="name") and their zips, for pictures after its own.
        val infosAll = LinkedHashMap<String, Templates.Info>()
        for ((k, v) in templates) infosAll[k] = v.info
        val parentNames = if (src != null) Templates.parents(name, infosAll) else emptyList()
        val parentZips = ArrayList<Pair<String, ZipReader?>>()
        val parentsLoaded: Promise<Unit> = parentNames.fold(Promise.resolve(Unit)) { acc, pn -> acc.then { tplZip(pn).then { z -> parentZips.add(Pair(pn, z)); Unit } }.unsafeCast<Promise<Unit>>() }
        return parentsLoaded.then { if (src != null) tplZip(name) else Promise.resolve<ZipReader?>(null) }.then { tz ->
            try {
                if (src == null) {
                    templateNotes = emptyList()
                    val l = LayoutParser.parse(baseXml)
                    undefinedNames = NameCheck.undefined(baseXml, l)
                    layout = l
                } else {
                    val infos = LinkedHashMap<String, Templates.Info>()
                    for ((k, v) in templates) infos[k] = v.info
                    val r = try { Templates.applyChain(baseXml, src.info, infos) } catch (e: Throwable) { Templates.Result(baseXml, listOf("template $name: ${e.message}")) }
                    templateNotes = r.notes
                    val l = LayoutParser.parse(r.xml)
                    undefinedNames = NameCheck.undefined(r.xml, l)
                    layout = l
                }
            } catch (e: Throwable) {
                templateNotes = listOf("Layout problem: ${e.message}")
                if (layout == null) layout = try { LayoutParser.parse(baseXml) } catch (e2: Throwable) { null }
            }
            assets = WebAssets(layoutZip, state.files, name.ifBlank { null }, tz, { scheduleRender() }, parentZips)
            refreshTemplateBtn()
        }
    }

    private fun restore() {
        template = Prefs.get("template")?.takeIf { it.isEmpty() || templates.containsKey(it) } ?: ""
        libraryId = Prefs.get("libraryId")
        Store.getBytes("autosave").then { b ->
            if (b == null) newState()
            else SetIO.read(b).then { st -> useState(st, keepTemplate = true) }.catch { newState() }
        }
    }

    private fun newState() {
        state = CardState()
        if (template.isNotBlank()) state.values["template"] = template
        buildLayout().then { changed(save = false) }
    }

    /** Shows a card (opened or restored). Its template comes with it. */
    fun useState(st: CardState, keepTemplate: Boolean = false) {
        state = st
        val wanted = st.values["template"] ?: ""
        if (wanted.isEmpty() || templates.containsKey(wanted)) template = wanted
        else if (!keepTemplate) Ui.toast("This card uses the template \"$wanted\", which isn't loaded here.")
        Prefs.set("template", template)
        Layers.select(null)
        buildLayout().then { changed() }
    }

    fun newCard() {
        Ui.confirm("New card", "Start a new card? Save this one first if you want to keep it.", "New card") {
            libraryId = null
            Prefs.set("libraryId", null)
            Menu.close()
            newState()
        }
    }

    fun selectTemplate(name: String) {
        template = name
        Prefs.set("template", name)
        if (name.isBlank()) state.values.remove("template") else state.values["template"] = name
        Menu.close()
        buildLayout().then { changed() }
    }

    // ---- Drawing ----

    private var renderQueued = false
    private var saveTimer = 0

    // ---- Highlight: the letters selected in a text menu, marked on the card ----

    private var hlName: String? = null
    private var hlA = 0
    private var hlB = 0

    fun setHighlight(name: String?, a: Int, b: Int) {
        if (name == hlName && a == hlA && b == hlB) return
        hlName = name; hlA = a; hlB = b
        if (name == null) drawHighlight(null) else scheduleRender()
    }

    /** Marks the highlighted letters (plain-text range hlA..hlB of the probed text) over the card. */
    private fun drawHighlight(r: WebRenderer?) {
        val ov = overlay ?: return
        val old = ov.querySelectorAll(".hl-box")
        for (i in 0 until (old.length as Int)) old[i].remove()
        val name = hlName ?: return
        if (r == null) return
        val rects = r.probeRects ?: return
        val engine = r.probeText
        val raw = state.values[name] ?: return
        val plain = com.kyriedevles.turtleboxgx.text.TagEdit.plain(raw)
        // Plain letters to the engine's (it adds word joiners and soft breaks, and may join lines with spaces).
        val map = IntArray(plain.length + 1) { -1 }
        var i = 0
        var j = 0
        while (i < plain.length && j < engine.length) {
            val pc = plain[i]
            val ec = engine[j]
            if (pc == ec || (pc == '\n' && ec.isWhitespace()) || (pc.isWhitespace() && ec.isWhitespace())) { map[i] = j; i++; j++ }
            else if (ec == '\u2060' || ec == '\u00AD' || ec == '\u200B') j++
            else i++
        }
        val s = 1.0 / cardPerPx()
        val box = h("div", "hl-box")
        val pl = r.probeLayer
        if (pl != null) box.style.transform = "translate(${pl.cx * s}px, ${pl.cy * s}px) rotate(${pl.rot}deg) matrix(1, ${pl.ky}, ${pl.kx}, 1, 0, 0) scale(${if (pl.mx) -1 else 1}, ${if (pl.fy) -1 else 1})"
        for (k in hlA until minOf(hlB, plain.length)) {
            val e = map[k]
            if (e < 0 || e >= rects.size) continue
            val rc = rects[e] ?: continue
            val d = h("div", "hl")
            d.style.left = "${rc.left * s}px"; d.style.top = "${rc.top * s}px"
            d.style.width = "${(rc.right - rc.left) * s}px"; d.style.height = "${(rc.bottom - rc.top) * s}px"
            box.appendChild(d)
        }
        ov.appendChild(box)
    }

    fun scheduleRender() {
        if (renderQueued) return
        renderQueued = true
        window.requestAnimationFrame { renderQueued = false; renderNow() }
    }

    /** After an edit: draw again and autosave a moment later. */
    fun changed(save: Boolean = true) {
        scheduleRender()
        if (save) {
            window.clearTimeout(saveTimer)
            saveTimer = later(1200) { autosave() }
        }
    }

    private fun migrateMaterials(l: Layout, st: CardState) {
        val ref = Regex("^\\s*\\{\\{\\s*([^}]+?)\\s*\\}\\}\\s*$")
        for (e in l.elements) {
            val m = e.options["materials"]?.let { ref.find(it) }?.groupValues?.get(1) ?: continue
            val t = ref.find(e.text)?.groupValues?.get(1) ?: continue
            val mv = st.values[m]?.trim().orEmpty()
            if (mv.isEmpty()) continue
            val cur = st.values[t] ?: l.datas[t]?.default ?: ""
            st.values[t] = if (cur.isBlank()) mv else mv.replace("\n", " ") + "\n" + cur
            st.values[m] = ""
        }
    }

    fun renderScale(): Float {
        val l = layout ?: return 2f
        val dpr = (window.devicePixelRatio as? Number)?.toDouble() ?: 1.0
        val shown = cardDisplayWidth()
        // Sharp at the size shown: at least 842 px wide (as the app's card picture), at most ~2400 px wide.
        return ((shown * dpr / l.width).coerceIn(842.0 / l.width, 2400.0 / l.width)).toFloat()
    }

    fun renderNow() {
        val l = layout ?: return
        val a = assets ?: return
        if (cardCanvas == null) return
        a.setFiles = state.files
        applyZoom()
        try {
            // A card saved with the layout at another width (e.g. before the layout went to 813 px) is rescaled first.
            LayoutUnits.ensure(state.values, l)
            migrateMaterials(l, state)
            TextLayers.sync(l, state.values)
            val r = WebRenderer(l, Ctx(l, state.values), a, state.values)
            r.hideLayerId = hideLayerId
            r.probeName = hlName
            val scale = renderScale()
            val w = kotlin.math.round(l.width * scale).toInt()
            val hh = kotlin.math.round(l.height * scale).toInt()
            if ((cardCanvas.width as Int) != w) cardCanvas.width = w
            if ((cardCanvas.height as Int) != hh) cardCanvas.height = hh
            r.renderInto(cardCanvas, scale)
            lastRenderer = r
            drawHighlight(r)
            hits = ArrayList(r.hits)
            boxes = HashMap(r.boxes)
            fitGroups = ArrayList(r.fitGroups)
            val notes = ArrayList<String>()
            notes.addAll(templateNotes)
            val undef = undefinedNames.filter { !state.values.containsKey(it) }
            if (undef.isNotEmpty()) notes.add("${undef.size} name(s) used but never defined: " + undef.take(6).joinToString(", "))
            r.overset.forEach { notes.add("⊞ Text doesn't fit · $it") }
            val real = a.missing.filter { !blankOnPurpose(it) }
            if (real.isNotEmpty()) notes.add("${real.size} file(s) not found: " + real.take(4).joinToString(", "))
            statusLine.textContent = notes.joinToString("  ·  ")
            statusLine.title = (notes + real.drop(4)).joinToString("\n")
        } catch (e: Throwable) {
            statusLine.textContent = "Drawing failed: ${e.message}"
            console.error(e)
        }
        refreshTiles()
        Layers.refresh()
        afterRender?.invoke()
    }

    private fun blankOnPurpose(name: String): Boolean {
        val n = name.substringAfterLast('/').lowercase()
        return n.isEmpty() || n == ".png" || n.startsWith("none") || n.startsWith("off") || n.startsWith("dd_none") || n == "none"
    }

    // ---- Saving ----

    fun autosave() {
        val l = layout ?: return
        SetIO.build(l, state).then { b -> Store.putBytes("autosave", b) }
    }

    fun saveToLibrary(asNew: Boolean = false) {
        val l = layout ?: return
        val id = if (asNew || libraryId == null) ImageLayers.newId() else libraryId!!
        SetIO.build(l, state).then { b ->
            val thumb = thumbnail()
            val o: dynamic = js("({})")
            o.name = plainName()
            o.time = js("Date.now()")
            o.zip = b.toUint8()
            o.thumb = thumb
            Store.put("card.$id", o).then {
                libraryId = id
                Prefs.set("libraryId", id)
                Ui.toast("Saved “${plainName()}” in your library.")
                if (page == "sets") Pages.sets()
            }
        }
    }

    fun plainName(): String = (state.values["cardname"] ?: "Card").replace(Regex("<[^>]*>"), "").trim().ifEmpty { "Card" }

    private fun thumbnail(): String {
        val t = h("canvas")
        val w = 160
        val hh = kotlin.math.round(w * (cardCanvas.height as Int).toDouble() / (cardCanvas.width as Int)).toInt()
        t.width = w; t.height = hh
        val g = t.getContext("2d")
        g.imageSmoothingQuality = "high"
        g.drawImage(cardCanvas, 0, 0, w, hh)
        return t.toDataURL("image/jpeg", 0.8) as String
    }

    fun downloadSet() {
        val l = layout ?: return
        SetIO.build(l, state).then { b -> download(SetIO.fileName(state) + ".msoe-set", b, "application/octet-stream") }
    }

    fun saveMenu() {
        val box = h("div", "choice-list")
        var close: () -> Unit = {}
        if (libraryId != null) box.appendChild(btn("Save (update in library)", "choice on") { close(); saveToLibrary() })
        box.appendChild(btn(if (libraryId != null) "Save as a new card in library" else "Save in library", "choice") { close(); saveToLibrary(asNew = true) })
        box.appendChild(btn("Download card file (.msoe-set)", "choice") { close(); downloadSet() })
        box.appendChild(h("p", "muted small", "The library lives in this browser. Download the file to keep a copy or use it in the Android app."))
        close = Ui.modal("Save card", box, listOf(Triple("Close", false) { true }))
    }

    fun openSetFile() {
        Ui.pickFiles(".msoe-set,.zip,application/zip,application/octet-stream") { fs ->
            Ui.readFile(fs[0]).then { b ->
                SetIO.read(b).then { st ->
                    libraryId = null
                    Prefs.set("libraryId", null)
                    Menu.close()
                    useState(st)
                    showPage("card")
                    Ui.toast("Opened ${fs[0].name}")
                }.catch { Ui.toast("Could not read that card file.") }
            }
        }
    }

    fun exportMenu() {
        val l = layout ?: return
        val shape = l.height / l.width
        // The official proxy size only for a card of its shape; Layout size = one pixel per layout unit.
        val proxy = kotlin.math.abs(shape - 1172f / 804f) < 0.01f
        val lw = kotlin.math.round(l.width).toInt()
        val lh = kotlin.math.round(l.height).toInt()
        val sizes = listOf(lw to lh) + (if (proxy) listOf(804 to 1172) else emptyList()) + listOf(549, 561, 813, 1122, 1388, 1626).map { w -> w to kotlin.math.round(w * shape).toInt() }
        val labels = sizes.mapIndexed { n, it -> if (n == 0) "Layout size (${it.first} × ${it.second})" else "${it.first} × ${it.second}" + if (n == 1 && proxy) "  (official proxy)" else "" }
        Ui.choose("Image size", labels, if (proxy) 4 else 3) { i ->
            val (w, hh) = sizes[i]
            Ui.choose("Format", listOf("PNG (lossless)", "JPG high (95%)", "JPG medium (80%)", "JPG small (60%)"), 0) { f ->
                exportImage(w, hh, intArrayOf(0, 95, 80, 60)[f])
            }
        }
    }

    /** Draws the card at the chosen width (so big sizes stay sharp), waiting for any picture still loading. */
    fun exportImage(w: Int, hh: Int, q: Int) {
        val l = layout ?: return
        val a = assets ?: return
        Ui.toast("Preparing the image…")
        fun attempt(n: Int) {
            if (a.busy && n < 100) { later(150) { attempt(n + 1) }; return }
            val r = WebRenderer(l, Ctx(l, state.values), a, state.values)
            val big = r.render(w / l.width)
            val outH = if (w == 804 || w == kotlin.math.round(l.width).toInt()) hh else kotlin.math.round(w * l.height / l.width).toInt()
            val out = h("canvas")
            out.width = w; out.height = outH
            val g = out.getContext("2d")
            if (q > 0) { g.fillStyle = "#ffffff"; g.fillRect(0, 0, w, outH) }
            g.imageSmoothingQuality = "high"
            g.drawImage(big, 0, 0, w, outH)
            val mime = if (q == 0) "image/png" else "image/jpeg"
            out.toBlob({ blob: dynamic ->
                (blob.arrayBuffer() as Promise<ArrayBuffer>).then { buf ->
                    download(SetIO.fileName(state) + if (q == 0) ".png" else ".jpg", buf.toBytes(), mime)
                }
            }, mime, q / 100.0)
        }
        attempt(0)
    }

    // ---- The page ----

    private fun buildShell() {
        clear(root)
        val shell = h("div", "shell")
        val header = h("header", "top")
        val brand = h("div", "brand-box")
        brand.appendChild(h("span", "brand", "TURTLEBOX"))
        brand.appendChild(h("span", "brand-sub", APP_VERSION))
        header.appendChild(brand)
        val nav = h("nav", "nav")
        for ((id, label) in listOf("card" to "Card", "layouts" to "Layouts", "sets" to "Sets", "templates" to "Templates")) {
            val a = btn(label, "nav-link") { showPage(id) }
            a.setAttribute("data-page", id)
            nav.appendChild(a)
        }
        header.appendChild(nav)
        header.appendChild(h("div", "grow"))
        templateBtn = btn("TEMPLATE", "oct-btn desk") { Pages.templateChooser() }
        header.appendChild(templateBtn)
        header.appendChild(btn("NEW", "oct-btn desk") { newCard() })
        header.appendChild(btn("OPEN", "oct-btn desk") { openSetFile() })
        header.appendChild(btn("SAVE", "oct-btn plain desk") { saveMenu() })
        header.appendChild(btn("EXPORT PNG", "oct-btn hot desk") { exportMenu() })
        // Phones: the app's header, four octagon icon buttons.
        val icons = h("div", "top-icons mob")
        fun iconBtn(kind: String, title: String, click: () -> Unit) {
            val b = h("button", "icon-btn")
            b.type = "button"
            b.title = title
            b.setAttribute("aria-label", title)
            b.appendChild(Icons.el(kind))
            on(b, "click") { click() }
            icons.appendChild(b)
        }
        iconBtn("clear", "New card") { newCard() }
        iconBtn("folder", "Open a set") { openSetFile() }
        iconBtn("save", "Save") { saveMenu() }
        iconBtn("download", "Export PNG") { exportMenu() }
        header.appendChild(icons)
        shell.appendChild(header)

        pageBox = h("div", "pages")
        cardPage = h("div", "card-page")

        val aside = h("aside", "side")
        aside.appendChild(h("span", "side-title", "EDIT"))
        // Phones: the template pill above the tiles, as in the app's dock.
        val pillRow = h("div", "dock-pill mob")
        templatePill = btn("TEMPLATE", "pill-btn") { Pages.templateChooser() }
        pillRow.appendChild(templatePill)
        // The chevron opens the tiles into a grid (and closes it), as the app's dock.
        val chev = h("button", "dock-chev")
        chev.type = "button"
        chev.setAttribute("aria-label", "Show all tiles")
        chev.appendChild(Icons.el("up"))
        on(chev, "click") {
            val open = !(aside.classList.contains("open") as Boolean)
            if (open) aside.classList.add("open") else aside.classList.remove("open")
            clear(chev)
            chev.appendChild(Icons.el(if (open) "down" else "up"))
        }
        pillRow.appendChild(chev)
        aside.appendChild(pillRow)
        tilesBox = h("div", "tiles")
        aside.appendChild(tilesBox)
        aside.appendChild(h("span", "side-title gap", "LAYERS"))
        layersBox = h("div", "layers")
        aside.appendChild(layersBox)
        val lb = h("div", "layer-buttons")
        lb.appendChild(btn("+ Image", "oct-btn small") { Layers.addImage() })
        lb.appendChild(btn("+ Frame", "oct-btn small") { Layers.addFrame() })
        lb.appendChild(btn("+ Text", "oct-btn small hot") { Layers.addText() })
        aside.appendChild(lb)
        cardPage.appendChild(aside)

        val main = h("main", "stage")
        val zb = h("div", "zoom-bar")
        zb.appendChild(btn("−", "sq") { setZoom(if (zoom == 0.0) 0.9 else zoom / 1.15) })
        zoomLabel = h("span", "zoom-label", "Fit")
        zb.appendChild(zoomLabel)
        zb.appendChild(btn("+", "sq") { setZoom(if (zoom == 0.0) 1.15 else zoom * 1.15) })
        zb.appendChild(btn("Fit", "sq wide") { setZoom(0.0) })
        main.appendChild(zb)
        cardWrap = h("div", "card-wrap")
        cardCanvas = h("canvas", "card")
        cardWrap.appendChild(cardCanvas)
        overlay = h("div", "overlay")
        cardWrap.appendChild(overlay)
        main.appendChild(cardWrap)
        on(cardCanvas, "click") { ev -> onCardClick(ev) }
        statusLine = h("div", "status")
        main.appendChild(statusLine)
        main.appendChild(h("span", "hint", "Click a part of the card to edit it · drag layers to move them"))
        cardPage.appendChild(main)

        panel = h("section", "panel")
        cardPage.appendChild(panel)
        pageBox.appendChild(cardPage)
        shell.appendChild(pageBox)
        // Phones: the app's bottom bar.
        val bottom = h("nav", "bottom-nav mob")
        for ((id, label) in listOf("card" to "Card", "layouts" to "Layouts", "sets" to "Sets")) {
            val b = h("button", "nav-tab")
            b.type = "button"
            b.setAttribute("data-page", id)
            b.appendChild(Icons.el(id, "icon nav-icon"))
            b.appendChild(h("span", "nav-label", label))
            on(b, "click") { showPage(id) }
            bottom.appendChild(b)
        }
        shell.appendChild(bottom)
        root.appendChild(shell)
        on(window, "resize") { applyZoom(); scheduleRender() }
        on(window, "keydown") { ev -> onKey(ev) }
        on(document, "selectionchange") { Menu.selHook?.invoke() }
        applyZoom()
        showPage("card")
        Menu.idle()
    }

    private fun onKey(ev: dynamic) {
        val tag = ((ev.target?.tagName as String?) ?: "").lowercase()
        if (tag == "input" || tag == "textarea" || tag == "select") return
        if ((ev.ctrlKey == true || ev.metaKey == true) && ev.key == "s") { ev.preventDefault(); saveMenu() }
        if (ev.key == "Escape") { Layers.select(null); Box.cancel() }
    }

    fun showPage(id: String) {
        page = id
        val links: dynamic = document.querySelectorAll(".nav-link, .nav-tab")
        for (i in 0 until (links.length as Int)) {
            val a: dynamic = links[i]
            if (a.getAttribute("data-page") == id) a.classList.add("on") else a.classList.remove("on")
        }
        val old: dynamic = document.querySelector(".page-other")
        old?.remove()
        if (id == "card") {
            cardPage.style.display = ""
            scheduleRender()
            return
        }
        cardPage.style.display = "none"
        val p = h("div", "page-other")
        pageBox.appendChild(p)
        when (id) {
            "layouts" -> {
                Pages.layouts(p)
                // Phones have no Templates tab: the templates follow on the Layouts page, as in the app.
                if (narrow()) { val t = h("div", "mob-templates"); p.appendChild(t); Pages.templates(t) }
            }
            "sets" -> Pages.sets(p)
            "templates" -> Pages.templates(p)
        }
    }

    var templatePill: dynamic = null

    fun narrow(): Boolean = (window.innerWidth as Number).toDouble() <= 960

    fun refreshTemplateBtn() {
        if (templateBtn == null) return
        val label = templates[template]?.info?.label ?: (layout?.styleInfo?.get("label")?.ifBlank { null } ?: "Base")
        templateBtn.textContent = "TEMPLATE › " + label.uppercase()
        if (templatePill != null) {
            clear(templatePill)
            templatePill.appendChild(h("span", "pill-key", "TEMPLATE"))
            templatePill.appendChild(h("span", "pill-sep", "›"))
            templatePill.appendChild(h("span", "pill-val", label.uppercase()))
        }
    }

    // ---- Zoom ----

    private fun setZoom(z: Double) {
        zoom = if (z == 0.0) 0.0 else z.coerceIn(0.3, 4.0)
        Prefs.set("zoom", zoom.toString())
        applyZoom()
        scheduleRender()
    }

    fun cardDisplayWidth(): Double {
        val l = layout ?: return 421.0
        if (zoom > 0.0) return l.width * 1.6 * zoom
        val main: dynamic = cardWrap.parentElement ?: return 421.0
        val narrow = (window.innerWidth as Number).toDouble() <= 960
        val availW = ((main.clientWidth as Number).toDouble() - (if (narrow) 20 else 40)).coerceAtLeast(160.0)
        var availH = (main.clientHeight as Number).toDouble() - (if (narrow) 30 else 110)
        if (narrow && panel != null && panel.classList.contains("open") as Boolean) availH -= (panel.offsetHeight as Number).toDouble()
        availH = availH.coerceAtLeast(160.0)
        return minOf(availW, availH * l.width / l.height)
    }

    fun applyZoom() {
        val l = layout ?: return
        val w = cardDisplayWidth()
        cardCanvas.style.width = "${w}px"
        cardCanvas.style.height = "${w * l.height / l.width}px"
        zoomLabel.textContent = if (zoom == 0.0) "Fit" else "${(zoom * 100).toInt()}%"
        Layers.placeOverlay()
        Box.place()
    }

    /** Card units per CSS px on screen. */
    fun cardPerPx(): Double {
        val l = layout ?: return 1.0
        val r: dynamic = cardCanvas.getBoundingClientRect()
        return l.width / (r.width as Double)
    }

    /** A point on screen in card units. */
    fun toCard(clientX: Double, clientY: Double): Pair<Float, Float> {
        val l = layout ?: return 0f to 0f
        val r: dynamic = cardCanvas.getBoundingClientRect()
        val x = (clientX - (r.left as Double)) / (r.width as Double) * l.width
        val y = (clientY - (r.top as Double)) / (r.height as Double) * l.height
        return x.toFloat() to y.toFloat()
    }

    private fun onCardClick(ev: dynamic) {
        if (Box.active || Layers.dragged) return
        val (x, y) = toCard(ev.clientX as Double, ev.clientY as Double)
        // A layer under the pointer is chosen first (topmost), then the layout's tap areas.
        val lay = Layers.hitTest(x, y)
        if (lay != null) {
            Layers.select(lay.id)
            if (lay.isText) Menu.open("layermenu_" + TextLayers.tm(lay.id))
            return
        }
        val hit = hits.lastOrNull { x >= it.rect.left && x <= it.rect.right && y >= it.rect.top && y <= it.rect.bottom }
        if (hit != null) { Layers.select(null); Menu.open(hit.click) }
        else Layers.select(null)
    }

    // ---- Tiles ----

    fun dockTiles(): List<Tile> {
        val l = layout ?: return emptyList()
        val t = l.tiles
        val base = if (t.isEmpty()) listOf(
            Tile("cardtextmenu", "Effect text", "text", null, false), Tile("namemenu", "Name", "name", null, false),
            Tile("atkdef", "Stats", "stats", null, false), Tile("cardbg", "Frame", "frame", null, false),
        ).filter { l.datas.containsKey(it.menu) } else t.filter { tile ->
            val w = tile.whenExpr ?: return@filter true
            try { Expr.eval(w, Ctx(l, state.values)) } catch (e: Throwable) { true }
        }
        return base.filter { it.menu != "@layers" }
    }

    private fun menuChanged(menu: String, seen: MutableSet<String> = HashSet()): Boolean {
        val l = layout ?: return false
        if (!seen.add(menu)) return false
        val d = l.datas[menu] ?: return false
        if (d.type == "multi_select" || d.type == "togglegrid") return d.items.any { (_, v) -> v.isNotEmpty() && menuChanged(v, seen) }
        val cur = state.values[menu] ?: return false
        return cur != (d.default ?: "")
    }

    private fun tileStatus(t: Tile): String? {
        val l = layout ?: return null
        val g = l.datas[t.menu]
        if (t.status == null && g != null && g.type == "togglegrid") {
            val cells = g.items.map { it.second }.filter { it.isNotEmpty() && it != g.master }.mapNotNull { l.datas[it] }
            val on = cells.count { c -> val oo = c.offOn(); oo != null && (state.values[c.name] ?: c.default ?: "") == oo.second }
            return "$on of ${cells.size} on"
        }
        val raw = t.status ?: return null
        Regex("^\\{\\{([^{}]+)\\}\\}$").find(raw.trim())?.let { m ->
            val d = l.datas[m.groupValues[1]]
            if (d != null && d.items.isNotEmpty() && d.type != "multi_select" && d.type != "togglegrid") {
                val v = state.values[d.name] ?: Ctx(l, state.values).value(d.name)
                return (d.items.firstOrNull { it.second == v }?.first ?: v).trim().ifBlank { null }
            }
        }
        val out = try { Ctx(l, state.values).sub(raw).trim() } catch (e: Throwable) { "" }
        return if (out.isBlank() || out.contains("{{")) null else out
    }

    private val glyphs = mapOf("text" to "≡", "name" to "A", "stats" to "◆", "frame" to "▣", "star" to "✦", "link" to "⬡", "layers" to "❏", "art" to "▣", "image" to "▣")

    private var tilesKey = ""

    fun refreshTiles() {
        if (tilesBox == null) return
        val list = dockTiles()
        val parts = list.map { t -> listOf(t.menu, t.label, tileStatus(t) ?: "", menuChanged(t.menu).toString(), Menu.current ?: "").joinToString("\u0001") }
        val key = parts.joinToString("\u0002") + "|" + ImageLayers.read(state.values).size + "|" + Layers.panelOpen
        if (key == tilesKey) return
        tilesKey = key
        clear(tilesBox)
        for (t in list) {
            val status = tileStatus(t)
            val b = h("button", if (Menu.current == t.menu) "tile on" else if (t.fromTemplate) "tile tpl" else "tile")
            b.type = "button"
            val ic = h("span", "tile-icon")
            if (t.icon.contains('.')) {
                val bmp = assets?.image(t.icon)
                if (bmp != null) {
                    val c = h("canvas", "tile-pic")
                    c.width = 40; c.height = 40
                    val g = c.getContext("2d")
                    val bw = (bmp.width as Number).toDouble(); val bh = (bmp.height as Number).toDouble()
                    val k = minOf(40 / bw, 40 / bh)
                    g.drawImage(bmp, (40 - bw * k) / 2, (40 - bh * k) / 2, bw * k, bh * k)
                    ic.appendChild(c)
                } else ic.textContent = "▣"
            } else if (Icons.has(t.icon)) ic.appendChild(Icons.el(t.icon)) else ic.textContent = glyphs[t.icon] ?: "●"
            b.appendChild(ic)
            b.appendChild(h("span", "tile-label", t.label))
            if (status != null) b.appendChild(h("span", "tile-status", status))
            if (menuChanged(t.menu)) b.appendChild(h("span", "tile-dot"))
            on(b, "click") { Menu.open(t.menu) }
            tilesBox.appendChild(b)
        }
        // Phones: Layers is a tile (the layer list opens in the panel), as in the app.
        val lt = h("button", if (Layers.panelOpen) "tile mob on" else "tile mob")
        lt.type = "button"
        val li = h("span", "tile-icon")
        li.appendChild(Icons.el("layers"))
        lt.appendChild(li)
        lt.appendChild(h("span", "tile-label", "Layers"))
        val n = ImageLayers.read(state.values).size
        lt.appendChild(h("span", "tile-status", if (n == 0) "none" else "$n"))
        on(lt, "click") { Layers.openPanel() }
        tilesBox.appendChild(lt)
    }
}

fun testRender() {
    fetchBytes("yugioh-9-en.xml").then { xb ->
        fetchBytes("yugioh-9-en.zip").then { zb ->
            val layout = LayoutParser.parse(utf8(xb!!))
            val zip = ZipReader(zb!!)
            val values = LinkedHashMap<String, String>()
            val search = (window.location.search as String).removePrefix("?")
            for (p in search.split('&')) {
                val kv = p.split('=')
                if (kv.size == 2 && kv[0] != "test") values[decodeURIComponent(kv[0])] = decodeURIComponent(kv[1])
            }
            val hash = (window.location.hash as String).removePrefix("#")
            if (hash.isNotEmpty()) {
                val j: dynamic = JSON.parse<dynamic>(decodeURIComponent(hash))
                val v: dynamic = j.values
                if (v != null) for (k in (js("Object").keys(v) as Array<String>)) values[k] = v[k] as String
                val ls: dynamic = j.layers
                if (ls != null) {
                    val list = ArrayList<Layer>()
                    for (i in 0 until (ls.length as Int)) {
                        val o: dynamic = ls[i]
                        fun f(n: String, d: Float): Float = (o[n] as? Number)?.toFloat() ?: d
                        list.add(Layer(o.id as String, o.name as String, f("z", 100f), cx = f("cx", 0f), cy = f("cy", 0f), w = f("w", 100f), h = f("h", 100f),
                            kind = (o.kind as String?) ?: "image", skx = f("skx", 0f), sky = f("sky", 0f)))
                    }
                    ImageLayers.write(values, list)
                }
            }
            LayoutUnits.ensure(values, layout)
            TextLayers.sync(layout, values)
            val assets = WebAssets(zip, HashMap())
            val cv: dynamic = document.getElementById("card")
            fun draw() {
                val r = WebRenderer(layout, Ctx(layout, values), assets, values)
                cv.width = (layout.width * 2).toInt(); cv.height = kotlin.math.round(layout.height * 2).toInt()
                r.renderInto(cv, 2f)
                document.title = if (assets.busy) "busy" else "done ${assets.missing.size} ${assets.missing.joinToString(",")}"
            }
            assets.onReady = { draw() }
            draw()
        }
    }
}
