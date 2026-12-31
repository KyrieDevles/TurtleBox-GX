package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.MiniXml
import com.kyriedevles.turtleboxgx.xml.XComment
import com.kyriedevles.turtleboxgx.xml.XElement
import com.kyriedevles.turtleboxgx.xml.XNode

/**
 * Template patches. A template is a small XML file (`templates/<name>.xml`) whose root is `<template>`; it is merged
 * into the base layout before the layout is read, so the rest of the app never knows. See the style-patches spec.
 *
 *  - `<patch target="id">`: each child tag present replaces that tag's entries on the element (all `<size>`, all `<src>`, `<visible>`, …).
 *    Other attributes on `<patch>` (e.g. `index`) are set on the element.
 *  - `<hide target="id"/>`: the element is never visible.
 *  - `<add>`: new `<image>`/`<text>` elements (added to the layout) and `<data>`/`<bool>` entries (added to the base).
 *  - `<hide-data name="x"/>`: removes the field from every settings menu that lists it; `<default name="x" value="y"/>`: changes a data's default.
 *  - `<add-item menu="m" value="#" name="Heading"/>` adds a section heading (can repeat); `<add-item menu="m" value="x" before="y"/>` adds option x to menu m (at the end, or before y); `name="Label"` sets the text shown.
 *  - `<patch>` children may carry mode="prepend" / "append" to add entries above/below the existing ones instead of replacing them.
 *  - `<set>` holds `<data>`/`<bool>` that replace a same-named one in the base (or add it).
 *  - `<add-tile menu label icon status before/>` / `<hide-tile menu/>` change the Card page's edit dock tiles.
 *  - root attributes `width` / `height` change the card size; `description`, `author`, `version` show in the picker; `requires="a b"` warns if the layout lacks those names.
 *  - `is_<name>` is forced to true while the template is active.
 * An element is found by its `id` attribute, or by the XML comment written just above it (lower-cased, spaces become `-`).
 * Several elements under the same comment are `name`, `name#2`, `name#3`, …; any element can also be addressed as `#N`
 * (its position among the layout's images and texts, starting at 0), which is fragile if the base is reordered.
 *
 * A blank-slate template replaces the base instead of patching it: `<template base="none" width height>` holding a
 * whole layout (`<data>`, `<bool>`, `<tiles>`, `<layout>`, …), or a plain `<style>` file (any standalone layout).
 * Nothing comes from the base layout; its pictures and fonts are still found after the template's own.
 *
 * `<template base="other">` patches on top of the template `other` (itself a patch or a blank slate) instead of the
 * base layout; chains can go several deep (see [applyChain]). Its pictures are looked up in its own folder, then each
 * template it builds on, nearest first. A missing or looping base falls back to the base layout with a note.
 */
object Templates {
    /**
     * One element a template can name: [key] is its id, or the slug of the comment above it (`label#2`, `#3`… for
     * repeats), or `#N` (its place among the layout's elements) when it has neither. [comment] is the comment's text.
     */
    class Target(val key: String, val comment: String?, val no: Int, val element: XElement) {
        /** Other names it answers to when no element has that name itself: its short headings. */
        var aliases: List<String> = emptyList()
    }

