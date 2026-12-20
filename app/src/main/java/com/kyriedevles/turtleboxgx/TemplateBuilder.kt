package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.MiniXml
import com.kyriedevles.turtleboxgx.xml.XElement
import com.kyriedevles.turtleboxgx.xml.XText

/**
 * The template builder's draft (stage 1: changing parts of the layout in use). [preXml] is the layout as the card shows
 * it before the draft (the base with the selected template, if any). Each part keeps a working copy of its element;
 * the edited kinds of entry (size, src, font, color, align) and index / hidden are written as one template:
 * `<patch target>` with all of that part's entries of an edited kind (so its conditions stay in order) and `<hide>`.
 */
class TemplateBuilder(preXml: String) {
    class Part(val key: String, val comment: String?, val no: Int, val original: XElement) {
        var work: XElement = original.copy()
        val kind: String get() = original.tagName
        val touched = HashSet<String>()
        var hidden = false
        val changed: Boolean get() = touched.isNotEmpty() || hidden

        /** A name for lists: the comment above it, its id, or "picture 12" / "text 12". */
        val name: String
            get() = comment?.takeIf { it.isNotBlank() } ?: original.getAttribute("id").ifBlank { null }
                ?: ((if (kind == "image") "picture " else "text ") + no)
    }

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
        val old = parts.associateBy { it.key }
        preXml = xml
        val root = MiniXml.parse(xml)
        width = root.getAttribute("width").toFloatOrNull() ?: 0f
        height = root.getAttribute("height").toFloatOrNull() ?: 0f
        val layoutEl = root.kids().firstOrNull { it.tagName == "layout" }
        parts = if (layoutEl == null) emptyList() else Templates.targetsOf(layoutEl).map { t ->
            Part(t.key, t.comment, t.no, t.element).also { p ->
                old[t.key]?.takeIf { it.changed && it.kind == p.kind }?.let { o ->
                    p.work = o.work; p.touched.addAll(o.touched); p.hidden = o.hidden
                }
            }
        }
    }

    val changedCount: Int get() = parts.count { it.changed }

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

    fun active(p: Part, tag: String, ctx: Ctx): XElement? = entries(p, tag).getOrNull(activeIndex(p, tag, ctx))

    /** The active size as left, top, width, height, or null. */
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

    /** The active entry's text (for src / color / align), or "". */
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

    fun index(p: Part): String = p.work.getAttribute("index")

    fun setIndex(p: Part, v: String) {
        p.work.setAttribute("index", v)
        p.touched.add("index")
    }

    fun reset(p: Part) {
        p.work = p.original.copy()
        p.touched.clear()
        p.hidden = false
    }

    fun resetAll() = parts.forEach { reset(it) }

    /**
     * The draft as a template. [base] names the template this one builds on (the selected one), so the saved file
     * applies on top of it. `unitwidth` is the layout's own width: the numbers are already in its units.
     */
    fun templateXml(name: String, label: String, description: String = "", base: String? = null): String {
        val root = XElement("template")
        root.setAttribute("name", name)
        root.setAttribute("label", label)
        if (description.isNotBlank()) root.setAttribute("description", description)
        if (!base.isNullOrBlank()) root.setAttribute("base", base)
        if (width > 0f) root.setAttribute("unitwidth", LayoutUnits.num(width))
        for (p in parts) {
            if (p.touched.any { it != "index" }) {
                val patch = XElement("patch")
                patch.setAttribute("target", p.key)
                if ("index" in p.touched) patch.setAttribute("index", index(p))
                for (tag in listOf("size", "src", "font", "color", "align")) if (tag in p.touched) {
                    for (e in entries(p, tag)) patch.appendChild(e.copy())
                }
                root.appendChild(patch)
            } else if ("index" in p.touched) {
                val patch = XElement("patch")
                patch.setAttribute("target", p.key)
                patch.setAttribute("index", index(p))
                root.appendChild(patch)
            }
            if (p.hidden) {
                val h = XElement("hide")
                h.setAttribute("target", p.key)
                root.appendChild(h)
            }
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + pretty(MiniXml.serialize(root))
    }

    /** The draft for the live preview, applied on top of [preXml]. */
    fun previewInfo(): Templates.Info = Templates.info("builder", templateXml("builder", "Template builder"))

    /** One element per line, indented, so a saved template reads like a hand-written one. */
    private fun pretty(xml: String): String {
        val out = StringBuilder()
        var depth = 0
        val rx = Regex("<[^>]+>|[^<]+")
        for (m in rx.findAll(xml)) {
            val tok = m.value
            when {
                tok.startsWith("</") -> {
                    depth--
                    if (out.endsWith(">")) out.append("\n").append("  ".repeat(depth.coerceAtLeast(0)))
                    out.append(tok)
                }
                tok.startsWith("<?") -> out.append(tok)
                tok.startsWith("<") -> {
                    if (out.isNotEmpty()) out.append("\n").append("  ".repeat(depth))
                    out.append(tok)
                    if (!tok.endsWith("/>")) depth++
                }
                else -> out.append(tok)
            }
        }
        return out.toString().trim() + "\n"
    }
}
