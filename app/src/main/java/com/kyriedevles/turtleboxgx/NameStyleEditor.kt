package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Toast
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import kotlin.math.min
import android.widget.TextView
import com.kyriedevles.turtleboxgx.fx.Blend
import com.kyriedevles.turtleboxgx.fx.Contour

/**
 * The Name Style panel (after YGOcarder): Auto / Predefined / Custom, with Color, Shadow, Outline, Gradient,
 * Pattern, Font and Emboss sections and "Save preset". The value lives in one data entry ([key]) as text
 * that [NameStyle] reads. Presets come from the layout's `namepresets` dropdown plus the ones saved here
 * (kept in the set under `namepresets_user`). Changes show on the card right away.
 */
class NameStyleEditor(
    private val activity: Activity,
    private val layout: Layout,
    private val state: CardState,
    private val key: String,
    private val onChanged: () -> Unit,
    private val previewer: ((List<Map<String, String>?>) -> List<Bitmap>)?,
    /** Picks a file from the phone into the card ("font" or "pattern"); calls back with its path, or null. */
    private val importFile: ((String, (String?) -> Unit) -> Unit)? = null,
    /** Where the panel's top is on screen (-1 once it closes), so the card can be fitted above it. */
    private val onTop: ((Int) -> Unit)? = null,
    private val after: () -> Unit,
) {
    private val pink = Theme.pink
    private val hot = Theme.hot
    private val soft = Theme.label
    private val userKey = "namepresets_user"

    companion object {
        /** Folder (inside the card's files) that imported pattern pictures are kept in. */
        const val PATTERN_DIR = "patterns/"

        /** The panel height the user last dragged to, kept for the session. */
        var lastH = 0
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private val handler = Handler(Looper.getMainLooper())
    private var pending = false
    private var refreshPreview: () -> Unit = {}
    private fun live() {
        if (pending) return
        pending = true
        handler.postDelayed({ pending = false; onChanged(); refreshPreview() }, 90)
    }

    private fun current(): String = state.values.inherited(key) ?: layout.datas[key]?.default ?: "auto"

    private fun userPresets(): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in (state.values[userKey] ?: "").split('\n')) {
            val i = line.indexOf('\t')
            if (i > 0) m[line.substring(0, i)] = line.substring(i + 1)
        }
        return m
    }

    private fun saveUserPresets(m: Map<String, String>) {
        state.values[userKey] = m.entries.joinToString("\n") { it.key + "\t" + it.value }
    }

    private fun chip(text: String, on: Boolean, click: () -> Unit) = TextView(activity).apply {
        this.text = text
        setTextColor(if (on) pink else soft)
        typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setPadding(dp(10), dp(6), dp(10), dp(6))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        background = Theme.choice(on, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
        setTextColor(if (on) Theme.onPink else soft)
        setPadding(dp(16), dp(6), dp(16), dp(6))
        setOnClickListener { click() }
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** A number / text box that keeps its text fully visible at a small fixed height. */
    private fun tidyField(et: EditText, sp: Float = 14f) {
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        et.setPadding(dp(6), 0, dp(6), 0)
        et.minimumHeight = 0
        et.minHeight = 0
        et.includeFontPadding = false
        et.gravity = Gravity.CENTER
    }

    private fun tidyBtn(b: Button, sp: Float) {
        b.minimumHeight = 0
        b.minHeight = 0
        b.minimumWidth = 0
        b.minWidth = 0
        b.setPadding(dp(6), 0, dp(6), 0)
        b.includeFontPadding = false
        b.stateListAnimator = null
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    private fun label(t: String) = TextView(activity).apply {
        text = t
        setTextColor(soft)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, dp(4), 0, dp(2))
    }

    fun show() {
        var st = NameStyle.parse(current())
        // The effect whose settings page is open; "" is the tile screen.
        var section = ""
        var listOpen = false
        var addCopyFor = ""
        // Which copy of a repeatable effect (shadows, outlines, inner shadows) is being edited, by its count key.
        val copySel = HashMap<String, Int>()
        var rebuildFwd: () -> Unit = {}
        var presetMine = false
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        var cur: LinearLayout = body
        var host: LinearLayout = body
        val before = state.values[key]
        val beforeUser = state.values[userKey]

        fun commit() {
            state.values[key] = st.serialize()
            live()
        }

        fun setV(k: String, v: String) {
            st.v[k] = v
            commit()
            rebuildChips()
        }

        fun fmtN(v: Float, int: Boolean) = if (int) Math.round(v).toString() else String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

        fun valueBox(t: String) = TextView(activity).apply {
            text = t
            setTextColor(pink)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setSingleLine(true)
            background = GradientDrawable().apply { setColor(Theme.nav); setStroke(dp(1), Color.parseColor("#3a2a34")) }
        }

        fun slider(name: String, k: String, lo: Float, hi: Float, def: Float, int: Boolean = false) {
            val start = st.v[k]?.toFloatOrNull() ?: def
            cur.addView(label(name))
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val val_ = valueBox(fmtN(start, int))
            val steps = 200
            val bar = SeekBar(activity).apply {
                max = steps
                progress = ((start - lo) / (hi - lo) * steps).toInt().coerceIn(0, steps)
                progressTintList = android.content.res.ColorStateList.valueOf(Theme.hot)
                thumbTintList = android.content.res.ColorStateList.valueOf(Theme.hot)
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = lo + (hi - lo) * p / steps
                    val t = fmtN(v, int)
                    val_.text = t
                    setV(k, t)
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            row.addView(bar, LinearLayout.LayoutParams(0, dp(34), 1f))
            row.addView(val_, LinearLayout.LayoutParams(dp(54), dp(28)))
            cur.addView(row)
        }

        fun colorPicker(title: String?, k: String, def: String, full: Boolean) {
            if (title != null) cur.addView(label(title))
            val cp = ColorPickerView(activity, parseHex(st.v[k] ?: def), full) { col -> setV(k, hex(col)) }
            cur.addView(cp)
        }

        fun pad(range: Int, kx: String, ky: String) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val px = PadView(activity, range) { x, y -> st.v[kx] = x.toString(); st.v[ky] = y.toString(); commit() }
            px.px = st.v[kx]?.toFloatOrNull()?.toInt() ?: 0
            px.py = st.v[ky]?.toFloatOrNull()?.toInt() ?: 0
            row.addView(px, LinearLayout.LayoutParams(dp(196), dp(196)))
            val side = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, 0, 0) }
            fun field(name: String, k: String, other: () -> Unit) {
                side.addView(label(name))
                val et = EditText(activity).apply {
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                    setSingleLine(true)
                    setText(st.v[k] ?: "0")
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setSelectAllOnFocus(true)
                    background = Theme.inset(dp(8).toFloat(), dp(1).toFloat() * 1.5f)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            val v = s?.toString()?.toIntOrNull() ?: return
                            setV(k, v.toString())
                            px.px = st.v[kx]?.toFloatOrNull()?.toInt() ?: 0
                            px.py = st.v[ky]?.toFloatOrNull()?.toInt() ?: 0
                            px.invalidate()
                        }
                    })
                }
                tidyField(et)
                side.addView(et, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)))
            }
            field("X", kx) { }
            field("Y", ky) { }
            row.addView(side, LinearLayout.LayoutParams(0, dp(196), 1f))
            cur.addView(row)
        }

        /** One button that sits inside a joined bar: no box of its own. */
        fun segBtn(t: String, color: Int, click: () -> Unit) = Button(activity).apply {
            text = t
            setAllCaps(false)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(color)
            tidyBtn(this, 13f)
            background = null
            setOnClickListener { click() }
        }

        /** Joins controls into one flat bar split by hairlines, with a thin shadow. */
        fun joined(vararg parts: Pair<View, Float>): LinearLayout {
            val bar = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Theme.bar(dp(9).toFloat(), dp(1).toFloat(), dp(3).toFloat())
                setPadding(dp(1), dp(1), dp(1), dp(1))
            }
            for ((i, part) in parts.withIndex()) {
                if (i > 0) bar.addView(View(activity).apply { setBackgroundColor(Color.parseColor("#3a2a34")) }, LinearLayout.LayoutParams(dp(1), dp(18)))
                bar.addView(part.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, part.second))
            }
            return bar
        }

        /** An angle: a small dial, a slider and the value. 0° points up, clockwise, as the dial draws it. */
        fun angle(title: String, k: String, def: Int) {
            cur = card(null)
            cur.addView(label(title))
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val d = DialView(activity) { a -> setV(k, (((a % 360) + 360) % 360).toString()) }
            d.angle = st.v[k]?.toFloatOrNull()?.toInt() ?: def
            val txt = valueBox("${d.angle}°")
            val bar = SeekBar(activity).apply {
                max = 359
                progress = d.angle
                progressTintList = android.content.res.ColorStateList.valueOf(Theme.hot)
                thumbTintList = android.content.res.ColorStateList.valueOf(Theme.hot)
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    d.angle = p
                    txt.text = "${p}°"
                    setV(k, p.toString())
                }

                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
            d.setOnTouchListener { _, ev -> val r = d.onTouchEvent(ev); txt.text = "${d.angle}°"; bar.progress = d.angle; r }
            row.addView(d, LinearLayout.LayoutParams(dp(56), dp(56)))
            row.addView(bar, LinearLayout.LayoutParams(0, dp(34), 1f))
            row.addView(txt, LinearLayout.LayoutParams(dp(54), dp(28)))
            cur.addView(row)
        }

        /** A button that imports a file from the phone into the card and then uses it. */
        fun importRow(text: String, kind: String, use: (String) -> Unit) {
            val imp = importFile ?: return
            val b = Button(activity).apply {
                this.text = text
                setAllCaps(false)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(pink)
                tidyBtn(this, 13f)
                background = Theme.choice(false, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                setOnClickListener { imp(kind) { path -> if (path != null) use(path) } }
            }
            host.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { bottomMargin = dp(8) })
        }

        fun tiles(items: List<Pair<String, Map<String, String>?>>, selected: (Int) -> Boolean, pick: (Int) -> Unit) {
            val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val views = ArrayList<ImageView>()
            val cells = ArrayList<LinearLayout>()
            val names = ArrayList<TextView>()
            fun paintNames() { for (n in names.indices) { val on = selected(n); names[n].setTextColor(if (on) Theme.onPink else soft); names[n].typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; cells[n].background = if (on) Theme.on(cut = dp(10).toFloat(), shadow = dp(5).toFloat()) else Theme.card(dp(10).toFloat(), dp(4).toFloat(), 0f) } }
            var i = 0
            while (i < items.size) {
                val r = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (j in i until min(i + 3, items.size)) {
                    val iv = ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
                    iv.setBackgroundColor(Color.parseColor("#8a8a90"))
                    iv.setPadding(dp(3), dp(2), dp(3), dp(2))
                    iv.contentDescription = items[j].first
                    iv.setOnClickListener {
                        pick(j)
                        paintNames()
                    }
                    val nameTv = TextView(activity).apply {
                        text = items[j].first
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        gravity = Gravity.CENTER
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        includeFontPadding = false
                    }
                    views.add(iv)
                    names.add(nameTv)
                    val cell = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
                    cells.add(cell)
                    cell.setOnClickListener { iv.performClick() }
                    cell.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
                    cell.addView(nameTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
                    r.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
                for (f in 0 until i + 3 - min(i + 3, items.size)) r.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                grid.addView(r)
                i += 3
            }
            paintNames()
            host.addView(grid)
            if (previewer == null) {
                for ((n, v) in views.withIndex()) {
                    val t = TextView(activity)
                    v.contentDescription = items[n].first
                }
                body.addView(label("(preview not available)"))
            } else {
                val maps = items.map { it.second }
                Thread {
                    val bms = try { previewer.invoke(maps) } catch (e: Throwable) { emptyList() }
                    activity.runOnUiThread { for ((n, b) in bms.withIndex()) if (n < views.size) views[n].setImageBitmap(b) }
                }.start()
            }
        }

        fun withFill(extra: Map<String, String>): Map<String, String> {
            val m = LinkedHashMap<String, String>()
            st.v["fill"]?.let { m["fill"] = it }
            m.putAll(extra)
            return m
        }

        fun card(title: String?): LinearLayout {
            val c = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(12))
                if (host === body) background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat()) else setPadding(0, dp(6), 0, dp(4))
            }
            if (title != null) c.addView(TextView(activity).apply {
                text = title.uppercase()
                setTextColor(Color.parseColor("#b98aa5"))
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                letterSpacing = 0.05f
                setPadding(0, 0, 0, dp(6))
            })
            host.addView(c, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(if (host === body) 10 else 4) })
            return c
        }

        fun header(name: String, k: String, note: String? = null) {
            if (note != null) card(null).addView(TextView(activity).apply { text = note; setTextColor(Theme.muted); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) })
        }

        fun gradientUi(key: String, angleKey: String?) {
            val stops = ArrayList<GStop>()
            for (part in (st.v[key] ?: "").split(',')) {
                val p = part.split('|')
                if (p.size == 2) stops.add(GStop(p[0].trim().toFloatOrNull()?.coerceIn(0f, 1f) ?: continue, parseHex(p[1].trim())))
            }
            if (stops.size < 2) {
                stops.clear()
                stops.add(GStop(0f, parseHex(st.v["fill"] ?: "#000000")))
                stops.add(GStop(1f, Color.WHITE))
            }
            fun ser() = stops.sortedBy { it.pos }.joinToString(",") { String.format(java.util.Locale.US, "%.3f", it.pos) + "|" + hex(it.color) }
            fun save() { st.v[key] = ser(); commit() }
            if (st.v[key] == null) { st.v[key] = ser(); commit() }
            val stopAt = EditText(activity)
            val info = TextView(activity).apply { setTextColor(Color.parseColor("#b98aa5")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f); setSingleLine(true) }
            lateinit var picker: ColorPickerView
            lateinit var bar: GradientBarView
            lateinit var addBtn: Button
            fun refreshInfo() {
                val sorted = stops.sortedBy { it.pos }
                info.text = "· ${sorted.indexOf(bar.selected) + 1} of ${stops.size}"
                addBtn.text = "Add Point (${stops.size}/20)"
            }
            fun select(g: GStop) {
                bar.selected = g
                stopAt.setText(Math.round(g.pos * 100f).toString())
                picker.setColor(g.color)
                bar.invalidate()
                refreshInfo()
            }
            fun smallBtn(t: String, bg: String, click: () -> Unit) = Button(activity).apply {
                text = t
                setAllCaps(false)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(bg))
                tidyBtn(this, 13f)
                background = Theme.choice(false, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                setOnClickListener { click() }
            }
            fun sq(t: String, click: () -> Unit) = smallBtn(t, "#ff1493", click).apply { setTextColor(pink) }

            // Card 1: switch, bar, stop stepper, add / remove
            val c1 = card(null)
            val sw = android.widget.Switch(activity).apply {
                text = "Has Gradient?"
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                isChecked = st.v["grad"] == "1"
                val checked = intArrayOf(android.R.attr.state_checked)
                thumbTintList = android.content.res.ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(Color.WHITE, Color.parseColor("#c98aae")))
                trackTintList = android.content.res.ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(Color.parseColor("#ff1493"), Color.parseColor("#4a1a35")))
                setOnCheckedChangeListener { _, on -> setV("grad", if (on) "1" else "0"); rebuildChips() }
            }
            bar = GradientBarView(activity, stops, { g -> select(g) }) {
                stopAt.setText(Math.round(bar.selected.pos * 100f).toString())
                save()
                refreshInfo()
            }
            c1.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(60)))
            val prevBtn = segBtn("◀", pink) {
                val sorted = stops.sortedBy { it.pos }
                val i = sorted.indexOf(bar.selected)
                select(sorted[(i - 1 + sorted.size) % sorted.size])
            }
            val mid = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            mid.addView(label("Stop at").apply { setPadding(0, 0, dp(6), 0) })
            stopAt.apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                setText(Math.round(bar.selected.pos * 100f).toString())
                setTextColor(pink)
                typeface = Typeface.DEFAULT_BOLD
                tidyField(this)
                background = null
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        val v = s?.toString()?.toFloatOrNull() ?: return
                        val np = (v / 100f).coerceIn(0f, 1f)
                        if (Math.abs(np - bar.selected.pos) > 0.0005f) {
                            bar.selected.pos = np
                            bar.invalidate()
                            save()
                            refreshInfo()
                        }
                    }
                })
            }
            mid.addView(stopAt, LinearLayout.LayoutParams(dp(44), dp(30)))
            mid.addView(TextView(activity).apply { text = "%"; setTextColor(pink); typeface = Typeface.DEFAULT_BOLD; setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) })
            mid.addView(info.apply { setPadding(dp(6), 0, 0, 0) })
            val nextBtn = segBtn("▶", pink) {
                val sorted = stops.sortedBy { it.pos }
                val i = sorted.indexOf(bar.selected)
                select(sorted[(i + 1) % sorted.size])
            }
            val row = joined(prevBtn to 1f, mid to 5f, nextBtn to 1f)
            c1.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply { topMargin = dp(6) })
            addBtn = segBtn("Add Point", pink) {
                if (stops.size < 20) {
                    val sorted = stops.sortedBy { it.pos }
                    var bi = 0
                    var gap = -1f
                    for (i in 0 until sorted.size - 1) if (sorted[i + 1].pos - sorted[i].pos > gap) { gap = sorted[i + 1].pos - sorted[i].pos; bi = i }
                    val a = sorted[bi]
                    val b = sorted[bi + 1]
                    val ns = GStop((a.pos + b.pos) / 2f, Color.rgb(
                        (Color.red(a.color) + Color.red(b.color)) / 2, (Color.green(a.color) + Color.green(b.color)) / 2, (Color.blue(a.color) + Color.blue(b.color)) / 2,
                    ))
                    stops.add(ns)
                    select(ns)
                    save()
                }
            }
            val removeBtn = segBtn("Remove", Color.parseColor("#ff4d6d")) {
                if (stops.size > 2) {
                    val sorted = stops.sortedBy { it.pos }
                    val i = sorted.indexOf(bar.selected)
                    stops.remove(bar.selected)
                    val rest = stops.sortedBy { it.pos }
                    select(rest[(i - 1).coerceIn(0, rest.size - 1)])
                    save()
                }
            }
            val btnRow = joined(addBtn to 1f, removeBtn to 1f)
            c1.addView(btnRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)).apply { topMargin = dp(10) })

            // Card 2: direction
            if (angleKey != null) angle("Direction", angleKey, 0)

            // Card 3: colour of the selected stop
            val c3 = card("Stop colour")
            picker = ColorPickerView(activity, bar.selected.color, true, true) { col -> bar.selected.color = col; bar.invalidate(); save() }
            c3.addView(picker)
            refreshInfo()
        }

        /**
         * The copies of an effect that can be added several times, like Photoshop's "+" on Stroke and Drop Shadow:
         * pick one to edit, add a copy (of the one shown), move it up or down (the first is drawn on top), remove it.
         * Returns the key suffix of the copy being edited.
         */
        fun copyBar(countKey: String, keys: List<String>): String {
            var n = (st.v[countKey]?.toIntOrNull() ?: 1).coerceIn(1, NameFx.MAX_COPIES)
            var sel = (copySel[countKey] ?: 0).coerceIn(0, n - 1)
            fun sfx(i: Int) = if (i == 0) "" else (i + 1).toString()
            fun add() {
                if (n >= NameFx.MAX_COPIES) return
                for (k in keys) st.v[k + sfx(sel)]?.let { st.v[k + sfx(n)] = it }
                st.v[countKey] = (n + 1).toString()
                sel = n
                n += 1
                commit()
            }
            // The effect list's "+" asks for a copy before the page is drawn.
            if (addCopyFor == section) { addCopyFor = ""; add() }
            copySel[countKey] = sel
            fun move(a: Int, b: Int) {
                for (k in keys) {
                    val va = st.v[k + sfx(a)]
                    val vb = st.v[k + sfx(b)]
                    if (vb == null) st.v.remove(k + sfx(a)) else st.v[k + sfx(a)] = vb
                    if (va == null) st.v.remove(k + sfx(b)) else st.v[k + sfx(b)] = va
                }
            }
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(label("COPY").apply { setPadding(0, 0, dp(8), 0) })
            fun btn(t: String, on: Boolean, desc: String, click: () -> Unit) {
                row.addView(TextView(activity).apply {
                    text = t
                    contentDescription = desc
                    gravity = Gravity.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(if (on) Color.WHITE else pink)
                    setBackgroundColor(if (on) Theme.crimson else Theme.plane3)
                    setOnClickListener { click() }
                }, LinearLayout.LayoutParams(dp(30), dp(36)).apply { rightMargin = dp(3) })
            }
            for (i in 0 until n) btn("${i + 1}", i == sel, "Copy ${i + 1}") { copySel[countKey] = i; rebuildFwd() }
            if (n < NameFx.MAX_COPIES) btn("+", false, "Add a copy") { add(); copySel[countKey] = sel; rebuildFwd() }
            row.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            if (n > 1) {
                btn("↑", false, "Move copy up") { if (sel > 0) { move(sel, sel - 1); copySel[countKey] = sel - 1; commit(); rebuildFwd() } }
                btn("↓", false, "Move copy down") { if (sel < n - 1) { move(sel, sel + 1); copySel[countKey] = sel + 1; commit(); rebuildFwd() } }
                btn("✕", false, "Remove copy") {
                    for (i in sel until n - 1) move(i, i + 1)
                    for (k in keys) st.v.remove(k + sfx(n - 1))
                    st.v[countKey] = (n - 1).toString()
                    copySel[countKey] = minOf(sel, n - 2)
                    commit()
                    rebuildFwd()
                }
            }
            host.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
            if (n > 1) host.addView(label("The first copy is drawn on top."))
            return sfx(sel)
        }

        /** A drop-down: the value of [k] out of [opts] (value to label). */
        fun listRow(title: String, k: String, opts: List<Pair<String, String>>, def: String) {
            val now = st.v[k] ?: def
            val name = opts.firstOrNull { it.first == now }?.second ?: now
            cur = card(null)
            cur.addView(label(title))
            val field = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(10), 0)
                background = GradientDrawable().apply { setColor(Theme.nav); setStroke(dp(1), Color.parseColor("#3a2a34")) }
                contentDescription = title
                setOnClickListener {
                    ThemedBuilder(activity).setTitle(title)
                        .setSingleChoiceItems(opts.map { it.second }.toTypedArray(), opts.indexOfFirst { it.first == now }) { d, i ->
                            setV(k, opts[i].first)
                            d.dismiss()
                            rebuildFwd()
                        }.setNegativeButton("Cancel", null).show()
                }
            }
            field.addView(TextView(activity).apply { text = name; setTextColor(Theme.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setSingleLine(true) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            field.addView(TextView(activity).apply { text = "▾"; setTextColor(pink) })
            cur.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
        }

        /** A drop-down whose options are given as label to value. */
        fun choice(title: String, k: String, opts: List<Pair<String, String>>, def: String) =
            listRow(title, k, opts.map { it.second to it.first }, def)

        fun tickBox(on: Boolean) = TextView(activity).apply {
            text = if (on) "✓" else ""
            gravity = Gravity.CENTER
            includeFontPadding = false
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Theme.onPink)
            background = GradientDrawable().apply { setColor(if (on) pink else Color.TRANSPARENT); setStroke(dp(1), pink) }
        }

        /** An on / off setting stored as "1" / "0". */
        fun check(title: String, k: String, def: String) {
            val on = (st.v[k] ?: def) == "1"
            cur = card(null)
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { setV(k, if (on) "0" else "1"); rebuildFwd() }
            }
            row.addView(tickBox(on), LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(10) })
            row.addView(TextView(activity).apply { text = title; setTextColor(Theme.text); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f) })
            cur.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)))
        }

        /** A group heading on a settings page (Structure, Quality…). */
        fun group(t: String) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(activity).apply { text = t.uppercase(); setTextColor(Theme.label); typeface = Typeface.DEFAULT_BOLD; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f); letterSpacing = 0.25f })
            row.addView(View(activity).apply { setBackgroundColor(Color.parseColor("#3a2a34")) }, LinearLayout.LayoutParams(0, dp(1), 1f).apply { leftMargin = dp(8) })
            host.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10); bottomMargin = dp(2) })
        }

        fun blendRow(k: String, def: String = "normal", title: String = "Blend mode") =
            listRow(title, k, Blend.entries.map { it.id to it.label }, def)

        fun contourRow(k: String, title: String = "Contour") = listRow(title, k, Contour.names, "linear")

        fun number(title: String, k: String, lo: Float, hi: Float, def: Float, int: Boolean = true) {
            cur = card(null)
            slider(title, k, lo, hi, def, int)
        }

        /** A shadow's place: the X / Y pad, or Photoshop's Angle and Distance. */
        fun position(prefix: String, sf: String, range: Int) {
            val polar = st.v["${prefix}ang$sf"] != null || st.v["${prefix}dist$sf"] != null
            cur = card("Position by")
            cur.addView(joined(
                segBtn(if (!polar) "● X / Y" else "X / Y", if (!polar) hot else pink) {
                    st.v.remove("${prefix}ang$sf"); st.v.remove("${prefix}dist$sf"); commit(); rebuildFwd()
                } to 1f,
                segBtn(if (polar) "● Angle / Distance" else "Angle / Distance", if (polar) hot else pink) {
                    if (!polar) { setV("${prefix}ang$sf", "120"); setV("${prefix}dist$sf", "5") }
                    rebuildFwd()
                } to 1f,
            ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))
            if (polar) {
                angle("Angle", "${prefix}ang$sf", 120)
                number("Distance", "${prefix}dist$sf", 0f, 60f, 5f, false)
            } else {
                cur = card("Position"); pad(range, "${prefix}x$sf", "${prefix}y$sf")
            }
        }

        /** Plain colour or a gradient, for strokes and glows; true when it is a gradient. */
        fun gradientChoice(k: String): Boolean {
            val grad = st.v[k] != null
            cur = card("Filled with")
            cur.addView(joined(
                segBtn(if (!grad) "● Colour" else "Colour", if (!grad) hot else pink) { st.v.remove(k); commit(); rebuildFwd() } to 1f,
                segBtn(if (grad) "● Gradient" else "Gradient", if (grad) hot else pink) {
                    if (!grad) {
                        st.v[k] = "0.000|${st.v["fill"] ?: "#000000"},1.000|#ffffff"
                        commit()
                    }
                    rebuildFwd()
                } to 1f,
            ), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))
            return grad
        }

        fun patternNames(): List<Pair<String, String>> {
            val named = layout.datas["namepatterns"]?.items?.map { it.first to it.first } ?: emptyList()
            val files = state.files.keys.filter { it.startsWith(PATTERN_DIR, true) }.sorted()
                .map { it to it.substringAfterLast('/').substringBeforeLast('.') + " (imported)" }
            return listOf("" to "None") + named + files
        }

        val gradientStyles = listOf("linear" to "Linear", "radial" to "Radial", "angle" to "Angle", "reflected" to "Reflected", "diamond" to "Diamond")
        val offOn = listOf("Off" to "0", "On" to "1")

        fun sectionBody() {
            when (section) {
                "Color" -> { group("Fill"); cur = card(null); colorPicker(null, "fill", "#000000", true) }
                "Shadow" -> {
                    val sf = copyBar("shcount", listOf("shx", "shy", "shblur", "shcolor", "shspread", "shopacity", "shblend", "shang", "shdist", "shcontour", "shnoise"))
                    group("Structure")
                    blendRow("shblend$sf")
                    cur = card(null); colorPicker("Colour", "shcolor$sf", "#000000", false)
                    number("Opacity %", "shopacity$sf", 0f, 100f, 100f)
                    position("sh", sf, 15)
                    number("Spread", "shspread$sf", 0f, 20f, 0f, false)
                    number("Size (blur)", "shblur$sf", 0f, 40f, 0f, false)
                    group("Quality")
                    contourRow("shcontour$sf")
                    number("Noise %", "shnoise$sf", 0f, 100f, 0f)
                }
                "Inner Shadow" -> {
                    val sf = copyBar("iscount", listOf("isx", "isy", "isblur", "iscolor", "isopacity", "isblend", "isang", "isdist", "ischoke", "iscontour", "isnoise"))
                    group("Structure")
                    blendRow("isblend$sf")
                    cur = card(null); colorPicker("Colour", "iscolor$sf", "#000000", false)
                    number("Opacity %", "isopacity$sf", 0f, 100f, 75f)
                    position("is", sf, 10)
                    number("Choke %", "ischoke$sf", 0f, 100f, 0f)
                    number("Size (blur)", "isblur$sf", 0f, 40f, 4f, false)
                    group("Quality")
                    contourRow("iscontour$sf")
                    number("Noise %", "isnoise$sf", 0f, 100f, 0f)
                }
                "Inner Glow" -> {
                    group("Structure")
                    blendRow("igblend")
                    number("Opacity %", "igopacity", 0f, 100f, 75f)
                    number("Noise %", "ignoise", 0f, 100f, 0f)
                    val grad = gradientChoice("igstops")
                    if (grad) gradientUi("igstops", null) else { cur = card(null); colorPicker("Colour", "igcolor", "#ffffff", false) }
                    group("Elements")
                    choice("Technique", "igtech", listOf("Softer" to "softer", "Precise" to "precise"), "softer")
                    choice("Source", "igsource", listOf("Edge" to "edge", "Centre" to "center"), "edge")
                    number("Choke %", "igchoke", 0f, 100f, 0f)
                    number("Size", "igblur", 0f, 60f, 6f, false)
                    group("Quality")
                    contourRow("igcontour")
                    number("Range %", "igrange", 1f, 100f, 100f)
                    if (grad) number("Jitter %", "igjitter", 0f, 100f, 0f)
                }
                "Outline" -> {
                    val sf = copyBar("olcount", listOf("olw", "olx", "oly", "olcolor", "olpos", "olopacity", "olblend", "olgstops", "olgstyle", "olgangle", "olgscale", "olgrev", "olpattern", "olpscale"))
                    group("Structure")
                    number("Thickness", "olw$sf", 0f, 60f, 0f, false)
                    choice("Position", "olpos$sf", listOf("Outside" to "out", "Inside" to "in", "Centre" to "center"), "out")
                    blendRow("olblend$sf")
                    number("Opacity %", "olopacity$sf", 0f, 100f, 100f)
                    cur = card(null); cur.addView(label("Offset")); pad(10, "olx$sf", "oly$sf")
                    group("Fill type")
                    if (gradientChoice("olgstops$sf")) {
                        gradientUi("olgstops$sf", "olgangle$sf")
                        listRow("Gradient style", "olgstyle$sf", gradientStyles, "linear")
                        number("Gradient scale %", "olgscale$sf", 10f, 200f, 100f)
                        check("Reverse", "olgrev$sf", "0")
                    } else {
                        cur = card(null); colorPicker("Colour", "olcolor$sf", "#000000", false)
                    }
                    listRow("Pattern fill", "olpattern$sf", patternNames(), "")
                    if (!st.v["olpattern$sf"].isNullOrEmpty()) number("Pattern scale %", "olpscale$sf", 10f, 400f, 100f)
                }
                "Gradient" -> {
                    val sf = copyBar("gcount", listOf("gstops", "gstyle", "gangle", "gblend", "gopacity", "grev", "gscale", "galign", "gdither", "gox", "goy"))
                    group("Gradient")
                    blendRow("gblend$sf")
                    check("Dither", "gdither$sf", "0")
                    number("Opacity %", "gopacity$sf", 0f, 100f, 100f)
                    gradientUi("gstops$sf", "gangle$sf")
                    check("Reverse", "grev$sf", "0")
                    listRow("Style", "gstyle$sf", gradientStyles, "linear")
                    check("Align with letters", "galign$sf", "1")
                    number("Scale %", "gscale$sf", 10f, 200f, 100f)
                    number("Offset X", "gox$sf", -300f, 300f, 0f)
                    number("Offset Y", "goy$sf", -300f, 300f, 0f)
                }
                "Colour Overlay" -> {
                    val sf = copyBar("cocount", listOf("cocolor", "coopacity", "coblend"))
                    group("Colour")
                    blendRow("coblend$sf")
                    cur = card(null); colorPicker("Colour", "cocolor$sf", "#ff0000", false)
                    number("Opacity %", "coopacity$sf", 0f, 100f, 100f)
                }
                "Satin" -> {
                    group("Structure")
                    blendRow("satblend")
                    cur = card(null); colorPicker("Colour", "satcolor", "#000000", false)
                    number("Opacity %", "satopacity", 0f, 100f, 50f)
                    angle("Angle", "satangle", 19)
                    number("Distance", "satdist", 0f, 50f, 11f, false)
                    number("Size", "satsize", 0f, 50f, 14f, false)
                    contourRow("satcontour")
                    check("Invert", "satinvert", "0")
                }
                "Bevel & Emboss" -> {
                    group("Structure")
                    listRow("Style", "bvstyle", listOf("inner" to "Inner Bevel", "outer" to "Outer Bevel", "emboss" to "Emboss", "pillow" to "Pillow Emboss", "stroke" to "Stroke Emboss"), "inner")
                    if (st.v["bvstyle"] == "stroke" && st.v["outline"] != "1") {
                        cur = card(null); cur.addView(label("Stroke Emboss needs a Stroke."))
                    }
                    listRow("Technique", "bvtech", listOf("smooth" to "Smooth", "hard" to "Chisel Hard", "soft" to "Chisel Soft"), "smooth")
                    number("Depth %", "bvdepth", 1f, 500f, 100f)
                    choice("Direction", "bvdir", listOf("Up" to "up", "Down" to "down"), "up")
                    number("Size", "bvsize", 0f, 40f, 5f, false)
                    number("Soften", "bvsoft", 0f, 16f, 0f, false)
                    group("Shading")
                    angle("Light angle", "bvang", 120)
                    number("Altitude", "bvalt", 0f, 90f, 30f)
                    contourRow("bvgloss", "Gloss contour")
                    blendRow("bvhiblend", "screen", "Highlight mode")
                    cur = card(null); colorPicker("Highlight colour", "bvhicolor", "#ffffff", false)
                    number("Highlight opacity %", "bvhiopacity", 0f, 100f, 75f)
                    blendRow("bvshblend", "multiply", "Shadow mode")
                    cur = card(null); colorPicker("Shadow colour", "bvshcolor", "#000000", false)
                    number("Shadow opacity %", "bvshopacity", 0f, 100f, 75f)
                }
                "Contour" -> {
                    group("Elements")
                    contourRow("bvcontour")
                    number("Range %", "bvrange", 1f, 100f, 50f)
                    if (st.v["bevel"] != "1") host.addView(label("Shows once Bevel & Emboss is on."))
                }
                "Texture" -> {
                    group("Elements")
                    listRow("Pattern", "bvtexture", patternNames(), "")
                    if (!st.v["bvtexture"].isNullOrEmpty()) {
                        number("Scale %", "bvtexscale", 10f, 400f, 100f)
                        number("Depth %", "bvtexdepth", -500f, 500f, 100f)
                        check("Invert", "bvtexinvert", "0")
                    }
                    if (st.v["bevel"] != "1") host.addView(label("Shows once Bevel & Emboss is on."))
                }
                "Pattern" -> {
                    group("Pattern")
                    // The layout's namepatterns (stored by label), then pictures imported into the card (by path).
                    val named = layout.datas["namepatterns"]?.items ?: emptyList<Pair<String, String>>()
                    val values = ArrayList<String>()
                    val list = ArrayList<Pair<String, Map<String, String>?>>()
                    list.add("None" to withFill(emptyMap())); values.add("")
                    for (it in named) { list.add(it.first to withFill(mapOf("pattern" to it.first))); values.add(it.first) }
                    for (f in state.files.keys.filter { it.startsWith(PATTERN_DIR, true) }.sorted()) {
                        list.add(f.substringAfterLast('/').substringBeforeLast('.') + " (imported)" to withFill(mapOf("pattern" to f)))
                        values.add(f)
                    }
                    importRow("Import pattern…", "pattern") { setV("pattern", it); rebuildFwd() }
                    tiles(list, { n -> (st.v["pattern"] ?: "") == values[n] }) { n -> setV("pattern", values[n]); rebuildFwd() }
                    if (!st.v["pattern"].isNullOrEmpty()) {
                        // Photoshop's Pattern Overlay placement. Drag on the preview above to move the pattern.
                        blendRow("pblend")
                        number("Opacity %", "popacity", 0f, 100f, 100f)
                        choice("Fit", "pfit", listOf("Stretch" to "stretch", "Tile" to "tile"), "stretch")
                        cur = card(null); slider("Scale %", "pscale", 10f, 400f, 100f, true)
                        angle("Angle", "pangle", 0)
                        cur = card(null); slider("Offset X", "pox", -300f, 300f, 0f)
                        cur = card(null); slider("Offset Y", "poy", -300f, 300f, 0f)
                        host.addView(Button(activity).apply {
                            text = "Snap to Origin"
                            setAllCaps(false)
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(pink)
                            tidyBtn(this, 13f)
                            background = Theme.choice(false, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                            setOnClickListener { st.v.remove("pox"); st.v.remove("poy"); commit(); rebuildFwd() }
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(4); bottomMargin = dp(8) })
                        host.addView(label("Drag on the preview to move the pattern."))
                    }
                }
                "Font" -> {
                    // namefonts (stored by label, as before), then every other font file in the layout and the card.
                    val named = layout.datas["namefonts"]?.items ?: emptyList<Pair<String, String>>()
                    val all = TextLayers.fontItems(layout, state.files.keys.filter { it.endsWith(".ttf", true) || it.endsWith(".otf", true) } + FontCatalog.layoutFonts)
                    val values = ArrayList<String>()
                    val list = ArrayList<Pair<String, Map<String, String>?>>()
                    list.add("Auto" to withFill(emptyMap())); values.add("")
                    for ((i, it) in all.withIndex()) {
                        val v = if (i < named.size) it.first else it.second
                        list.add(it.first to withFill(mapOf("font" to v))); values.add(v)
                    }
                    importRow("Import font…", "font") { setV("font", it); rebuildFwd() }
                    tiles(list, { n -> (st.v["font"] ?: "") == values[n] }) { n -> setV("font", values[n]) }
                }
                "Glow" -> {
                    group("Structure")
                    blendRow("glblend")
                    number("Opacity %", "glopacity", 0f, 100f, 100f)
                    number("Noise %", "glnoise", 0f, 100f, 0f)
                    val grad = gradientChoice("glstops")
                    if (grad) gradientUi("glstops", null) else { cur = card(null); colorPicker("Colour", "glcolor", "#ffffff", false) }
                    group("Elements")
                    choice("Technique", "gltech", listOf("Softer" to "softer", "Precise" to "precise"), "softer")
                    number("Spread", "glspread", 0f, 20f, 0f, false)
                    number("Size", "glblur", 0f, 60f, 8f, false)
                    group("Quality")
                    contourRow("glcontour")
                    number("Range %", "glrange", 1f, 100f, 100f)
                    if (grad) number("Jitter %", "gljitter", 0f, 100f, 0f)
                }
                "Emboss" -> {
                    header("Use Emboss?", "emboss", "Emboss overrides some text features. Change the colour in Blending: Color.")
                    group("Structure")
                    cur = card(null); slider("Thickness", "ethick", 0f, 10f, 0f)
                    cur = card(null); slider("Pitch", "epitch", 0f, 90f, 90f, true)
                    angle("Yaw", "eyaw", 90)
                }
            }
            cur = body
        }

        lateinit var rebuild: () -> Unit
        val strip = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = GradientDrawable().apply { setColor(Color.parseColor("#8a8a90")); setStroke(dp(2), Color.parseColor("#3a1a2c")); cornerRadius = dp(12).toFloat() }
        }
        // In the Pattern section, dragging on the preview moves the pattern (Photoshop: drag on the canvas).
        run {
            var lx = 0f
            var ly = 0f
            var dragging = false
            var lastDrag = 0L
            strip.setOnTouchListener { v, ev ->
                if (st.mode != "custom" || section != "Pattern" || st.v["pattern"].isNullOrEmpty()) return@setOnTouchListener false
                val d = strip.drawable ?: return@setOnTouchListener false
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { lx = ev.x; ly = ev.y; dragging = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    android.view.MotionEvent.ACTION_MOVE -> if (dragging) {
                        // view px -> preview px -> card px -> style px
                        val fit = minOf(strip.width.toFloat() / d.intrinsicWidth, strip.height.toFloat() / d.intrinsicHeight).coerceAtLeast(0.01f)
                        val perStyle = fit * Renderer.lastPreviewScale.coerceAtLeast(0.01f) * layout.width / 813f
                        fun bump(k: String, dv: Float) { st.v[k] = String.format(java.util.Locale.US, "%.1f", (st.v[k]?.toFloatOrNull() ?: 0f) + dv) }
                        bump("pox", (ev.x - lx) / perStyle)
                        bump("poy", (ev.y - ly) / perStyle)
                        lx = ev.x; ly = ev.y
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastDrag > 60) { lastDrag = now; refreshPreview() }
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> if (dragging) {
                        dragging = false
                        commit()
                        rebuildFwd()
                    }
                }
                true
            }
        }
        val tabRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val tabScroll = android.widget.HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false; addView(tabRow) }
        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Theme.bar(dp(11).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val modeBtns = LinkedHashMap<String, TextView>()
        fun paintMode() {
            val r = dp(10).toFloat()
            val ms = modeBtns.keys.toList()
            for ((m, tv) in modeBtns) {
                val on = st.mode == m
                tv.setTextColor(if (on) Theme.onPink else soft)
                tv.text = tv.text.toString().uppercase()
                tv.letterSpacing = 0.08f
                val first = m == ms.first()
                val last = m == ms.last()
                tv.background = Theme.segment(on, dp(8).toFloat())
            }
        }
        refreshPreview = {
            val m: Map<String, String>? = when (st.mode) {
                "custom" -> st.v
                "predefined" -> presetValues(st.preset)
                else -> null
            }
            val pv = previewer
            if (pv != null) Thread {
                val b = try { pv.invoke(listOf(m)).firstOrNull() } catch (e: Throwable) { null }
                if (b != null) activity.runOnUiThread { strip.setImageBitmap(b) }
            }.start()
        }
        for ((lab, mode) in listOf("Auto" to "auto", "Preset" to "predefined", "Custom" to "custom")) {
            val tv = TextView(activity).apply {
                text = lab
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(8), 0, dp(8))
            }
            modeBtns[mode] = tv
            tv.setOnClickListener {
                if (st.mode != mode) {
                    val old = st
                    st = NameStyle(mode)
                    if (mode == "custom") st.v = LinkedHashMap(if (old.mode == "predefined") presetValues(old.preset) else old.v)
                    if (mode == "predefined") st.preset = layout.datas["namepresets"]?.items?.firstOrNull()?.first ?: ""
                    commit()
                    rebuild()
                }
            }
            modeRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val saveBtn = Button(activity).apply {
                        text = "Save preset"
                        tidyBtn(this, 14f)
                        setAllCaps(false)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(pink)
                        text = "SAVE PRESET"
                        letterSpacing = 0.08f
                        background = Theme.field(dp(10).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                        setOnClickListener {
                            val input = EditText(activity).apply { setSingleLine(true); setTextColor(Color.WHITE); hint = "Preset name" }
                            ThemedBuilder(activity)
                                .setTitle("Save preset")
                                .setView(input)
                                .setPositiveButton("Save") { _, _ ->
                                    val n = input.text.toString().trim().replace('\t', ' ').replace('\n', ' ')
                                    if (n.isNotEmpty()) {
                                        val m = userPresets()
                                        m[n] = st.serialize().substringAfter('|')
                                        saveUserPresets(m)
                                        onChanged()
                                        rebuild()
                                    }
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        }
                    }
        var chipFlow: FlowLayout? = null
        val rowUpd = LinkedHashMap<String, () -> Unit>()
        fun copiesNote(countKey: String): String {
            val n = st.v[countKey]?.toIntOrNull() ?: 1
            return if (n > 1) " · ×$n" else ""
        }
        fun used(s: String) = when (s) {
            "Shadow" -> st.v["shadow"] == "1"
            "Inner Shadow" -> st.v["ishadow"] == "1"
            "Inner Glow" -> st.v["iglow"] == "1"
            "Glow" -> st.v["glow"] == "1"
            "Outline" -> st.v["outline"] == "1"
            "Gradient" -> st.v["grad"] == "1"
            "Satin" -> st.v["satin"] == "1"
            "Colour Overlay" -> st.v["coverlay"] == "1"
            "Pattern" -> !st.v["pattern"].isNullOrEmpty()
            "Font" -> !st.v["font"].isNullOrEmpty()
            "Emboss" -> st.v["emboss"] == "1"
            "Bevel & Emboss" -> st.v["bevel"] == "1"
            "Contour" -> Contour.isSet(st.v["bvcontour"])
            "Texture" -> !st.v["bvtexture"].isNullOrEmpty()
            else -> false
        }
        rebuildChipsRef = {
            for (u in rowUpd.values) u()
        }
        reviseRef = { rebuild() }

        fun manage() {
            val dlg = Dialog(activity)
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
            var showMine = true
            val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            fun pillBtn(t: String, c: Int, click: () -> Unit) = TextView(activity).apply {
                text = t
                gravity = Gravity.CENTER
                setTextColor(c)
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                background = null
                setOnClickListener { click() }
            }
            fun changed() { onChanged(); rebuild() }
            lateinit var fill: () -> Unit
            fun move(names: List<String>, i: Int, d: Int) {
                val j = i + d
                if (j < 0 || j >= names.size) return
                val order = names.toMutableList()
                val t = order[i]; order[i] = order[j]; order[j] = t
                val m = userPresets()
                saveUserPresets(LinkedHashMap<String, String>().also { out -> order.forEach { n -> m[n]?.let { out[n] = it } } })
                changed(); fill()
            }
            fun rename(old: String) {
                val input = EditText(activity).apply { setSingleLine(true); setTextColor(Color.WHITE); setText(old); setSelection(old.length) }
                ThemedBuilder(activity).setTitle("Rename preset").setView(input)
                    .setPositiveButton("Rename") { _, _ ->
                        val n = input.text.toString().trim().replace('\t', ' ').replace('\n', ' ')
                        val m = userPresets()
                        if (n.isEmpty() || n == old) return@setPositiveButton
                        if (m.containsKey(n) || layout.datas["namepresets"]?.items?.any { it.first == n } == true) {
                            Toast.makeText(activity, "That name is already used.", Toast.LENGTH_SHORT).show()
                            return@setPositiveButton
                        }
                        val out = LinkedHashMap<String, String>()
                        for ((k, v) in m) out[if (k == old) n else k] = v
                        saveUserPresets(out)
                        if (st.preset == old) st.preset = n
                        commit(); changed(); fill()
                    }.setNegativeButton("Cancel", null).show()
            }
            fun delete(n: String) {
                ThemedBuilder(activity).setTitle("Delete “$n”?")
                    .setPositiveButton("Delete") { _, _ ->
                        val m = userPresets(); m.remove(n); saveUserPresets(m)
                        changed(); fill()
                    }.setNegativeButton("Cancel", null).show()
            }
            fill = {
                list.removeAllViews()
                val mine = userPresets().keys.toList()
                val names = if (showMine) mine else (layout.datas["namepresets"]?.items?.map { it.first } ?: emptyList())
                if (names.isEmpty()) list.addView(label(if (showMine) "No saved presets yet. In Custom, tap Save preset." else "This layout has no built-in presets."))
                val views = ArrayList<ImageView>()
                for ((i, n) in names.withIndex()) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        background = Theme.card(dp(14).toFloat(), dp(4).toFloat(), dp(3).toFloat(), opaque = true)
                    }
                    if (showMine) {
                        val ud = joined(pillBtn("▲", pink) { move(mine, i, -1) } to 1f, pillBtn("▼", pink) { move(mine, i, 1) } to 1f)
                        row.addView(ud, LinearLayout.LayoutParams(dp(72), dp(34)).apply { rightMargin = dp(8) })
                    }
                    val iv = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = GradientDrawable().apply { setColor(Color.parseColor("#8a8a90")); cornerRadius = dp(8).toFloat() }
                    }
                    views.add(iv)
                    row.addView(iv, LinearLayout.LayoutParams(dp(86), dp(42)))
                    row.addView(TextView(activity).apply {
                        text = n
                        setTextColor(Color.WHITE)
                        typeface = Typeface.DEFAULT_BOLD
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(10), 0, dp(6), 0)
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    if (showMine) {
                        row.addView(joined(pillBtn("Rename", pink) { rename(n) } to 1f, pillBtn("Delete", Color.parseColor("#ff4d6d")) { delete(n) } to 1f), LinearLayout.LayoutParams(dp(130), dp(34)))
                    }
                    list.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                }
                val pv = previewer
                if (pv != null && names.isNotEmpty()) {
                    val maps = names.map { withFill(presetValues(it)) }
                    Thread {
                        val bms = try { pv.invoke(maps) } catch (e: Throwable) { emptyList() }
                        activity.runOnUiThread { for ((n, b) in bms.withIndex()) if (n < views.size) views[n].setImageBitmap(b) }
                    }.start()
                }
            }
            val seg = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            val segBtns = ArrayList<TextView>()
            fun paintSeg() {
                for ((i, t) in segBtns.withIndex()) {
                    val on = (i == 1) == showMine
                    t.setTextColor(if (on) Theme.onPink else soft)
                    t.background = Theme.choice(on, dp(6).toFloat(), dp(1).toFloat() * 1.5f, dp(3).toFloat())
                }
            }
            for ((i, nm) in listOf("Built-in (view only)", "Mine").withIndex()) {
                val t = TextView(activity).apply {
                    text = nm
                    gravity = Gravity.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setOnClickListener { showMine = i == 1; paintSeg(); fill() }
                }
                segBtns.add(t)
                seg.addView(t, LinearLayout.LayoutParams(0, dp(30), 1f))
            }
            paintSeg()
            val title = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            title.addView(TextView(activity).apply { text = "Manage presets"; setTextColor(Color.parseColor("#ff4da6")); typeface = Typeface.DEFAULT_BOLD; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            title.addView(TextView(activity).apply { text = "CLOSE"; setTextColor(pink); typeface = Typeface.DEFAULT_BOLD; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setPadding(dp(10), dp(8), dp(10), dp(8)); setOnClickListener { dlg.dismiss() } })
            val importBtn = pillBtn("Import (paste)", pink) {
                val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val txt = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString() ?: ""
                val m = userPresets()
                var n = 0
                for (line in txt.split('\n')) {
                    val i = line.indexOf('\t')
                    if (i > 0 && line.substring(i + 1).contains('=')) { m[line.substring(0, i)] = line.substring(i + 1); n++ }
                }
                if (n > 0) { saveUserPresets(m); changed(); showMine = true; paintSeg(); fill() }
                Toast.makeText(activity, if (n > 0) "Imported $n presets." else "Copy exported presets first, then tap Import.", Toast.LENGTH_SHORT).show()
            }
            val exportBtn = pillBtn("Export all (copy)", pink) {
                val m = userPresets()
                if (m.isEmpty()) {
                    Toast.makeText(activity, "No saved presets to export.", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("presets", m.entries.joinToString("\n") { it.key + "\t" + it.value }))
                    Toast.makeText(activity, "Copied ${m.size} presets. Paste them anywhere to keep or share.", Toast.LENGTH_LONG).show()
                }
            }
            val io = joined(importBtn to 1f, exportBtn to 1f)
            val sv = ScrollView(activity).apply { clipChildren = false; clipToPadding = false; setPadding(dp(12), dp(8), dp(12), dp(8)); addView(list); Theme.unclip(this) }
            val root = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(14))
                background = Theme.dialog(dp(22).toFloat(), dp(4).toFloat())
            }
            root.addView(title)
            root.addView(seg, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(10) })
            root.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            root.addView(io, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(10) })
            dlg.setContentView(root)
            dlg.window?.apply {
                setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
                val dm = activity.resources.displayMetrics
                setLayout((dm.widthPixels * 0.94f).toInt(), (dm.heightPixels * 0.8f).toInt())
            }
            fill()
            dlg.show()
        }

        // A settings page has its own bar above the scrolling controls, and an effect list that slides over them.
        val editBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            setBackgroundColor(Theme.plane2)
            visibility = View.GONE
        }
        val listRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val drawer = ScrollView(activity).apply {
            setBackgroundColor(Theme.nav)
            isClickable = true
            visibility = View.GONE
            addView(listRows)
        }
        val mainScroll = ScrollView(activity).apply { clipChildren = false; clipToPadding = false; setPadding(dp(14), dp(10), dp(14), dp(16)); addView(box) }
        var shownPage = ""

        fun open(id: String) {
            section = id
            listOpen = false
            rebuild()
        }

        fun flip(fx: Fx) {
            val t = fx.toggle
            when {
                t != null -> setV(t, if (st.v[t] == "1") "0" else "1")
                fx.id == "Color" -> open(fx.id)
                // Pattern, Font, Contour and Texture are on once something is chosen.
                used(fx.id) -> {
                    st.v.remove(when (fx.id) { "Contour" -> "bvcontour"; "Texture" -> "bvtexture"; else -> fx.id.lowercase() })
                    commit()
                    rebuild()
                }
                else -> open(fx.id)
            }
        }

        fun summary(s: String): CharSequence {
            fun v_(k: String) = st.v[k] ?: ""
            val (v, rest) = when (s) {
                "Color" -> v_("fill").ifEmpty { "#000000" } to ""
                "Shadow" -> if (used(s)) "${v_("shx").ifEmpty { "0" }}, ${v_("shy").ifEmpty { "0" }}" to " · blur ${v_("shblur").ifEmpty { "0" }}" + copiesNote("shcount") else "off" to ""
                "Inner Shadow" -> if (used(s)) "${v_("isx").ifEmpty { "0" }}, ${v_("isy").ifEmpty { "0" }}" to copiesNote("iscount") else "off" to ""
                "Inner Glow" -> if (used(s)) "${v_("igblur").ifEmpty { "6" }} px" to " · ${v_("igcolor").ifEmpty { "#ffffff" }}" else "off" to ""
                "Glow" -> if (used(s)) "${v_("glblur").ifEmpty { "8" }} px" to " · ${v_("glcolor").ifEmpty { "#ffffff" }}" else "off" to ""
                "Outline" -> if (used(s)) "${v_("olw").ifEmpty { "0" }} px" to " · ${v_("olcolor").ifEmpty { "#000000" }}" + copiesNote("olcount") else "off" to ""
                "Satin" -> if (used(s)) "${v_("satangle").ifEmpty { "19" }}°" to " · ${v_("satcolor").ifEmpty { "#000000" }}" else "off" to ""
                "Colour Overlay" -> if (used(s)) v_("cocolor").ifEmpty { "#ff0000" } to " · ${v_("coopacity").ifEmpty { "100" }}%" + copiesNote("cocount") else "off" to ""
                "Gradient" -> if (used(s)) "${v_("gstops").split(',').count { it.contains('|') }} stops" to " · ${v_("gangle").ifEmpty { "0" }}°" + copiesNote("gcount") else "off" to ""
                "Bevel & Emboss" -> if (used(s)) v_("bvstyle").ifEmpty { "inner" } to " · ${v_("bvsize").ifEmpty { "5" }} px" else "off" to ""
                "Pattern" -> v_("pattern").ifEmpty { "none" }.substringAfterLast('/') to ""
                "Font" -> v_("font").ifEmpty { "auto" }.substringAfterLast('/') to ""
                else -> if (used(s)) "on" to "" else "off" to ""
            }
            val sb = android.text.SpannableStringBuilder(v + rest)
            if (used(s) || s == "Color") {
                sb.setSpan(android.text.style.ForegroundColorSpan(Theme.pink), 0, v.length, 0)
                sb.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, v.length, 0)
            }
            return sb
        }

        /** The effects, in Photoshop's Layer Style order. */
        fun effects(): List<Fx> {
            // Font: the text's Font row (Characters) sets the font now. It stays only for a style that already has
            // one, so it can be cleared; never for image layers (style_il…).
            val showFont = !key.startsWith("style_il") && (!st.v["font"].isNullOrEmpty() || section == "Font")
            return listOfNotNull(
                Fx("Color", "Blending: Color"),
                if (showFont) Fx("Font", "Font") else null,
                Fx("Bevel & Emboss", "Bevel & Emboss", "bevel"),
                Fx("Contour", "Contour", sub = true),
                Fx("Texture", "Texture", sub = true),
                Fx("Emboss", "Emboss (old)", "emboss"),
                Fx("Outline", "Stroke", "outline", "olcount"),
                Fx("Inner Shadow", "Inner Shadow", "ishadow", "iscount"),
                Fx("Inner Glow", "Inner Glow", "iglow"),
                Fx("Satin", "Satin", "satin"),
                Fx("Colour Overlay", "Color Overlay", "coverlay", "cocount"),
                Fx("Gradient", "Gradient Overlay", "grad", "gcount"),
                Fx("Pattern", "Pattern Overlay"),
                Fx("Glow", "Outer Glow", "glow"),
                Fx("Shadow", "Drop Shadow", "shadow", "shcount"),
            )
        }

        fun tileGrid() {
            val items = effects().filter { !it.sub }
            var line: LinearLayout? = null
            for ((i, fx) in items.withIndex()) {
                if (i % 2 == 0) {
                    line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    body.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                }
                val diamond = TextView(activity).apply {
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(pink)
                    setOnClickListener { flip(fx) }
                }
                val name = TextView(activity).apply {
                    text = if (fx.id == "Color") "Color" else fx.title
                    typeface = Typeface.DEFAULT_BOLD
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(pink)
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                val sum = TextView(activity).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f); setTextColor(Theme.muted); setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }
                val words = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    contentDescription = fx.title + " settings"
                    addView(name)
                    addView(sum)
                    setOnClickListener { open(fx.id) }
                }
                val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                row.addView(diamond, LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT))
                row.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                val edge = View(activity)
                val tile = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
                    addView(edge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)))
                }
                fun upd() {
                    val on = fx.id == "Color" || used(fx.id)
                    diamond.text = if (on) "◆" else "◇"
                    diamond.contentDescription = fx.title + if (on) " on" else " off"
                    sum.text = summary(fx.id)
                    tile.setBackgroundColor(if (on) Theme.plane3 else Theme.plane2)
                    edge.setBackgroundColor(if (on) Theme.hot else Color.TRANSPARENT)
                }
                rowUpd["tile " + fx.id] = { upd() }
                upd()
                line?.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i % 2 == 1) leftMargin = dp(6) })
            }
            if (items.size % 2 == 1) line?.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(6) })
        }

        fun effectList() {
            listRows.removeAllViews()
            for (fx in effects()) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    if (fx.id == section) setBackgroundColor(Theme.deep)
                }
                val box_ = tickBox(false)
                val hit = android.widget.FrameLayout(activity).apply {
                    addView(box_, android.widget.FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
                    setOnClickListener { flip(fx) }
                }
                if (fx.id != "Color") row.addView(hit, LinearLayout.LayoutParams(dp(36), dp(40)).apply { if (fx.sub) leftMargin = dp(14) })
                val name = TextView(activity).apply {
                    text = fx.title
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(Theme.text)
                    gravity = Gravity.CENTER_VERTICAL
                    if (fx.id == "Color") setPadding(dp(12), 0, 0, 0)
                    setOnClickListener { open(fx.id) }
                }
                row.addView(name, LinearLayout.LayoutParams(0, dp(40), 1f))
                if (fx.copies != null) row.addView(TextView(activity).apply {
                    text = "+"
                    contentDescription = "Add another " + fx.title
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    setTextColor(pink)
                    setOnClickListener {
                        addCopyFor = fx.id
                        fx.toggle?.let { setV(it, "1") }
                        open(fx.id)
                    }
                }, LinearLayout.LayoutParams(dp(36), dp(40)))
                fun upd() {
                    val on = used(fx.id)
                    box_.text = if (on) "✓" else ""
                    box_.background = GradientDrawable().apply { setColor(if (on) pink else Color.TRANSPARENT); setStroke(dp(1), pink) }
                    hit.contentDescription = fx.title + if (on) " on" else " off"
                    name.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                rowUpd["list " + fx.id] = { upd() }
                upd()
                listRows.addView(row)
            }
        }

        fun pageBar(fx: Fx) {
            editBar.removeAllViews()
            fun btn(t: String, color: Int, bg: Int, click: () -> Unit) = TextView(activity).apply {
                text = t
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(color)
                setBackgroundColor(bg)
                setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener { click() }
            }
            editBar.addView(btn("‹ Tiles", pink, Color.TRANSPARENT) { open("") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
            editBar.addView(btn(if (listOpen) "« Hide list" else "☰ Effects", Theme.text, if (listOpen) Theme.deep else Theme.plane3) {
                listOpen = !listOpen
                rebuild()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { leftMargin = dp(4) })
            editBar.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
            if (fx.id != "Color") {
                val sw = btn("", Color.WHITE, Theme.plane3) { flip(fx) }
                fun upd() {
                    val on = used(fx.id)
                    sw.text = if (on) "ON" else "OFF"
                    sw.setBackgroundColor(if (on) Theme.crimson else Theme.plane3)
                }
                rowUpd["page"] = { upd() }
                upd()
                editBar.addView(sw, LinearLayout.LayoutParams(dp(60), dp(34)))
            }
        }

        rebuildFwd = { rebuild() }
        rebuild = {
            body.removeAllViews()
            rowUpd.clear()
            tabScroll.visibility = View.GONE
            if (st.mode != "custom") section = ""
            val page = effects().firstOrNull { it.id == section }
            if (page == null) { section = ""; listOpen = false }
            saveBtn.visibility = if (st.mode == "custom" && page == null) View.VISIBLE else View.GONE
            modeRow.visibility = if (page == null) View.VISIBLE else View.GONE
            editBar.visibility = if (page == null) View.GONE else View.VISIBLE
            drawer.visibility = if (page != null && listOpen) View.VISIBLE else View.GONE
            if (shownPage != section) { shownPage = section; mainScroll.scrollTo(0, 0) }
            paintMode()
            refreshPreview()
            when (st.mode) {
                "predefined" -> {
                    val sub = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    for ((lab, mine) in listOf("BUILT-IN" to false, "MINE" to true)) {
                        sub.addView(TextView(activity).apply {
                            text = lab
                            typeface = Typeface.DEFAULT_BOLD
                            letterSpacing = 0.08f
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                            gravity = Gravity.CENTER
                            setTextColor(if (presetMine == mine) Theme.onPink else soft)
                            background = Theme.choice(presetMine == mine, dp(8).toFloat(), dp(1).toFloat() * 1.5f, dp(4).toFloat())
                            setOnClickListener { presetMine = mine; rebuild() }
                        }, LinearLayout.LayoutParams(dp(82), dp(32)).apply { rightMargin = dp(6) })
                    }
                    sub.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                    sub.addView(TextView(activity).apply {
                        text = "IMPORT · EXPORT"
                        typeface = Typeface.DEFAULT_BOLD
                        letterSpacing = 0.06f
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(Theme.pink)
                        setPadding(dp(6), dp(8), dp(2), dp(8))
                        setOnClickListener { manage() }
                    })
                    body.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
                    val names = ArrayList<String>()
                    if (presetMine) userPresets().keys.forEach { names.add(it) } else layout.datas["namepresets"]?.items?.forEach { names.add(it.first) }
                    if (names.isEmpty()) body.addView(label("No saved presets yet. In Custom, tap Save preset."))
                    tiles(names.map { it to presetValues(it) }, { n -> st.preset == names[n] }) { n ->
                        st.preset = names[n]
                        commit()
                    }
                }
                "custom" -> if (page != null) {
                    pageBar(page)
                    effectList()
                    body.addView(TextView(activity).apply {
                        text = page.title.uppercase()
                        setTextColor(pink)
                        typeface = Typeface.DEFAULT_BOLD
                        letterSpacing = 0.08f
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setPadding(0, 0, 0, dp(4))
                    })
                    host = body
                    sectionBody()
                } else {
                    tileGrid()
                    val mine = userPresets()
                    if (mine.isNotEmpty()) {
                        body.addView(label("Your presets (tap to load)"))
                        val flow2 = FlowLayout(activity, dp(6))
                        for (n in mine.keys.toList()) {
                            val c = chip(n, false) {
                                st.v = LinkedHashMap(NameStyle.kv(userPresets()[n] ?: ""))
                                commit()
                                rebuild()
                            }
                            flow2.addView(c)
                        }
                        body.addView(flow2)
                        body.addView(chip("Manage presets", false) { manage() }.apply { layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) } })
                    }
                }
            }
            Theme.noClip(body)
        }
        box.addView(body)
        Theme.unclip(box)
        rebuild()
        val land = activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val screenH = activity.resources.displayMetrics.heightPixels
        val head = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply { bottomMargin = dp(6) })
            addView(modeRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
            addView(tabScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        }
        // Drag the chevron in the top strip (or the title) up or down to resize the panel.
        val titleTv = TextView(activity).apply {
            text = "NAME STYLE"
            letterSpacing = 0.12f
            setTextColor(Theme.hot)
            paint.shader = android.graphics.LinearGradient(0f, 0f, dp(170).toFloat(), 0f, Theme.metal, null, android.graphics.Shader.TileMode.CLAMP)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, dp(14), 0, dp(6))
        }
        fun textBtn(t: String, c: Int) = TextView(activity).apply {
            text = t
            setTextColor(c)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val cancelTv = textBtn("CLOSE", soft)
        val doneTv = textBtn("SAVE", pink)
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(4), dp(8))
            addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Theme.actionPlate(activity, { cancelTv.performClick() }, { doneTv.performClick() }), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))
        }
        // In landscape there is little height, so the preview and tabs scroll with everything else.
        panelH = if (lastH > 0) lastH else if (land) (screenH * 0.86f).toInt() else (screenH * 0.6f).toInt()
        // Save preset sits at the end of the list now that CANCEL and DONE are at the top.
        (saveBtn.parent as? ViewGroup)?.removeView(saveBtn)
        box.addView(saveBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(10) })
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            clipToPadding = false
            addView(titleRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            if (!land) addView(head)
            addView(editBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply { leftMargin = -dp(14); rightMargin = -dp(14) })
            val pages = android.widget.FrameLayout(activity).apply {
                addView(mainScroll, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(drawer, android.widget.FrameLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START))
            }
            Theme.unclip(mainScroll)
            addView(pages, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { leftMargin = -dp(14); rightMargin = -dp(14) })
        }
        if (land) box.addView(head, 0)
        box.setPadding(0, dp(2), 0, dp(4))
        refreshPreview()

        var finished = false
        val dlg = android.app.Dialog(activity)
        dlg.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dlg.setContentView(root)
        dlg.setOnDismissListener {
            handler.removeCallbacksAndMessages(null)
            if (!finished) {
                if (before == null) state.values.remove(key) else state.values[key] = before
                if (beforeUser == null) state.values.remove(userKey) else state.values[userKey] = beforeUser
                onChanged()
            }
            onTop?.invoke(-1)
            after()
        }
        // Back closes the effect list, then the settings page, then the panel.
        dlg.setOnKeyListener { _, code, ev ->
            if (code != android.view.KeyEvent.KEYCODE_BACK || section.isEmpty()) return@setOnKeyListener false
            if (ev.action == android.view.KeyEvent.ACTION_UP) {
                if (listOpen) listOpen = false else section = ""
                rebuild()
            }
            true
        }
        doneTv.setOnClickListener { finished = true; onChanged(); dlg.dismiss() }
        cancelTv.setOnClickListener { dlg.dismiss() }
        dlg.show()
        val w = dlg.window
        w?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, panelH)
        w?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        w?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        w?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN)
        w?.setGravity(Gravity.BOTTOM)
        w?.setBackgroundDrawable(Theme.dialog(dp(22).toFloat(), dp(4).toFloat(), dp(52).toFloat()))
        // Fit the card above the panel, when it opens and while it is dragged.
        var bottom = 0
        w?.decorView?.post {
            val loc = IntArray(2)
            w.decorView.getLocationOnScreen(loc)
            bottom = loc[1] + w.decorView.height
            if (dlg.isShowing) onTop?.invoke(loc[1])
        }
        var startY = 0f
        var startH = 0
        val drag = View.OnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startY = ev.rawY
                    startH = w?.decorView?.height ?: panelH
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val h = (startH + (startY - ev.rawY)).toInt().coerceIn(dp(190), (screenH * 0.94f).toInt())
                    lastH = h
                    w?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h)
                    if (bottom > 0) onTop?.invoke(bottom - h)
                }
            }
            true
        }
        titleTv.setOnTouchListener(drag)
        var inZone = false
        w?.decorView?.setOnTouchListener { v, ev ->
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) inZone = ev.y < dp(56)
            if (inZone) drag.onTouch(v, ev) else false
        }
    }

    /** One effect on the tile screen and in the effect list: its page, its name, its switch and its count of copies. */
    private class Fx(val id: String, val title: String, val toggle: String? = null, val copies: String? = null, val sub: Boolean = false)

    private var panelH = 0
    private var rebuildChipsRef: () -> Unit = {}
    private var reviseRef: () -> Unit = {}
    private fun rebuildChips() = rebuildChipsRef()
    private fun revise() = reviseRef()

    private fun presetValues(name: String): Map<String, String> {
        userPresets()[name]?.let { return NameStyle.kv(it) }
        return layout.datas["namepresets"]?.items?.firstOrNull { it.first == name }?.let { NameStyle.kv(it.second) } ?: emptyMap()
    }
}

