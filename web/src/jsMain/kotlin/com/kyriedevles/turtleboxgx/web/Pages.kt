package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Templates
import kotlin.js.Promise

/** The Layouts, Sets and Templates pages. */
object Pages {
    private var setsBox: dynamic = null

    private fun page(p: dynamic, title: String, sub: String): dynamic {
        val wrap = h("div", "page")
        wrap.appendChild(h("h1", "page-title", title))
        wrap.appendChild(h("p", "muted", sub))
        p.appendChild(wrap)
        return wrap
    }

    private fun card(parent: dynamic, title: String? = null): dynamic {
        val c = h("div", "page-card")
        if (title != null) c.appendChild(h("div", "side-title", title.uppercase()))
        parent.appendChild(c)
        return c
    }

    private fun kv(parent: dynamic, k: String, v: String) {
        val r = h("div", "kv")
        r.appendChild(h("span", "muted", k))
        r.appendChild(h("span", null, v))
        parent.appendChild(r)
    }

    // ---- Layouts ----

    fun layouts(p: dynamic) {
        val w = page(p, "Layouts", "The layout draws the card: its XML (rules) and zip (pictures and fonts).")
        val c = card(w, "In use")
        kv(c, "Layout", App.layoutLabel + if (App.layoutCustom) "  (your files)" else "  (from the site)")
        kv(c, "XML", "${App.baseXml.length / 1024} KB")
        kv(c, "Zip", App.layoutZip?.let { "${it.entries.size} files" } ?: "none")
        kv(c, "Template", App.templates[App.template]?.info?.label ?: "none")
        val notes = ArrayList<String>()
        notes.addAll(App.templateNotes)
        val undef = App.undefinedNames.filter { !App.state.values.containsKey(it) }
        if (undef.isNotEmpty()) notes.add("${undef.size} name(s) used but never defined: " + undef.joinToString(", "))
        val missing = App.assets?.missing?.toList() ?: emptyList()
        if (missing.isNotEmpty()) notes.add("Files asked for but not found: " + missing.joinToString(", "))
        if (notes.isNotEmpty()) {
            val n = card(w, "Notes")
            for (t in notes) n.appendChild(h("p", "small", t))
        }
        val dev = card(w, "Your own layout files")
        dev.appendChild(h("p", "muted small", "For layout makers: load your XML and zip from this computer. They are kept in this browser until you switch back."))
        dev.appendChild(btn("Load XML + zip…", "hot-btn") {
            Ui.pickFiles(".xml,.zip,text/xml,application/zip", multiple = true) { fs ->
                val xml = fs.firstOrNull { (it.name as String).endsWith(".xml", true) }
                val zip = fs.firstOrNull { (it.name as String).endsWith(".zip", true) }
                if (xml == null) { Ui.toast("Choose the layout's .xml file (and its .zip)."); return@pickFiles }
                Ui.readFile(xml).then { xb ->
                    val zp: Promise<ByteArray?> = if (zip != null) Ui.readFile(zip).then { b -> b as ByteArray? } else Promise.resolve(null)
                    zp.then { zb ->
                        backupXml()
                        Store.put("layout.xml", utf8(xb)).then {
                            (if (zb != null) Store.putBytes("layout.zip", zb) else Promise.resolve<Any?>(null)).then {
                                Store.put("layout.custom", "1").then {
                                    Prefs.set("layoutName", (xml.name as String).substringBeforeLast('.'))
                                    App.autosave()
                                    later(300) { App.start() }
                                }
                            }
                        }
                    }
                }
            }
        })
        if (App.layoutCustom) {
            dev.appendChild(btn("Replace the XML only…", "hot-btn") {
                Ui.pickFiles(".xml,text/xml") { fs ->
                    Ui.readFile(fs[0]).then { xb -> backupXml(); Store.put("layout.xml", utf8(xb)).then { App.autosave(); later(300) { App.start() } } }
                }
            })
            dev.appendChild(btn("Back to the site's layout", "hot-btn") {
                Store.put("layout.custom", "0").then { App.autosave(); later(300) { App.start() } }
            })
        }
        dev.appendChild(btn("Download the XML in use", "hot-btn") { download("layout.xml", utf8Bytes(App.baseXml), "text/xml") })
        // The XML in use before the last load or replace: put it back (the current one becomes the backup).
        Prefs.get("layoutBackupAt")?.let { at ->
            dev.appendChild(btn("Restore backup ($at)", "hot-btn") {
                Ui.confirm("Restore backup?", "The layout XML saved on $at replaces the one in use (which is kept as the backup).", "Restore") {
                    Store.get("layout.backup.xml").then { old: Any? ->
                        if (old == null) { Ui.toast("No backup found."); return@then }
                        val cur = App.baseXml
                        Store.put("layout.backup.xml", cur).then {
                            Prefs.set("layoutBackupAt", stamp())
                            Store.put("layout.xml", old).then { Store.put("layout.custom", "1").then { App.autosave(); later(300) { App.start() } } }
                        }
                    }
                }
            })
        }
    }

