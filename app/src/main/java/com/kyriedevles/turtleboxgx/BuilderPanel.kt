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
) {
    private var dlg: Dialog? = null
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val detail = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var filter = ""
    var selected: TemplateBuilder.Part? = null
        private set
    private val numberFields = HashMap<String, EditText>()
    private var countLabel: TextView? = null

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
        countLabel?.text = if (n == 0) "No changes yet" else "$n part" + (if (n == 1) "" else "s") + " changed"
    }

    fun refresh() {
        updateCount()
        buildDetail()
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
        val ai = builder.activeIndex(p, "size", c)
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
        val adds = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        adds.addView(activity.bpill("+  Picture") { onAddPicture() }, LinearLayout.LayoutParams(0, activity.bdp(40), 1f).apply { rightMargin = activity.bdp(4) })
        adds.addView(activity.bpill("+  Text") { onAddText() }, LinearLayout.LayoutParams(0, activity.bdp(40), 1f).apply { leftMargin = activity.bdp(4) })
        root.addView(adds, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(4); bottomMargin = activity.bdp(8) })
        val search = EditText(activity).apply {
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
                override fun afterTextChanged(s: Editable?) { filter = s?.toString().orEmpty(); refresh() }
            })
        }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        body.addView(detail, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.bdp(12); bottomMargin = activity.bdp(8) })
        body.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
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
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h0)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        var startY = 0f
        var startH = 0
        val drag = View.OnTouchListener { _, ev ->
            val win = d.window
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = win?.decorView?.height ?: h0 }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val h = (startH + (startY - ev.rawY)).toInt().coerceIn(activity.bdp(190), (screenH * 0.94f).toInt())
                    Editor.dockH = h
                    win?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> onTop(screenH - (win?.decorView?.height ?: h0))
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
