package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.MiniXml
import com.kyriedevles.turtleboxgx.xml.XComment
import com.kyriedevles.turtleboxgx.xml.XElement
import com.kyriedevles.turtleboxgx.xml.XText

/**
 * The template builder's draft.
 *
 * Changing a layout: [preXml] is the layout as the card shows it before the draft (the base, with the template this one
 * builds on). Each part keeps a working copy of its element; the edited kinds of entry (size, src, font, color, align,
 * text, visible) and attributes (index, click…) are written as `<patch target>` (all of that part's entries of an
 * edited kind, so conditions stay in order), `<hide>`, `<add>` for new parts and settings, `<add-item>` for settings put
 * in the layout's menus, `<add-tile>` / `<hide-tile>`.
 *
 * A blank layout ([blank]): every part and setting is new, and the draft is a whole layout (`base="none"`).
 */
class TemplateBuilder(preXml: String, val blank: Boolean = false) {
    class Part(var key: String, val comment: String?, var no: Int, val original: XElement, val isNew: Boolean = false) {
        var work: XElement = original.copy()
        val kind: String get() = original.tagName
        /** Edited entry kinds ("size", "src"…) and attributes ("@index", "@click"…). */
        val touched = HashSet<String>()
        var hidden = false
        val changed: Boolean get() = isNew || touched.isNotEmpty() || hidden

        /** Which entry of a kind is being edited (else the one this card uses). */
        val sel = HashMap<String, Int>()

        /** A new part's own name (written as its comment and id). */
        var title: String = ""

        /** A name for lists: the comment above it, its id, or "picture 12" / "text 12". */
        val name: String
            get() = title.ifBlank { null } ?: comment?.takeIf { it.isNotBlank() } ?: original.getAttribute("id").ifBlank { null }
                ?: ((if (kind == "image") "picture " else "text ") + no)
    }

    /** A setting made in the builder. [type]: choice, text, image, color, toggle or menu (a menu lists settings). */
    class Setting(var name: String, var type: String, var desc: String) {
        var default: String = ""
        /** Choices as (label, value); for a menu (label, setting name). */
        val items = ArrayList<Pair<String, String>>()

        fun toXml(): XElement {
            val d = XElement("data")
            d.setAttribute("name", name)
            if (type != "menu") d.setAttribute("default", default)
            d.setAttribute("desc", desc.ifBlank { name })
            when (type) {
                "text", "image", "color" -> d.setAttribute("type", type)
                "menu" -> d.setAttribute("type", "multi_select")
            }
            val its = if (type == "toggle" && items.isEmpty()) listOf("Off" to "", "On" to "on") else items
            if (type in setOf("choice", "toggle", "menu")) for ((l, v) in its) {
                d.appendChild(XElement("item").also { it.setAttribute("name", if (type == "menu") v else l); it.setAttribute("value", v) })
            }
            return d
        }
    }

    class TileDef(var menu: String, var label: String, var icon: String)

    companion object {
        /** A builder for a new, empty layout of [w] × [h] (a blank-slate template). */
        fun blank(w: Float, h: Float) = TemplateBuilder(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<style width=\"${LayoutUnits.num(w)}\" height=\"${LayoutUnits.num(h)}\"><layout></layout></style>",
            blank = true,
        )

        val SETTING_TYPES = listOf("choice" to "Choice list", "text" to "Text", "image" to "Picture", "color" to "Colour", "toggle" to "On / off", "menu" to "Menu")
    }

    /** Parts made in the builder, in the order they were added (drawn after the layout's own). */
    private val added = ArrayList<Part>()

    /** The layout's own parts (from [preXml]). */
    private var own: List<Part> = emptyList()

    val settings = ArrayList<Setting>()

    /** Settings put in the layout's own menus: (menu, setting). */
    val menuAdds = ArrayList<Pair<String, String>>()
    val tilesAdd = ArrayList<TileDef>()
    val tilesHide = LinkedHashSet<String>()