    /** The elements of a `<layout>` in order, with the names templates use for them (see [apply]). */
    fun targetsOf(layoutEl: XElement): List<Target> {
        val out = ArrayList<Target>()
        var comment: String? = null
        var commentText: String? = null
        // Every comment in the run above an element: a heading stays usable when a longer note is added under it.
        val run = ArrayList<String>()
        var elementNo = 0
        val labelCount = HashMap<String, Int>()
        for (n in layoutEl.children.toList()) {
            when {
                n is XComment -> { comment = slug(n.text).ifBlank { null }; commentText = n.text.trim(); run.add(n.text) }
                n is XElement && (n.tagName == "image" || n.tagName == "text") -> {
                    val id = n.getAttribute("id").ifBlank { comment }
                    var key = "#$elementNo"
                    if (id != null) {
                        val k = (labelCount[id] ?: 0) + 1
                        labelCount[id] = k
                        // The first element with a label is `label`, the next ones `label#2`, `label#3`, …
                        key = if (k == 1) id else "$id#$k"
                    }
                    out.add(Target(key, commentText, elementNo, n).also { t ->
                        // "ATK value (box = …)" is also `atk-value`; a "CARDCOPY" line above a note is also `cardcopy`.
                        if (n.getAttribute("id").isBlank()) t.aliases = run.map { slug(it.substringBefore('(')) }.filter { it.isNotBlank() && it != key }
                    })
                    run.clear()
                    elementNo++
                    comment = null
                    commentText = null
                }
                n is XElement -> { comment = null; commentText = null; run.clear() }
            }
        }
        return out
    }

    class Info(val name: String, val label: String, val xml: String, val description: String = "", val author: String = "", val version: String = "")
    class Result(val xml: String, val notes: List<String>)

    private fun parse(xml: String): XElement = MiniXml.parse(xml)

    /** True for a template that is a whole layout of its own (see [apply]). */
    fun isBlankSlate(xml: String): Boolean = try {
        val r = parse(xml)
        r.tagName == "style" || r.getAttribute("base").equals("none", ignoreCase = true)
    } catch (e: Exception) {
        false
    }

    fun info(name: String, xml: String): Info {
        return try {
            val r = parse(xml)
            if (r.tagName == "style") {
                // A standalone layout: its <styleinfo> names it.
                val si = r.kids().firstOrNull { it.tagName == "styleinfo" }
                fun f(t: String) = si?.kids()?.firstOrNull { it.tagName == t }?.textContent()?.trim().orEmpty()
                return Info(name, f("label").ifBlank { name }, xml, f("desc"), f("author"), f("version"))
            }
            Info(name, r.getAttribute("label").ifBlank { name }, xml, r.getAttribute("description"), r.getAttribute("author"), r.getAttribute("version"))
        } catch (e: Exception) {
            Info(name, name, xml)
        }
    }

    fun slug(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private fun kids(e: XElement): List<XElement> = e.kids()

    private fun baseOf(t: Info): String = try {
        val r = parse(t.xml)
        if (r.tagName == "template") r.getAttribute("base").trim() else ""
    } catch (e: Exception) {
        ""
    }

    private fun find(name: String, all: Map<String, Info>): Info? = all.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    /** The templates [name] builds on, nearest first (empty for one that patches the base layout or is a blank slate). */
    fun parents(name: String, all: Map<String, Info>): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        var cur = find(name, all) ?: return out
        seen.add(cur.name.lowercase())
        while (true) {
            val b = baseOf(cur)
            if (b.isEmpty() || b.equals("none", ignoreCase = true)) break
            val p = find(b, all) ?: break
            if (!seen.add(p.name.lowercase())) break
            out.add(p.name)
            cur = p
        }
        return out
    }

    /** [t] on top of whatever it builds on: another template (`base="name"`), nothing (`base="none"`) or the base layout. */
    fun applyChain(base: String, t: Info, all: Map<String, Info>, seen: Set<String> = emptySet()): Result {
        val b = baseOf(t)
        if (b.isEmpty() || b.equals("none", ignoreCase = true)) return apply(base, t)
        val parent = find(b, all)
        val here = seen + t.name.lowercase()
        if (parent == null || parent.name.lowercase() in here) {
            val r = apply(base, t)
            val why = if (parent == null) "no template '$b'" else "'$b' leads back to itself"
            return Result(r.xml, listOf("template ${t.name}: base $why, so it patches the base layout") + r.notes)
        }
        val pr = applyChain(base, parent, all, here)
        val r = apply(pr.xml, t)
        return Result(r.xml, pr.notes + r.notes)
    }

