package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

private val PINK = Theme.pink
private val HOT = Theme.hot
private val SOFT = Theme.label
private val DIM = Theme.muted

private fun Activity.dpx(v: Int) = (v * resources.displayMetrics.density).toInt()

private fun Activity.tv(t: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
    text = t
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    if (bold) typeface = Typeface.DEFAULT_BOLD
}

private fun Activity.pillBtn(t: String, color: Int, fill: Boolean = false, click: () -> Unit) = TextView(this).apply {
    text = t
    gravity = Gravity.CENTER
    setTextColor(if (fill) Theme.onPink else color)
    typeface = Typeface.DEFAULT_BOLD
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
    background = if (fill) Theme.on(cut = dpx(10).toFloat(), shadow = dpx(5).toFloat()) else Theme.field(dpx(10).toFloat(), dpx(1).toFloat() * 1.5f, dpx(5).toFloat())
    setOnClickListener { click() }
}

/** The "Image layers" panel: add, reorder (by index), show/hide, opacity, replace, duplicate, delete, Move and Eraser. */
class LayersPanel(
    private val activity: Activity,
    private val layout: Layout,
    private val st: CardState,
    private val onChanged: () -> Unit,
    private val pickImage: (String?) -> Unit,
    private val startEdit: (Layer, List<Layer>) -> Unit,
    /** The layer's Eraser button: the edit window in erase-only mode. */
    private val startErase: (Layer, List<Layer>) -> Unit = { _, _ -> },
    private val addText: () -> Unit = {},
    /** "+ Frame": an Image frame or a Canvas. */
    private val addFrame: () -> Unit = {},
    /** "+ Text" inside a canvas (its id). */
    private val addTextIn: (String) -> Unit = {},
    private val editText: (Layer) -> Unit = {},
    /** Opens Layer Effects for an image layer. */
    private val editEffects: (Layer) -> Unit = {},
    /** Where the docked panel's top edge is on screen (-1 when closed), so the card fits above it. */
    private val onTop: (Int) -> Unit = {},
) {
    private var dlg: Dialog? = null
    private val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    private val open = HashSet<String>()

    /** Canvases whose layers are folded away (their rows hidden). */
    private val folded = HashSet<String>()

    private fun layers() = ImageLayers.read(st.values)

    /** Redraws the card shortly after the last slider move, so opacity shows while dragging without piling up renders. */
    private val liveRender = Runnable { onChanged() }
    private fun renderSoon() {
        list.removeCallbacks(liveRender)
        list.postDelayed(liveRender, 60)
    }

    private fun save(l: List<Layer>) {
        ImageLayers.write(st.values, l)
        onChanged()
    }

    private fun thumb(l: Layer): View {
        if (l.isText) return activity.tv("T", 22f, PINK, true).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.SERIF
            background = CutDrawable(intArrayOf(Color.BLACK), cutTR = activity.dpx(8).toFloat())
        }
        if (l.isCanvas) return activity.tv("▦", 22f, PINK, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Theme.plane3)
                setStroke(activity.dpx(1) * 2, PINK, activity.dpx(4).toFloat(), activity.dpx(3).toFloat())
            }
        }
        if (l.isFrame && st.files[l.file] == null) return activity.tv("+", 22f, PINK, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Theme.plane3)
                setStroke(activity.dpx(1) * 2, PINK, activity.dpx(4).toFloat(), activity.dpx(3).toFloat())
            }
        }
        val box = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = CutDrawable(intArrayOf(Theme.plane3), cutTR = activity.dpx(8).toFloat())
            setPadding(activity.dpx(3), activity.dpx(3), activity.dpx(3), activity.dpx(3))
        }
        st.files[l.file]?.let { b ->
            try {
                val (bw, bh) = ImageLayers.size(b)
                var s = 1
                while (maxOf(bw, bh) / (s * 2) >= 128) s *= 2
                box.setImageBitmap(BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s }))
            } catch (e: Throwable) {
            }
        }
        return box
    }

    /** The layout's parts showing on this card, with their index (the card's own index if it moved them). */
    private fun elementRows(): List<Pair<String, Float>> {
        val seen = LinkedHashSet<Pair<String, Float>>()
        val ctx = Ctx(layout, st.values)
        val ovr = ElementOverrides.read(st.values)
        for (e in layout.elements) {
            val vis = e.visible
            if (vis != null && !try { Expr.eval(vis, ctx) } catch (x: Exception) { true }) continue
            val name = ElementOverrides.nameOf(e)
            seen.add(name to (ovr[name]?.index ?: e.indexFor(ctx)))
        }
        return seen.toList()
    }

    /** The layout's own index of a part (what Reset goes back to). */
    private fun layoutIndex(name: String): Float? = layout.elements.firstOrNull { ElementOverrides.nameOf(it) == name }?.indexFor(Ctx(layout, st.values))

    private fun elementRow(name: String, z: Float): View {
        val key = "el:$name"
        val isOpen = open.contains(key)
        val ovr = ElementOverrides.read(st.values)
        val o = ovr[name]
        val opacity = o?.opacity ?: 1f
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dpx(12), activity.dpx(7), activity.dpx(12), activity.dpx(7))
            background = CutDrawable(intArrayOf(Theme.plane2), cutTR = activity.dpx(12).toFloat())
        }
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(activity.tv(if (isOpen) "▾" else "▸", 16f, DIM, true), LinearLayout.LayoutParams(activity.dpx(22), ViewGroup.LayoutParams.WRAP_CONTENT))
        val hidden = o?.hidden == true
        val changed = o != null && (o.index != null || o.opacity != null)
        head.addView(activity.tv(name + if (changed) "  ●" else "", 13f, if (changed) PINK else DIM), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(activity.tv((if (hidden) "hidden · " else if (opacity < 1f) "${(opacity * 100).toInt()}% · " else "") + "index " + fmt(z), 12f, DIM, true))
        // One-tap hide, like a layer's.
        head.addView(activity.tv(if (hidden) "○" else "●", 20f, if (hidden) Color.parseColor("#6f4a5f") else PINK, true).apply {
            gravity = Gravity.CENTER
            contentDescription = if (hidden) "Show $name" else "Hide $name"
            setOnClickListener {
                val m = ElementOverrides.read(st.values)
                val cur = m.getOrPut(name) { ElementOverrides.Ovr() }
                cur.hidden = !cur.hidden
                ElementOverrides.write(st.values, m)
                onChanged()
                refresh()
            }
        }, LinearLayout.LayoutParams(activity.dpx(36), activity.dpx(34)))
        head.setOnClickListener { if (isOpen) open.remove(key) else open.add(key); refresh() }
        card.addView(head)
        if (isOpen) {
            fun mut(f: (ElementOverrides.Ovr) -> Unit) {
                val m = ElementOverrides.read(st.values)
                val cur = m.getOrPut(name) { ElementOverrides.Ovr() }
                f(cur)
                if (cur.index != null && cur.index == layoutIndex(name)) cur.index = null
                if (cur.opacity != null && cur.opacity!! >= 0.999f) cur.opacity = null
                // (hidden stays as it is)
                ElementOverrides.write(st.values, m)
                onChanged()
            }
            val step = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            step.addView(activity.tv("Index (higher = in front)", 12f, SOFT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val zBox = EditText(activity).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                setSingleLine(true)
                setText(fmt(z))
                setTextColor(PINK)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                minimumHeight = 0
                minHeight = 0
                includeFontPadding = false
                setPadding(activity.dpx(4), 0, activity.dpx(4), 0)
                imeOptions = EditorInfo.IME_ACTION_DONE
                background = Theme.field(activity.dpx(8).toFloat(), activity.dpx(1).toFloat() * 1.5f)
                fun apply() {
                    val v = text.toString().toFloatOrNull() ?: return
                    if (v != z) { mut { it.index = v }; list.post { refresh() } }
                }
                setOnEditorActionListener { v, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { apply(); v.clearFocus(); true } else false }
                setOnFocusChangeListener { _, f -> if (!f) apply() }
            }
            step.addView(activity.pillBtn("−", PINK) { mut { it.index = z - 1f }; refresh() }, LinearLayout.LayoutParams(activity.dpx(40), activity.dpx(34)))
            step.addView(zBox, LinearLayout.LayoutParams(activity.dpx(58), activity.dpx(34)).apply { leftMargin = activity.dpx(6); rightMargin = activity.dpx(6) })
            step.addView(activity.pillBtn("+", PINK) { mut { it.index = z + 1f }; refresh() }, LinearLayout.LayoutParams(activity.dpx(40), activity.dpx(34)))
            card.addView(step, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(10) })
            val opHead = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            opHead.addView(activity.tv("Opacity", 12f, SOFT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val opVal = activity.tv("${(opacity * 100).toInt()}%", 12f, PINK, true)
            opHead.addView(opVal)
            card.addView(opHead, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            card.addView(SeekBar(activity).apply {
                max = 100
                progress = (opacity * 100).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(HOT)
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        opVal.text = "$p%"
                        // Live: write the value and redraw the card while dragging.
                        val m = ElementOverrides.read(st.values)
                        val cur = m.getOrPut(name) { ElementOverrides.Ovr() }
                        cur.opacity = if (p >= 100) null else p / 100f
                        ElementOverrides.write(st.values, m)
                        renderSoon()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        mut { it.opacity = (s?.progress ?: 100) / 100f }
                        refresh()
                    }
                })
            })
            card.addView(activity.pillBtn("Reset to layout", PINK) {
                val m = ElementOverrides.read(st.values)
                m.remove(name)
                ElementOverrides.write(st.values, m)
                onChanged()
                refresh()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(38)).apply { topMargin = activity.dpx(8) })
        }
        return card
    }

    /** The Overframe picture's row, shown inside the Artwork menu (see [embedOverframe]). */
    private var embedInto: LinearLayout? = null

    /** True while the Layers page itself is showing. */
    val isOpen: Boolean get() = dlg != null && embedInto == null

    /** Puts the overframe layer's row into [box] (the Artwork menu) instead of the Layers list. */
    fun embedOverframe(box: LinearLayout) {
        embedInto = box
        renderEmbedded(box)
    }

    private fun renderEmbedded(box: LinearLayout) {
        box.removeAllViews()
        val l = layers().firstOrNull { it.id == "overframe" }
        if (l == null) {
            // No picture yet: the same "+ Image" as the Layers page, which fills the overframe layer.
            box.addView(activity.pillBtn("+  Image", PINK) { pickImage("overframe") }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(40)))
        } else {
            box.addView(layerRow(l, layers(), embedded = true))
        }
        Theme.noClip(box) // the pill buttons' shadows reach past the row; this must run after the row is added
    }

    fun refresh() {
        embedInto?.let { renderEmbedded(it); return }
        if (dlg == null) return
        list.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        list.removeAllViews()
        list.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        val ls = layers()
        // Rows: layers and the layout's own elements, front (highest index) first. A canvas's layers are listed
        // under it, indented, front first.
        class Row(val z: Float, val layer: Layer?, val name: String)
        val rows = ArrayList<Row>()
        ImageLayers.topLevel(ls).forEach { rows.add(Row(it.z, it, it.name)) }
        elementRows().forEach { rows.add(Row(it.second, null, it.first)) }
        rows.sortWith(compareByDescending<Row> { it.z }.thenBy { it.layer == null })
        list.addView(activity.tv("FRONT", 11f, Color.parseColor("#b98aa5"), true))
        for (r in rows) {
            val lay = r.layer
            if (lay == null) {
                list.addView(elementRow(r.name, r.z), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6) })
            } else {
                list.addView(layerRow(lay, ls), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6); if (lay.clip) leftMargin = activity.dpx(18) })
                val kids = if (lay.isCanvas && lay.id !in folded) ImageLayers.childrenOf(lay, ls) else emptyList()
                if (kids.isNotEmpty()) {
                    // The canvas's layers, front first, joined to it by a pink line; numbered by their order inside (1 = back).
                    val wrap = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    wrap.addView(View(activity).apply { setBackgroundColor(PINK) }, LinearLayout.LayoutParams(activity.dpx(2), ViewGroup.LayoutParams.MATCH_PARENT))
                    val col = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
                    for ((i, k) in kids.withIndex().reversed()) {
                        col.addView(layerRow(k, ls, order = i + 1), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(4) })
                    }
                    wrap.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = activity.dpx(8) })
                    list.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(2); leftMargin = activity.dpx(20) })
                }
            }
        }
        list.addView(activity.tv("BACK", 11f, Color.parseColor("#b98aa5"), true), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
        list.addView(
            activity.tv("Flat rows are the layout's own parts showing on this card. Tap one to move it to another index or fade it (for this card only). Give a layer a number to put it in front of or behind them. Higher is in front.", 11f, DIM),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(4) },
        )
        Theme.noClip(list)
    }

    private fun fmt(v: Float) = if (v == Math.rint(v.toDouble()).toFloat()) v.toInt().toString() else String.format(java.util.Locale.US, "%.2f", v)

    /**
     * One layer's row. [embedded]: the Artwork menu's copy of the overframe picture, which is shown and hidden by the
     * Overframe toggle, so it has no index, visibility dot or Duplicate. Delete removes the picture.
     */
    private fun layerRow(l: Layer, all: List<Layer>, embedded: Boolean = false, order: Int = 0): View {
        val isOpen = open.contains(l.id)
        // A layer inside a canvas: a short one-line row with its order inside; tap it for its settings.
        val compact = !embedded && ImageLayers.parentOf(l, all) != null
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            if (compact) {
                setPadding(activity.dpx(8), activity.dpx(5), activity.dpx(8), activity.dpx(5))
                background = if (isOpen) Theme.card(activity.dpx(12).toFloat(), activity.dpx(4).toFloat(), activity.dpx(3).toFloat(), true)
                    else CutDrawable(intArrayOf(Theme.plane2), cutTR = activity.dpx(10).toFloat())
            } else {
                setPadding(activity.dpx(10), activity.dpx(8), activity.dpx(10), activity.dpx(8))
                background = Theme.card(activity.dpx(14).toFloat(), activity.dpx(4).toFloat(), activity.dpx(3).toFloat(), isOpen)
            }
        }
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // What the row says under (or beside) the name: only what differs from the usual.
        val extras = ArrayList<String>()
        when {
            l.isText -> extras.add(if (TextLayers.isPoint(st.values, l.id)) "Point text" else "Box text")
            l.isFrame -> extras.add(if (st.files[l.file] == null) "Empty frame" else "Frame · ${l.fit.replaceFirstChar { it.uppercase() }}")
            l.isCanvas -> ImageLayers.childrenOf(l, all).size.let { n -> extras.add("Canvas · $n layer${if (n == 1) "" else "s"}") }
        }
        if (l.clip && !embedded) extras.add(0, "↳ Clipped")
        if (!l.vis && !embedded) extras.add("Hidden")
        if (l.opacity < 0.995f) extras.add("${(l.opacity * 100).toInt()}%")
        val toggleOpen = { if (isOpen) open.remove(l.id) else open.add(l.id); refresh() }
        if (compact) {
            head.addView(activity.tv(order.toString(), 13f, PINK, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(activity.dpx(22), activity.dpx(32)))
            head.addView(thumb(l), LinearLayout.LayoutParams(activity.dpx(30), activity.dpx(30)))
            val mid = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(activity.dpx(8), 0, activity.dpx(4), 0) }
            mid.addView(activity.tv(l.name, 13f, Color.WHITE, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f))
            if (extras.isNotEmpty()) mid.addView(activity.tv("  · " + extras.joinToString(" · "), 11f, DIM).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
            head.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            head.setOnClickListener { toggleOpen() }
        } else {
            // A canvas: the arrow and the row fold its layers away; its own settings are behind the gear.
            val chevOpen = if (l.isCanvas) l.id !in folded else isOpen
            head.addView(activity.tv(if (chevOpen) "▾" else "▸", 18f, PINK, true).apply {
                gravity = Gravity.CENTER
                setOnClickListener { if (l.isCanvas) { if (!folded.remove(l.id)) folded.add(l.id); refresh() } else toggleOpen() }
            }, LinearLayout.LayoutParams(activity.dpx(28), activity.dpx(40)))
            head.addView(thumb(l), LinearLayout.LayoutParams(activity.dpx(44), activity.dpx(44)))
            val mid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dpx(10), 0, activity.dpx(6), 0) }
            mid.addView(activity.tv(l.name, 14f, Color.WHITE, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
            val sub = if (embedded) "Picture · ${(l.opacity * 100).toInt()}%" else extras.joinToString(" · ")
            if (sub.isNotEmpty()) mid.addView(activity.tv(sub, 11f, DIM).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
            head.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (l.isCanvas) head.setOnClickListener { if (!folded.remove(l.id)) folded.add(l.id); refresh() }
        }
        val zBox = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
            setText(fmt(l.z))
            setTextColor(PINK)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minimumHeight = 0
            minHeight = 0
            includeFontPadding = false
            setPadding(activity.dpx(4), 0, activity.dpx(4), 0)
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = Theme.field(activity.dpx(8).toFloat(), activity.dpx(1).toFloat() * 1.5f)
            fun apply() {
                val v = text.toString().toFloatOrNull() ?: return
                if (v != l.z) {
                    val cur = layers()
                    cur.firstOrNull { it.id == l.id }?.z = v
                    save(cur)
                    list.post { refresh() }
                }
            }
            setOnEditorActionListener { v, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { apply(); v.clearFocus(); true } else false }
            setOnFocusChangeListener { _, f -> if (!f) apply() }
        }
        if (!embedded) {
            if (!compact) head.addView(zBox, LinearLayout.LayoutParams(activity.dpx(58), activity.dpx(34)))
            if (l.isCanvas) {
                // The canvas's own settings (index, opacity, Move, + Image / + Text…).
                head.addView(activity.pillBtn("⚙", if (isOpen) Theme.onPink else PINK, isOpen) { toggleOpen() }.apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) },
                    LinearLayout.LayoutParams(activity.dpx(38), activity.dpx(34)).apply { leftMargin = activity.dpx(6) })
            }
            head.addView(activity.tv(if (l.vis) "●" else "○", 20f, if (l.vis) PINK else Color.parseColor("#6f4a5f"), true).apply {
                gravity = Gravity.CENTER
                setOnClickListener {
                    val cur = layers()
                    cur.firstOrNull { it.id == l.id }?.let { it.vis = !it.vis }
                    save(cur)
                    refresh()
                }
            }, LinearLayout.LayoutParams(activity.dpx(36), activity.dpx(40)))
        }
        card.addView(head)
        if (isOpen) {
            fun mut(f: (Layer) -> Unit) {
                val cur = layers()
                cur.firstOrNull { it.id == l.id }?.let(f)
                save(cur)
            }
            if (compact) {
                // Order inside the canvas: swap with the layer behind or in front.
                fun shift(d: Int) {
                    val cur = layers()
                    val p = cur.firstOrNull { it.id == l.parent } ?: return
                    val sib = ImageLayers.childrenOf(p, cur)
                    sib.forEachIndexed { i, k -> k.z = (i + 1).toFloat() }
                    val i = sib.indexOfFirst { it.id == l.id }
                    val j = i + d
                    if (i < 0 || j !in sib.indices) return
                    sib[i].z = (j + 1).toFloat()
                    sib[j].z = (i + 1).toFloat()
                    save(cur)
                    refresh()
                }
                val step = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                step.addView(activity.tv("Order in canvas", 12f, SOFT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                step.addView(activity.pillBtn("▼ Back", PINK) { shift(-1) }, LinearLayout.LayoutParams(activity.dpx(78), activity.dpx(34)))
                step.addView(activity.pillBtn("▲ Front", PINK) { shift(1) }, LinearLayout.LayoutParams(activity.dpx(78), activity.dpx(34)).apply { leftMargin = activity.dpx(8) })
                card.addView(step, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            } else if (!embedded) {
                val step = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                step.addView(activity.tv("Index (higher = in front)", 12f, SOFT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                step.addView(activity.pillBtn("−", PINK) { mut { it.z -= 1f }; refresh() }, LinearLayout.LayoutParams(activity.dpx(40), activity.dpx(34)))
                step.addView(activity.pillBtn("+", PINK) { mut { it.z += 1f }; refresh() }, LinearLayout.LayoutParams(activity.dpx(40), activity.dpx(34)).apply { leftMargin = activity.dpx(8) })
                card.addView(step, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(10) })
            }
            val opHead = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            opHead.addView(activity.tv(if (embedded) "Picture opacity" else "Opacity", 12f, SOFT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val opVal = activity.tv("${(l.opacity * 100).toInt()}%", 12f, PINK, true)
            opHead.addView(opVal)
            card.addView(opHead, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            val sb = SeekBar(activity).apply {
                max = 100
                progress = (l.opacity * 100).toInt()
                progressTintList = android.content.res.ColorStateList.valueOf(HOT)
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser) return
                        opVal.text = "$p%"
                        val cur = layers()
                        cur.firstOrNull { it.id == l.id }?.opacity = p / 100f
                        ImageLayers.write(st.values, cur)
                        renderSoon()
                    }

                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        mut { it.opacity = (s?.progress ?: 100) / 100f }
                        refresh()
                    }
                })
            }
            card.addView(sb)
            val r1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            r1.addView(activity.pillBtn("Move", PINK, true) { dlg?.dismiss(); dlg = null; startEdit(l, layers()) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { rightMargin = activity.dpx(4) })
            if (l.isText) r1.addView(activity.pillBtn("Text settings", PINK) { editText(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
            else if (!l.isCanvas) r1.addView(activity.pillBtn(if (l.isFrame && st.files[l.file] == null) "Choose picture" else "Replace", PINK) { pickImage(l.id) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
            card.addView(r1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(10) })
            if (l.isCanvas) {
                // New layers go straight into the canvas.
                val rc = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                rc.addView(activity.pillBtn("+  Image", PINK) { pickImage("canvas:" + l.id) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { rightMargin = activity.dpx(4) })
                rc.addView(activity.pillBtn("+  Text", PINK) { addTextIn(l.id) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
                card.addView(rc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            }
            if (!l.isText && !l.isCanvas && !(l.isFrame && st.files[l.file] == null)) {
                val fxOn = (st.values["style_il${l.id}"] ?: "auto").substringBefore('|').let { it != "auto" && it.isNotBlank() }
                val r3 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                r3.addView(activity.pillBtn("Layer Effects" + if (fxOn) "  ●" else "", PINK) { dlg?.dismiss(); dlg = null; editEffects(l) },
                    LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { rightMargin = activity.dpx(4) })
                r3.addView(activity.pillBtn("Eraser", PINK) { dlg?.dismiss(); dlg = null; startErase(l, layers()) },
                    LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
                card.addView(r3, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            }
            val r2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            if (embedded) {
                r2.addView(activity.pillBtn("Rename", PINK) { rename(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { rightMargin = activity.dpx(4) })
                r2.addView(activity.pillBtn("Delete", Color.parseColor("#ff4d6d")) { delete(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
            } else {
                r2.addView(activity.pillBtn("Rename", PINK) { rename(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { rightMargin = activity.dpx(4) })
                r2.addView(activity.pillBtn("Duplicate", PINK) { duplicate(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4); rightMargin = activity.dpx(4) })
                r2.addView(activity.pillBtn("Delete", Color.parseColor("#ff4d6d")) { delete(l) }, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
            }
            card.addView(r2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
            val inside = ImageLayers.parentOf(l, all)
            // Clipping mask: needs a layer behind it, on the card or in the same canvas.
            val stack = if (inside != null) ImageLayers.childrenOf(inside, all) else ImageLayers.topLevel(all).sortedBy { it.z }
            if (!embedded && (l.clip || stack.takeWhile { it.id != l.id }.any { !it.clip })) {
                card.addView(activity.pillBtn(if (l.clip) "Release clipping" else "Clip to layer below", PINK) { mut { it.clip = !it.clip }; refresh() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(38)).apply { topMargin = activity.dpx(8) })
            }
            if (!embedded && inside != null) {
                card.addView(activity.pillBtn("Move out of canvas", PINK) {
                    val cur = layers()
                    val c = cur.firstOrNull { it.id == l.id } ?: return@pillBtn
                    val p = ImageLayers.parentOf(c, cur) ?: return@pillBtn
                    val w = ImageLayers.toWorld(c, p)
                    c.cx = w.cx; c.cy = w.cy; c.rot = w.rot
                    c.parent = ""
                    c.z = p.z + 0.5f
                    save(cur)
                    refresh()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(38)).apply { topMargin = activity.dpx(8) })
            } else if (!embedded && !l.isCanvas && l.id != "overframe" && all.any { it.isCanvas }) {
                card.addView(activity.pillBtn("Move into canvas…", PINK) { moveInto(l) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(38)).apply { topMargin = activity.dpx(8) })
            }
            if (!embedded && l.kind == "image" && inside == null) {
                // Make frame: the picture's current box becomes a frame, so it looks the same (Fit if it still has
                // the picture's shape, Stretch if it was stretched).
                card.addView(activity.pillBtn("Make frame", PINK) {
                    mut { c ->
                        val (bw, bh) = st.files[c.file]?.let { ImageLayers.size(it) } ?: (1 to 1)
                        val same = Math.abs((c.w / c.h) / (bw.toFloat() / bh) - 1f) < 0.01f
                        c.kind = "frame"
                        c.fit = if (same) "fit" else "stretch"
                        c.px = 0f
                        c.py = 0f
                    }
                    refresh()
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(38)).apply { topMargin = activity.dpx(8) })
            }
        }
        return card
    }

    /** Puts a layer into a canvas, where it stays where it is on the card (in front of the canvas's other layers). */
    private fun moveInto(l: Layer) {
        val canvases = layers().filter { it.isCanvas }
        if (canvases.isEmpty()) return
        fun go(p: Layer) {
            val cur = layers()
            val c = cur.firstOrNull { it.id == l.id } ?: return
            ImageLayers.setLocal(c, p, c.cx, c.cy, c.rot)
            c.parent = p.id
            c.z = (ImageLayers.childrenOf(p, cur).maxOfOrNull { it.z } ?: 0f) + 1f
            save(cur)
            open.add(p.id)
            refresh()
        }
        if (canvases.size == 1) return go(canvases[0])
        ThemedBuilder(activity).setTitle("Move into which canvas?")
            .setItems(canvases.map { it.name }.toTypedArray()) { _, i -> go(canvases[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun rename(l: Layer) {
        val input = EditText(activity).apply { setSingleLine(true); setTextColor(Color.WHITE); setText(l.name); setSelection(l.name.length) }
        ThemedBuilder(activity).setTitle("Rename layer").setView(input)
            .setPositiveButton("Rename") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) {
                    val cur = layers()
                    cur.firstOrNull { it.id == l.id }?.name = n
                    save(cur)
                    refresh()
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun duplicate(l: Layer) {
        val cur = layers()
        val src = cur.firstOrNull { it.id == l.id } ?: return
        if (src.isCanvas) {
            // A canvas is copied with its layers.
            val nc = src.copy().apply { id = ImageLayers.newId(); name = src.name + " copy"; z = src.z + 1f }
            cur.add(nc)
            for (k in ImageLayers.childrenOf(src, cur)) {
                val kc = k.copy().apply { id = ImageLayers.newId(); parent = nc.id }
                if (k.isText) TextLayers.copyValues(st.values, k.id, kc.id) else {
                    st.files[k.file]?.let { st.files[kc.file] = it }
                    st.files[k.origFile]?.let { st.files[kc.origFile] = it }
                    st.values["style_il${k.id}"]?.let { st.values["style_il${kc.id}"] = it }
                }
                cur.add(kc)
            }
            open.add(nc.id)
            save(cur)
            refresh()
            return
        }
        val c = src.copy()
        c.id = ImageLayers.newId()
        c.name = src.name + " copy"
        c.z = src.z + 1f
        if (src.isText) {
            TextLayers.copyValues(st.values, src.id, c.id)
        } else {
            st.files[src.file]?.let { st.files[c.file] = it } ?: if (!src.isFrame) return else Unit
            st.files[src.origFile]?.let { st.files[c.origFile] = it }
            st.values["style_il${src.id}"]?.let { st.values["style_il${c.id}"] = it }
        }
        cur.add(c)
        open.add(c.id)
        save(cur)
        refresh()
    }

    private fun delete(l: Layer) {
        val kids = if (l.isCanvas) ImageLayers.childrenOf(l, layers()) else emptyList()
        if (kids.isNotEmpty()) {
            // A canvas with layers: delete them too, or keep them on the card where they are.
            fun removeLayer(cur: MutableList<Layer>, x: Layer) {
                cur.removeAll { it.id == x.id }
                if (x.isText) TextLayers.removeValues(st.values, x.id) else st.values.remove("style_il${x.id}")
                st.files.remove(x.file)
                st.files.remove(x.origFile)
            }
            ThemedBuilder(activity).setTitle("Delete “${l.name}”?")
                .setMessage("It has ${kids.size} layer${if (kids.size == 1) "" else "s"} inside.")
                .setPositiveButton("Delete all") { _, _ ->
                    val cur = layers()
                    for (k in kids) removeLayer(cur, k)
                    removeLayer(cur, l)
                    save(cur)
                    refresh()
                }
                .setNeutralButton("Keep layers") { _, _ ->
                    val cur = layers()
                    val p = cur.firstOrNull { it.id == l.id }
                    if (p != null) for (k in cur.filter { it.parent == l.id }) {
                        val w = ImageLayers.toWorld(k, p)
                        k.cx = w.cx; k.cy = w.cy; k.rot = w.rot
                        k.parent = ""
                        k.z = p.z + 0.5f + k.z / 1000f
                    }
                    removeLayer(cur, l)
                    save(cur)
                    refresh()
                }
                .setNegativeButton("Cancel", null).show()
            return
        }
        ThemedBuilder(activity).setTitle("Delete “${l.name}”?")
            .setPositiveButton("Delete") { _, _ ->
                val cur = layers()
                cur.removeAll { it.id == l.id }
                if (l.isText) TextLayers.removeValues(st.values, l.id) else st.values.remove("style_il${l.id}")
                st.files.remove(l.file)
                st.files.remove(l.origFile)
                save(cur)
                refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    fun close() {
        dlg?.dismiss()
        dlg = null
    }

    fun show() {
        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg = d
        val title = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, activity.dpx(6), activity.dpx(4), activity.dpx(8)) }
        title.addView(activity.tv("Layers", 15f, HOT, true).apply { isAllCaps = true; letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        title.addView(Theme.actionPlate(activity, null) { d.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dpx(34)))
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dpx(14), activity.dpx(4), activity.dpx(14), activity.dpx(12))
            background = Theme.dialog(activity.dpx(22).toFloat(), activity.dpx(4).toFloat(), activity.dpx(52).toFloat())
        }
        // Docked like the other menus: drag the chevron in the top strip (or the title) to resize (the height is shared with them).
        val grip = View(activity)
        root.addView(grip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(14)))
        root.addView(title)
        val adds = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        adds.addView(activity.pillBtn("+  Image", PINK) { pickImage(null) }, LinearLayout.LayoutParams(0, activity.dpx(40), 1f).apply { rightMargin = activity.dpx(4) })
        adds.addView(activity.pillBtn("+  Frame", PINK) { addFrame() }, LinearLayout.LayoutParams(0, activity.dpx(40), 1f).apply { leftMargin = activity.dpx(4); rightMargin = activity.dpx(4) })
        adds.addView(activity.pillBtn("+  Text", PINK, true) { addText() }, LinearLayout.LayoutParams(0, activity.dpx(40), 1f).apply { leftMargin = activity.dpx(4) })
        root.addView(adds, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8); bottomMargin = activity.dpx(10) })
        // The list sits in a holder that clips it to the scroll area, so rows scroll under the buttons, not over them.
        // The ScrollView's own padding leaves room for the rows' shadows inside that area.
        val listHolder = android.widget.FrameLayout(activity)
        listHolder.addView(ScrollView(activity).apply { clipChildren = false; clipToPadding = false; setPadding((10 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt(), (10 * resources.displayMetrics.density).toInt(), (8 * resources.displayMetrics.density).toInt()); addView(list); Theme.unclip(this) }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(listHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        // The pill buttons' and plate's shadows reach past their rows into the panel's padding.
        Theme.noClip(root)
        listHolder.clipChildren = true
        listHolder.clipToPadding = true
        d.setContentView(root)
        d.setOnDismissListener {
            // Closed by Done or Back: the card gets its space back. Handed over to another tool (Move,
            // Layer Effects...): that tool sets the space itself.
            if (dlg === d) {
                dlg = null
                onTop(-1)
            }
        }
        val screenH = activity.resources.displayMetrics.heightPixels
        val h0 = if (Editor.dockH > 0) Editor.dockH else (screenH * 0.5f).toInt()
        d.setCanceledOnTouchOutside(false)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Touches above the panel reach the card (tap parts, pinch to zoom); only Done or Back closes it.
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h0)
            setGravity(Gravity.BOTTOM)
        }
        var startY = 0f
        var startH = 0
        val drag = View.OnTouchListener { _, ev ->
            val win = d.window
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { startY = ev.rawY; startH = win?.decorView?.height ?: h0 }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val h = (startH + (startY - ev.rawY)).toInt().coerceIn(activity.dpx(190), (screenH * 0.94f).toInt())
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

/** The small floating window shown while a layer is edited on the card. The card itself takes the touches. */
class LayerEditWindow(
    private val activity: Activity,
    private val editor: LayerEditor,
    private val title: String,
    private val save: () -> Unit,
    private val onTop: (Int) -> Unit,
    private val onDone: () -> Unit,
    /** The eraser's working picture and the original, same size; null if they can't be opened. */
    private val eraserSource: () -> Pair<android.graphics.Bitmap, android.graphics.Bitmap>? = { null },
    private val saveBitmap: (android.graphics.Bitmap) -> Unit = {},
    /** The Eraser window (from the layer's menu): erasing only, no moving or resizing. */
    private val eraseOnly: Boolean = false,
) {
    private val undo = ArrayList<Layer>()
    private var dlg: Dialog? = null

    private fun snapshot() {
        undo.add(editor.layer.copy())
        if (undo.size > 40) undo.removeAt(0)
    }

    private fun apply(f: (Layer) -> Unit) {
        snapshot()
        f(editor.layer)
        editor.changed()
        save()
    }

    fun show() {
        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg = d
        val l = editor.layer
        val readout = activity.tv("", 11f, SOFT)
        fun upd() {
            readout.text = "X ${l.cx.toInt()}   Y ${l.cy.toInt()}   W ${l.w.toInt()}   H ${l.h.toInt()}   ∠ ${l.rot.toInt()}°" +
                if (l.skewed) "   ⧄ ${Math.round(l.skx)}° / ${Math.round(l.sky)}°" else ""
        }
        editor.onBegin = { snapshot() }
        editor.onCommit = { save() }
        editor.onChange = { if (!eraseOnly) upd() }
        fun sw(name: String, on: Boolean, ch: (Boolean) -> Unit) = Switch(activity).apply {
            text = name
            setTextColor(SOFT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isChecked = on
            val checked = intArrayOf(android.R.attr.state_checked)
            thumbTintList = android.content.res.ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(Color.WHITE, Color.parseColor("#c98aae")))
            trackTintList = android.content.res.ColorStateList(arrayOf(checked, intArrayOf()), intArrayOf(HOT, Color.parseColor("#4a1a35")))
            setOnCheckedChangeListener { _, v -> ch(v) }
        }
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(activity.tv(title, 13f, HOT, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(sw("Grid", editor.grid) { editor.grid = it; editor.changed() })
        head.addView(sw("Lock", editor.lock) { editor.lock = it }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = activity.dpx(10) })
        head.addView(sw("Snap", editor.snap) { editor.snap = it }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = activity.dpx(10) })
        fun small(t: String, click: () -> Unit) = activity.pillBtn(t, PINK, false, click).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) }
        val b1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val b2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(row: LinearLayout, t: String, click: () -> Unit) = row.addView(small(t, click), LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
        add(b1, "−5°") { apply { it.rot -= 5f } }
        add(b1, "+5°") { apply { it.rot += 5f } }
        if (!l.isCanvas) {
            add(b1, "Mirror") { apply { it.mx = !it.mx } }
            add(b1, "Flip") { apply { it.fy = !it.fy } }
        }
        // Skew (Photoshop's Edit > Transform > Skew): while on, the side handles slant the layer.
        val skewBtn = small("Skew") { }
        fun skewUi() {
            skewBtn.setTextColor(if (editor.skew) Theme.onPink else PINK)
            skewBtn.background = if (editor.skew) Theme.on(cut = activity.dpx(10).toFloat()) else Theme.field(activity.dpx(10).toFloat(), activity.dpx(1).toFloat() * 1.5f)
        }
        skewBtn.setOnClickListener { editor.skew = !editor.skew; skewUi(); editor.changed() }
        skewUi()
        if (!l.isCanvas) b1.addView(skewBtn, LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
        if (l.isText) {
            // Text is not a picture to fit: Centre puts it in the middle of the card, Reset takes off rotation,
            // skew, mirror and flip (its size is its Font Size, set in the text menu).
            add(b2, "Centre") { apply { it.cx = editor.cardW / 2f; it.cy = editor.cardH / 2f } }
            add(b2, "Reset") { apply { it.rot = 0f; it.skx = 0f; it.sky = 0f; it.mx = false; it.fy = false } }
        } else if (l.isCanvas) {
            // A canvas: its layers move with it; resizing it keeps them where they are.
            add(b2, "Centre") { apply { it.cx = editor.cardW / 2f; it.cy = editor.cardH / 2f } }
        } else if (l.isFrame) {
            // A frame: how its picture sits in the box, and Pan to move the picture inside it (Fill).
            val modeBtns = ArrayList<Pair<TextView, String>>()
            val panBtn = small("Pan") { }
            fun tog(v: TextView, on: Boolean) {
                v.setTextColor(if (on) Theme.onPink else PINK)
                v.background = if (on) Theme.on(cut = activity.dpx(10).toFloat()) else Theme.field(activity.dpx(10).toFloat(), activity.dpx(1).toFloat() * 1.5f)
            }
            fun frameUi() {
                for ((b, m) in modeBtns) tog(b, l.fit == m)
                tog(panBtn, editor.pan)
            }
            for ((m, t) in listOf("fit" to "Fit", "fill" to "Fill", "stretch" to "Stretch")) {
                val b = small(t) { apply { it.fit = m }; if (m != "fill") editor.pan = false; frameUi() }
                modeBtns.add(b to m)
                b2.addView(b, LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
            }
            panBtn.setOnClickListener {
                editor.pan = !editor.pan && !editor.emptyFrame
                if (editor.pan && l.fit != "fill") apply { it.fit = "fill" }
                frameUi()
                editor.changed()
            }
            b2.addView(panBtn, LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
            frameUi()
        } else {
            add(b2, "Fit") { apply { ImageLayers.fit(it, editor.bmp.width, editor.bmp.height, editor.cardW, editor.cardH) } }
            add(b2, "Fill") { apply { it.w = editor.cardW; it.h = editor.cardH; it.cx = editor.cardW / 2f; it.cy = editor.cardH / 2f; it.rot = 0f; it.skx = 0f; it.sky = 0f } }
            add(b2, "Reset") { apply { ImageLayers.fit(it, editor.bmp.width, editor.bmp.height, editor.cardW, editor.cardH); it.mx = false; it.fy = false } }
        }
        add(b2, "Undo") {
            if (undo.isNotEmpty()) {
                val u = undo.removeAt(undo.size - 1)
                l.cx = u.cx; l.cy = u.cy; l.w = u.w; l.h = u.h; l.rot = u.rot; l.mx = u.mx; l.fy = u.fy; l.skx = u.skx; l.sky = u.sky
                l.fit = u.fit; l.px = u.px; l.py = u.py
                editor.changed()
                save()
            }
        }
        // Eraser tools (shown only while the eraser is on).
        fun paintTog(v: TextView, on: Boolean) {
            v.setTextColor(if (on) Theme.onPink else PINK)
            v.background = if (on) Theme.on(cut = activity.dpx(10).toFloat()) else Theme.field(activity.dpx(10).toFloat(), activity.dpx(1).toFloat() * 1.5f)
        }
        fun slider(name: String, max: Int, start: Int, fmt: (Int) -> String, change: (Int) -> Unit): LinearLayout {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val lab = activity.tv("$name ${fmt(start)}", 11f, SOFT)
            val sb = android.widget.SeekBar(activity).apply {
                this.max = max
                progress = start
                progressTintList = android.content.res.ColorStateList.valueOf(HOT)
                thumbTintList = android.content.res.ColorStateList.valueOf(PINK)
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                        lab.text = "$name ${fmt(p)}"
                        change(p)
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar?) {}
                    override fun onStopTrackingTouch(s: android.widget.SeekBar?) {}
                })
            }
            row.addView(lab, LinearLayout.LayoutParams(activity.dpx(100), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            return row
        }
        val er = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val erRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val bErase = small("Erase") { }
        val bRestore = small("Restore") { }
        val bUndo = small("Undo") { editor.undoErase() }
        val bRedo = small("Redo") { editor.redoErase() }
        fun modeUi() { paintTog(bErase, !editor.restore); paintTog(bRestore, editor.restore) }
        bErase.setOnClickListener { editor.restore = false; modeUi() }
        bRestore.setOnClickListener { editor.restore = true; modeUi() }
        modeUi()
        for (b in listOf(bErase, bRestore, bUndo, bRedo)) erRow.addView(b, LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
        er.addView(erRow)
        er.addView(slider("Size", 100, ((editor.brush - 4f) / 1.56f).toInt().coerceIn(0, 100), { "${(4f + it * 1.56f).toInt()}" }) { editor.brush = 4f + it * 1.56f; editor.changed() })
        er.addView(slider("Hardness", 100, editor.hardness.toInt(), { "$it" }) { editor.hardness = it.toFloat() })
        er.addView(sw("Brush above finger", editor.aboveFinger) { editor.aboveFinger = it })
        val eb = small("Eraser") { }
        lateinit var rootRef: View
        fun setEraser(on: Boolean) {
            if (on) {
                if (!editor.hasWork) {
                    val src = eraserSource() ?: return
                    editor.startErasing(src.first, src.second)
                }
                editor.eraser = true
            } else {
                editor.eraser = false
                if (editor.dirty) {
                    saveBitmap(editor.bmp)
                    editor.dirty = false
                }
            }
            b1.visibility = if (on) View.GONE else View.VISIBLE
            b2.visibility = if (on) View.GONE else View.VISIBLE
            er.visibility = if (on) View.VISIBLE else View.GONE
            paintTog(eb, on)
            editor.changed()
            rootRef.postDelayed({
                val loc = IntArray(2)
                rootRef.getLocationOnScreen(loc)
                onTop(loc[1])
            }, 150)
        }
        eb.setOnClickListener { setEraser(!editor.eraser) }
        val foot = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        foot.addView(readout, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (eraseOnly) readout.text = "Drag on the layer to erase. Use the magnifier to zoom."
        foot.addView(
            activity.pillBtn("Close", PINK, true) { done() },
            LinearLayout.LayoutParams(activity.dpx(70), activity.dpx(32)),
        )
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dpx(10), activity.dpx(8), activity.dpx(10), activity.dpx(10))
            background = Theme.dialog(activity.dpx(16).toFloat(), activity.dpx(3).toFloat())
        }
        root.addView(head)
        root.addView(b1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6) })
        root.addView(b2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(4) })
        root.addView(er, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6) })
        root.addView(foot, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6) })
        rootRef = root
        Theme.noClip(root) // the buttons' shadows reach past their rows
        d.setContentView(root)
        if (eraseOnly) {
            editor.moveLocked = true
            setEraser(true)
            if (!editor.eraser) { d.setOnShowListener { d.dismiss(); onDone() } }
        } else upd()
        d.setCancelable(false)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            val dm = activity.resources.displayMetrics
            setLayout((dm.widthPixels * 0.96f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        }
        d.show()
        root.post {
            val loc = IntArray(2)
            root.getLocationOnScreen(loc)
            onTop(loc[1])
        }
    }

    /** Done (also the phone's Back button): keeps the changes and closes. */
    fun done() {
        val d = dlg ?: return
        if (editor.dirty) { saveBitmap(editor.bmp); editor.dirty = false }
        d.dismiss()
        dlg = null
        onDone()
    }

    fun close() {
        dlg?.dismiss()
        dlg = null
    }
}