    /** Template content the builder doesn't edit (bools, `set`, `default`…), kept as it was: inside `<add>`, and at the top. */
    val extrasAdd = ArrayList<XElement>()
    val extrasRoot = ArrayList<XElement>()

    /** The template being edited (its file name), if one was opened. */
    var editing: String? = null
    /** The `base` of the template being edited (the template it builds on), kept when it is saved again. */
    var baseName: String? = null
    var label = ""
    var description = ""
    var author = ""
    var version = ""

    var preXml: String = preXml
        private set
    var parts: List<Part> = emptyList()
        private set
    var width = 0f
        private set
    var height = 0f
        private set

    init { rebuild(preXml) }

    /** A new base (the template or the layout file changed): edits to parts that still exist by the same name stay. */
    fun rebuild(xml: String) {
        val old = own.associateBy { it.key }
        preXml = xml
        val root = MiniXml.parse(xml)
        width = root.getAttribute("width").toFloatOrNull() ?: 0f
        height = root.getAttribute("height").toFloatOrNull() ?: 0f
        val layoutEl = root.kids().firstOrNull { it.tagName == "layout" }
        own = if (layoutEl == null) emptyList() else Templates.targetsOf(layoutEl).map { t ->
            Part(t.key, t.comment, t.no, t.element).also { p ->
                old[t.key]?.takeIf { it.changed && it.kind == p.kind }?.let { o ->
                    p.work = o.work; p.touched.addAll(o.touched); p.hidden = o.hidden
                }
            }
        }
        renumber()
    }

    /** New parts come after the layout's own elements, so their place among the elements follows. */
    private fun renumber() {
        added.forEachIndexed { i, p -> p.no = own.size + i }
        parts = own + added
    }

    val changedCount: Int get() = parts.count { it.changed }

    val hasChanges: Boolean
        get() = changedCount > 0 || settings.isNotEmpty() || menuAdds.isNotEmpty() || tilesAdd.isNotEmpty() || tilesHide.isNotEmpty() ||
            extrasAdd.isNotEmpty() || extrasRoot.isNotEmpty()

    // ---- entries and variants ----

    fun entries(p: Part, tag: String): List<XElement> = p.work.kids().filter { it.tagName == tag }

    /** The entry of [tag] this card uses: the first one without a `when`, or whose `when` holds. */
    fun activeIndex(p: Part, tag: String, ctx: Ctx): Int {
        entries(p, tag).forEachIndexed { i, e ->
            val w = e.getAttribute("when")
            if (w.isBlank()) return i
            val ok = try { Expr.eval(w, ctx) } catch (ex: Exception) { false }
            if (ok) return i
        }
        return -1
    }

    /** The entry being edited: the one picked in the Variants row, else the one this card uses. */
    fun editIndex(p: Part, tag: String, ctx: Ctx): Int {
        val n = entries(p, tag).size
        p.sel[tag]?.takeIf { it in 0 until n }?.let { return it }
        return activeIndex(p, tag, ctx)
    }

    fun active(p: Part, tag: String, ctx: Ctx): XElement? = entries(p, tag).getOrNull(editIndex(p, tag, ctx))

    fun pick(p: Part, tag: String, i: Int?) { if (i == null) p.sel.remove(tag) else p.sel[tag] = i }

    /** A copy of the edited entry with condition [cond], put first so it wins whenever [cond] holds; it is then edited. */
    fun addVariant(p: Part, tag: String, ctx: Ctx, cond: String) {
        val src = active(p, tag, ctx) ?: entries(p, tag).lastOrNull() ?: return
        val copy = src.copy()
        copy.setAttribute("when", cond)
        val first = entries(p, tag).first()
        p.work.insertBefore(copy, first)
        p.sel[tag] = 0
        p.touched.add(tag)
    }