    private fun stamp(): String {
        val d: dynamic = js("new Date()")
        return (d.toLocaleString() as String)
    }

    /** Keeps the XML in use as the backup before it is replaced. */
    private fun backupXml() {
        val cur = App.baseXml
        if (cur.isBlank()) return
        Store.put("layout.backup.xml", cur)
        Prefs.set("layoutBackupAt", stamp())
    }

    // ---- Sets (the card library) ----

    fun sets(p: dynamic? = null) {
        val host: dynamic = p ?: setsBox?.parentElement ?: return
        if (p == null) setsBox?.remove()
        val w = page(host, "Sets", "Cards saved in this browser. Download a card to keep a file of it or open it in the Android app.")
        setsBox = w
        val bar = h("div", "row-line")
        bar.appendChild(btn("Open card file…", "hot-btn") { App.openSetFile() })
        bar.appendChild(btn("Import card files into the library…", "hot-btn") { importMany() })
        w.appendChild(bar)
        val grid = h("div", "set-grid")
        w.appendChild(grid)
        Store.keys().then { keys ->
            val ids = keys.filter { it.startsWith("card.") }
            if (ids.isEmpty()) grid.appendChild(h("p", "muted", "No cards in the library yet. Use Save on the Card page."))
            allOf(ids.map { k -> Store.get(k).then { v: Any? -> k to v } }).then { list ->
                for ((k, v0) in list.filter { it.second != null }.sortedByDescending { (it.second.asDynamic().time as? Number)?.toDouble() ?: 0.0 }) {
                    val v: dynamic = v0
                    val id = k.removePrefix("card.")
                    val c = h("div", if (id == App.libraryId) "set-card on" else "set-card")
                    val img = h("img", "set-thumb")
                    img.src = (v.thumb as String?) ?: ""
                    img.alt = ""
                    c.appendChild(img)
                    c.appendChild(h("div", "set-name", (v.name as String?) ?: "Card"))
                    val d: dynamic = js("new Date(v.time || 0)")
                    c.appendChild(h("div", "muted small", d.toLocaleString() as String))
                    val row = h("div", "set-actions")
                    row.appendChild(btn("Open", "sq wide") {
                        val b = Store.bytesOf(v.zip) ?: return@btn
                        SetIO.read(b).then { st ->
                            App.libraryId = id
                            Prefs.set("libraryId", id)
                            Menu.close()
                            App.useState(st)
                            App.showPage("card")
                        }
                    })
                    row.appendChild(btn("⇩", "sq") { Store.bytesOf(v.zip)?.let { download(((v.name as String?) ?: "card").replace(Regex("[^A-Za-z0-9._ -]"), "_") + ".msoe-set", it, "application/octet-stream") } })
                    row.appendChild(btn("✕", "sq") {
                        Ui.confirm("Delete ${v.name}?", "It is removed from this browser's library.", "Delete") {
                            Store.del(k).then { if (App.libraryId == id) { App.libraryId = null; Prefs.set("libraryId", null) }; c.remove() }
                        }
                    })
                    c.appendChild(row)
                    grid.appendChild(c)
                }
            }
        }
    }

    private fun importMany() {
        Ui.pickFiles(".msoe-set,.zip", multiple = true) { fs ->
            allOf(fs.map { f ->
                Ui.readFile(f).then { b ->
                    SetIO.read(b).then { st ->
                        val o: dynamic = js("({})")
                        o.name = (st.values["cardname"] ?: (f.name as String).substringBeforeLast('.')).replace(Regex("<[^>]*>"), "")
                        o.time = js("Date.now()")
                        o.zip = b.toUint8()
                        o.thumb = ""
                        Store.put("card." + ImageLayers.newId(), o)
                    }.catch { null }
                }
            }).then { Ui.toast("Imported ${fs.size} file(s)."); sets() }
        }
    }