    /** The template's own layout (blank slate), with its `is_<name>` flag set. */
    private fun blankSlate(base: String, t: Info, troot: XElement): Result {
        val root: XElement
        if (troot.tagName == "style") {
            root = troot
        } else {
            // <template base="none">: its children are the layout; its card size, or the base's.
            root = XElement("style")
            val b = try { parse(base) } catch (e: Exception) { null }
            for (a in listOf("width", "height", "savename")) {
                val v = troot.getAttribute(a).ifBlank { b?.getAttribute(a).orEmpty() }
                if (v.isNotBlank()) root.setAttribute(a, v)
            }
            for (n in troot.children.toList()) root.appendChild(if (n is XElement) n.copy() else n)
        }
        val notes = ArrayList<String>()
        if (root.kids().none { it.tagName == "layout" }) notes.add("template ${t.name}: no <layout> (a blank-slate template needs its own)")
        val flag = "is_" + t.name.lowercase().replace(Regex("[^a-z0-9_]+"), "_")
        root.kids().firstOrNull { it.tagName == "bool" && it.getAttribute("name") == flag }?.setAttribute("value", "true") ?: run {
            val bl = XElement("bool")
            bl.setAttribute("name", flag)
            bl.setAttribute("value", "true")
            root.insertBefore(bl, root.kids().firstOrNull { it.tagName == "layout" })
        }
        return Result(MiniXml.serialize(root), notes)
    }

