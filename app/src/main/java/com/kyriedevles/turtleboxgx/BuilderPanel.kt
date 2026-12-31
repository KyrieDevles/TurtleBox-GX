package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

private fun Activity.bdp(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun Activity.btv(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = t
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

private fun Activity.bpill(t: String, fill: Boolean = false, click: () -> Unit) = TextView(this).apply {
    text = t
    gravity = Gravity.CENTER
    setTextColor(if (fill) Theme.onPink else Theme.pink)
    typeface = Typeface.DEFAULT_BOLD
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
    setPadding(bdp(12), 0, bdp(12), 0)
    background = if (fill) Theme.on(cut = bdp(10).toFloat(), shadow = bdp(5).toFloat()) else Theme.field(bdp(10).toFloat(), bdp(1).toFloat() * 1.5f, bdp(5).toFloat())
    setOnClickListener { click() }
}

/**
 * The template builder's docked panel (stage 1): the layout's parts in a list; the selected one is moved and resized on
 * the card (a box with handles) and its numbers, index, visibility, picture, font size, colour and alignment are set
 * here. The draft shows live on the card; Save writes it as a template.
 */
class BuilderPanel(
    private val activity: Activity,
    private val builder: TemplateBuilder,
    /** The card's settings now, for which conditional entry (`when`) is the one in use. */
    private val ctx: () -> Ctx?,
    /** The draft changed: redraw the card. */
    private val onChanged: () -> Unit,
    /** A part was selected (null: none): show its box on the card. */
    private val onSelect: (TemplateBuilder.Part?) -> Unit,
    private val pickPicture: (current: String, done: (String) -> Unit) -> Unit,
    /** Font files of the layout, for a text part. */
    private val pickFont: (current: String, done: (String) -> Unit) -> Unit,
    /** Adds a new picture / text part (the activity places it and selects it). */
    private val onAddPicture: () -> Unit,
    private val onAddText: () -> Unit,
    private val onSave: () -> Unit,
    private val onTop: (Int) -> Unit,
    private val onClosed: () -> Unit,
    /** The layout on the card now (for settings, menus and tiles). */
    private val layout: () -> Layout?,
    /** The draft as the template file it would save as. */
    private val xmlText: () -> String,
) {
    private var dlg: Dialog? = null
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val detail = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var filter = ""
    var selected: TemplateBuilder.Part? = null
        private set
    private val numberFields = HashMap<String, EditText>()
    private var countLabel: TextView? = null
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val tabsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
    private var tab = 0
    private var varTag = "size"
    private var openSetting: TemplateBuilder.Setting? = null
    private val addsRow: LinearLayout by lazy {
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(activity.bpill("+  Picture") { onAddPicture() }, LinearLayout.LayoutParams(0, activity.bdp(40), 1f).apply { rightMargin = activity.bdp(4) })
            addView(activity.bpill("+  Text") { onAddText() }, LinearLayout.LayoutParams(0, activity.bdp(40), 1f).apply { leftMargin = activity.bdp(4) })
        }
    }
    private val searchField: EditText by lazy {
        EditText(activity).apply {
            hint = "Search parts"
            setHintTextColor(Theme.muted)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setSingleLine()
            background = Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
            setPadding(activity.bdp(10), activity.bdp(6), activity.bdp(10), activity.bdp(6))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { filter = s?.toString().orEmpty(); refreshList() }
            })
        }
    }

    val isOpen: Boolean get() = dlg?.isShowing == true

    fun select(p: TemplateBuilder.Part?) {
        selected = p
        onSelect(p)
        refresh()
    }

    /** The box was dragged on the card: update the numbers without rebuilding the panel. */
    fun boxMoved() {
        val p = selected ?: return
        val c = ctx() ?: return
        val r = builder.rect(p, c) ?: return
        listOf("left", "top", "width", "height").forEachIndexed { i, k ->
            numberFields[k]?.let { f -> if (!f.hasFocus()) f.setText(LayoutUnits.num(r[i])) }
        }
        updateCount()
    }

    private fun updateCount() {
        val n = builder.changedCount
        val bits = ArrayList<String>()
        if (n > 0) bits.add("$n part" + (if (n == 1) "" else "s") + " changed")
        if (builder.settings.isNotEmpty()) bits.add("${builder.settings.size} setting" + (if (builder.settings.size == 1) "" else "s"))
        if (builder.tilesAdd.isNotEmpty() || builder.tilesHide.isNotEmpty()) bits.add("tiles changed")
        val head = builder.editing?.let { "Editing $it.xml · " }.orEmpty()
        countLabel?.text = head + (if (bits.isEmpty()) (if (builder.hasChanges) "Changed" else "No changes yet") else bits.joinToString(" · "))
    }

    private fun drawTabs() {
        tabsRow.removeAllViews()
        listOf("Parts", "Settings", "Tiles & info").forEachIndexed { i, t ->
            tabsRow.addView(activity.bpill(t, tab == i) { if (tab != i) { tab = i; refresh() } }, LinearLayout.LayoutParams(0, activity.bdp(36), 1f).apply { if (i > 0) leftMargin = activity.bdp(6) })
        }
    }

    fun refresh() {
        updateCount()
        drawTabs()
        body.removeAllViews()
        when (tab) {
            1 -> { buildSettings(); return }
            2 -> { buildTilesInfo(); return }
        }
        body.addView(addsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = activity.bdp(8) })
        body.addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(searchField, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(12); bottomMargin = activity.bdp(8) })
        body.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        buildDetail()
        refreshList()
    }

    private fun refreshList() {
        list.removeAllViews()
        val q = filter.trim().lowercase()
        val shown = builder.parts.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.key.lowercase().contains(q) }
        for (p in shown.sortedByDescending { it.work.getAttribute("index").toFloatOrNull() ?: 0f }) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.bdp(12), activity.bdp(8), activity.bdp(12), activity.bdp(8))
                background = if (p === selected) Theme.on(cut = activity.bdp(8).toFloat()) else Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
                setOnClickListener { select(if (p === selected) null else p) }
            }
            val on = p === selected
            row.addView(activity.btv(p.name, 14f, if (on) Theme.onPink else Color.WHITE, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val bits = ArrayList<String>()
            bits.add(if (p.kind == "image") "Picture" else "Text")
            bits.add("index " + builder.index(p).ifBlank { "0" })
            if (p.hidden) bits.add("hidden")
            if (p.changed) bits.add("changed")
            row.addView(activity.btv(bits.joinToString(" · "), 12f, if (on) Theme.onPink else (if (p.changed) Theme.pink else Theme.muted)))
            list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = activity.bdp(6) })
        }
        if (shown.isEmpty()) list.addView(activity.btv(if (builder.parts.isEmpty()) "This layout has no parts." else "No part matches.", 13f, Theme.muted))
    }

    private fun numberField(key: String, value: String, hint: String, apply: (Float) -> Unit): View {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(activity.btv(hint, 11f, Theme.muted))
        val f = EditText(activity).apply {
            setText(value)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine()
            background = Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
            setPadding(activity.bdp(8), activity.bdp(6), activity.bdp(8), activity.bdp(6))
            fun commit() { text.toString().trim().toFloatOrNull()?.let(apply) }
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { commit(); clearFocus() }; false }
            setOnFocusChangeListener { _, has -> if (!has) commit() }
        }
        numberFields[key] = f
        box.addView(f, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return box
    }

    private fun textField(value: String, hint: String, apply: (String) -> Unit): EditText = EditText(activity).apply {
        setText(value)
        this.hint = hint
        setHintTextColor(Theme.muted)
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        imeOptions = EditorInfo.IME_ACTION_DONE
        setSingleLine()
        background = Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
        setPadding(activity.bdp(8), activity.bdp(6), activity.bdp(8), activity.bdp(6))
        var last = value
        fun commit() { val v = text.toString().trim(); if (v != last) { last = v; apply(v) } }
        setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { commit(); clearFocus() }; false }
        setOnFocusChangeListener { _, has -> if (!has) commit() }
    }

    private fun changed() {
        onChanged()
        updateCount()
    }

    private fun buildDetail() {
        detail.removeAllViews()
        numberFields.clear()
        val p = selected ?: run {
            detail.addView(activity.btv("Tap a part in the list, or tap it on the card, to move, resize or change it.", 13f, Theme.muted))
            return
        }
        val c = ctx() ?: return
        fun lp(top: Int = 6) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(top) }
        if (p.isNew) {
            detail.addView(activity.btv("Name", 11f, Theme.muted))
            detail.addView(textField(p.title, "Name of this part") { v -> builder.rename(p, v); changed(); refresh() }, lp(2))
        } else {
            detail.addView(activity.btv(p.name, 15f, Color.WHITE, true))
        }
        val sizes = builder.entries(p, "size")
        val ai = builder.editIndex(p, "size", c)
        val which = when {
            sizes.size <= 1 -> "Target: ${p.key}"
            ai < 0 -> "Target: ${p.key} · no size applies to this card"
            else -> "Target: ${p.key} · size ${ai + 1} of ${sizes.size}" + sizes[ai].getAttribute("when").takeIf { it.isNotBlank() }?.let { " (when $it)" }.orEmpty()
        }
        detail.addView(activity.btv(which, 11f, Theme.muted).apply { maxLines = 3 })

        val r = builder.rect(p, c)
        val nums = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("left" to "Left", "top" to "Top", "width" to "Width", "height" to "Height").forEachIndexed { i, (k, h) ->
            nums.addView(numberField(k, r?.let { LayoutUnits.num(it[i]) } ?: "", h) { v ->
                val cur = builder.rect(p, c) ?: floatArrayOf(0f, 0f, builder.width, builder.height)
                cur[i] = v
                builder.setRect(p, c, cur[0], cur[1], cur[2], cur[3])
                onSelect(p)
                changed()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = activity.bdp(6) })
        }
        detail.addView(nums, lp(8))

        val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
        row2.addView(numberField("index", builder.index(p), "Index") { v ->
            builder.setIndex(p, LayoutUnits.num(v))
            changed()
            refresh()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row2.addView(activity.bpill(if (p.hidden) "Show" else "Hide", p.hidden) {
            p.hidden = !p.hidden
            changed()
            refresh()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(40)).apply { leftMargin = activity.bdp(8) })
        row2.addView(activity.bpill(if (p.isNew) "Delete part" else "Reset part") {
            if (p.isNew) {
                builder.remove(p)
                changed()
                select(null)
            } else {
                builder.reset(p)
                onSelect(p)
                changed()
                refresh()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(40)).apply { leftMargin = activity.bdp(8) })
        detail.addView(row2, lp(8))

        // Opens when tapped (click) and shown when (<visible>).
        val row4 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val col1 = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        col1.addView(activity.btv("Opens when tapped", 11f, Theme.muted))
        col1.addView(activity.bpill(builder.attr(p, "click").ifBlank { "Nothing" } + "  ▾") { chooseClick(p) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)))
        row4.addView(col1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val col2 = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        col2.addView(activity.btv("Shown when", 11f, Theme.muted))
        val vis = builder.visible(p)
        col2.addView(activity.bpill(vis.ifBlank { "Always" }) {
            ConditionDialog.show(activity, "Shown when", subjects(), vis) { v -> builder.setVisible(p, v); changed(); refresh() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)))
        row4.addView(col2, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = activity.bdp(6) })
        detail.addView(row4, lp(10))
        buildVariants(p, c, ::lp)

        if (p.kind == "image") {
            detail.addView(activity.btv("Picture", 11f, Theme.muted), lp(10))
            val srcRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val f = textField(builder.text(p, "src", c), "picture path, may use {{settings}}") { v -> builder.setText(p, "src", c, v); changed() }
            srcRow.addView(f, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            srcRow.addView(activity.bpill("Choose…") {
                pickPicture(builder.text(p, "src", c)) { path ->
                    builder.setText(p, "src", c, path)
                    f.setText(path)
                    changed()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(40)).apply { leftMargin = activity.bdp(6) })
            detail.addView(srcRow, lp(2))
        } else {
            if (p.isNew) {
                detail.addView(activity.btv("Text (may use {{settings}})", 11f, Theme.muted), lp(10))
                detail.addView(textField(builder.text(p, "text", c), "Text") { v -> builder.setText(p, "text", c, v); changed() }, lp(2))
            }
            detail.addView(activity.btv("Font", 11f, Theme.muted), lp(10))
            val fontRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val curFont = builder.active(p, "font", c)?.getAttribute("name").orEmpty()
            fontRow.addView(activity.btv(curFont.ifBlank { "(none)" }.substringAfterLast('/'), 13f, Color.WHITE).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            fontRow.addView(activity.bpill("Choose…") {
                pickFont(curFont) { f ->
                    builder.setFontName(p, c, f)
                    changed()
                    refresh()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(40)).apply { leftMargin = activity.bdp(6) })
            detail.addView(fontRow, lp(2))
            val row3 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
            row3.addView(numberField("font", builder.fontSize(p, c)?.let { LayoutUnits.num(it) } ?: "", "Font size") { v ->
                builder.setFontSize(p, c, v)
                changed()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val colorBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            colorBox.addView(activity.btv("Colour", 11f, Theme.muted))
            colorBox.addView(textField(builder.text(p, "color", c), "#000000") { v -> builder.setText(p, "color", c, v); changed() })
            row3.addView(colorBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = activity.bdp(6) })
            detail.addView(row3, lp(8))
            detail.addView(activity.btv("Alignment", 11f, Theme.muted), lp(10))
            val cur = builder.text(p, "align", c).lowercase()
            val pieces = cur.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            val aligns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for ((lab, v) in listOf("Left" to "left", "Centre" to "center", "Right" to "right")) {
                val h = pieces.firstOrNull() ?: ""
                val isOn = h == v || (v == "center" && h == "hcenter")
                aligns.addView(activity.bpill(lab, isOn) {
                    // Swaps the horizontal part and keeps a vertical one (right|center -> left|center).
                    builder.setText(p, "align", c, (listOf(v) + pieces.drop(1)).joinToString("|"))
                    changed()
                    refresh()
                }, LinearLayout.LayoutParams(0, activity.bdp(38), 1f).apply { if (lab != "Left") leftMargin = activity.bdp(6) })
            }
            detail.addView(aligns, lp(2))
        }
    }

    private fun subjects() = ConditionDialog.subjects(layout(), builder.settings)

    private fun choose(title: String, items: List<String>, pick: (Int) -> Unit) {
        ThemedBuilder(activity).setTitle(title).setItems(items.toTypedArray()) { _, i -> pick(i) }.setNegativeButton("Close", null).show()
    }

    private fun ask(title: String, value: String, hint: String, done: (String) -> Unit) {
        val f = EditText(activity).apply { setText(value); this.hint = hint; setSingleLine() }
        val box = LinearLayout(activity).apply { setPadding(activity.bdp(20), activity.bdp(8), activity.bdp(20), 0); addView(f, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        ThemedBuilder(activity).setTitle(title).setView(box).setPositiveButton("Save") { _, _ -> done(f.text.toString().trim()) }.setNegativeButton("Close", null).show()
    }

    /** The layout's menus (multi_select settings) and the builder's own. */
    private fun menus(): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (s in builder.settings) if (s.type == "menu") out.add(s.name to s.desc.ifBlank { s.name })
        layout()?.datas?.values?.filter { it.type == "multi_select" && out.none { o -> o.first == it.name } }?.forEach { out.add(it.name to (it.desc?.takeIf { d -> d.isNotBlank() } ?: it.name)) }
        return out
    }

    private fun chooseClick(p: TemplateBuilder.Part) {
        val ms = menus()
        val others = builder.settingNames(layout()).filter { n -> ms.none { it.first == n } }.sorted()
        val labels = listOf("Nothing") + ms.map { "${it.second}  (${it.first})" } + others + listOf("Type it…")
        choose("Opens when tapped", labels) { i ->
            when {
                i == 0 -> builder.setAttr(p, "click", "")
                i <= ms.size -> builder.setAttr(p, "click", ms[i - 1].first)
                i <= ms.size + others.size -> builder.setAttr(p, "click", others[i - 1 - ms.size])
                else -> return@choose ask("Opens when tapped", builder.attr(p, "click"), "menu or setting name") { v -> builder.setAttr(p, "click", v); changed(); refresh() }
            }
            changed()
            refresh()
        }
    }

    /** Variants: the entries of one kind with their conditions; the first that holds is used. */
    private fun buildVariants(p: TemplateBuilder.Part, c: Ctx, lp: (Int) -> LinearLayout.LayoutParams) {
        val tags = if (p.kind == "image") listOf("size", "src") else listOf("size", "font", "color", "align", "text")
        if (varTag !in tags) varTag = "size"
        detail.addView(activity.btv("Variants (the first whose condition holds is used)", 11f, Theme.muted), lp(12))
        val tagRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        tags.forEachIndexed { i, t ->
            val n = builder.entries(p, t).size
            tagRow.addView(activity.bpill(if (n > 1) "$t $n" else t, varTag == t) { varTag = t; refresh() }, LinearLayout.LayoutParams(0, activity.bdp(34), 1f).apply { if (i > 0) leftMargin = activity.bdp(4) })
        }
        detail.addView(tagRow, lp(2))
        val list = builder.entries(p, varTag)
        val edit = builder.editIndex(p, varTag, c)
        val used = builder.activeIndex(p, varTag, c)
        list.forEachIndexed { i, e ->
            val w = e.getAttribute("when")
            val on = i == edit
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.bdp(10), activity.bdp(6), activity.bdp(10), activity.bdp(6))
                background = if (on) Theme.on(cut = activity.bdp(8).toFloat()) else Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
                setOnClickListener { builder.pick(p, varTag, i); onSelect(p); refresh() }
            }
            val summary = when (varTag) {
                "size" -> listOf("left", "top", "width", "height").joinToString(", ") { e.getAttribute(it) }
                "font" -> e.getAttribute("name").substringAfterLast('/') + " " + e.getAttribute("size")
                else -> e.textContent().trim().take(40)
            }
            row.addView(activity.btv("${i + 1}. " + (if (w.isBlank()) "Otherwise" else "When $w") + (if (i == used) "  · this card" else ""), 12f, if (on) Theme.onPink else Color.WHITE, true).apply { maxLines = 2 })
            row.addView(activity.btv(summary, 11f, if (on) Theme.onPink else Theme.muted).apply { maxLines = 1 })
            detail.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(4) })
        }
        if (list.isEmpty()) detail.addView(activity.btv("None yet.", 12f, Theme.muted), lp(4))
        val btns = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun b(t: String, w: Float = 1f, click: () -> Unit) = btns.addView(activity.bpill(t) { click() }, LinearLayout.LayoutParams(0, activity.bdp(36), w).apply { if (btns.childCount > 0) leftMargin = activity.bdp(4) })
        b("+ Variant", 1.6f) {
            if (list.isEmpty()) return@b
            ConditionDialog.show(activity, "New variant: used when", subjects(), "") { v ->
                if (v.isBlank()) return@show
                builder.addVariant(p, varTag, c, v); onSelect(p); changed(); refresh()
            }
        }
        b("Condition", 1.4f) {
            val e = list.getOrNull(edit) ?: return@b
            ConditionDialog.show(activity, "Used when", subjects(), e.getAttribute("when")) { v -> builder.setVariantCond(p, varTag, edit, v); onSelect(p); changed(); refresh() }
        }
        b("↑", 0.6f) { builder.moveVariant(p, varTag, edit, -1); onSelect(p); changed(); refresh() }
        b("↓", 0.6f) { builder.moveVariant(p, varTag, edit, 1); onSelect(p); changed(); refresh() }
        b("✕", 0.6f) { builder.removeVariant(p, varTag, edit); onSelect(p); changed(); refresh() }
        detail.addView(btns, lp(6))
    }

    // ---- Settings tab ----

    private fun lpw(top: Int = 6) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(top) }

    private fun buildSettings() {
        body.addView(activity.bpill("+  Setting", true) {
            val types = TemplateBuilder.SETTING_TYPES
            choose("New setting", types.map { it.second }) { i ->
                ask("Name shown in the editor", "", "e.g. Frame colour") { label ->
                    if (label.isBlank()) return@ask
                    openSetting = builder.addSetting(types[i].first, label, layout())
                    changed(); refresh()
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(40)))
        body.addView(activity.btv("Settings made here. Use them in a part as {{name}}, in conditions, or put them in a menu.", 12f, Theme.muted), lpw(8))
        for (s in builder.settings) {
            val on = s === openSetting
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(activity.bdp(12), activity.bdp(8), activity.bdp(12), activity.bdp(8))
                background = if (on) Theme.on(cut = activity.bdp(8).toFloat()) else Theme.field(activity.bdp(8).toFloat(), activity.bdp(1).toFloat())
                setOnClickListener { openSetting = if (on) null else s; refresh() }
            }
            row.addView(activity.btv(s.desc.ifBlank { s.name }, 14f, if (on) Theme.onPink else Color.WHITE, true))
            val type = TemplateBuilder.SETTING_TYPES.firstOrNull { it.first == s.type }?.second ?: s.type
            row.addView(activity.btv("{{${s.name}}} · $type", 12f, if (on) Theme.onPink else Theme.muted))
            body.addView(row, lpw(8))
            if (on) buildSettingDetail(s)
        }
    }

    private fun renameSetting(s: TemplateBuilder.Setting, n: String) {
        val v = n.replace(Regex("[^A-Za-z0-9_]+"), "_").trim('_')
        if (v.isBlank() || v == s.name || v in builder.settingNames(layout())) return
        val old = s.name
        s.name = v
        for (i in builder.menuAdds.indices) if (builder.menuAdds[i].second == old) builder.menuAdds[i] = builder.menuAdds[i].first to v
        for (o in builder.settings) if (o.type == "menu") for (i in o.items.indices) if (o.items[i].second == old) o.items[i] = v to v
    }

    private fun buildSettingDetail(s: TemplateBuilder.Setting) {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.bdp(8), activity.bdp(4), activity.bdp(8), activity.bdp(8)) }
        body.addView(box, lpw(2))
        box.addView(activity.btv("Name shown in the editor", 11f, Theme.muted))
        box.addView(textField(s.desc, "Label") { v -> s.desc = v; changed(); refresh() }, lpw(2))
        box.addView(activity.btv("Setting name (for {{name}} and conditions)", 11f, Theme.muted), lpw(8))
        box.addView(textField(s.name, "name") { v -> renameSetting(s, v); changed(); refresh() }, lpw(2))
        when (s.type) {
            "choice", "toggle" -> {
                val its = if (s.type == "toggle") listOf("Off" to "", "On" to "on") else s.items
                box.addView(activity.btv("Starts as", 11f, Theme.muted), lpw(8))
                val cur = its.firstOrNull { it.second == s.default }?.first ?: s.default.ifBlank { "(empty)" }
                box.addView(activity.bpill("$cur  ▾") {
                    choose("Starts as", its.map { it.first }) { i -> s.default = its[i].second; changed(); refresh() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)).apply { topMargin = activity.bdp(2) })
            }
            "menu" -> {}
            else -> {
                box.addView(activity.btv("Starts as", 11f, Theme.muted), lpw(8))
                box.addView(textField(s.default, if (s.type == "color") "#000000" else "") { v -> s.default = v; changed() }, lpw(2))
            }
        }
        if (s.type == "choice") {
            box.addView(activity.btv("Choices: name shown, and value (used in {{${s.name}}})", 11f, Theme.muted), lpw(10))
            s.items.toList().forEachIndexed { i, (l, v) ->
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(textField(l, "Name") { x -> s.items[i] = x to s.items[i].second; changed() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(textField(v, "value") { x ->
                    if (s.default == s.items[i].second) s.default = x
                    s.items[i] = s.items[i].first to x; changed()
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = activity.bdp(4) })
                r.addView(activity.bpill("✕") { s.items.removeAt(i); changed(); refresh() }, LinearLayout.LayoutParams(activity.bdp(38), activity.bdp(38)).apply { leftMargin = activity.bdp(4) })
                box.addView(r, lpw(4))
            }
            box.addView(activity.bpill("+  Choice") {
                val n = s.items.size + 1
                s.items.add("Option $n" to "option$n"); changed(); refresh()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)).apply { topMargin = activity.bdp(6) })
        }
        if (s.type == "menu") {
            box.addView(activity.btv("Settings in this menu", 11f, Theme.muted), lpw(10))
            s.items.toList().forEachIndexed { i, (_, v) ->
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(activity.btv(v, 13f, Color.WHITE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(activity.bpill("✕") { s.items.removeAt(i); changed(); refresh() }, LinearLayout.LayoutParams(activity.bdp(38), activity.bdp(38)))
                box.addView(r, lpw(4))
            }
            box.addView(activity.bpill("+  Add a setting to this menu") {
                val names = builder.settingNames(layout()).filter { it != s.name && s.items.none { x -> x.second == it } }.sorted()
                choose("Add to ${s.desc}", names) { i -> s.items.add(names[i] to names[i]); changed(); refresh() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)).apply { topMargin = activity.bdp(6) })
        }
        // Put it in a menu of the layout.
        val inMenus = builder.menuAdds.filter { it.second == s.name }
        box.addView(activity.btv("In the layout's menus", 11f, Theme.muted), lpw(10))
        for (m in inMenus) {
            val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(activity.btv(m.first, 13f, Color.WHITE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(activity.bpill("✕") { builder.menuAdds.remove(m); changed(); refresh() }, LinearLayout.LayoutParams(activity.bdp(38), activity.bdp(38)))
            box.addView(r, lpw(4))
        }
        box.addView(activity.bpill("+  Put in a menu") {
            val ms = (layout()?.datas?.values?.filter { it.type == "multi_select" }?.map { it.name to (it.desc ?: it.name) } ?: emptyList())
                .filter { m -> builder.settings.none { it.name == m.first } && inMenus.none { it.first == m.first } }
            if (ms.isEmpty()) return@bpill
            choose("Put ${s.desc} in", ms.map { "${it.second}  (${it.first})" }) { i -> builder.menuAdds.add(ms[i].first to s.name); changed(); refresh() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)).apply { topMargin = activity.bdp(6) })
        box.addView(activity.bpill("Delete setting") {
            builder.removeSetting(s); openSetting = null; changed(); refresh()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(38)).apply { topMargin = activity.bdp(10) })
    }

    // ---- Tiles & info tab ----

    private val icons = listOf("card", "frame", "text", "name", "stats", "image", "star", "layers", "link", "tag", "sets", "eye", "fit", "plus")

    private fun buildTilesInfo() {
        body.addView(activity.btv("Template info", 12f, Theme.pink, true))
        for ((label, get, set) in listOf<Triple<String, () -> String, (String) -> Unit>>(
            Triple("Description", { builder.description }, { v -> builder.description = v }),
            Triple("Author", { builder.author }, { v -> builder.author = v }),
            Triple("Version", { builder.version }, { v -> builder.version = v }),
        )) {
            body.addView(activity.btv(label, 11f, Theme.muted), lpw(6))
            body.addView(textField(get(), label) { v -> set(v); updateCount() }, lpw(2))
        }
        body.addView(activity.btv("Menu tiles", 12f, Theme.pink, true), lpw(16))
        if (!builder.blank) {
            for (t in layout()?.tiles.orEmpty().filter { tt -> builder.tilesAdd.none { it.menu == tt.menu } }) {
                val hidden = t.menu in builder.tilesHide
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(activity.btv(t.label + "  (${t.menu})", 13f, if (hidden) Theme.muted else Color.WHITE), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(activity.bpill(if (hidden) "Show" else "Hide", hidden) {
                    if (hidden) builder.tilesHide.remove(t.menu) else builder.tilesHide.add(t.menu); changed(); refresh()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(36)))
                body.addView(r, lpw(4))
            }
            // Hidden tiles stay listed so they can be shown again.
            for (m in builder.tilesHide.filter { h -> layout()?.tiles.orEmpty().none { it.menu == h } }) {
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(activity.btv(m, 13f, Theme.muted), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(activity.bpill("Show", true) { builder.tilesHide.remove(m); changed(); refresh() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(36)))
                body.addView(r, lpw(4))
            }
        }
        for (t in builder.tilesAdd.toList()) {
            val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            r.addView(textField(t.label, "Tile name") { v -> t.label = v; changed() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(activity.bpill(t.icon.ifBlank { "icon" } + " ▾") { choose("Icon", icons) { i -> t.icon = icons[i]; changed(); refresh() } }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(38)).apply { leftMargin = activity.bdp(4) })
            r.addView(activity.bpill("✕") { builder.tilesAdd.remove(t); changed(); refresh() }, LinearLayout.LayoutParams(activity.bdp(38), activity.bdp(38)).apply { leftMargin = activity.bdp(4) })
            body.addView(r, lpw(4))
            body.addView(activity.btv("opens ${t.menu}", 11f, Theme.muted))
        }
        body.addView(activity.bpill("+  Tile") {
            val ms = menus()
            if (ms.isEmpty()) return@bpill ask("Menu the tile opens", "", "menu setting name") { v -> if (v.isNotBlank()) { builder.tilesAdd.add(TemplateBuilder.TileDef(v, v, "card")); changed(); refresh() } }
            choose("Tile opens", ms.map { "${it.second}  (${it.first})" }) { i -> builder.tilesAdd.add(TemplateBuilder.TileDef(ms[i].first, ms[i].second, "card")); changed(); refresh() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(40)).apply { topMargin = activity.bdp(8) })
        val kept = builder.extrasAdd.size + builder.extrasRoot.size
        if (kept > 0) body.addView(activity.btv("$kept more line(s) of the template the builder doesn't edit are kept as written.", 12f, Theme.muted), lpw(12))
        body.addView(activity.bpill("View XML") { showXml() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(40)).apply { topMargin = activity.bdp(16) })
    }

    private fun showXml() {
        val xml = try { xmlText() } catch (e: Exception) { "Could not write the XML: ${e.message}" }
        val tv = TextView(activity).apply {
            text = xml
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
            setPadding(activity.bdp(16), activity.bdp(8), activity.bdp(16), activity.bdp(8))
        }
        val hs = android.widget.HorizontalScrollView(activity).apply { addView(tv) }
        ThemedBuilder(activity).setTitle("Template XML").setView(ScrollView(activity).apply { addView(hs) })
            .setPositiveButton("Copy") { _, _ ->
                val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("template", xml))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    fun close() { dlg?.dismiss() }

    fun show() {
        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg = d
        val title = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, activity.bdp(6), activity.bdp(4), activity.bdp(6)) }
        val tcol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        tcol.addView(activity.btv("Template builder", 15f, Theme.hot, true).apply { isAllCaps = true; letterSpacing = 0.12f })
        countLabel = activity.btv("", 12f, Theme.muted)
        tcol.addView(countLabel)
        title.addView(tcol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        title.addView(activity.bpill("Save…", true) { onSave() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(36)).apply { rightMargin = activity.bdp(8) })
        title.addView(Theme.actionPlate(activity, null) { d.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.bdp(34)))
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.bdp(14), activity.bdp(4), activity.bdp(14), activity.bdp(12))
            background = Theme.dialog(activity.bdp(22).toFloat(), activity.bdp(4).toFloat(), activity.bdp(52).toFloat())
        }
        val grip = View(activity)
        root.addView(grip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.bdp(14)))
        root.addView(title)
        root.addView(tabsRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(4); bottomMargin = activity.bdp(8) })
        root.addView(ScrollView(activity).apply { addView(body) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        d.setContentView(root)
        d.setOnDismissListener {
            if (dlg === d) dlg = null
            onTop(-1)
            onClosed()
        }
        val screenH = activity.resources.displayMetrics.heightPixels
        val h0 = if (Editor.dockH > 0) Editor.dockH else (screenH * 0.5f).toInt()
        d.setCanceledOnTouchOutside(false)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Touches above the panel reach the card (the box, or a tap to pick another part).
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        Side.dock(d, fit = onTop) {
            val h = if (Editor.dockH > 0) Editor.dockH else (activity.resources.displayMetrics.heightPixels * 0.5f).toInt()
            d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
            d.window?.setGravity(Gravity.BOTTOM)
        }
        var startY = 0f
        var startH = 0
        val drag = View.OnTouchListener { _, ev ->
            if (Side.land(activity)) return@OnTouchListener true
            val win = d.window
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = win?.decorView?.height ?: h0 }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val h = (startH + (startY - ev.rawY)).toInt().coerceIn(activity.bdp(190), (activity.resources.displayMetrics.heightPixels * 0.94f).toInt())
                    Editor.dockH = h
                    win?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> onTop(activity.resources.displayMetrics.heightPixels - (win?.decorView?.height ?: h0))
            }
            true
        }
        grip.setOnTouchListener(drag)
        title.setOnTouchListener(drag)
        refresh()
        d.show()
        onTop(screenH - h0)
    }
}
