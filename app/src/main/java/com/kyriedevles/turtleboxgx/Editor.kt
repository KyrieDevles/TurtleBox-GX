package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.util.TypedValue
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.content.Context
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The card being edited: its values plus the files stored with it (artwork). */
class CardState(val values: MutableMap<String, String> = LinkedHashMap(), val files: MutableMap<String, ByteArray> = LinkedHashMap()) {
    companion object {
        fun from(set: CardSet?): CardState =
            if (set == null) CardState() else CardState(LinkedHashMap(set.values), LinkedHashMap(set.files)).also { st ->
                // Cards saved before the Artwork menu change: the removed Extended values become Normal.
                if (st.values["image_type"] in setOf("white", "white50", "extendedfull")) st.values["image_type"] = ""
            }
    }
}

/** Writes a .msoe-set file: a zip with a `set` XML (key/value pairs) and the stored files. */
/** Files and settings behind "crop again": the uncropped picture stored beside the card's artwork, and the frame used. */
const val ART_ORIG = "artorig/"
const val ART_CROP = "artcrop_"

object SetWriter {
    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun build(layout: Layout, state: CardState): ByteArray {
        val ctx = Ctx(layout, state.values)
        val sb = StringBuilder("<?xml version='1.0' encoding='UTF-8' ?><save><style>")
        for (k in listOf("app-version", "author", "desc", "icon", "md5", "name", "url", "version")) {
            sb.append("<$k>").append(esc(layout.styleInfo[k] ?: "")).append("</$k>")
        }
        sb.append("</style>")
        val written = HashSet<String>()
        for (d in layout.datas.values) {
            if (d.type == "multi_select" || d.type == "button" || d.type == "fitstatus") continue
            if (TextLayers.isOrphan(d.name, state.values)) continue
            written.add(d.name)
            sb.append("<data><key>").append(esc(d.name)).append("</key><value>")
                .append(esc(state.values[d.name] ?: ctx.value(d.name))).append("</value></data>")
        }
        for ((k, v) in state.values) {
            if (k in written) continue
            sb.append("<data><key>").append(esc(k)).append("</key><value>").append(esc(v)).append("</value></data>")
        }
        sb.append("</save>")

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("set"))
            z.write(sb.toString().toByteArray(Charsets.UTF_8))
            z.closeEntry()
            for ((name, bytes) in state.files) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

/**
 * Builds the edit dialog for a tapped element from the layout's own `<data>` entries:
 * a `multi_select` entry lists several options, a dropdown has `<item>` choices, a text entry is typed,
 * and an image entry opens the picker. Nothing here is hard-coded to a card type, so new options added
 * to the XML show up without rebuilding the app.
 */
class Editor(
    private val activity: Activity,
    private val layout: Layout,
    private val state: CardState,
    private val onChanged: () -> Unit,
    private val pickImage: (String) -> Unit,
    /** Opens the crop screen again for the picture an image setting holds. */
    private val recropImage: ((String) -> Unit)? = null,
    /** Style samples for the style editor: the styles, and the setting being edited (a text layer shows its own text). */
    private val namePreview: ((List<Map<String, String>?>, String) -> List<android.graphics.Bitmap>)? = null,
    /** Called with the screen y where a docked menu starts (so the card can fit above it), or -1 when it closes. */
    private val onTop: ((Int) -> Unit)? = null,
    /** Starts moving and resizing a text box on the card (data name, what to run when finished). */
    private val onBox: ((String, () -> Unit) -> Unit)? = null,
    /** Imports a font or pattern file into the card for the Layer Effects editor (kind, then the stored path or null). */
    private val importFile: ((String, (String?) -> Unit) -> Unit)? = null,
    /** Fills a box with an image layer's row (the Overframe picture), for the layer type menu entry. */
    private val layerPanel: ((LinearLayout) -> Unit)? = null,
    /** Loads a picture from the card, template or layout assets (for picture choices). */
    private val loadBitmap: ((String) -> android.graphics.Bitmap?)? = null,
) {
    /** Sections that have an on/off switch in their header, and the value each switch sets. */
    /** Sections with an on/off switch in their header: `switch="field"` on the multi_select, or the built-in two. */
    private val builtInSwitch = mapOf("extgroup" to "extended", "overgroup" to "overframe")
    private fun switchOf(g: DataDef): String? = (g.switch ?: g.masterSwitch ?: builtInSwitch[g.name])?.takeIf { find(it)?.offOn() != null }

    companion object {
        /** The height the user last dragged a docked menu to, kept for the session (0 = half the screen). */
        var dockH = 0

        /** Collapsible sections (nested menus) that are open, kept for the session. */
        val openSections = HashSet<String>()
    }

    private val pink = Theme.pink
    private val hot = Theme.hot

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    private fun find(name: String): DataDef? =
        layout.datas[name] ?: layout.datas.values.firstOrNull { it.name.equals(name, ignoreCase = true) }

    /** The menu dialog this editor opened, so a nested edit can close it and bring it back. */
    var menuDialog: AlertDialog? = null

    /** A menu entry whose `<item>` has a `when` is listed only while it holds. Checked again on every change. */
    private fun entryShown(d: DataDef, value: String): Boolean {
        val w = d.itemWhen[value] ?: return true
        return try { Expr.eval(w, Ctx(layout, state.values)) } catch (e: Exception) { true }
    }

    /** Thumbnails of image settings in the open menu, by setting name. */
    private val thumbs = HashMap<String, android.widget.ImageView>()
    /** The text fields of the open menu by setting name, so a preset can fill one in. */
    private val editTexts = HashMap<String, EditText>()
    private val clears = HashMap<String, android.view.View>()

    /** Removes a row's saved picture from the card (its own file only) and empties the slot. */
    private fun clearPicture(name: String) {
        val path = state.values[name]?.takeIf { it.isNotBlank() } ?: return
        // Only the card's own copy goes; a layout picture named by a default is never touched. Another row that
        // happens to point at the same file keeps it.
        val shared = state.values.any { (k, v) -> k != name && v == path }
        if (!shared) {
            state.files.remove(path)
            state.files.remove(ART_ORIG + path)
        }
        state.values.remove(ART_CROP + name)
        // Back to the layout's default (usually empty; a default naming a layout picture shows that picture again).
        // A default built from other settings (the artwork's "{{cardcode}}.png") is left empty instead.
        state.values[name] = layout.datas[name]?.default?.takeUnless { "{{" in it } ?: ""
        refreshThumb(name)
        onChanged()
    }

    /** Shows the picture an image setting now holds (hidden when it holds none). Called again after a new pick. */
    fun refreshThumb(name: String) {
        val v = thumbs[name] ?: return
        val path = state.values.inherited(name) ?: layout.datas[name]?.default?.let { Ctx(layout, state.values).sub(it) }
        val bmp = path?.takeIf { it.isNotBlank() }?.let { try { loadBitmap?.invoke(it) } catch (e: Exception) { null } }
        // A full-resolution picture can be too big for a view to draw: show a smaller copy.
        val shown = bmp?.let { b ->
            val k = 1200f / maxOf(b.width, b.height)
            if (k >= 1f) b else android.graphics.Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true)
        }
        v.setImageBitmap(shown)
        v.visibility = if (bmp != null) android.view.View.VISIBLE else android.view.View.GONE
        // The ✕ shows only for a picture saved in the card.
        val own = state.values[name]?.takeIf { it.isNotBlank() }?.let { state.files.containsKey(it) } == true
        clears[name]?.visibility = if (bmp != null && own) android.view.View.VISIBLE else android.view.View.GONE
    }