    fun setVariantCond(p: Part, tag: String, i: Int, cond: String) {
        val e = entries(p, tag).getOrNull(i) ?: return
        if (cond.isBlank()) e.removeAttribute("when") else e.setAttribute("when", cond)
        p.touched.add(tag)
    }

    fun removeVariant(p: Part, tag: String, i: Int) {
        val list = entries(p, tag)
        if (list.size <= 1 || i !in list.indices) return
        p.work.removeChild(list[i])
        p.sel.remove(tag)
        p.touched.add(tag)
    }

    /** Moves entry [i] one place up ([dir] -1) or down (+1): the first that holds wins. */
    fun moveVariant(p: Part, tag: String, i: Int, dir: Int) {
        val list = entries(p, tag)
        val j = i + dir
        if (i !in list.indices || j !in list.indices) return
        val a = list[i]
        val b = list[j]
        if (dir < 0) {
            p.work.removeChild(a)
            p.work.insertBefore(a, b)
        } else {
            p.work.removeChild(b)
            p.work.insertBefore(b, a)
        }
        p.sel[tag] = j
        p.touched.add(tag)
    }

    // ---- editing a part ----

    /** The edited size as left, top, width, height, or null. */
    fun rect(p: Part, ctx: Ctx): FloatArray? {
        val s = active(p, "size", ctx) ?: return null
        fun f(a: String) = s.getAttribute(a).toFloatOrNull() ?: 0f
        return floatArrayOf(f("left"), f("top"), f("width"), f("height"))
    }

    fun setRect(p: Part, ctx: Ctx, l: Float, t: Float, w: Float, h: Float) {
        var s = active(p, "size", ctx)
        if (s == null) {
            s = XElement("size")
            p.work.appendChild(s)
        }
        s.setAttribute("left", LayoutUnits.num(l))
        s.setAttribute("top", LayoutUnits.num(t))
        s.setAttribute("width", LayoutUnits.num(w))
        s.setAttribute("height", LayoutUnits.num(h))
        p.touched.add("size")
    }

    /** The edited entry's text (for src / color / align / text), or "". */
    fun text(p: Part, tag: String, ctx: Ctx): String = active(p, tag, ctx)?.textContent()?.trim().orEmpty()

    fun setText(p: Part, tag: String, ctx: Ctx, v: String) {
        var e = active(p, tag, ctx)
        if (e == null) {
            e = XElement(tag)
            p.work.appendChild(e)
        }
        e.children.clear()
        e.appendChild(XText(v))
        p.touched.add(tag)
    }

    fun fontSize(p: Part, ctx: Ctx): Float? = active(p, "font", ctx)?.getAttribute("size")?.toFloatOrNull()

    fun setFontSize(p: Part, ctx: Ctx, v: Float) {
        val e = active(p, "font", ctx) ?: return
        e.setAttribute("size", LayoutUnits.num(v))
        p.touched.add("font")
    }

    fun setFontName(p: Part, ctx: Ctx, name: String) {
        var e = active(p, "font", ctx)
        if (e == null) {
            e = XElement("font")
            e.setAttribute("style", "normal")
            e.setAttribute("size", LayoutUnits.num(24f * width / 421f))
            p.work.appendChild(e)
        }
        e.setAttribute("name", name)
        p.touched.add("font")
    }

    fun attr(p: Part, name: String): String = p.work.getAttribute(name)

    fun setAttr(p: Part, name: String, v: String) {
        if (v.isBlank()) p.work.removeAttribute(name) else p.work.setAttribute(name, v)
        p.touched.add("@$name")
    }

    fun index(p: Part): String = p.work.getAttribute("index")

    fun setIndex(p: Part, v: String) = setAttr(p, "index", v)

    /** The part's "shown when" condition ("" = always). */
    fun visible(p: Part): String = p.work.kids().lastOrNull { it.tagName == "visible" }?.textContent()?.trim().orEmpty()