    // ---- Templates ----

    fun templateChooser() {
        val names = listOf("") + App.templates.keys
        val labels = listOf("Default (base layout)") + App.templates.values.map { it.info.label }
        Ui.choose("Template", labels, names.indexOf(App.template).coerceAtLeast(0)) { i -> App.selectTemplate(names[i]) }
    }

    fun templates(p: dynamic) {
        val w = page(p, "Templates", "Templates add card types and options on top of the base layout (Rush, custom mechanics…).")
        val list = h("div", "tpl-list")
        w.appendChild(list)
        fun row(key: String, title: String, sub: String, stored: Boolean) {
            val c = h("div", if (App.template == key) "tpl-row on" else "tpl-row")
            val t = h("div", "tpl-text")
            t.appendChild(h("div", "set-name", title))
            if (sub.isNotBlank()) t.appendChild(h("div", "muted small", sub))
            c.appendChild(t)
            if (App.template == key) c.appendChild(h("span", "fit-chip on", "IN USE"))
            else c.appendChild(btn("Use", "oct-btn small hot") { App.selectTemplate(key); App.showPage("templates") })
            if (stored) c.appendChild(btn("✕", "sq") {
                Ui.confirm("Remove $title?", "It is removed from this browser.", "Remove") {
                    removeStored(key).then { if (App.template == key) App.selectTemplate(""); App.showPage("templates") }
                }
            })
            list.appendChild(c)
        }
        row("", "Default (base layout)", App.layoutLabel, false)
        for ((k, s) in App.templates) {
            val i = s.info
            row(k, i.label, listOf(i.description, i.author.takeIf { it.isNotBlank() }?.let { "by $it" } ?: "", i.version.takeIf { it.isNotBlank() }?.let { "v$it" } ?: "").filter { it.isNotBlank() }.joinToString(" · ") + if (s.stored) " · yours" else "", s.stored)
        }
        val add = card(w, "Add a template")
        add.appendChild(h("p", "muted small", "Choose the template's .xml and, if it has one, its .zip of pictures. It is kept in this browser."))
        add.appendChild(btn("Load template…", "hot-btn") {
            Ui.pickFiles(".xml,.zip", multiple = true) { fs ->
                val xml = fs.firstOrNull { (it.name as String).endsWith(".xml", true) } ?: run { Ui.toast("Choose the template's .xml file."); return@pickFiles }
                val zip = fs.firstOrNull { (it.name as String).endsWith(".zip", true) }
                val name = Templates.slug((xml.name as String).substringBeforeLast('.'))
                Ui.readFile(xml).then { xb ->
                    val x = utf8(xb)
                    try { Templates.info(name, x) } catch (e: Throwable) { Ui.toast("That is not a template file: ${e.message}"); return@then }
                    val zp: Promise<ByteArray?> = if (zip != null) Ui.readFile(zip).then { b -> b as ByteArray? } else Promise.resolve(null)
                    zp.then { zb ->
                        Store.put("tpl.$name.xml", x).then {
                            (if (zb != null) Store.putBytes("tpl.$name.zip", zb) else Store.del("tpl.$name.zip")).then {
                                Store.get("tpl.list").then { l: Any? ->
                                    val names = ((l as String?)?.split('\n')?.filter { it.isNotBlank() } ?: emptyList()).toMutableList()
                                    if (name !in names) names.add(name)
                                    Store.put("tpl.list", names.joinToString("\n")).then {
                                        App.templates[name] = TplSource(Templates.info(name, x), null, true)
                                        App.forgetTplZip(name)
                                        Ui.toast("Added ${App.templates[name]?.info?.label}.")
                                        App.showPage("templates")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        })
    }

    private fun removeStored(name: String): Promise<Unit> =
        Store.del("tpl.$name.xml").then { Store.del("tpl.$name.zip") }.flat<Any?>().then { Store.get("tpl.list") }.flat<Any?>().then { l ->
            val names = ((l as String?)?.split('\n')?.filter { it.isNotBlank() && it != name } ?: emptyList())
            App.templates.remove(name)
            App.forgetTplZip(name)
            Store.put("tpl.list", names.joinToString("\n"))
        }.flat<Any?>().then { }
}