    fun open(click: String) {
        val d = find(click) ?: return
        if (d.type == "image" || d.type == "fontfile") {
            pickImage(d.name)
            return
        }
        if (d.type == "togglegrid") {
            openToggleGrid(d)
            return
        }
        // Every entry is built; an entry whose <item> has a `when` shows and hides live as the values change (below).
        val fields = if (d.type == "multi_select") d.items.mapNotNull { find(it.second) } else listOf(d)
        val entryKey = if (d.type == "multi_select") d.items.mapNotNull { (_, v) -> find(v)?.let { it to v } }.toMap() else emptyMap()
        if (fields.isEmpty()) return
        // An item whose value starts with # is a section heading (<item name="Spacing" value="#"/>): it is shown above the next field.
        // Headings work inside the collapsible sections too (Word spacing, Leading... in Paragraph).
        val headings = HashMap<String, String>()
        val seenGroups = HashSet<String>()
        fun collectHeadings(g: DataDef) {
            if (!seenGroups.add(g.name)) return
            var pending: String? = null
            for ((nm, v) in g.items) {
                if (v.startsWith("#")) { pending = nm; continue }
                val f = find(v) ?: continue
                if (pending != null) { headings[f.name] = pending; pending = null }
                if (f.type == "multi_select") collectHeadings(f)
            }
        }
        if (d.type == "multi_select") collectHeadings(d)

        val ctx = Ctx(layout, state.values)
        val commits = ArrayList<() -> Unit>()
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(22))
            clipChildren = false
            clipToPadding = false
        }
        var firstEdit: EditText? = null
        var dlgRef: AlertDialog? = null
        val restores = ArrayList<() -> Unit>()
        val liveHandler = Handler(Looper.getMainLooper())
        var livePending = false
        // Greyed-out rows: each rule sets its views from the current values, and runs again on every change.
        val dimRules = ArrayList<() -> Unit>()
        fun setEnabledTree(v: View, on: Boolean) {
            v.isEnabled = on
            if (v is ViewGroup) for (i in 0 until v.childCount) setEnabledTree(v.getChildAt(i), on)
        }
        fun greyOut(v: View, off: Boolean) {
            v.alpha = if (off) 0.35f else 1f
            setEnabledTree(v, !off)
        }
        // Artwork: Extended and Overframe are exclusive, and Art Type goes to Normal while either is on.
        fun setVal(n: String, x: String) { if ((state.values[n] ?: "") != x) state.values[n] = x }
        fun exclusive(name: String, v: String) {
            when {
                name == "extended" && v == "on" -> { setVal("overframe", ""); setVal("image_type", "") }
                name == "overframe" && v == "on" -> { setVal("extended", ""); setVal("image_type", "") }
                name == "image_type" && v != "" -> { setVal("extended", ""); setVal("overframe", "") }
            }
            // The overframe layer shows while Overframe is on and hides when it is off.
            val all = ImageLayers.read(state.values)
            val ov = all.firstOrNull { it.id == "overframe" }
            if (ov != null && ov.vis != (state.values["overframe"] == "on")) {
                ov.vis = state.values["overframe"] == "on"
                ImageLayers.write(state.values, all)
            }
        }

        fun liveApply() {
            if (livePending) return
            livePending = true
            liveHandler.postDelayed({ livePending = false; dimRules.forEach { it() }; onChanged() }, 90)
        }
        // Changes show on the card at once; Cancel puts the old values back.
        val tracked = HashSet<String>()
        fun track(name: String) {
            if (!tracked.add(name)) return
            val old = state.values[name]
            restores.add { if (old == null) state.values.remove(name) else state.values[name] = old }
        }
        var into: LinearLayout = box
        var depth = 0

        // Auto / Manual (see AutoFit): while fit steps size the text, Size px, Leading px, Tracking and Horizontal
        // Scale show the values the card uses, dimmed. The first edit of any of them writes all four (manual).
        val autoRows = HashMap<String, SliderRow>()
        val fitRefreshers = ArrayList<() -> Unit>()
        // Rows that follow the highlighted text while something is highlighted (set up below).
        var selActiveNow: () -> Boolean = { false }
        val selNames = HashSet<String>()
        fun sizeSet(g: AutoFit.Group): Boolean =
            (g.size?.let { (state.values[it] ?: ctx.value(it)).trim().toFloatOrNull() } ?: 0f) > 0f
        fun autoOf(name: String): AutoFit.Group? = AutoFit.groupFor(name)?.takeIf { it.auto && !sizeSet(it) }
        fun refreshFit() {
            for ((n, r) in autoRows) {
                if (selActiveNow() && n in selNames) continue
                val g = autoOf(n)
                if (g != null) r.show(g.values[n] ?: 0f, true)
                else if (r.auto()) r.show((state.values[n] ?: ctx.value(n)).trim().toFloatOrNull() ?: 0f, false)
            }
            fitRefreshers.forEach { it() }
        }
        fun freeze(g: AutoFit.Group, name: String, v: Float) {
            for (n in g.names()) {
                track(n)
                state.values[n] = if (n == name) fmt(v) else g.values[n]?.let { fmt(it) } ?: (state.values[n] ?: ctx.value(n))
            }
            refreshFit()
        }
        fun backToAuto(sizeName: String) {
            val g = AutoFit.groupFor(sizeName) ?: return
            for (n in g.names()) {
                track(n)
                state.values[n] = find(n)?.default ?: ""
            }
            refreshFit()
            liveApply()
        }
        // ---- Highlighted text (TextPreviewView): Characters then edits only the highlighted letters, as inline tags ----
        val probeName = fields.firstOrNull {
            it.items.isEmpty() && it.type != "image" && it.type != "fontfile" && it.type != "fontchoice" && it.type != "box" && it.type != "fitstatus" && sliderRange(it.name) == null &&
                (it.name.endsWith("text", ignoreCase = true) || it.name.startsWith("text_tl") ||
                    // the text of any <textmenu> box (one-line ones like the card name too)
                    layout.elements.any { el -> el.options.containsKey("textmenu") && el.text.contains("{{${it.name}}}") })
        }?.name
        val preview = TextPreviewView(activity)
        var textEt: EditText? = null
        var programmatic = false
        var selA = 0
        var selB = 0
        fun selActive() = probeName != null && selB > selA
        selActiveNow = { selActive() }
        class SelRow(val name: String, val tag: String, val row: SliderRow)
        val selRows = ArrayList<SelRow>()
        val boxOnly = HashMap<String, List<View>>()
        val selStatus = TextView(activity).apply {
            setTextColor(Theme.muted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        val selTools = ArrayList<View>()
        // Highlight buttons that show whether their setting is on for the highlight: tag, and the value that means on
        // (null = any value, e.g. a colour or a font).
        class ChipState(val view: TextView, val tag: String, val on: String?)
        val chipStates = ArrayList<ChipState>()
        // Rows that show something about the highlight (the Alignment bar), redrawn when it changes.
        val selRefreshers = ArrayList<() -> Unit>()
        fun rawText(): String = probeName?.let { state.values[it] ?: ctx.value(it) } ?: ""
        fun tagFor(name: String): String? {
            val n = name.lowercase()
            return when {
                n.startsWith("sizepx") -> "size"
                n.startsWith("tracking") -> "tracking"
                n.startsWith("leadingpx") -> "leading"
                n.startsWith("hscale") -> "scale"
                n.startsWith("vscale") -> "vscale"
                n.startsWith("baseline") -> "baseline"
                n.startsWith("weight") -> "fauxbold"
                // Paragraph settings: on the paragraphs the highlight touches (a <para ...> tag at each one's start).
                n.startsWith("indentleft") -> "para.left"
                n.startsWith("indentright") -> "para.right"
                n.startsWith("indentfirst") -> "para.first"
                n.startsWith("spacebefore") -> "para.before"
                n.startsWith("spaceafter") -> "para.after"
                else -> null
            }
        }
        fun isBoxOnly(name: String): Boolean {
            val n = name.lowercase()
            // All Caps and Faux Italic for a highlight are the Caps and FI buttons above.
            return n.startsWith("allcaps") || n.startsWith("italic")
        }
        fun boxValue(name: String) = (state.values[name] ?: ctx.value(name)).trim().toFloatOrNull()
        fun enableDeep(v: View, on: Boolean) {
            v.isEnabled = on
            if (v is ViewGroup) for (i in 0 until v.childCount) enableDeep(v.getChildAt(i), on)
        }
        fun refreshSel() {
            val raw = rawText()
            val active = selActive()
            for (sr in selRows) {
                if (!active) {
                    val g = autoOf(sr.name)
                    // A paragraph with its own value is not what this row shows: say so.
                    val differ = sr.tag.startsWith("para.") && com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(raw, 0, com.kyriedevles.turtleboxgx.text.TagEdit.plain(raw).length, sr.tag)
                        .let { !(it is com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same && it.v == null) }
                    val note = if (differ) "· box (a paragraph has its own)" else null
                    if (g != null) sr.row.show(g.values[sr.name] ?: 0f, true, note) else sr.row.show(boxValue(sr.name) ?: 0f, false, note)
                    continue
                }
                when (val v = com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(raw, selA, selB, sr.tag)) {
                    is com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same -> {
                        val own = v.v?.removeSuffix("%")?.removeSuffix("px")?.trim()?.toFloatOrNull()
                        if (own != null) sr.row.show(own, false, if (v.v?.endsWith("%") == true) "· selection (%)" else "· selection")
                        else sr.row.show(autoOf(sr.name)?.values?.get(sr.name) ?: boxValue(sr.name) ?: 0f, true, "· box")
                    }
                    else -> sr.row.show(null, false, "· mixed")
                }
            }
            for (views in boxOnly.values) views.forEach { it.alpha = if (active) 0.35f else 1f; enableDeep(it, !active) }
            selTools.forEach { it.alpha = if (active) 1f else 0.4f; it.isEnabled = active }
            selRefreshers.forEach { it() }
            // Lit when the whole highlight has it, outlined when only part of it does.
            for (cs in chipStates) {
                val v = if (active) com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(raw, selA, selB, cs.tag) else null
                val state = when (v) {
                    is com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same -> if (v.v != null && (cs.on == null || v.v.equals(cs.on, true))) 2 else 0
                    com.kyriedevles.turtleboxgx.text.TagEdit.Value.Mixed -> 1
                    else -> 0
                }
                cs.view.background = when (state) {
                    2 -> Theme.choice(true, dp(8).toFloat(), 0f, dp(3).toFloat())
                    1 -> Theme.choice(false, dp(8).toFloat(), dp(1).toFloat() * 2.5f, dp(3).toFloat())
                    else -> Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                }
                cs.view.setTextColor(if (state == 2) Theme.onPink else pink)
            }
            val n = selB - selA
            selStatus.text = if (active) "Selection · $n character${if (n == 1) "" else "s"}" else "Whole box · long-press a word to highlight"
        }
        fun syncFieldSelection() {
            val et = textEt ?: return
            val raw = et.text.toString()
            val rr = com.kyriedevles.turtleboxgx.text.TagEdit.rawRange(raw, selA, selB)
            programmatic = true
            et.setSelection(rr.first.coerceIn(0, raw.length), (rr.last + 1).coerceIn(0, raw.length))
            programmatic = false
        }
        fun writeRaw(newRaw: String) {
            val pn = probeName ?: return
            track(pn)
            state.values[pn] = newRaw
            textEt?.let { et ->
                programmatic = true
                et.setText(newRaw)
                programmatic = false
            }
            syncFieldSelection()
            liveApply()
        }
        /** Sets (or with null, removes) a tag on the highlight. Everything highlighted: the box setting takes it instead. */
        /** Removes one Paragraph setting ("para.left", ...) from every paragraph of the text. */
        fun clearParaKey(tag: String) {
            val raw = rawText()
            val n = com.kyriedevles.turtleboxgx.text.TagEdit.plain(raw).length
            val cur = com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(raw, 0, n, tag)
            if (cur is com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same && cur.v == null) return
            writeRaw(com.kyriedevles.turtleboxgx.text.TagEdit.set(raw, 0, n, tag, null))
        }

        fun applySel(tag: String, value0: String?, boxName: String?, boxV: Float?) {
            // A paragraph setting back at the box's value is removed, so no <para ...> tag is left behind.
            val value = if (tag.startsWith("para.") && value0 != null && boxName != null &&
                value0.toFloatOrNull()?.let { it == (boxValue(boxName) ?: 0f) } == true) null else value0
            val raw = rawText()
            val n = com.kyriedevles.turtleboxgx.text.TagEdit.plain(raw).length
            if (selA <= 0 && selB >= n && boxName != null && boxV != null) {
                writeRaw(com.kyriedevles.turtleboxgx.text.TagEdit.set(raw, 0, n, tag, null))
                val g = autoOf(boxName)
                if (g != null) freeze(g, boxName, boxV) else { track(boxName); state.values[boxName] = fmt(boxV) }
                liveApply()
            } else {
                writeRaw(com.kyriedevles.turtleboxgx.text.TagEdit.set(raw, selA, selB, tag, value))
            }
            refreshSel()
        }
        preview.onSelect = { a, b ->
            selA = a
            selB = b
            syncFieldSelection()
            refreshSel()
        }

        fun changedIn(g: DataDef): Boolean = g.items.mapNotNull { find(it.second) }.any { m ->
            if (m.type == "multi_select") changedIn(m)
            else if (m.type == "box") (state.values[m.name] ?: "").isNotBlank()
            else {
                val v = state.values[m.name] ?: ctx.value(m.name)
                val def = m.default ?: ""
                v.toFloatOrNull()?.let { a -> def.toFloatOrNull()?.let { b -> a != b } ?: false } ?: (v != def && def.isNotEmpty() && m.items.isNotEmpty())
            }
        }
        fun build(f: DataDef) {
            if (f.type == "multi_select") {
                // A menu inside a menu is a collapsible section (like the tabs in Name Style).
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), false)
                    setPadding(dp(14), dp(2), dp(14), dp(2))
                }
                val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(12)) }
                val title = f.desc?.takeIf { it.isNotBlank() } ?: f.name
                val head = TextView(activity).apply {
                    setTextColor(Theme.pink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    letterSpacing = 0.12f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(14), 0, dp(14))
                }
                fun paintHead() {
                    val open = f.name in openSections
                    head.text = (if (open) "▾   " else "▸   ") + title.uppercase() + if (changedIn(f)) "   ●" else ""
                    body.visibility = if (open) View.VISIBLE else View.GONE
                }
                head.setOnClickListener {
                    if (!openSections.remove(f.name)) openSections.add(f.name)
                    paintHead()
                }
                // A section with an on/off switch in its header (Extended, Overframe): off greys out the whole section,
                // and turning one on turns the other off.
                val switchKey = switchOf(f)
                val headRow: View = if (switchKey == null) head else {
                    val (offV, onV) = find(switchKey)!!.offOn()!!
                    val t = SkewToggle(activity)
                    t.setOnClickListener {
                        val on = (state.values[switchKey] ?: ctx.value(switchKey)) == onV
                        track(switchKey)
                        state.values[switchKey] = if (on) offV else onV
                        exclusive(switchKey, if (on) offV else onV)
                        dimRules.forEach { it() }
                        liveApply()
                    }
                    dimRules.add {
                        val on = (state.values[switchKey] ?: ctx.value(switchKey)) == onV
                        t.on = on
                        t.invalidate()
                        for (i in 0 until body.childCount) greyOut(body.getChildAt(i), !on)
                    }
                    LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        Theme.unclip(this) // the switch's shadow reaches past its own bounds
                        addView(t, LinearLayout.LayoutParams(dp(44), dp(24)).apply { rightMargin = dp(12) })
                        addView(head, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }
                card.addView(headRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                box.addView(card, row())
                Theme.unclip(card)
                Theme.unclip(body)
                val saved = into
                into = body
                depth++
                // The switch items are drawn by the header, not as rows.
                for (m in f.items.mapNotNull { find(it.second) }.filter { m -> m.name != switchKey }) {
                    val t = into
                    val n0 = t.childCount
                    build(m)
                    if (probeName != null && isBoxOnly(m.name)) boxOnly[m.name] = (n0 until t.childCount).map { t.getChildAt(it) }
                    // A row whose <item> has a `when` shows and hides live as the menu's values change.
                    if (f.itemWhen[m.name] != null) {
                        val views = (n0 until t.childCount).map { t.getChildAt(it) }
                        val rule = { val on = entryShown(f, m.name); views.forEach { it.visibility = if (on) View.VISIBLE else View.GONE } }
                        dimRules.add(rule)
                        rule()
                    }
                }
                depth--
                into = saved
                paintHead()
                // Set the switch and the greyed-out rows from the saved values when the menu opens (the rules otherwise
                // run only on a change, so the switch showed Off while the option was still on).
                if (switchKey != null) dimRules.forEach { it() }
                return
            }
            headings[f.name]?.takeIf { depth > 0 }?.let { h ->
                // Inside a section: a pink caps line, no new card.
                into.addView(TextView(activity).apply {
                    text = h.uppercase()
                    setTextColor(Theme.hot)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    letterSpacing = 0.14f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(16), 0, dp(2))
                })
            }
            headings[f.name]?.takeIf { depth == 0 }?.let { h ->
                box.addView(TextView(activity).apply {
                    text = h.uppercase()
                    setTextColor(Theme.pink)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    letterSpacing = 0.14f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(2), dp(14), 0, dp(6))
                })
                val sec = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), false)
                    setPadding(dp(12), dp(4), dp(12), dp(12))
                }
                box.addView(sec, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                Theme.unclip(sec)
                into = sec
            }
            if (f.type == "namestyle") {
                val cur = state.values[f.name] ?: ctx.value(f.name)
                val mode = cur.substringBefore('|').ifBlank { "auto" }
                // One name for the effects editor everywhere (card name, text layers, any styled box), like Photoshop's
                // Layer Style; the layout's desc is not used for it.
                val b = hotButton("Layer Effects   ●  " + mode)
                b.setOnClickListener {
                    commitAll(commits)
                    dlgRef?.dismiss()
                    onChanged()
                    val pv = namePreview
                    NameStyleEditor(activity, layout, state, f.name, onChanged, pv?.let { p -> { maps: List<Map<String, String>?> -> p(maps, f.name) } }, importFile, onTop) { open(click) }.show()
                }
                into.addView(b, row())
                return
            }
            if (f.type == "box") {
                val b = hotButton((f.desc?.takeIf { it.isNotBlank() } ?: "Move / resize text box…") + if ((state.values[f.name] ?: "").isNotBlank()) "   ●  moved" else "")
                b.setOnClickListener {
                    commitAll(commits)
                    dlgRef?.dismiss()
                    onChanged()
                    onBox?.invoke(f.name) { open(click) }
                }
                into.addView(b, row())
                return
            }
            if (f.type == "button") {
                // A button that opens a settings panel (gear = the multi_select group it shows).
                val grp = f.gear?.let { find(it) }
                if (grp != null) {
                    val members = grp.items.mapNotNull { find(it.second) }.filter { it.type != "multi_select" }
                    val changed = members.any { m ->
                        val v = (state.values[m.name] ?: ctx.value(m.name)).toFloatOrNull()
                        val def = m.default?.toFloatOrNull()
                        v != null && def != null && v != def
                    }
                    val b = hotButton((f.desc?.takeIf { it.isNotBlank() } ?: f.name) + if (changed) "   ●  changed" else "")
                    b.setOnClickListener {
                        commitAll(commits)
                        dlgRef?.dismiss()
                        onChanged()
                        openPanel(grp.name) { open(click) }
                    }
                    into.addView(b, row())
                }
                return
            }
            if (f.type == "fitstatus") {
                // Fit steps status: AUTO (which step), MANUAL (your values, with Back to auto fit) or OFF.
                val sizeName = f.default?.takeIf { it.isNotBlank() } ?: return
                val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
                line.addView(label(f.desc?.takeIf { it.isNotBlank() } ?: "Status"), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val chip = TextView(activity).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    letterSpacing = 0.12f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                }
                line.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                into.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val sub = TextView(activity).apply {
                    setTextColor(Theme.muted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, dp(6), 0, 0)
                }
                into.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val back = hotButton("Back to auto fit")
                back.setOnClickListener { backToAuto(sizeName) }
                into.addView(back, row())
                fun paintStatus() {
                    val g = AutoFit.groupFor(sizeName)
                    val auto = autoOf(sizeName) != null
                    val word = when { g == null -> "—"; !g.on -> "OFF"; auto -> "AUTO"; else -> "MANUAL" }
                    chip.text = word
                    chip.setTextColor(if (auto) Theme.onPink else Theme.text)
                    chip.background = if (auto) Theme.segment(true, dp(6).toFloat())
                        else GradientDrawable().apply { setColor(Color.parseColor("#2d2d31")); cornerRadius = dp(4).toFloat() }
                    sub.text = when {
                        g == null -> "Shows once the card has been drawn."
                        !g.on -> "Smooth fit: the text shrinks and squeezes freely, within the limits under When Fit steps is off."
                        auto -> (if (g.step >= 0) "Step ${g.step + 1} of ${g.steps}" else "Below the last step: shrunk to fit") +
                            (if (g.squeeze < 0.995f) " · squeezed to ${Math.round(g.squeeze * 100f)}%" else "") +
                            ". Edit any value in Characters to take over."
                        else -> "Your Characters values are used. Back to auto fit lets the steps size the text again."
                    }
                    back.visibility = if (g != null && g.on && !auto) View.VISIBLE else View.GONE
                }
                fitRefreshers.add { paintStatus() }
                paintStatus()
                return
            }
            val inlineSlider = f.items.isEmpty() && f.type != "image" && f.type != "fontfile" && f.type != "fontchoice" && sliderRange(f.name) != null
            if (!inlineSlider) into.addView(label(f.desc?.takeIf { it.isNotBlank() } ?: f.name))
            val current = state.values[f.name] ?: ctx.value(f.name)
            when {
                f.type == "togglegrid" -> {
                    // A toggle grid listed in a menu (Finish 1-13 in Foil): its on/off buttons right here. Each button
                    // turns its own two-state field on or off; the card follows at once and Cancel puts them back.
                    val cols = if (f.columns > 0) f.columns else 3
                    val grid = android.widget.GridLayout(activity).apply { columnCount = cols }
                    val cells = ArrayList<Pair<TextView, String>>()
                    fun isOn(v: String): Boolean {
                        val oo = find(v)?.offOn() ?: return false
                        return (state.values[v] ?: ctx.value(v)) == oo.second
                    }
                    fun paintCells() {
                        for ((tv, v) in cells) {
                            val on = isOn(v)
                            tv.setTextColor(if (on) Theme.onPink else Theme.muted)
                            tv.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            tv.background = if (on) Theme.on(cut = dp(10).toFloat(), shadow = dp(5).toFloat()) else Theme.off(cut = dp(10).toFloat(), shadow = dp(5).toFloat())
                        }
                    }
                    for ((label, v) in f.items) {
                        val oo = find(v)?.offOn()
                        val tv = TextView(activity).apply {
                            text = label
                            gravity = Gravity.CENTER
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length <= 2) 18f else 12f)
                            maxLines = 2
                        }
                        if (oo != null) {
                            track(v)
                            cells.add(tv to v)
                            tv.contentDescription = (f.desc ?: f.name) + " " + label
                            tv.setOnClickListener {
                                state.values[v] = if (isOn(v)) oo.first else oo.second
                                val m = f.master
                                if (isOn(v) && m != null && m != v) find(m)?.offOn()?.let { state.values[m] = it.second }
                                paintCells()
                                liveApply()
                            }
                        }
                        val lp = android.widget.GridLayout.LayoutParams(
                            android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                            android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
                        ).apply { width = 0; height = dp(48); setMargins(dp(3), dp(3), dp(3), dp(3)) }
                        grid.addView(tv, lp)
                    }
                    paintCells()
                    Theme.noClip(grid)
                    into.addView(grid, row())
                }
                f.type == "layerpanel" -> {
                    val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    layerPanel?.invoke(box)
                    into.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                }
                f.type == "image" && click == "artwork" -> {
                    // The artwork menu: a large preview (tap to crop again) above Replace and Delete.
                    val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    val preview = android.widget.ImageView(activity).apply {
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        contentDescription = (f.desc ?: f.name) + ": tap to crop again"
                        setOnClickListener {
                            val own = state.values[f.name]?.let { state.files.containsKey(it) } == true
                            commitAll(commits)
                            if (own && recropImage != null) recropImage.invoke(f.name) else pickImage(f.name)
                        }
                    }
                    col.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(180)).apply { bottomMargin = dp(8) })
                    val buttons = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val b = hotButton("Choose image…")
                    b.setOnClickListener { commitAll(commits); pickImage(f.name) }
                    buttons.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    val del = hotButton("Delete")
                    del.setOnClickListener { commitAll(commits); clearPicture(f.name) }
                    buttons.addView(del, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
                    Theme.noClip(buttons)
                    col.addView(buttons)
                    clears[f.name] = del
                    thumbs[f.name] = preview
                    refreshThumb(f.name)
                    Theme.noClip(col)
                    into.addView(col, row())
                }
                f.type == "image" -> {
                    // The saved picture as a small thumbnail beside the button, so it is clear what the card holds.
                    val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    val thumb = android.widget.ImageView(activity).apply {
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        contentDescription = (f.desc ?: f.name) + " (saved picture)"
                    }
                    line.addView(thumb, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(10) })
                    val b = hotButton("Choose image…")
                    b.setOnClickListener { commitAll(commits); pickImage(f.name) }
                    line.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    // ✕: removes this row's picture from the card.
                    val x = TextView(activity).apply {
                        text = "✕"
                        textSize = 18f
                        setTextColor(pink)
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        contentDescription = "Remove " + (f.desc ?: f.name)
                        val ta = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
                        background = ta.getDrawable(0)
                        ta.recycle()
                        setOnClickListener { commitAll(commits); clearPicture(f.name) }
                    }
                    line.addView(x, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
                    clears[f.name] = x
                    thumbs[f.name] = thumb
                    refreshThumb(f.name)
                    // The button's shadow reaches past this row: do not clip it.
                    Theme.noClip(line)
                    into.addView(line, row())
                }
                f.type == "fontchoice" -> {
                    // A <textmenu> box's font: the element's own <font>, a layout font, a font imported into the card,
                    // or Import font… (a .ttf / .otf from the phone, saved in the card's file).
                    track(f.name)
                    val all = TextLayers.fontItems(layout, state.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) } + FontCatalog.layoutFonts)
                    // "Layout font" only where the setting can fall back to the element's <font> (default ""); a text
                    // layer always has a font of its own.
                    val xml = f.default.isNullOrBlank()
                    val labels = (if (xml) listOf("Default") else emptyList()) + all.map { it.first }
                    val values = (if (xml) listOf("") else emptyList()) + all.map { it.second }
                    fun nameOf(v: String) = if (v.isBlank()) "Default" else all.firstOrNull { it.second == v || it.first == v }?.first ?: v.substringAfterLast('/').substringBeforeLast('.')
                    // Older values may be a namefonts label; compare by file.
                    var chosen = all.firstOrNull { it.first == current }?.second ?: current
                    val b = hotButton(nameOf(chosen) + "  ▾")
                    b.setOnClickListener {
                        var dlg: AlertDialog? = null
                        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(14)) }
                        // Import font…: a pill button at the top of the list.
                        val imp = hotButton("+  Import font…")
                        imp.setOnClickListener { dlg?.dismiss(); commitAll(commits); dlgRef?.dismiss(); pickImage(f.name) }
                        list.addView(imp, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4); bottomMargin = dp(6) })
                        for ((k, label) in labels.withIndex()) {
                            val v = values[k]
                            val on = v == chosen
                            val line = LinearLayout(activity).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = Theme.choice(on, dp(10).toFloat(), dp(1).toFloat() * 1.5f, dp(5).toFloat())
                                setOnClickListener {
                                    chosen = v
                                    state.values[f.name] = v
                                    b.text = nameOf(v) + "  ▾"
                                    liveApply()
                                    dlg?.dismiss()
                                }
                            }
                            line.addView(TextView(activity).apply {
                                text = label
                                setTextColor(if (on) Theme.onPink else Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                                setPadding(dp(16), dp(12), dp(8), dp(12))
                            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            // Fonts imported into the card can be deleted from it (the layout's own fonts cannot).
                            if (v.startsWith(TextLayers.FONT_DIR, ignoreCase = true) && state.files.containsKey(v)) {
                                line.addView(TextView(activity).apply {
                                    text = "✕"
                                    contentDescription = "Delete $label"
                                    gravity = Gravity.CENTER
                                    setTextColor(if (on) Theme.onPink else Theme.muted)
                                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                                    setPadding(dp(14), dp(12), dp(16), dp(12))
                                    setOnClickListener {
                                        val ask = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                                            .setTitle("Delete ${nameOf(v)}?")
                                            .setMessage("It is removed from this card's file. Text that uses it goes back to its usual font.")
                                            .setNegativeButton("Cancel", null)
                                            .setPositiveButton("Delete") { _, _ ->
                                                // Cancel on the menu puts the font and the settings back.
                                                val bytes = state.files.remove(v)
                                                if (bytes != null) restores.add { state.files[v] = bytes }
                                                for (k in state.values.filterValues { it == v }.keys.toList()) {
                                                    track(k)
                                                    state.values.remove(k)
                                                }
                                                if (chosen == v) {
                                                    chosen = state.values[f.name] ?: ctx.value(f.name)
                                                    b.text = nameOf(chosen) + "  ▾"
                                                }
                                                list.removeView(line)
                                                liveApply()
                                            }.create()
                                        ask.show()
                                        style(ask)
                                    }
                                })
                            }
                            list.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
                        }
                        Theme.noClip(list)
                        dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle(f.desc?.takeIf { it.isNotBlank() } ?: "Font")
                            .setView(ScrollView(activity).apply { addView(list) })
                            .create()
                        dlg?.show()
                        dlg?.let { style(it) }
                    }
                    into.addView(b, row())
                }
                f.presetsFor != null && f.items.isNotEmpty() -> {
                    // Ready-made texts for another field: picking one writes it there (still editable afterwards).
                    val target = f.presetsFor!!
                    val b = hotButton((f.desc?.takeIf { it.isNotBlank() } ?: "Presets") + "  ▾")
                    b.setOnClickListener {
                        val labels = f.items.map { it.first }.toTypedArray()
                        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle(f.desc?.takeIf { it.isNotBlank() } ?: "Presets")
                            .setItems(labels) { _, i ->
                                val v = f.items[i].second
                                track(target)
                                state.values[target] = v
                                editTexts[target]?.let { et -> et.setText(v); et.setSelection(v.length) }
                                liveApply()
                            }
                            .setNegativeButton("Cancel", null)
                            .create()
                        dlg.show()
                        style(dlg)
                    }
                    into.addView(b, row())
                }
                f.type == "fontfile" -> {
                    // Imports a .ttf / .otf into the card; the menu reopens with it chosen.
                    val b = hotButton("Import font…")
                    b.setOnClickListener { commitAll(commits); dlgRef?.dismiss(); pickImage(f.name) }
                    into.addView(b, row())
                }
                f.items.isNotEmpty() && f.items.size <= 8 && f.items.all { it.first.length <= 34 } -> {
                    var chosen = current
                    // Two or three short choices share one joined bar; longer sets are a list of full-width octagons.
                    // Alignment (4 or more of the 7 Photoshop alignments): one joined bar of icons.
                    val icons = f.items.size >= 4 && f.items.all { it.second in AlignIcon.KINDS }
                    val joined = icons || (f.items.size <= 3 && f.items.all { it.first.length <= 12 })
                    val iconName = if (icons) TextView(activity).apply {
                        setTextColor(Theme.muted)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(dp(2), dp(6), 0, 0)
                    } else null
                    val flow: LinearLayout = LinearLayout(activity).apply {
                        orientation = if (joined) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
                        if (joined) {
                            background = Theme.bar(dp(11).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                            setPadding(dp(3), dp(3), dp(3), dp(3))
                        }
                    }
                    val chips = ArrayList<Pair<TextView, String>>()
                    // With a highlight, the bar shows the highlighted paragraphs' own alignment (Photoshop shows the
                    // paragraph's); null = they differ.
                    var shown: String? = chosen
                    var suffix = ""
                    fun paint() {
                        if (!(icons && probeName != null && selActive())) { shown = chosen; suffix = "" }
                        for ((tv, v) in chips) {
                            val on = v == shown
                            tv.setTextColor(if (on) Theme.onPink else Theme.muted)
                            tv.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            tv.background = if (joined) Theme.segment(on, dp(8).toFloat()) else Theme.choice(on, dp(10).toFloat(), dp(1).toFloat() * 1.5f, dp(5).toFloat())
                            tv.invalidate()
                        }
                        iconName?.text = (f.items.firstOrNull { it.second == shown }?.first ?: if (shown == null) "Mixed" else "") + suffix
                    }
                    if (icons) selRefreshers.add {
                        if (probeName != null && selActive()) {
                            when (val pv = com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, "para.align")) {
                                is com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same ->
                                    if (pv.v != null) { shown = pv.v; suffix = " · paragraph" } else { shown = chosen; suffix = " · box" }
                                else -> { shown = null; suffix = " · paragraphs differ" }
                            }
                        }
                        paint()
                    }
                    for ((name, v) in f.items) {
                        val tv = (if (icons) AlignIcon(activity, v) else TextView(activity)).apply {
                            text = if (icons) "" else name
                            if (icons) contentDescription = name
                            isAllCaps = true
                            letterSpacing = 0.08f
                            gravity = android.view.Gravity.CENTER
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            setPadding(if (icons) 0 else dp(14), 0, if (icons) 0 else dp(14), 0)
                            minimumHeight = dp(if (icons) 40 else if (joined) 38 else 40)
                            setOnClickListener {
                                // With a highlight, Alignment goes on the paragraphs it touches, like Photoshop.
                                var whole = false
                                if (icons && probeName != null && selActive()) {
                                    val raw = rawText()
                                    val n = com.kyriedevles.turtleboxgx.text.TagEdit.plain(raw).length
                                    if (selA > 0 || selB < n) {
                                        applySel("para.align", if (v == chosen) null else v, null, null)
                                        return@setOnClickListener
                                    }
                                    // All of the text: the box's alignment, and no paragraph keeps its own.
                                    writeRaw(com.kyriedevles.turtleboxgx.text.TagEdit.set(raw, 0, n, "para.align", null))
                                    whole = true
                                } else if (icons && probeName != null) {
                                    // Nothing highlighted is the whole box too.
                                    clearParaKey("para.align")
                                    whole = true
                                }
                                chosen = v
                                paint()
                                state.values[f.name] = chosen
                                exclusive(f.name, chosen)
                                // Overframe needs its picture: ask for one when there is no overframe layer yet.
                                if (f.name == "overframe" && chosen == "on" && ImageLayers.read(state.values).none { it.id == "overframe" }) pickImage("overframe")
                                liveApply()
                                if (whole) refreshSel()
                            }
                        }
                        chips.add(tv to v)
                        if (joined) flow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        else flow.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                    }
                    paint()
                    track(f.name)
                    commits.add { if (chosen != (state.values[f.name] ?: ctx.value(f.name))) state.values[f.name] = chosen }
                    // The choices' shadows reach past the list: do not clip them.
                    Theme.noClip(flow)
                    into.addView(flow, row())
                    iconName?.let { into.addView(it) }
                }
                f.items.isNotEmpty() -> {
                    var chosen = current
                    val b = hotButton(f.items.firstOrNull { it.second == chosen }?.first ?: chosen.ifEmpty { "(none)" })
                    b.setOnClickListener {
                        val names = f.items.map { it.first }.toTypedArray()
                        val at = f.items.indexOfFirst { it.second == chosen }
                        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                            .setSingleChoiceItems(names, at) { dd, which ->
                                chosen = f.items[which].second
                                b.text = f.items[which].first
                                state.values[f.name] = chosen
                                liveApply()
                                dd.dismiss()
                            }.create()
                        dlg.show()
                        style(dlg)
                    }
                    track(f.name)
                    commits.add { if (chosen != (state.values[f.name] ?: ctx.value(f.name))) state.values[f.name] = chosen }
                    into.addView(b, row())
                }
                sliderRange(f.name) != null -> {
                    val (lo, hi) = sliderRange(f.name)!!
                    val start = (current.toFloatOrNull() ?: f.default?.toFloatOrNull() ?: lo.toFloat()).coerceIn(lo.toFloat(), hi.toFloat())
                    track(f.name)
                    val tag = if (probeName != null) tagFor(f.name) else null
                    val r = sliderRowFull(into, f, start, { v ->
                        if (tag != null && selActive()) {
                            applySel(tag, fmt(v), f.name, v)
                        } else {
                            // The whole box: paragraphs that had their own value follow the box again (like
                            // Photoshop with all the text selected).
                            if (tag != null && tag.startsWith("para.")) clearParaKey(tag)
                            val g = autoOf(f.name)
                            if (g != null) freeze(g, f.name, v) else state.values[f.name] = fmt(v)
                            liveApply()
                        }
                    }, { }, dp(8), onReset = {
                        if (tag != null && selActive()) { applySel(tag, null, null, null); true } else false
                    })
                    if (tag != null) { selRows.add(SelRow(f.name, tag, r)); selNames.add(f.name) }
                    if (f.name == "extopacity") {
                        // The Extended opacity is greyed out while the style is Normal.
                        val views = listOf(into.getChildAt(into.childCount - 2), into.getChildAt(into.childCount - 1))
                        dimRules.add { views.forEach { greyOut(it, (state.values["extended"] ?: "") != "on" || (state.values["extstyle"] ?: "normal") == "normal") } }
                    }
                    if (AutoFit.groupFor(f.name) != null) {
                        autoRows[f.name] = r
                        autoOf(f.name)?.let { g -> r.show(g.values[f.name] ?: start, true) }
                    }
                }
                isColorField(f, current) -> {
                    // A colour: a swatch that opens the Color Picker; the card follows each change.
                    var chosen = current
                    val b = hotButton("")
                    fun paintB() {
                        val col = com.kyriedevles.turtleboxgx.text.parseHexColor(chosen)
                        val s = android.text.SpannableString("■  " + chosen.ifEmpty { "(none)" })
                        if (col != null) s.setSpan(android.text.style.ForegroundColorSpan(col or (0xff shl 24)), 0, 1, 0)
                        s.setSpan(android.text.style.RelativeSizeSpan(1.6f), 0, 1, 0)
                        b.text = s
                    }
                    paintB()
                    track(f.name)
                    b.setOnClickListener {
                        // A colour whose default is empty may be left empty again: the picker offers None.
                        ColorDialog.show(activity, f.desc?.takeIf { it.isNotBlank() }?.substringBefore(" (hex") ?: "Colour", chosen.ifEmpty { null },
                            allowNone = f.default.isNullOrEmpty(),
                            onLive = { h -> state.values[f.name] = h; liveApply() }) { h ->
                            chosen = h ?: ""
                            state.values[f.name] = chosen
                            paintB()
                            liveApply()
                        }
                    }
                    commits.add { if (chosen != (state.values[f.name] ?: ctx.value(f.name))) state.values[f.name] = chosen }
                    into.addView(b, row())
                }
                else -> {
                    val multi = f.name.endsWith("text", ignoreCase = true) || f.name.startsWith("text_tl") || current.contains('\n')
                    val et = (if (f.name == probeName) SelEditText(activity) else EditText(activity)).apply {
                        setText(current)
                        setTextColor(Color.WHITE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setHintTextColor(Color.GRAY)
                        background = Theme.field(dp(12).toFloat(), dp(1).toFloat().coerceAtLeast(1f) * 1.5f, dp(7).toFloat())
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        if (multi) {
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            minLines = 4
                            gravity = android.view.Gravity.TOP
                            setSingleLine(false)
                        } else {
                            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            setSingleLine(true)
                        }
                    }
                    if (firstEdit == null) firstEdit = et
                    editTexts[f.name] = et
                    track(f.name)
                    et.addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(e: Editable?) {
                            state.values[f.name] = e?.toString() ?: ""
                            // Typing changes the characters, so a highlight would point at the wrong ones: drop it.
                            if (f.name == probeName && !programmatic && selActive()) {
                                selA = 0; selB = 0
                                preview.setSelection(0, 0)
                                refreshSel()
                            }
                            liveApply()
                        }
                    })
                    if (et is SelEditText) {
                        textEt = et
                        // Selecting in the field highlights the same letters in the preview.
                        et.onSel = { a, b ->
                            if (!programmatic && et.hasFocus()) {
                                val raw = et.text.toString()
                                val va = com.kyriedevles.turtleboxgx.text.TagEdit.visibleAt(raw, minOf(a, b))
                                val vb = com.kyriedevles.turtleboxgx.text.TagEdit.visibleAt(raw, maxOf(a, b))
                                if (vb > va || selActive()) {
                                    selA = va
                                    selB = maxOf(va, vb)
                                    preview.setSelection(selA, selB)
                                    refreshSel()
                                }
                            }
                        }
                    }
                    commits.add {
                        val v = et.text.toString()
                        if (v != (state.values[f.name] ?: ctx.value(f.name))) state.values[f.name] = v
                    }
                    val gearName = f.gear
                    if (gearName != null && find(gearName) != null) {
                        val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
                        line.addView(et, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        val g = gearButton()
                        g.setOnClickListener {
                            commitAll(commits)
                            dlgRef?.dismiss()
                            onChanged()
                            openPanel(gearName) { open(click) }
                        }
                        line.addView(g, LinearLayout.LayoutParams(dp(48), dp(48)).apply { leftMargin = dp(10) })
                        into.addView(line, row())
                    } else {
                        into.addView(et, row())
                    }
                }
            }
        }
        // A joined row of picture cells, one per field (Evolve Factor slots): each shows the picture of the chosen value;
        // tapping a cell lists the choices with their pictures.
        val iconCache = HashMap<String, android.graphics.Bitmap?>()
        fun iconFor(f: DataDef, v: String): android.graphics.Bitmap? = iconCache.getOrPut(f.name + "|" + v) {
            val path = f.icon?.replace("{v}", v) ?: return@getOrPut null
            val src = try { loadBitmap?.invoke(path) } catch (e: Exception) { null } ?: return@getOrPut null
            val c = f.iconCrop
            if (c == null) src else try {
                val x = c[0].toInt().coerceIn(0, src.width - 1)
                val y = c[1].toInt().coerceIn(0, src.height - 1)
                val w = c[2].toInt().coerceIn(1, src.width - x)
                val h = c[3].toInt().coerceIn(1, src.height - y)
                android.graphics.Bitmap.createBitmap(src, x, y, w, h).also { if (it !== src) src.recycle() }
            } catch (e: Exception) { src }
        }
        fun buildIconRow(group: List<DataDef>) {
            group.first().rowLabel?.takeIf { it.isNotBlank() }?.let { into.addView(label(it)) }
            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                background = Theme.bar(dp(11).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                setPadding(dp(3), dp(3), dp(3), dp(3))
            }
            for (f in group) {
                track(f.name)
                var chosen = state.values[f.name] ?: ctx.value(f.name)
                val img = android.widget.ImageView(activity).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
                val cap = TextView(activity).apply {
                    setTextColor(Theme.muted)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    gravity = Gravity.CENTER
                    text = f.desc?.takeIf { it.isNotBlank() } ?: f.name
                }
                val cell = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(4))
                    background = Theme.segment(false, dp(8).toFloat())
                    addView(img, LinearLayout.LayoutParams(dp(40), dp(40)))
                    addView(cap)
                }
                fun paintCell() {
                    val name = f.items.firstOrNull { it.second == chosen }?.first ?: chosen
                    val bmp = iconFor(f, chosen)
                    if (bmp != null) img.setImageBitmap(bmp) else img.setImageDrawable(null)
                    cell.contentDescription = (f.desc ?: f.name) + ": " + name
                    if (bmp == null) cap.text = name else cap.text = f.desc?.takeIf { it.isNotBlank() } ?: f.name
                }
                paintCell()
                cell.setOnClickListener {
                    val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(14)) }
                    var dlg: AlertDialog? = null
                    for ((name, v) in f.items) {
                        val on = v == chosen
                        val line = LinearLayout(activity).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(10), dp(4), dp(10), dp(4))
                            background = Theme.choice(on, dp(10).toFloat(), dp(1).toFloat() * 1.5f, dp(5).toFloat())
                            val pic = android.widget.ImageView(activity).apply { scaleType = android.widget.ImageView.ScaleType.FIT_CENTER }
                            iconFor(f, v)?.let { pic.setImageBitmap(it) }
                            addView(pic, LinearLayout.LayoutParams(dp(36), dp(36)))
                            addView(TextView(activity).apply {
                                text = name
                                setTextColor(if (on) Theme.onPink else Color.WHITE)
                                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                                setPadding(dp(12), 0, 0, 0)
                            })
                            setOnClickListener {
                                chosen = v
                                state.values[f.name] = v
                                paintCell()
                                liveApply()
                                dlg?.dismiss()
                            }
                        }
                        list.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
                    }
                    Theme.noClip(list) // the rows' glow reaches past them; the padding gives it room inside the scroll view
                    dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                        .setTitle(f.desc ?: f.name)
                        .setView(ScrollView(activity).apply { addView(list) })
                        .create()
                    dlg?.show()
                    dlg?.let { style(it) }
                }
                bar.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            into.addView(bar, row())
        }

        // Fields with a picture (`icon`) that follow each other and share a `row` id are one joined row of pictures.
        run {
            // Rows of entries with a `when`: shown while any of their entries holds, re-checked on every change.
            fun liveRows(group: List<DataDef>, block: () -> Unit) {
                val keys = group.map { entryKey[it] ?: it.name }
                if (keys.none { d.itemWhen[it] != null }) { block(); return }
                val t = into
                val n0 = t.childCount
                block()
                // A heading starts a new section card: the entry's rows are in it, not the heading or the card itself.
                val views = if (into !== t) (0 until into.childCount).map { into.getChildAt(it) }
                    else (n0 until t.childCount).map { t.getChildAt(it) }
                val rule = { val on = keys.any { entryShown(d, it) }; views.forEach { it.visibility = if (on) View.VISIBLE else View.GONE } }
                dimRules.add(rule)
                rule()
            }
            var i = 0
            while (i < fields.size) {
                val f = fields[i]
                val rid = f.row
                if (rid != null && f.icon != null && f.items.isNotEmpty()) {
                    var j = i
                    while (j < fields.size && fields[j].row == rid && fields[j].icon != null && fields[j].items.isNotEmpty()) j++
                    val group = fields.subList(i, j)
                    liveRows(group) { buildIconRow(group) }
                    i = j
                } else {
                    liveRows(listOf(f)) { build(f) }
                    i++
                }
            }
        }

        // The preview and its tools sit above the scrolling menu, so they stay in view.
        val selPanel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), dp(4))
            visibility = View.GONE
        }
        if (probeName != null) {
            selPanel.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val tools = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
            tools.addView(selStatus, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            fun chip(t: String, always: Boolean = false, click: () -> Unit) = TextView(activity).apply {
                text = t
                gravity = Gravity.CENTER
                setTextColor(pink)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                setOnClickListener { click() }
                if (!always) selTools.add(this)
                tools.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(5) })
                setPadding(dp(10), 0, dp(10), 0)
            }
            chip("All", always = true) {
                selA = 0
                selB = com.kyriedevles.turtleboxgx.text.TagEdit.plain(rawText()).length
                preview.setSelection(selA, selB)
                syncFieldSelection()
                refreshSel()
            }
            fun toggle(tag: String) {
                val on = (com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, tag) as? com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same)?.v == ""
                applySel(tag, if (on) null else "", null, null)
            }
            chip("B") { toggle("b") }.also { chipStates.add(ChipState(it, "b", "")) }.typeface = Typeface.DEFAULT_BOLD
            chip("I") { toggle("i") }.also { chipStates.add(ChipState(it, "i", "")) }.setTypeface(null, Typeface.BOLD_ITALIC)
            chip("U") { toggle("u") }.also { chipStates.add(ChipState(it, "u", "")) }.paintFlags = android.graphics.Paint.UNDERLINE_TEXT_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG
            val colourChip = chip("Colour") {
                val cur = (com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, "color") as? com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same)?.v ?: ""
                // The Color Picker; None takes the highlight back to the box's colour.
                ColorDialog.show(activity, "Colour of the highlight", cur.ifEmpty { null }, allowNone = true) { h ->
                    if (h == (cur.ifEmpty { null })) return@show
                    applySel("color", h, null, null)
                }
            }
            selPanel.addView(tools, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            // Second row: the rest of Photoshop's Character toggles, Font and Kerning for the highlight.
            val tools2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
            fun chip2(t: String, click: () -> Unit) = TextView(activity).apply {
                text = t
                gravity = Gravity.CENTER
                setTextColor(pink)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                background = Theme.field(dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                setOnClickListener { click() }
                selTools.add(this)
                tools2.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { rightMargin = dp(5) })
                setPadding(dp(9), 0, dp(9), 0)
            }
            fun script(v: String) {
                val cur = (com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, "script") as? com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same)?.v
                applySel("script", if (cur == v) null else v, null, null)
            }
            fun ask(title: String, hint: String, tag: String, ok: (String) -> Boolean) {
                val cur = (com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, tag) as? com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same)?.v ?: ""
                val input = EditText(activity).apply {
                    setSingleLine(true)
                    setTextColor(Color.WHITE)
                    setHintTextColor(Theme.muted)
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
                    this.hint = "0"
                    setText(cur)
                    setSelection(text.length)
                }
                val box = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(4), dp(20), 0)
                    addView(TextView(activity).apply { text = hint; setTextColor(Theme.muted); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) })
                    addView(input)
                }
                val cd = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle(title).setView(box)
                    .setPositiveButton("Apply") { _, _ ->
                        val t = input.text.toString().trim()
                        if (t.isEmpty() || t.toFloatOrNull() == 0f) applySel(tag, null, null, null) else if (ok(t)) applySel(tag, t, null, null)
                    }
                    .setNegativeButton("Cancel", null).create()
                cd.show()
                style(cd)
            }
            chip2("S") { toggle("s") }.also { chipStates.add(ChipState(it, "s", "")) }.paintFlags = android.graphics.Paint.STRIKE_THRU_TEXT_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG
            chip2("x²") { script("sup") }.also { chipStates.add(ChipState(it, "script", "sup")) }
            chip2("x₂") { script("sub") }.also { chipStates.add(ChipState(it, "script", "sub")) }
            chip2("Sc") { toggle("sc") }.also { chipStates.add(ChipState(it, "sc", "")) }
            chip2("TT") { toggle("caps") }.also { chipStates.add(ChipState(it, "caps", "")) }
            chip2("FI") { toggle("fauxitalic") }.also { chipStates.add(ChipState(it, "fauxitalic", "")) }.setTypeface(null, Typeface.BOLD_ITALIC)
            val fontChip = chip2("Font") {
                // namefonts by label, then every other font file in the layout and the card (as the style editor lists them).
                val named = layout.datas["namefonts"]?.items ?: emptyList()
                val all = TextLayers.fontItems(layout, state.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) } + FontCatalog.layoutFonts)
                val labels = listOf("Box font") + all.map { it.first }
                val values = listOf<String?>(null) + all.mapIndexed { i, it -> if (i < named.size) it.first else it.second }
                val cur = (com.kyriedevles.turtleboxgx.text.TagEdit.valueOf(rawText(), selA, selB, "font") as? com.kyriedevles.turtleboxgx.text.TagEdit.Value.Same)?.v
                val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("Font of the highlight")
                    .setSingleChoiceItems(labels.toTypedArray(), values.indexOf(cur).coerceAtLeast(0)) { dd, which ->
                        applySel("font", values[which], null, null)
                        dd.dismiss()
                    }.create()
                dlg.show()
                style(dlg)
            }
            val kernChip = chip2("Kern") {
                ask("Kerning", "Space after each highlighted letter, in 1/1000 em (−20 tighter, 20 looser). Empty or 0 removes it.", "kern") { it.toFloatOrNull()?.let { v -> v != 0f } == true }
            }
            chipStates.add(ChipState(colourChip, "color", null))
            chipStates.add(ChipState(fontChip, "font", null))
            chipStates.add(ChipState(kernChip, "kern", null))
            selPanel.addView(android.widget.HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(tools2) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            refreshSel()
        }

        // Buttons, bars and cards cast shadows past their own edges: no container inside the menu clips them (the
        // scroll view below still hides what has scrolled out of view).
        Theme.noClip(box)
        val scroll = object : ScrollView(activity) {
                // Content may spill sideways (glow) but not into the top and bottom padding, where an off-screen row's glow would show without its row.
                override fun dispatchDraw(canvas: android.graphics.Canvas) {
                    canvas.save()
                    // Once scrolled, start the clip a little lower so the glow of a row that just left the view is hidden too.
                    canvas.clipRect(0, scrollY + paddingTop + minOf(scrollY, dp(10)), width, scrollY + height - paddingBottom)
                    super.dispatchDraw(canvas)
                    canvas.restore()
                }
                // While letters are highlighted, the text field must not pull the menu back to itself when the
                // highlight is re-applied or a slider is touched. Typing drops the highlight, so the cursor still scrolls into view then.
                private fun holdStill() = programmatic || selActive()
                override fun requestChildRectangleOnScreen(child: View, rectangle: android.graphics.Rect, immediate: Boolean): Boolean =
                    if (holdStill()) false else super.requestChildRectangleOnScreen(child, rectangle, immediate)
                override fun requestChildFocus(child: View?, focused: View?) {
                    if (holdStill()) {
                        val y = scrollY
                        super.requestChildFocus(child, focused)
                        scrollTo(scrollX, y)
                    } else super.requestChildFocus(child, focused)
                }
            }.apply { clipChildren = false; clipToPadding = false; setPadding(dp(8), dp(6), dp(8), dp(6)); addView(box); isVerticalFadingEdgeEnabled = false }
        // A docked menu is resized by dragging the chevron in its top strip (or the title) up or down, all the way up to cover the card.
        val content: View = if (restores.isNotEmpty()) LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            if (probeName != null) addView(selPanel, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        } else scroll
        // The tool chips' shadows reach past their rows.
        if (content !== scroll) Theme.noClip(selPanel)
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(d.desc?.takeIf { it.isNotBlank() } ?: d.name)
            .setView(content)
            .setPositiveButton("Save") { _, _ ->
                commitAll(commits)
                onChanged()
            }
            .setNegativeButton("Close") { _, _ ->
                if (restores.isNotEmpty()) {
                    restores.forEach { it() }
                    onChanged()
                }
            }
            .create()
        dlgRef = dlg
        menuDialog = dlg
        val fitListener: () -> Unit = { refreshFit() }
        AutoFit.listener = fitListener
        val probeListener: (TextProbe.Preview) -> Unit = { p ->
            val map = com.kyriedevles.turtleboxgx.text.TagEdit.align(com.kyriedevles.turtleboxgx.text.TagEdit.plain(rawText()), p.engineText)
            preview.setPreview(p.bitmap, p.rects, p.engineText, map, p.overset)
            selPanel.visibility = View.VISIBLE
        }
        if (probeName != null && restores.isNotEmpty()) {
            TextProbe.name = probeName
            TextProbe.listener = probeListener
            liveApply()
        }
        dlg.setOnDismissListener {
            if (AutoFit.listener === fitListener) AutoFit.listener = null
            if (TextProbe.listener === probeListener) {
                TextProbe.listener = null
                TextProbe.name = null
            }
            if (restores.isNotEmpty()) onTop?.invoke(-1)
        }
        dlg.show()
        // Docked at the bottom, half height, no dimming: the card stays visible above while sliders apply live.
        if (restores.isNotEmpty()) {
            val screenH = activity.resources.displayMetrics.heightPixels
            val h0 = if (dockH > 0) dockH else (screenH * 0.5f).toInt()
            onTop?.invoke(screenH - h0)
            dlg.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            Side.dock(dlg, fit = onTop) {
                val h = if (dockH > 0) dockH else (activity.resources.displayMetrics.heightPixels * 0.5f).toInt()
                dlg.window?.setGravity(android.view.Gravity.BOTTOM)
                dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
            }
            var startY = 0f
            var startH = 0
            val dragWin = dlg.window
            val drag = View.OnTouchListener { _, ev ->
                if (Side.land(activity)) return@OnTouchListener true
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = dragWin?.decorView?.height ?: h0 }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val h = (startH + (startY - ev.rawY)).toInt().coerceIn(dp(190), (activity.resources.displayMetrics.heightPixels * 0.94f).toInt())
                        dockH = h
                        dragWin?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> onTop?.invoke(activity.resources.displayMetrics.heightPixels - dockH)
                }
                true
            }
            dlg.findViewById<TextView>(activity.resources.getIdentifier("alertTitle", "id", "android"))?.setOnTouchListener(drag)
            // The strip and the space around the title also drag.
            var inZone = false
            dragWin?.decorView?.setOnTouchListener { v, ev ->
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) inZone = ev.y < dp(56)
                if (inZone) drag.onTouch(v, ev) else false
            }
        }
        dlg.window?.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        Theme.styleDialog(activity, dlg, docked = restores.isNotEmpty())
    }


    /**
     * type="togglegrid": a grid of on/off buttons, one per item. Each item's value is the name of a two-state field;
     * its name is the text on the button. An item with an empty value is an empty slot. Changes show on the card at
     * once; Cancel puts the old values back.
     */
    private fun openToggleGrid(d: DataDef) {
        val ctx = Ctx(layout, state.values)
        val cells = d.items.map { (label, v) -> Triple(label, v, find(v)?.offOn()) }
        val before = cells.mapNotNull { (_, v, oo) -> if (oo != null) v to (state.values[v] ?: ctx.value(v)) else null }.toMap()
        val handler = Handler(Looper.getMainLooper())
        var pending = false
        fun live() {
            if (pending) return
            pending = true
            handler.postDelayed({ pending = false; onChanged() }, 90)
        }
        val cols = if (d.columns > 0) d.columns else 3
        val grid = android.widget.GridLayout(activity).apply {
            columnCount = cols
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        // icon="linkmarker/{v}.png": {v} is each field's "on" value. A cell with a picture shows the picture's own
        // shape as a dim silhouette when off and the full-colour picture when on; cells without one stay buttons.
        fun pictureFor(on: String): android.graphics.Bitmap? {
            val path = d.icon?.replace("{v}", on) ?: return null
            return try { loadBitmap?.invoke(path) } catch (e: Exception) { null }
        }
        val pics = ArrayList<Pair<android.widget.ImageView, String>>()
        val views = ArrayList<Pair<TextView, String>>()
        fun isOn(v: String): Boolean {
            val oo = find(v)?.offOn() ?: return false
            return (state.values[v] ?: ctx.value(v)) == oo.second
        }
        fun paint() {
            for ((tv, v) in views) {
                val on = isOn(v)
                tv.setTextColor(if (on) Theme.onPink else Theme.muted)
                tv.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                val shape = if (on) Theme.on(cut = dp(14).toFloat(), shadow = dp(7).toFloat()) else Theme.off(cut = dp(14).toFloat(), shadow = dp(7).toFloat())
                tv.background = shape
            }
            for ((iv, v) in pics) {
                if (isOn(v)) { iv.clearColorFilter(); iv.alpha = 1f }
                else { iv.setColorFilter(Theme.plane3, android.graphics.PorterDuff.Mode.SRC_IN); iv.alpha = 1f }
            }
        }
        // With pictures: a square board, every picture at one shared scale (the same sizes relative to each other as
        // on the card), pushed to the outer side of its cell so the set sits around the middle like on the card.
        val picOf = cells.map { (_, v, oo) -> if (v == d.master) null else oo?.let { pictureFor(it.second) } }
        val square = picOf.any { it != null }
        val rows = (cells.size + cols - 1) / cols
        val boardW = minOf(dp(220), activity.resources.displayMetrics.widthPixels - dp(96))
        val cell = boardW / cols
        val board = android.widget.FrameLayout(activity)
        val maxDim = picOf.filterNotNull().maxOfOrNull { maxOf(it.width, it.height) }?.toFloat() ?: 1f
        val picK = (cell - dp(8)) / maxDim
        fun place(i: Int, v: View, w: Int, h: Int) {
            val r = i / cols
            val c = i % cols
            val hg = when { cols > 1 && c == 0 -> Gravity.LEFT; cols > 1 && c == cols - 1 -> Gravity.RIGHT; else -> Gravity.CENTER_HORIZONTAL }
            val vg = when { rows > 1 && r == 0 -> Gravity.TOP; rows > 1 && r == rows - 1 -> Gravity.BOTTOM; else -> Gravity.CENTER_VERTICAL }
            val holder = android.widget.FrameLayout(activity)
            holder.addView(v, android.widget.FrameLayout.LayoutParams(w, h, hg or vg).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            board.addView(holder, android.widget.FrameLayout.LayoutParams(cell, cell).apply { leftMargin = c * cell; topMargin = r * cell })
            if (v.hasOnClickListeners()) holder.setOnClickListener { v.performClick() }
        }
        for ((i, triple) in cells.withIndex()) {
            val (label, v, oo) = triple
            val pic = picOf[i] // the master (Border) stays a labelled button
            if (oo != null && pic != null) {
                val iv = android.widget.ImageView(activity).apply {
                    scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                    setImageBitmap(pic)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    contentDescription = label
                    setOnClickListener {
                        val turnOn = !isOn(v)
                        state.values[v] = if (turnOn) oo.second else oo.first
                        val m = d.master
                        if (turnOn && m != null && m != v) {
                            find(m)?.offOn()?.let { state.values[m] = it.second }
                        }
                        paint()
                        live()
                    }
                }
                pics.add(iv to v)
                if (square) {
                    iv.setPadding(0, 0, 0, 0)
                    place(i, iv, maxOf(1, (pic.width * picK).toInt()), maxOf(1, (pic.height * picK).toInt()))
                    continue
                }
                val lp = android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                    android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
                ).apply { width = 0; height = dp(72); setMargins(dp(4), dp(4), dp(4), dp(4)) }
                grid.addView(iv, lp)
                continue
            }
            val tv = TextView(activity).apply {
                text = label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (label.length <= 2) 28f else 12f)
                maxLines = 2
            }
            if (oo != null) {
                views.add(tv to v)
                tv.contentDescription = label
                tv.setOnClickListener {
                    val turnOn = !isOn(v)
                    state.values[v] = if (turnOn) oo.second else oo.first
                    val m = d.master
                    if (turnOn && m != null && m != v) {
                        find(m)?.offOn()?.let { state.values[m] = it.second }
                    }
                    paint()
                    live()
                }
            }
            if (square) {
                // A labelled button (Border) or an empty slot in the middle of the board, a little inside its cell.
                if (label.length > 2) tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                val inset = cell - dp(20)
                val holder = android.widget.FrameLayout(activity)
                holder.addView(tv, android.widget.FrameLayout.LayoutParams(inset, inset, Gravity.CENTER))
                board.addView(holder, android.widget.FrameLayout.LayoutParams(cell, cell).apply { leftMargin = (i % cols) * cell; topMargin = (i / cols) * cell })
                continue
            }
            val lp = android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f),
            ).apply { width = 0; height = dp(72); setMargins(dp(4), dp(4), dp(4), dp(4)) }
            grid.addView(tv, lp)
        }
        paint()
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(d.desc?.takeIf { it.isNotBlank() } ?: d.name)
            .setView(ScrollView(activity).apply {
                if (!square) addView(grid) else {
                    // A square board in the same frame as the picture rows (Evolve Factor slots), centred.
                    board.background = Theme.bar(dp(11).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                    val pad = dp(6)
                    board.setPadding(pad, pad, pad, pad)
                    val wrap = LinearLayout(activity).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(16), dp(8), dp(16), dp(10)) }
                    wrap.addView(board, LinearLayout.LayoutParams(cell * cols + pad * 2, cell * rows + pad * 2))
                    Theme.noClip(wrap)
                    addView(wrap)
                }
            })
            .setPositiveButton("Save") { _, _ -> onChanged() }
            .setNegativeButton("Close") { _, _ ->
                for ((k, v) in before) state.values[k] = v
                onChanged()
            }
            .create()
        dlg.show()
        // Docked at the bottom without dimming, so the card stays visible while arrows change.
        dlg.window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dlg.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        Side.dock(dlg, fill = false) { dlg.window?.setGravity(Gravity.BOTTOM) }
        style(dlg)
    }


    /** Round gradient hot-pink button with a white gear. */
    private fun gearButton(): View = View(activity).apply {
        background = LayerDrawable(arrayOf(Theme.on(cut = dp(12).toFloat(), shadow = dp(6).toFloat()), GearDrawable()))
        isClickable = true
        contentDescription = "Settings"
    }

    private class GearDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Theme.onPink }
        private val path = Path()
        override fun onBoundsChange(b: android.graphics.Rect) {
            path.reset()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val r = minOf(b.width(), b.height()) * 0.30f
            val teeth = 8
            val pts = teeth * 4
            for (i in 0 until pts) {
                val a = Math.PI * 2 * i / pts - Math.PI / pts
                val rr = if ((i % 4) == 1 || (i % 4) == 2) r * 1.32f else r
                val x = cx + (rr * Math.cos(a)).toFloat()
                val y = cy + (rr * Math.sin(a)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            path.addCircle(cx, cy, r * 0.45f, Path.Direction.CCW)
            path.fillType = Path.FillType.EVEN_ODD
        }

        override fun draw(c: Canvas) {
            c.drawPath(path, paint)
        }

        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun statusBarPad(): Int {
        val r = android.graphics.Rect()
        activity.window.decorView.getWindowVisibleDisplayFrame(r)
        return r.top
    }

    private fun fmt(v: Float): String {
        val r = Math.round(v * 100f) / 100f
        return if (r == Math.round(r).toFloat()) Math.round(r).toString() else r.toString()
    }

    /**
     * Settings panel for a group of number options (the gear beside Materials). It docks at the bottom without
     * dimming the screen, so the card stays visible, and every change is applied to the card right away.
     * Cancel puts the old values back. [after] runs when the panel closes (the effect menu reopens).
     */
    private fun openPanel(groupName: String, after: () -> Unit) {
        val g = find(groupName) ?: run { after(); return }
        val fields = g.items.mapNotNull { find(it.second) }.filter { it.type != "multi_select" }
        openPanelFields(g.desc?.takeIf { it.isNotBlank() } ?: g.name, fields, after)
    }

    /** One number option as a name, a typed value, a reset button and a slider. Returns what resets it. */
    private fun sliderRow(parent: LinearLayout, f: DataDef, startV: Float, onValue: (Float) -> Unit, onDone: () -> Unit, gap: Int = 0): () -> Unit =
        sliderRowFull(parent, f, startV, onValue, onDone, gap).reset

    /** A slider row: [reset] puts the default back; [show] sets the value without reporting it, dimmed when auto. */
    private class SliderRow(val reset: () -> Unit, val show: (Float?, Boolean, String?) -> Unit, val auto: () -> Boolean) {
        fun show(v: Float, auto: Boolean) = show(v, auto, null)
    }

    /**
     * [onReset]: called first when the reset button is tapped; returning true means it was handled (a highlighted
     * selection drops its own value instead of taking the default).
     */
    private fun sliderRowFull(parent: LinearLayout, f: DataDef, startV: Float, onValue: (Float) -> Unit, onDone: () -> Unit, gap: Int = 0, onReset: (() -> Boolean)? = null): SliderRow {
        val (lo, hi) = sliderRange(f.name) ?: (0 to 200)
        var autoNow = false
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, gap, 0, 0) }
        val name = label(f.desc?.takeIf { it.isNotBlank() }?.substringBefore(" (") ?: f.name)
        head.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val num = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
            setText(fmt(startV))
            setTextColor(pink)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(2), hot)
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setSelectAllOnFocus(true)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
        }
        head.addView(num, LinearLayout.LayoutParams(dp(90), dp(40)))
        val one = Button(activity).apply {
            text = "↺"
            setAllCaps(false)
            setTextColor(pink)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                setStroke(dp(2), hot)
                cornerRadius = dp(10).toFloat()
            }
            contentDescription = "Reset this option"
            // While auto, the value belongs to fit steps: Back to auto fit / editing is the way to change it.
            setOnClickListener {
                if (onReset?.invoke() == true) return@setOnClickListener
                if (!autoNow) num.setText(fmt(f.default?.toFloatOrNull() ?: 100f))
            }
        }
        head.addView(one, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(6) })
        parent.addView(head)
        val bar = SeekBar(activity).apply {
            max = (hi - lo) * 10
            progress = Math.round((startV - lo) * 10f).coerceIn(0, max)
            progressTintList = android.content.res.ColorStateList.valueOf(pink)
            thumbTintList = android.content.res.ColorStateList.valueOf(pink)
        }
        var busy = false
        fun apply(v: Float) = onValue(v)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (!fromUser || busy) return
                val v = lo + p / 10f
                busy = true
                num.setText(fmt(v))
                busy = false
                apply(v)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        num.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (busy) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                busy = true
                bar.progress = Math.round((v - lo) * 10f).coerceIn(0, bar.max)
                busy = false
                apply(v)
            }
        })
        num.setOnEditorActionListener { v, act, _ ->
            if (act == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                (v.text?.toString()?.toFloatOrNull())?.let { apply(it); onDone() }
                v.clearFocus()
                true
            } else false
        }
        parent.addView(bar, row())
        val nameText = name.text.toString()
        val numBg = num.background as GradientDrawable
        val resetBg = one.background as GradientDrawable
        val show: (Float?, Boolean, String?) -> Unit = { v, auto, suffix ->
            autoNow = auto
            // Do not rewrite the number the user is typing in. A null value (mixed selection) shows blank.
            if (auto || !num.hasFocus()) {
                busy = true
                val t = v?.let { fmt(it) } ?: ""
                if (num.text.toString() != t) num.setText(t)
                if (v != null) bar.progress = Math.round((v - lo) * 10f).coerceIn(0, bar.max)
                busy = false
            }
            val ink = if (auto) Theme.muted else pink
            val edge = if (auto) Color.parseColor("#4a4550") else hot
            num.setTextColor(ink)
            numBg.setStroke(dp(2), edge)
            one.setTextColor(if (auto) Color.parseColor("#4a4550") else pink)
            resetBg.setStroke(dp(2), edge)
            name.text = when {
                suffix != null -> "$nameText  $suffix"
                auto -> "$nameText  · auto"
                else -> nameText
            }
            name.setTextColor(if (auto) Theme.muted else Theme.label)
            val tint = android.content.res.ColorStateList.valueOf(ink)
            bar.progressTintList = tint
            bar.thumbTintList = tint
        }
        val reset = {
            val d = (f.default?.toFloatOrNull() ?: 100f)
            num.setText(fmt(d))
        }
        return SliderRow(reset, show, { autoNow })
    }

    private fun openPanelFields(title: String, fields: List<DataDef>, after: () -> Unit) {
        val ctx = Ctx(layout, state.values)
        val before = fields.associate { it.name to (state.values[it.name] ?: ctx.value(it.name)) }
        val handler = Handler(Looper.getMainLooper())
        var pending = false
        fun live() {
            if (pending) return
            pending = true
            handler.postDelayed({ pending = false; onChanged() }, 90)
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(4))
        }
        val resetters = ArrayList<() -> Unit>()
        for (f in fields) {
            val (lo, _) = sliderRange(f.name) ?: (0 to 200)
            val defText = f.default ?: before[f.name] ?: lo.toString()
            val startV = (before[f.name]?.toFloatOrNull() ?: defText.toFloatOrNull() ?: lo.toFloat())
            resetters.add(sliderRow(box, f, startV, { v -> state.values[f.name] = fmt(v); live() }, { handler.removeCallbacksAndMessages(null); pending = false; onChanged() }))
        }

        var finished = false
        val dlg = AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(title)
            .setView(ScrollView(activity).apply { addView(box); isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(24)) })
            .setPositiveButton("Save") { _, _ -> finished = true; onChanged() }
            .setNegativeButton("Close") { _, _ ->
                finished = true
                for ((k, v) in before) state.values[k] = v
                onChanged()
            }
            .setNeutralButton("Reset", null)
            .create()
        dlg.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            // Closing any way other than Cancel keeps what was typed or dragged.
            if (!finished) onChanged()
            onTop?.invoke(-1)
            after()
        }
        dlg.show()
        val w = dlg.window
        w?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        w?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        w?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        Side.dock(dlg, fill = fields.size > 3, fit = onTop) {
            if (fields.size > 3) w?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, (activity.resources.displayMetrics.heightPixels * 0.45f).toInt())
            else w?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w?.setGravity(Gravity.BOTTOM)
        }
        style(dlg)
        // Fit the card above the panel where it opens (dragging the panel afterwards leaves the card as it is).
        w?.decorView?.post {
            val loc = IntArray(2)
            w.decorView.getLocationOnScreen(loc)
            onTop?.invoke(loc[1])
        }
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
            setTextColor(Color.parseColor("#e7c3d6"))
            setOnClickListener { resetters.forEach { it() } }
        }
        // Drag the grip bar (or the title) to move the panel anywhere, so the card stays in view.
        var dx = 0f
        var dy = 0f
        val drag = View.OnTouchListener { _, ev ->
            val lp = w?.attributes ?: return@OnTouchListener false
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    val loc = IntArray(2)
                    w.decorView.getLocationOnScreen(loc)
                    lp.gravity = Gravity.TOP or Gravity.START
                    lp.x = loc[0]
                    lp.y = loc[1] - statusBarPad()
                    w.attributes = lp
                    dx = ev.rawX - lp.x
                    dy = ev.rawY - lp.y
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    lp.x = (ev.rawX - dx).toInt()
                    lp.y = (ev.rawY - dy).toInt()
                    w.attributes = lp
                }
            }
            true
        }
        val grip = TextView(activity).apply {
            text = "☰   drag here to move"
            setTextColor(Color.parseColor("#e7c3d6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
            setOnTouchListener(drag)
        }
        box.addView(grip, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        dlg.findViewById<TextView>(activity.resources.getIdentifier("alertTitle", "id", "android"))?.setOnTouchListener(drag)
    }

    /**
     * Options that read better as a slider: Condense and the font size limits (percent).
     * Matching is by prefix so a box can have its own copy in the layout (condense_pendulum, maxsize_flavor, ...).
     */
    /**
     * A slider's range. Font Size runs from 0 to twice its box's own size (at least 40), so small effect text and large
     * names both get a useful slider. Any range stretches to include the value already set, so the row shows it as is;
     * typed numbers are never limited.
     */
    private fun sliderRange(name: String): Pair<Int, Int>? {
        val r = baseSliderRange(name) ?: return null
        val cur = (state.values.inherited(name) ?: layout.datas[name]?.default)?.trim()?.toFloatOrNull() ?: return r
        return minOf(r.first, Math.floor(cur.toDouble()).toInt()) to maxOf(r.second, Math.ceil(cur.toDouble()).toInt())
    }

    /** The font size of the box a Font Size setting belongs to (text layers: their default size). */
    private fun boxFontSize(name: String): Float {
        if (TextLayers.ownerOf(name) != null) return TextLayers.DEFAULT_SIZE * layout.unit
        val ref = Regex("^\\s*\\{\\{\\s*" + Regex.escape(name) + "\\s*\\}\\}\\s*$")
        return layout.elements.firstOrNull { e -> e.options["sizepx"]?.let { ref.matches(it) } == true }?.fonts?.firstOrNull()?.value?.size ?: (20f * layout.unit)
    }

    private fun baseSliderRange(name: String): Pair<Int, Int>? {
        val n = name.lowercase()
        // Ranges in card px were set for a 421-wide card.
        fun u(v: Int) = Math.round(v * layout.unit)
        return when {
            n.startsWith("extopacity") || n.startsWith("overopacity") -> 0 to 100
            n.startsWith("condense") -> 30 to 100
            n.startsWith("maxsize") -> 50 to 120
            n.startsWith("minsize") -> 0 to 100
            n.startsWith("fontscale") -> 0 to 200
            n.startsWith("tracking") -> -1000 to 1000
            n.startsWith("leadingpx") -> 0 to u(100)
            n.startsWith("leading") -> 50 to 200
            n.startsWith("hscale") || n.startsWith("vscale") -> 30 to 200
            n.startsWith("baseline") -> -u(50) to u(50)
            n.startsWith("wordspace") -> 0 to 300
            n.startsWith("weight") -> 0 to 100
            n.startsWith("justifylast") || n.startsWith("justifyflow") -> 0 to 100
            // Size and paragraph settings in card px (0 on Size = automatic fit).
            n.startsWith("sizepx") -> 0 to maxOf(u(40), Math.ceil(boxFontSize(name) * 2.0).toInt())
            n.startsWith("indentfirst") -> -u(50) to u(100)
            n.startsWith("indentleft") || n.startsWith("indentright") -> 0 to u(100)
            n.startsWith("spacebefore") || n.startsWith("spaceafter") -> 0 to u(50)
            // materialssize, materialswidth, materialsline (but not the "materials" text itself)
            n.startsWith("materials") && n != "materials" -> 50 to 150
            else -> null
        }
    }

    /** A colour setting: `type="color"`, or a plain text setting whose default and value are hex colours. */
    private fun isColorField(f: DataDef, current: String): Boolean {
        if (f.type == "color") return true
        if (f.type != null && f.type != "text") return false
        fun hexish(s: String?) = s != null && s.length == 7 && com.kyriedevles.turtleboxgx.text.parseHexColor(s) != null
        return hexish(f.default) && (current.isEmpty() || hexish(current))
    }

    private fun commitAll(commits: List<() -> Unit>) {
        commits.forEach { it() }
    }

    private fun row(): LinearLayout.LayoutParams {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10)
        return lp
    }

    private fun label(text: String) = TextView(activity).apply {
        this.text = text
        setTextColor(Theme.label)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, dp(8), 0, dp(6))
    }

    /** A field-style button: dark box, gradient edge, cut corner. Text after "·" or "●" is dimmed or accented. */
    private fun hotButton(text: String) = Button(activity).apply {
        val sep = text.indexOf("   ·   ")
        val dot = text.indexOf("   ●  ")
        val spanned = android.text.SpannableString(text)
        if (sep >= 0) {
            spanned.setSpan(android.text.style.ForegroundColorSpan(Theme.muted), sep, text.length, 0)
            spanned.setSpan(android.text.style.TypefaceSpan("sans-serif"), sep, text.length, 0)
        } else if (dot >= 0) {
            spanned.setSpan(android.text.style.ForegroundColorSpan(Theme.pink), dot, text.length, 0)
        }
        this.text = spanned
        setAllCaps(false)
        setTextColor(pink)
        typeface = Typeface.DEFAULT_BOLD
        gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        stateListAnimator = null
        minHeight = dp(44)
        minimumHeight = dp(44)
        background = Theme.field(dp(12).toFloat(), dp(1).toFloat().coerceAtLeast(1f) * 1.5f, dp(7).toFloat())
        setPadding(dp(14), 0, dp(14), 0)
    }

    /** The dialog frame: see Theme.styleDialog. */
    private fun style(dlg: AlertDialog) = Theme.styleDialog(activity, dlg)
}