    fun setVisible(p: Part, cond: String) {
        p.work.kids().filter { it.tagName == "visible" }.forEach { p.work.removeChild(it) }
        if (cond.isNotBlank()) p.work.appendChild(XElement("visible").also { it.appendChild(XText(cond)) })
        p.touched.add("visible")
    }

    fun reset(p: Part) {
        if (p.isNew) return
        p.work = p.original.copy()
        p.touched.clear()
        p.sel.clear()
        p.hidden = false
    }

    fun resetAll() { parts.forEach { reset(it) }; added.clear(); renumber() }

    // ---- new parts ----

    private fun uniqueKey(title: String): String {
        val baseKey = Templates.slug(title).ifBlank { "part" }
        var k = baseKey
        var n = 2
        while (parts.any { it.key == k }) k = "$baseKey-${n++}"
        return k
    }

    /** The highest index in use, so a new part goes on top. */
    private fun topIndex(): Float = parts.maxOfOrNull { it.work.getAttribute("index").toFloatOrNull() ?: 0f } ?: 0f

    /** A new picture part at [l],[t] of [w] × [h]. */
    fun addPicture(title: String, src: String, l: Float, t: Float, w: Float, h: Float): Part {
        val e = XElement("image")
        e.setAttribute("index", LayoutUnits.num(kotlin.math.floor(topIndex()) + 1f))
        e.appendChild(sizeEl(l, t, w, h))
        e.appendChild(XElement("src").also { it.appendChild(XText(src)) })
        return addPart(title, e)
    }

    /** A new text part: [text] may use {{settings}}. */
    fun addText(title: String, font: String, size: Float, l: Float, t: Float, w: Float, h: Float, text: String): Part {
        val e = XElement("text")
        e.setAttribute("index", LayoutUnits.num(kotlin.math.floor(topIndex()) + 1f))
        e.appendChild(sizeEl(l, t, w, h))
        e.appendChild(XElement("align").also { it.appendChild(XText("left")) })
        e.appendChild(XElement("color").also { it.appendChild(XText("#000000")) })
        e.appendChild(XElement("font").also { f -> f.setAttribute("name", font); f.setAttribute("style", "normal"); f.setAttribute("size", LayoutUnits.num(size)) })
        e.appendChild(XElement("text").also { it.appendChild(XText(text)) })
        return addPart(title, e)
    }

    private fun sizeEl(l: Float, t: Float, w: Float, h: Float) = XElement("size").also {
        it.setAttribute("left", LayoutUnits.num(l)); it.setAttribute("top", LayoutUnits.num(t))
        it.setAttribute("width", LayoutUnits.num(w)); it.setAttribute("height", LayoutUnits.num(h))
    }

    private fun addPart(title: String, e: XElement, keepId: Boolean = false): Part {
        val key = if (keepId && e.getAttribute("id").isNotBlank()) e.getAttribute("id") else uniqueKey(title)
        e.setAttribute("id", key)
        val p = Part(key, null, 0, e, isNew = true)
        p.title = title
        added.add(p)
        renumber()
        return p
    }

    /** A new part's name: its id (how later templates name it) follows. */
    fun rename(p: Part, title: String) {
        if (!p.isNew || title.isBlank()) return
        p.title = title
        p.key = ""
        p.key = uniqueKey(title)
        p.work.setAttribute("id", p.key)
    }

    fun remove(p: Part) {
        if (added.remove(p)) renumber()
    }

    // ---- settings ----

    /** Every setting name in use: the layout's and the builder's. */
    fun settingNames(layout: Layout?): Set<String> = (layout?.datas?.keys ?: emptySet()) + settings.map { it.name }

    fun addSetting(type: String, desc: String, layout: Layout?): Setting {
        val base = Templates.slug(desc).replace("-", "").ifBlank { type }
        var n = base
        var i = 2
        val used = settingNames(layout)
        while (n in used) n = base + i++
        val s = Setting(n, type, desc)
        if (type == "choice") { s.items.add("Option 1" to "option1"); s.default = "option1" }
        settings.add(s)
        return s
    }