/** The little octagon on/off switch used on the effect rows. */
class SkewToggle(ctx: android.content.Context) : View(ctx) {
    var on = false
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    init {
        // Thin black glow around the octagon; the glow is drawn outside the view's bounds.
        val d = ctx.resources.displayMetrics.density
        background = CutDrawable(intArrayOf(Theme.plane3), cutTL = 16f * d * 0.3f, shadow = 3f * d)
    }
    private fun oct(l: Float, t: Float, r: Float, b: Float, q: Float) = android.graphics.Path().apply {
        moveTo(l, t + q); lineTo(l + q, t); lineTo(r - q, t); lineTo(r, t + q)
        lineTo(r, b - q); lineTo(r - q, b); lineTo(l + q, b); lineTo(l, b - q); close()
    }
    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val k = h * 0.3f
        val path = oct(0f, 0f, w, h, k)
        paint.shader = if (on) android.graphics.LinearGradient(0f, 0f, w, h, Theme.metal, null, android.graphics.Shader.TileMode.CLAMP) else null
        if (on) c.drawPath(path, paint)
        paint.shader = null
        paint.color = if (on) Theme.onPink else Color.parseColor("#6a5c65")
        val t = h * 0.7f; val pad = h * 0.15f
        val x = if (on) w - t - pad - k * 0.5f else pad + k * 0.5f
        val knob = oct(x, pad, x + t, pad + t, t * 0.3f)
        c.drawPath(knob, paint)
    }
}