/** Lays its children out left to right and wraps to the next line, for rows of option chips. */
class FlowLayout(context: Context, private val gap: Int) : ViewGroup(context) {
    init {
        clipChildren = false
    }

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + c.measuredWidth > maxW) {
                x = 0
                y += rowH + gap
                rowH = 0
            }
            x += c.measuredWidth + gap
            rowH = maxOf(rowH, c.measuredHeight)
        }
        setMeasuredDimension(maxW, y + rowH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (x > 0 && x + c.measuredWidth > maxW) {
                x = 0
                y += rowH + gap
                rowH = 0
            }
            c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
            x += c.measuredWidth + gap
            rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}

/** One of Photoshop's 7 paragraph alignments drawn as four lines (the icon of the alignment bar). */
private class AlignIcon(ctx: Context, private val kind: String) : TextView(ctx) {
    companion object {
        val KINDS = setOf("ragleft", "hcenter", "right", "left", "justcenter", "justright", "justall")
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val d = resources.displayMetrics.density
        val w = 20f * d
        val bh = 2.4f * d
        val gap = 4.6f * d
        val left = (width - w) / 2f
        val top = (height - (3 * gap + bh)) / 2f
        val widths = when (kind) {
            "ragleft", "right" -> floatArrayOf(1f, 0.73f, 0.91f, 0.55f)
            "hcenter" -> floatArrayOf(1f, 0.64f, 0.82f, 0.45f)
            "justall" -> floatArrayOf(1f, 1f, 1f, 1f)
            else -> floatArrayOf(1f, 1f, 1f, 0.55f)
        }
        val anchor = when (kind) { "right", "justright" -> 2; "hcenter", "justcenter" -> 1; else -> 0 }
        p.color = if (currentTextColor == Theme.onPink) Theme.onPink else Theme.text
        for (i in 0..3) {
            val bw = w * widths[i]
            val x = when (anchor) { 2 -> left + w - bw; 1 -> left + (w - bw) / 2f; else -> left }
            val y = top + i * gap
            c.drawRoundRect(x, y, x + bw, y + bh, d, d, p)
        }
    }
}

/** A text field that reports selection changes (to highlight the same letters in the preview). */
private class SelEditText(c: Context) : EditText(c) {
    var onSel: ((Int, Int) -> Unit)? = null
    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onSel?.invoke(selStart, selEnd)
    }
}