    fun removeSetting(s: Setting) {
        settings.remove(s)
        menuAdds.removeAll { it.second == s.name }
        for (o in settings) if (o.type == "menu") o.items.removeAll { it.second == s.name }
    }

    // ---- output ----

    private fun hideIn(e: XElement) {
        e.kids().filter { it.tagName == "visible" }.forEach { e.removeChild(it) }
        e.appendChild(XElement("visible").also { it.appendChild(XText("false")) })
    }

    private fun safeComment(s: String) = " " + s.replace("--", "-").replace("<", "").replace(">", "") + " "

    /** The draft as a whole layout (a blank layout's live preview). */
    fun styleXml(): String {
        val root = MiniXml.parse(preXml)
        val layoutEl = root.kids().firstOrNull { it.tagName == "layout" } ?: XElement("layout").also { root.appendChild(it) }
        for (s in settings) root.insertBefore(s.toXml(), layoutEl)
        for (e in extrasRoot) root.insertBefore(e.copy(), layoutEl)
        if (tilesAdd.isNotEmpty()) {
            val tiles = XElement("tiles")
            for (t in tilesAdd) tiles.appendChild(XElement("tile").also { it.setAttribute("menu", t.menu); it.setAttribute("label", t.label); it.setAttribute("icon", t.icon.ifBlank { "dot" }) })
            root.insertBefore(tiles, layoutEl)
        }
        for (p in added) {
            layoutEl.appendChild(XComment(safeComment(p.name)))
            layoutEl.appendChild(p.work.copy().also { if (p.hidden) hideIn(it) })
        }
        return MiniXml.serialize(root)
    }