    fun apply(base: String, t: Info): Result {
        val troot = parse(t.xml)
        if (troot.tagName == "style" || troot.getAttribute("base").equals("none", ignoreCase = true)) return blankSlate(base, t, troot)
        val notes = ArrayList<String>()
        val root = parse(base)
        // A template written for another layout width (its `unitwidth`, or the base's `legacywidth` when it says
        // nothing) is rescaled to the base's width first, so its boxes and sizes land in the same place.
        val baseW = root.getAttribute("width").toFloatOrNull()
        val writtenW = troot.getAttribute("unitwidth").toFloatOrNull() ?: root.getAttribute("legacywidth").toFloatOrNull()
        if (baseW != null && writtenW != null && writtenW > 0f && kotlin.math.abs(baseW - writtenW) > 0.01f) {
            LayoutUnits.scaleTree(troot, baseW / writtenW, rootSize = true)
        }
        for (a in listOf("width", "height")) if (troot.hasAttribute(a)) root.setAttribute(a, troot.getAttribute(a))
        val layoutEl = kids(root).firstOrNull { it.tagName == "layout" } ?: return Result(base, listOf("The base layout has no <layout>."))

        // Targets: id attribute, or the comment above the element, and #N for every element.
        val targets = LinkedHashMap<String, XElement>()
        for (tg in targetsOf(layoutEl)) {
            if (tg.key != "#${tg.no}") targets[tg.key] = tg.element
            targets["#${tg.no}"] = tg.element
        }
        for (tg in targetsOf(layoutEl)) for (a in tg.aliases) if (a !in targets) targets[a] = tg.element

        // The auto flag.
        val flag = "is_" + t.name.lowercase().replace(Regex("[^a-z0-9_]+"), "_")
        val existing = kids(root).firstOrNull { it.tagName == "bool" && it.getAttribute("name") == flag }
        if (existing != null) {
            existing.setAttribute("value", "true")
        } else {
            val b = XElement("bool")
            b.setAttribute("name", flag)
            b.setAttribute("value", "true")
            root.insertBefore(b, layoutEl)
        }

        var spreadReplaced = false
        for (c in kids(troot)) {
            when (c.tagName) {
                "patch" -> {
                    val el = targets[c.getAttribute("target")]
                    if (el == null) {
                        notes.add("template ${t.name}: no element '${c.getAttribute("target")}'")
                        continue
                    }
                    for ((an, av) in c.attrs) if (an != "target") el.setAttribute(an, av)
                    val parts = kids(c)
                    val replacing = parts.filter { !it.hasAttribute("mode") }
                    val adding = parts.filter { it.hasAttribute("mode") }
                    // Entries without mode replace all of that tag's entries; entries with mode="prepend" / "append"
                    // are put above / below the entries the element already has.
                    for (tag in replacing.map { it.tagName }.distinct()) {
                        kids(el).filter { it.tagName == tag }.forEach { el.removeChild(it) }
                    }
                    for (p in replacing) el.appendChild(p.copy())
                    for (p in adding) {
                        val copy = p.copy()
                        val mode = copy.getAttribute("mode")
                        copy.removeAttribute("mode")
                        val same = kids(el).filter { it.tagName == copy.tagName }
                        when {
                            same.isEmpty() -> el.appendChild(copy)
                            mode == "prepend" -> el.insertBefore(copy, same.first())
                            else -> el.insertBefore(copy, el.nextSiblingOf(same.last()))
                        }
                    }
                }
                "hide" -> {
                    val el = targets[c.getAttribute("target")]
                    if (el == null) {
                        notes.add("template ${t.name}: no element '${c.getAttribute("target")}'")
                        continue
                    }
                    kids(el).filter { it.tagName == "visible" }.forEach { el.removeChild(it) }
                    val v = XElement("visible")
                    v.appendChild(com.kyriedevles.turtleboxgx.xml.XText("false"))
                    el.appendChild(v)
                }
                "add" -> for (a in kids(c)) {
                    val copy = a.copy()
                    if (a.tagName == "data" || a.tagName == "bool") {
                        val dup = kids(root).any { it.tagName == a.tagName && it.getAttribute("name") == a.getAttribute("name") }
                        if (dup) notes.add("template ${t.name}: '${a.getAttribute("name")}' already exists, skipped") else root.insertBefore(copy, layoutEl)
                    } else {
                        layoutEl.appendChild(copy)
                    }
                }
                "set" -> for (a in kids(c)) {
                    if (a.tagName != "data" && a.tagName != "bool") continue
                    val copy = a.copy()
                    val old = kids(root).firstOrNull { it.tagName == a.tagName && it.getAttribute("name") == a.getAttribute("name") }
                    if (old != null) {
                        root.replaceChild(copy, old)
                        notes.add("template ${t.name}: replaced '${a.getAttribute("name")}'")
                    } else {
                        root.insertBefore(copy, layoutEl)
                    }
                }
                "hide-data" -> {
                    // Removes the field from every settings menu (multi_select) that lists it. The data itself stays defined.
                    val name = c.getAttribute("name")
                    var found = false
                    for (d in kids(root).filter { it.tagName == "data" && it.getAttribute("type") == "multi_select" }) {
                        for (item in kids(d).filter { it.tagName == "item" && (it.getAttribute("value") == name || it.getAttribute("name") == name) }) {
                            d.removeChild(item)
                            found = true
                        }
                    }
                    if (!found) notes.add("template ${t.name}: no menu field '$name' to hide")
                }
                "add-tile", "hide-tile" -> {
                    // The Card page's edit dock. <tiles> is created with the five default tiles if the base has none.
                    val tiles: XElement = kids(root).firstOrNull { it.tagName == "tiles" } ?: run {
                        val tiles = XElement("tiles")
                        for ((m, l, i) in listOf(
                            Triple("cardtextmenu", "Effect text", "text"), Triple("cardname", "Name", "name"),
                            Triple("atkdef", "Stats", "stats"), Triple("cardbg", "Frame", "frame"),
                        )) {
                            val e = XElement("tile")
                            e.setAttribute("menu", m); e.setAttribute("label", l); e.setAttribute("icon", i)
                            tiles.appendChild(e)
                        }
                        root.insertBefore(tiles, layoutEl)
                        tiles
                    }
                    val menu = c.getAttribute("menu")
                    if (c.tagName == "hide-tile") {
                        val old = kids(tiles).firstOrNull { it.getAttribute("menu") == menu }
                        if (old == null) notes.add("template ${t.name}: no tile '$menu' to hide") else tiles.removeChild(old)
                    } else if (kids(tiles).none { it.getAttribute("menu") == menu }) {
                        val e = XElement("tile")
                        e.setAttribute("menu", menu)
                        e.setAttribute("label", c.getAttribute("label").ifBlank { menu })
                        e.setAttribute("icon", c.getAttribute("icon").ifBlank { "dot" })
                        if (c.hasAttribute("status")) e.setAttribute("status", c.getAttribute("status"))
                        if (c.hasAttribute("when")) e.setAttribute("when", c.getAttribute("when"))
                        e.setAttribute("tpl", "1")
                        val before = c.getAttribute("before")
                        val ref = if (before.isBlank()) null else kids(tiles).firstOrNull { it.getAttribute("menu") == before }
                        if (ref != null) tiles.insertBefore(e, ref) else tiles.appendChild(e)
                    }
                }
                "add-item" -> {
                    // Adds an option to an existing menu (multi_select) while the template is active.
                    val menuName = c.getAttribute("menu")
                    val v = c.getAttribute("value")
                    val m = kids(root).firstOrNull { it.tagName == "data" && it.getAttribute("name") == menuName }
                    if (m == null || v.isBlank()) {
                        notes.add("template ${t.name}: no menu '$menuName' for add-item")
                    } else if (v.startsWith("#") || kids(m).none { it.tagName == "item" && it.getAttribute("value") == v }) {
                        val item = XElement("item")
                        item.setAttribute("name", c.getAttribute("name").ifBlank { v })
                        item.setAttribute("value", v)
                        val before = c.getAttribute("before")
                        val ref = if (before.isBlank()) null else kids(m).firstOrNull { it.tagName == "item" && it.getAttribute("value") == before }
                        if (ref != null) m.insertBefore(item, ref) else m.appendChild(item)
                    }
                }
                "default" -> {
                    val d = kids(root).firstOrNull { it.tagName == "data" && it.getAttribute("name") == c.getAttribute("name") }
                    if (d == null) notes.add("template ${t.name}: no data '${c.getAttribute("name")}' for default") else d.setAttribute("default", c.getAttribute("value"))
                }
                "spread", "flip" -> {
                    // The extra cards (see [Spread]); a template's rules replace any the base has.
                    if (!spreadReplaced) kids(root).filter { it.tagName == "spread" || it.tagName == "flip" }.forEach { root.removeChild(it) }
                    spreadReplaced = true
                    root.insertBefore(c.copy(), layoutEl)
                }
                else -> notes.add("template ${t.name}: unknown <${c.tagName}> ignored")
            }
        }
        // requires="a b c": names the template relies on in the base (or adds itself).
        troot.getAttribute("requires").split(Regex("[,\\s]+")).filter { it.isNotBlank() }.forEach { need ->
            val has = kids(root).any { (it.tagName == "data" || it.tagName == "bool") && it.getAttribute("name") == need }
            if (!has) notes.add("template ${t.name}: needs '$need' but the layout does not define it")
        }
        return Result(MiniXml.serialize(root), notes)
    }
}


/** Names a layout uses (in {{name}} or click="name") that nothing defines. */
object NameCheck {
    // Names the app itself provides at run time.
    private val builtin = setOf("template")

    fun undefined(xml: String, layout: Layout): List<String> {
        val body = xml.replace(Regex("<!--[\\s\\S]*?-->"), "")
        val out = LinkedHashSet<String>()
        for (m in Regex("\\{\\{([^{}]+)\\}\\}").findAll(body)) {
            val n = m.groupValues[1].trim()
            if (n.isEmpty() || n in builtin) continue
            if (!layout.datas.containsKey(n) && !layout.bools.containsKey(n)) out.add(n)
        }
        for (m in Regex("click=\"([^\"]+)\"").findAll(body)) {
            val n = m.groupValues[1].trim()
            if (n.isNotEmpty() && !layout.datas.containsKey(n)) out.add(n)
        }
        return out.toList()
    }
}