    /**
     * The draft as a template. [base] names the template this one builds on (the selected one), so the saved file
     * applies on top of it. `unitwidth` is the layout's own width: the numbers are already in its units.
     */
    fun templateXml(name: String, label: String, description: String = this.description, base: String? = null): String {
        val root = XElement("template")
        root.setAttribute("name", name)
        root.setAttribute("label", label)
        if (description.isNotBlank()) root.setAttribute("description", description)
        if (author.isNotBlank()) root.setAttribute("author", author)
        if (version.isNotBlank()) root.setAttribute("version", version)
        if (blank) {
            // A whole layout of its own: its card size, settings, tiles and every part in its <layout>.
            root.setAttribute("base", "none")
            root.setAttribute("width", LayoutUnits.num(width))
            root.setAttribute("height", LayoutUnits.num(height))
            for (n in MiniXml.parse(styleXml()).children.toList()) root.appendChild(if (n is XElement) n.copy() else n)
            return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + pretty(MiniXml.serialize(root))
        }
        if (!base.isNullOrBlank()) root.setAttribute("base", base)
        if (width > 0f) root.setAttribute("unitwidth", LayoutUnits.num(width))
        if (added.isNotEmpty() || settings.isNotEmpty() || extrasAdd.isNotEmpty()) {
            val add = XElement("add")
            for (s in settings) add.appendChild(s.toXml())
            for (e in extrasAdd) add.appendChild(e.copy())
            for (p in added) add.appendChild(p.work.copy().also { if (p.hidden) hideIn(it) })
            root.appendChild(add)
        }
        for ((m, s) in menuAdds) root.appendChild(XElement("add-item").also { it.setAttribute("menu", m); it.setAttribute("value", s); it.setAttribute("name", s) })
        for (t in tilesAdd) root.appendChild(XElement("add-tile").also { it.setAttribute("menu", t.menu); it.setAttribute("label", t.label); it.setAttribute("icon", t.icon.ifBlank { "dot" }) })
        for (m in tilesHide) root.appendChild(XElement("hide-tile").also { it.setAttribute("menu", m) })
        for (e in extrasRoot) root.appendChild(e.copy())
        for (p in own) {
            val attrs = p.touched.filter { it.startsWith("@") }.map { it.substring(1) }
            val kinds = listOf("size", "src", "font", "color", "align", "text", "visible").filter { it in p.touched }
            if (attrs.isNotEmpty() || kinds.isNotEmpty()) {
                val patch = XElement("patch")
                patch.setAttribute("target", p.key)
                for (a in attrs) patch.setAttribute(a, p.work.getAttribute(a))
                for (tag in kinds) for (e in entries(p, tag)) patch.appendChild(e.copy())
                // A "shown when" that was cleared: always shown.
                if ("visible" in p.touched && entries(p, "visible").isEmpty()) patch.appendChild(XElement("visible").also { it.appendChild(XText("true")) })
                root.appendChild(patch)
            }
            if (p.hidden) root.appendChild(XElement("hide").also { it.setAttribute("target", p.key) })
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + pretty(MiniXml.serialize(root))
    }

    /** The draft for the live preview, applied on top of [preXml]. */
    fun previewInfo(): Templates.Info = Templates.info("builder", templateXml("builder", "Template builder"))

    // ---- opening a template ----

    /**
     * Loads [xml] (a template) into this builder, whose [preXml] must be what it builds on (a blank builder for a
     * `base="none"` template). What the builder doesn't edit is kept and written back as it was.
     */
    fun load(name: String, xml: String) {
        val root = MiniXml.parse(xml)
        if (!blank) {
            // Written for another layout width: into this layout's units first (as Templates.apply does).
            val writtenW = root.getAttribute("unitwidth").toFloatOrNull() ?: MiniXml.parse(preXml).getAttribute("legacywidth").toFloatOrNull()
            if (writtenW != null && writtenW > 0f && width > 0f && kotlin.math.abs(width - writtenW) > 0.01f) LayoutUnits.scaleTree(root, width / writtenW, rootSize = false)
        }
        editing = name
        baseName = root.getAttribute("base").takeIf { it.isNotBlank() && !it.equals("none", true) }
        label = root.getAttribute("label")
        description = root.getAttribute("description")
        author = root.getAttribute("author")
        version = root.getAttribute("version")
        fun settingFrom(d: XElement): Setting? {
            val t = d.getAttribute("type")
            val type = when {
                t == "text" || t == "image" || t == "color" -> t
                t == "multi_select" -> "menu"
                t.isBlank() -> {
                    val its = d.kids().filter { it.tagName == "item" }.map { it.getAttribute("name") to it.getAttribute("value") }
                    if (its == listOf("Off" to "", "On" to "on")) "toggle" else "choice"
                }
                else -> return null
            }
            // Settings with more than the builder edits (icons, picture rows, presets…) are kept as they were.
            val known = setOf("name", "default", "desc", "type")
            if (d.attrs.keys.any { it !in known } || d.kids().any { it.tagName != "item" }) return null
            val s = Setting(d.getAttribute("name"), type, d.getAttribute("desc"))
            s.default = d.getAttribute("default")
            if (type != "toggle") for (it in d.kids().filter { it.tagName == "item" }) s.items.add(it.getAttribute("name") to it.getAttribute("value"))
            return s
        }
        fun addElement(e: XElement, comment: String?) {
            val title = comment?.trim()?.takeIf { it.isNotBlank() } ?: e.getAttribute("id").ifBlank { if (e.tagName == "image") "Picture" else "Text" }
            addPart(title, e.copy(), keepId = true)
        }
        if (blank) {
            for (n in root.kids()) {
                when (n.tagName) {
                    "data" -> settingFrom(n)?.let { settings.add(it) } ?: extrasRoot.add(n.copy())
                    "tiles" -> for (t in n.kids()) tilesAdd.add(TileDef(t.getAttribute("menu"), t.getAttribute("label"), t.getAttribute("icon")))
                    "layout" -> {
                        var c: String? = null
                        for (k in n.children.toList()) {
                            if (k is XComment) { c = k.text; continue }
                            if (k !is XElement) continue
                            if (k.tagName == "image" || k.tagName == "text") addElement(k, c)
                            c = null
                        }
                    }
                    else -> extrasRoot.add(n.copy())
                }
            }
            return
        }
        for (c in root.kids()) {
            when (c.tagName) {
                "patch" -> {
                    val p = own.firstOrNull { it.key == c.getAttribute("target") } ?: own.firstOrNull { "#${it.no}" == c.getAttribute("target") }
                    if (p == null) { extrasRoot.add(c.copy()); continue }
                    for ((an, av) in c.attrs) if (an != "target") { p.work.setAttribute(an, av); p.touched.add("@$an") }
                    val kids = c.kids()
                    for (tag in kids.filter { !it.hasAttribute("mode") }.map { it.tagName }.distinct()) {
                        p.work.kids().filter { it.tagName == tag }.forEach { p.work.removeChild(it) }
                        for (e in kids.filter { it.tagName == tag && !it.hasAttribute("mode") }) p.work.appendChild(e.copy())
                        p.touched.add(tag)
                    }
                    // prepend / append entries are kept as they were written.
                    if (kids.any { it.hasAttribute("mode") }) extrasRoot.add(XElement("patch").also { x ->
                        x.setAttribute("target", c.getAttribute("target"))
                        kids.filter { it.hasAttribute("mode") }.forEach { x.appendChild(it.copy()) }
                    })
                }
                "hide" -> own.firstOrNull { it.key == c.getAttribute("target") }?.let { it.hidden = true } ?: extrasRoot.add(c.copy())
                "add" -> {
                    var comment: String? = null
                    for (n in c.children.toList()) {
                        if (n is XComment) { comment = n.text; continue }
                        if (n !is XElement) continue
                        when {
                            n.tagName == "image" || n.tagName == "text" -> addElement(n, comment)
                            n.tagName == "data" -> settingFrom(n)?.let { settings.add(it) } ?: extrasAdd.add(n.copy())
                            else -> extrasAdd.add(n.copy())
                        }
                        comment = null
                    }
                }
                "add-item" -> {
                    val v = c.getAttribute("value")
                    if (c.getAttribute("name").let { it.isBlank() || it == v } && c.getAttribute("before").isBlank()) menuAdds.add(c.getAttribute("menu") to v) else extrasRoot.add(c.copy())
                }
                "add-tile" -> if (c.hasAttribute("status") || c.hasAttribute("when") || c.hasAttribute("before")) extrasRoot.add(c.copy())
                    else tilesAdd.add(TileDef(c.getAttribute("menu"), c.getAttribute("label"), c.getAttribute("icon")))
                "hide-tile" -> tilesHide.add(c.getAttribute("menu"))
                else -> extrasRoot.add(c.copy())
            }
        }
    }

    /** One element per line, indented, so a saved template reads like a hand-written one. */
    private fun pretty(xml: String): String {
        val out = StringBuilder()
        var depth = 0
        val rx = Regex("<!--.*?-->|<[^>]+>|[^<]+", RegexOption.DOT_MATCHES_ALL)
        for (m in rx.findAll(xml)) {
            val tok = m.value
            when {
                tok.startsWith("</") -> {
                    depth--
                    if (out.endsWith(">")) out.append("\n").append("  ".repeat(depth.coerceAtLeast(0)))
                    out.append(tok)
                }
                tok.startsWith("<?") -> out.append(tok)
                tok.startsWith("<!--") -> { if (out.isNotEmpty()) out.append("\n").append("  ".repeat(depth)); out.append(tok) }
                tok.startsWith("<") -> {
                    if (out.isNotEmpty()) out.append("\n").append("  ".repeat(depth))
                    out.append(tok)
                    if (!tok.endsWith("/>")) depth++
                }
                tok.isBlank() -> {}
                else -> out.append(tok)
            }
        }
        return out.toString().trim() + "\n"
    }
}
