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

/** Blend modes a layer can take, stored name to menu name. */
private val BLENDS = listOf(
    "" to "Normal", "darken" to "Darken", "multiply" to "Multiply", "colorburn" to "Color Burn",
    "lighten" to "Lighten", "screen" to "Screen", "colordodge" to "Color Dodge", "lineardodge" to "Linear Dodge (Add)",
    "overlay" to "Overlay", "softlight" to "Soft Light", "hardlight" to "Hard Light",
    "difference" to "Difference", "exclusion" to "Exclusion",
    "hue" to "Hue", "saturation" to "Saturation", "color" to "Color", "luminosity" to "Luminosity",
)

/** A column that can show the slot a dragged row will land in, under its rows. */
private class SlotLayout(context: android.content.Context) : LinearLayout(context) {
    var slot: android.graphics.RectF? = null
        set(v) { field = v; invalidate() }
    private val d = resources.displayMetrics.density
    private val fill = android.graphics.Paint().apply { color = Color.argb(70, 255, 79, 157) }
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 2 * d
        color = Theme.pink
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(7 * d, 5 * d), 0f)
    }

    init {
        orientation = VERTICAL
        clipChildren = false
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        slot?.let {
            canvas.drawRoundRect(it, 8 * d, 8 * d, fill)
            canvas.drawRoundRect(it, 8 * d, 8 * d, line)
        }
        super.dispatchDraw(canvas)
    }
}

/** Kept between panels (Move, Eraser and Layer Effects close it and open a new one): the selection and Card parts. */
private var sel: String? = null
private var partsOpen = true

/** The "Image layers" panel: a list of same-size rows, and a toolbar at the bottom for the selected one. */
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
    private val list = SlotLayout(activity)
    private var scroller: ScrollView? = null
    /** The bottom toolbar: everything that can be done to the selected row. */
    private val bar = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    /** The Artwork menu's row, unfolded. */
    private var embedOpen = false
    /** Layer ids seen at the last refresh, so a layer added from outside becomes the selected one. */
    private var known: Set<String>? = null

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

    /** A layout part's thin row in the Card parts list. */
    private fun partRow(name: String, z: Float): View {
        val key = "el:$name"
        val o = ElementOverrides.read(st.values)[name]
        val hidden = o?.hidden == true
        val opacity = o?.opacity ?: 1f
        val changed = o != null && (o.index != null || o.opacity != null)
        val on = sel == key
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dpx(14), 0, activity.dpx(2), 0)
            background = if (on) selectedBox() else CutDrawable(intArrayOf(Theme.plane2), cutTR = activity.dpx(8).toFloat())
            setOnClickListener { sel = if (on) null else key; refresh() }
        }
        row.addView(activity.tv(name + if (changed) "  •" else "", 13f, if (on) Color.WHITE else if (changed) PINK else DIM).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(activity.tv((if (!hidden && opacity < 1f) "${(opacity * 100).toInt()}% · " else "") + fmt(z), 12f, DIM, true))
        row.addView(dot(!hidden, name) {
            mutPart(name) { it.hidden = !it.hidden }
            refresh()
        }, LinearLayout.LayoutParams(activity.dpx(44), activity.dpx(36)))
        return row
    }

    private fun mutPart(name: String, f: (ElementOverrides.Ovr) -> Unit) {
        val m = ElementOverrides.read(st.values)
        val cur = m.getOrPut(name) { ElementOverrides.Ovr() }
        f(cur)
        if (cur.index != null && cur.index == layoutIndex(name)) cur.index = null
        if (cur.opacity != null && cur.opacity!! >= 0.999f) cur.opacity = null
        ElementOverrides.write(st.values, m)
        onChanged()
    }

    /** The show/hide circle at the end of a row. */
    private fun dot(on: Boolean, name: String, click: () -> Unit) = activity.tv(if (on) "●" else "○", 20f, if (on) PINK else Color.parseColor("#6f4a5f"), true).apply {
        gravity = Gravity.CENTER
        contentDescription = if (on) "Hide $name" else "Show $name"
        setOnClickListener { click() }
    }

    private fun selectedBox() = CutDrawable(intArrayOf(Color.parseColor("#43293a")), cutTR = activity.dpx(10).toFloat(), border = activity.dpx(2).toFloat(), steadyEdge = true)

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
            box.addView(embeddedRow(l))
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
        val ids = ls.map { it.id }.toSet()
        known?.let { before -> ls.lastOrNull { it.id !in before }?.let { sel = it.id } }
        known = ids
        val parts = elementRows().sortedByDescending { it.second }
        sel?.let { k -> if (if (k.startsWith("el:")) parts.none { "el:${it.first}" == k } else k !in ids) sel = null }
        // A selected layer is never folded away.
        ls.firstOrNull { it.id == sel }?.let { folded.remove(it.parent) }
        // Layers, front (highest index) first; a canvas's layers are listed under it, indented.
        val top = ImageLayers.topLevel(ls).sortedByDescending { it.z }
        if (top.isEmpty()) list.addView(activity.tv("No layers yet. Tap + Add.", 13f, DIM).apply { setPadding(activity.dpx(8), activity.dpx(10), 0, activity.dpx(10)) })
        // Each canvas goes with its layers in one block, so they are dragged together.
        val blocks = ArrayList<View>()
        val handles = ArrayList<View>()
        for (lay in top) {
            val block = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
            val row = listRow(lay, ls)
            block.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(56)).apply { if (lay.clip) leftMargin = activity.dpx(22) })
            val kids = if (lay.isCanvas && lay.id !in folded) ImageLayers.childrenOf(lay, ls).reversed() else emptyList()
            if (kids.isNotEmpty()) {
                // The canvas's layers, front first, joined to it by a pink line.
                val wrap = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
                wrap.addView(View(activity).apply { setBackgroundColor(PINK) }, LinearLayout.LayoutParams(activity.dpx(2), ViewGroup.LayoutParams.MATCH_PARENT))
                val col = SlotLayout(activity)
                val rows = kids.map { k -> listRow(k, ls) }
                for ((n, k) in kids.withIndex()) {
                    col.addView(rows[n], LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(56)).apply { topMargin = activity.dpx(4); if (k.clip) leftMargin = activity.dpx(22) })
                }
                for ((n, r) in rows.withIndex()) draggable(r, r, col, rows, n) { from, to -> dropInCanvas(kids.map { it.id }, from, to) }
                wrap.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = activity.dpx(8) })
                block.addView(wrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = activity.dpx(20) })
            }
            list.addView(block, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(4) })
            blocks.add(block)
            handles.add(row)
        }
        val topIds = top.map { it.id }
        for ((n, b) in blocks.withIndex()) draggable(handles[n], b, list, blocks, n) { from, to -> dropOnCard(topIds, from, to) }
        if (parts.isNotEmpty()) {
            list.addView(activity.tv((if (partsOpen) "▾" else "▸") + "  Card parts (${parts.size})", 13f, SOFT, true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(activity.dpx(6), 0, 0, 0)
                setOnClickListener { partsOpen = !partsOpen; refresh() }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(40)).apply { topMargin = activity.dpx(6) })
            if (partsOpen) {
                for ((name, z) in parts) list.addView(partRow(name, z), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(36)).apply { topMargin = activity.dpx(2) })
            }
        }
        Theme.noClip(list)
        refreshBar(ls, parts)
    }

    /** One layer in the list: the same size for every kind. Tapping it fills the toolbar. */
    private fun listRow(l: Layer, all: List<Layer>): View {
        val on = sel == l.id
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(activity.dpx(10), 0, activity.dpx(4), 0)
            background = if (on) selectedBox() else CutDrawable(intArrayOf(Theme.plane2), cutTR = activity.dpx(10).toFloat())
            setOnClickListener { sel = if (on) null else l.id; refresh() }
        }
        row.addView(thumb(l), LinearLayout.LayoutParams(activity.dpx(40), activity.dpx(40)))
        val inside = ImageLayers.parentOf(l, all)
        val sib = siblings(l, all)
        val sub = ArrayList<String>()
        val base = ImageLayers.clipBase(l, sib)
        when {
            l.clipPart.isNotEmpty() -> sub.add("↳ Clipped to ${l.clipPart}")
            base != null -> sub.add("↳ Clipped to ${base.name}")
            l.isText -> sub.add(if (TextLayers.isPoint(st.values, l.id)) "Point text" else "Box text")
            l.isFrame -> sub.add(if (st.files[l.file] == null) "Empty frame" else "Frame · ${l.fit.replaceFirstChar { it.uppercase() }}")
            l.isCanvas -> ImageLayers.childrenOf(l, all).size.let { n -> sub.add("Canvas · $n layer${if (n == 1) "" else "s"}") }
            else -> sub.add("Picture")
        }
        if (inside != null) sub.add("${sib.indexOfFirst { it.id == l.id } + 1} of ${sib.size}")
        if (!l.vis) sub.add("Hidden")
        if (l.opacity < 0.995f) sub.add("${(l.opacity * 100).toInt()}%")
        val mid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dpx(10), 0, activity.dpx(6), 0) }
        mid.addView(activity.tv(l.name, 14f, Color.WHITE, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
        mid.addView(activity.tv(sub.joinToString(" · "), 11f, if (on) PINK else DIM).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (l.isCanvas) {
            val shut = l.id in folded
            row.addView(activity.tv(if (shut) "▸" else "▾", 18f, PINK, true).apply {
                gravity = Gravity.CENTER
                contentDescription = if (shut) "Show the canvas's layers" else "Hide the canvas's layers"
                setOnClickListener {
                    if (!folded.remove(l.id)) {
                        folded.add(l.id)
                        if (all.any { it.id == sel && it.parent == l.id }) sel = l.id
                    }
                    refresh()
                }
            }, LinearLayout.LayoutParams(activity.dpx(40), ViewGroup.LayoutParams.MATCH_PARENT))
        }
        row.addView(dot(l.vis, l.name) {
            val cur = layers()
            cur.firstOrNull { it.id == l.id }?.let { it.vis = !it.vis }
            save(cur)
            refresh()
        }, LinearLayout.LayoutParams(activity.dpx(44), ViewGroup.LayoutParams.MATCH_PARENT))
        return row
    }

    private fun <T> moved(l: List<T>, from: Int, to: Int): List<T> = l.toMutableList().also { it.add(to, it.removeAt(from)) }

    private fun dropOnCard(frontFirst: List<String>, from: Int, to: Int) {
        val cur = layers()
        ImageLayers.restack(moved(frontFirst, from, to).mapNotNull { id -> cur.firstOrNull { it.id == id } })
        save(cur)
    }

    private fun dropInCanvas(frontFirst: List<String>, from: Int, to: Int) {
        val cur = layers()
        moved(frontFirst, from, to).reversed().forEachIndexed { i, id -> cur.firstOrNull { it.id == id }?.z = (i + 1).toFloat() }
        save(cur)
    }

    /**
     * Hold [handle] to pick up [item] (the [from]th of [items] in [group]) and drag it: it lifts off the list, the
     * others make way, and a dashed slot shows where it will land. [drop] gets the old and new position.
     */
    private fun draggable(handle: View, item: View, group: SlotLayout, items: List<View>, from: Int, drop: (Int, Int) -> Unit) {
        if (items.size < 2) return
        var dragging = false
        var lastY = 0f
        var startY = 0f
        var startScroll = 0
        var to = from
        var scrollBy = 0
        fun update() {
            val gap = (item.layoutParams as LinearLayout.LayoutParams).topMargin
            val step = item.height + gap
            val moved = lastY - startY + ((scroller?.scrollY ?: 0) - startScroll)
            val dy = moved.coerceIn((items.first().top - item.top).toFloat(), (items.last().bottom - item.bottom).toFloat())
            item.translationY = dy
            val mid = item.top + item.height / 2f + dy
            val now = items.indices.count { it != from && items[it].top + items[it].height / 2f < mid }
            if (now != to) {
                to = now
                for ((i, v) in items.withIndex()) {
                    if (i == from) continue
                    val shift = if (i in (from + 1)..to) -step else if (i in to until from) step else 0
                    v.animate().translationY(shift.toFloat()).setDuration(120).start()
                }
            }
            val y = if (to > from) items[to].bottom - item.height else items[to].top
            group.slot = android.graphics.RectF(item.left.toFloat(), y.toFloat(), item.right.toFloat(), (y + item.height).toFloat())
        }
        val autoScroll = object : Runnable {
            override fun run() {
                if (!dragging || scrollBy == 0) return
                scroller?.scrollBy(0, scrollBy)
                update()
                list.postDelayed(this, 16)
            }
        }
        fun edge() {
            val sv = scroller ?: return
            val at = IntArray(2)
            sv.getLocationOnScreen(at)
            val reach = activity.dpx(44)
            val want = if (lastY < at[1] + reach) -activity.dpx(6) else if (lastY > at[1] + sv.height - reach) activity.dpx(6) else 0
            val was = scrollBy
            scrollBy = want
            if (was == 0 && want != 0) list.post(autoScroll)
        }
        handle.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { lastY = ev.rawY; startY = ev.rawY; false }
                android.view.MotionEvent.ACTION_MOVE -> {
                    lastY = ev.rawY
                    if (dragging) { update(); edge() }
                    dragging
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val was = dragging
                    dragging = false
                    scrollBy = 0
                    if (was) {
                        group.slot = null
                        if (to != from && ev.actionMasked == android.view.MotionEvent.ACTION_UP) drop(from, to)
                        refresh()
                    }
                    was
                }
                else -> dragging
            }
        }
        handle.setOnLongClickListener {
            dragging = true
            to = from
            startY = lastY
            startScroll = scroller?.scrollY ?: 0
            handle.parent?.requestDisallowInterceptTouchEvent(true)
            handle.isPressed = false
            handle.background = selectedBox()
            // Popped out: bigger, above its neighbours, with a shadow.
            item.scaleX = 1.04f
            item.scaleY = 1.04f
            item.translationZ = activity.dpx(12).toFloat()
            Theme.lift(handle, selectedBox(), activity.dpx(12).toFloat())
            // The toolbar steps aside to give the list room.
            bar.visibility = View.GONE
            true
        }
    }

    /** The layers [l] is stacked with, back to front: its canvas's, or the card's. */
    private fun siblings(l: Layer, all: List<Layer>): List<Layer> =
        ImageLayers.parentOf(l, all)?.let { ImageLayers.childrenOf(it, all) } ?: ImageLayers.topLevel(all).sortedBy { it.z }

    private fun refreshBar(ls: List<Layer>, parts: List<Pair<String, Float>>) {
        bar.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        bar.removeAllViews()
        bar.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        val l = ls.firstOrNull { it.id == sel }
        val part = parts.firstOrNull { "el:${it.first}" == sel }
        // The toolbar is only there while a row is selected; tapping the row again puts it away.
        bar.visibility = if (l == null && part == null) View.GONE else View.VISIBLE
        if (l != null) layerTools(l, ls) else if (part != null) partTools(part.first, part.second)
        Theme.noClip(bar)
    }

    /** Name, then ▼ number ▲. [type] non-null lets the number be typed; [down]/[up] move it. */
    private fun barHead(name: String, value: String, type: ((Float) -> Unit)?, down: () -> Unit, up: () -> Unit) {
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(activity.tv(name, 14f, Color.WHITE, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun step(t: String, what: String, click: () -> Unit) = activity.pillBtn(t, PINK) { click() }.apply { contentDescription = what }
        head.addView(step("▼", "Send back", down), LinearLayout.LayoutParams(activity.dpx(44), activity.dpx(36)))
        val num: View = if (type == null) activity.tv(value, 13f, SOFT, true).apply { gravity = Gravity.CENTER } else EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
            setText(value)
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
                if (fmt(v) != value) { type(v); list.post { refresh() } }
            }
            setOnEditorActionListener { v, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { apply(); v.clearFocus(); true } else false }
            setOnFocusChangeListener { _, f -> if (!f) apply() }
        }
        head.addView(num, LinearLayout.LayoutParams(activity.dpx(56), activity.dpx(36)).apply { leftMargin = activity.dpx(6); rightMargin = activity.dpx(6) })
        head.addView(step("▲", "Bring forward", up), LinearLayout.LayoutParams(activity.dpx(44), activity.dpx(36)))
        bar.addView(head)
    }

    /** The opacity slider: [live] while dragging, [done] when let go. */
    private fun opacityRow(label: String, start: Float, live: (Int) -> Unit, done: (Int) -> Unit): View {
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val value = activity.tv("${(start * 100).toInt()}%", 12f, PINK, true).apply { gravity = Gravity.END }
        row.addView(activity.tv(label, 12f, SOFT).apply { minWidth = activity.dpx(52) })
        row.addView(SeekBar(activity).apply {
            max = 100
            progress = (start * 100).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(HOT)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    value.text = "$p%"
                    live(p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { done(s?.progress ?: 100) }
            })
        }, LinearLayout.LayoutParams(0, activity.dpx(32), 1f))
        row.addView(value, LinearLayout.LayoutParams(activity.dpx(40), ViewGroup.LayoutParams.WRAP_CONTENT))
        return row
    }

    /** One toolbar button: a symbol over its name. A null [click] greys it out. */
    private fun tool(icon: String, name: String, click: (() -> Unit)?, main: Boolean = false, lit: Boolean = false, color: Int = PINK) = TextView(activity).apply {
        text = android.text.SpannableString("$icon\n$name").apply {
            setSpan(android.text.style.AbsoluteSizeSpan(18, true), 0, icon.length, 0)
        }
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        setTextColor(if (main) Theme.onPink else color)
        val cut = activity.dpx(10).toFloat()
        background = if (main) Theme.on(cut = cut) else if (lit) selectedBox() else CutDrawable(intArrayOf(Theme.plane3), cutTR = cut)
        if (click == null) { alpha = 0.3f; isEnabled = false } else setOnClickListener { click() }
    }

    private fun toolGrid(tools: List<View>) {
        for (chunk in tools.chunked(6)) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for ((i, t) in chunk.withIndex()) row.addView(t, LinearLayout.LayoutParams(0, activity.dpx(50), 1f).apply { if (i > 0) leftMargin = activity.dpx(4) })
            bar.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(6) })
        }
    }

    private fun partTools(name: String, z: Float) {
        val o = ElementOverrides.read(st.values)[name]
        val hidden = o?.hidden == true
        barHead(name, fmt(z), { v -> mutPart(name) { it.index = v } },
            { mutPart(name) { it.index = z - 1f }; refresh() },
            { mutPart(name) { it.index = z + 1f }; refresh() })
        bar.addView(opacityRow("Opacity", o?.opacity ?: 1f, { p ->
            val m = ElementOverrides.read(st.values)
            m.getOrPut(name) { ElementOverrides.Ovr() }.opacity = if (p >= 100) null else p / 100f
            ElementOverrides.write(st.values, m)
            renderSoon()
        }, { p -> mutPart(name) { it.opacity = p / 100f }; refresh() }))
        toolGrid(listOf(
            tool(if (hidden) "●" else "○", if (hidden) "Show" else "Hide", { mutPart(name) { it.hidden = !it.hidden }; refresh() }),
            tool("↺", "Reset", if (o == null) null else { {
                val m = ElementOverrides.read(st.values)
                m.remove(name)
                ElementOverrides.write(st.values, m)
                onChanged()
                refresh()
            } }),
        ) + List(4) { View(activity) })
    }

    private fun mutLayer(id: String, f: (Layer) -> Unit) {
        val cur = layers()
        cur.firstOrNull { it.id == id }?.let(f)
        save(cur)
    }

    /** Swaps a canvas layer with the one behind (-1) or in front (+1). */
    private fun shiftInCanvas(l: Layer, d: Int) {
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

    private fun moveOut(l: Layer) {
        val cur = layers()
        val c = cur.firstOrNull { it.id == l.id } ?: return
        val p = ImageLayers.parentOf(c, cur) ?: return
        val w = ImageLayers.toWorld(c, p)
        c.cx = w.cx; c.cy = w.cy; c.rot = w.rot
        c.parent = ""
        c.z = p.z + 0.5f
        save(cur)
        refresh()
    }

    /** The picture's current box becomes a frame, so it looks the same (Fit if it still has the picture's shape). */
    private fun makeFrame(l: Layer) {
        mutLayer(l.id) { c ->
            val (bw, bh) = st.files[c.file]?.let { ImageLayers.size(it) } ?: (1 to 1)
            val same = Math.abs((c.w / c.h) / (bw.toFloat() / bh) - 1f) < 0.01f
            c.kind = "frame"
            c.fit = if (same) "fit" else "stretch"
            c.px = 0f
            c.py = 0f
        }
        refresh()
    }

    /** "+" on a canvas: a picture or text straight into it. */
    private fun addIntoCanvas(l: Layer) {
        ThemedBuilder(activity).setTitle("Add to ${l.name}")
            .setItems(arrayOf("Image", "Text")) { _, i -> if (i == 0) pickImage("canvas:" + l.id) else addTextIn(l.id) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun clipTap(l: Layer, canBelow: Boolean, canPart: Boolean) {
        if (l.clip || l.clipPart.isNotEmpty()) {
            mutLayer(l.id) { it.clip = false; it.clipPart = "" }
            refresh()
            return
        }
        fun below() { mutLayer(l.id) { it.clip = true }; refresh() }
        if (!canPart) return below()
        val parts = elementRows().sortedByDescending { it.second }
        val names = parts.map { it.first }.distinct()
        fun toPart(name: String) {
            val top = parts.filter { it.first == name }.maxOfOrNull { it.second } ?: return
            // The layer has to be in front of the part to be seen on it.
            mutLayer(l.id) { it.clipPart = name; if (it.z <= top) it.z = top + 0.5f }
            refresh()
        }
        val items = (if (canBelow) listOf("The layer below") else emptyList()) + names
        ThemedBuilder(activity).setTitle("Clip to…")
            .setItems(items.toTypedArray()) { _, i -> if (canBelow && i == 0) below() else toPart(items[i]) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun blendPick(l: Layer) {
        val labels = BLENDS.map { it.second }.toTypedArray()
        val at = BLENDS.indexOfFirst { it.first == l.blend }.coerceAtLeast(0)
        ThemedBuilder(activity).setTitle("Blend mode")
            .setSingleChoiceItems(labels, at) { dialog, i ->
                mutLayer(l.id) { it.blend = BLENDS[i].first }
                dialog.dismiss()
                refresh()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun unframe(l: Layer) {
        val b = st.files[l.file] ?: return
        val (bw, bh) = ImageLayers.size(b)
        mutLayer(l.id) { ImageLayers.unframe(it, bw, bh) }
        refresh()
    }

    private fun hasPicture(l: Layer) = !l.isText && !l.isCanvas && !(l.isFrame && st.files[l.file] == null)

    private fun effectsOn(l: Layer) = (st.values[if (l.isText) "style_${TextLayers.tm(l.id)}" else "style_il${l.id}"] ?: "auto").substringBefore('|').let { it != "auto" && it.isNotBlank() }

    /** Closes the panel to hand the screen to another tool. */
    private fun handOver(tool: () -> Unit) {
        dlg?.dismiss()
        dlg = null
        tool()
    }

    private fun layerTools(l: Layer, all: List<Layer>) {
        val inside = ImageLayers.parentOf(l, all)
        val sib = siblings(l, all)
        if (inside != null) {
            barHead(l.name, "${sib.indexOfFirst { it.id == l.id } + 1}/${sib.size}", null, { shiftInCanvas(l, -1) }, { shiftInCanvas(l, 1) })
        } else {
            barHead(l.name, fmt(l.z), { v -> mutLayer(l.id) { it.z = v } },
                { mutLayer(l.id) { it.z -= 1f }; refresh() },
                { mutLayer(l.id) { it.z += 1f }; refresh() })
        }
        bar.addView(opacityRow("Opacity", l.opacity, { p ->
            val cur = layers()
            cur.firstOrNull { it.id == l.id }?.opacity = p / 100f
            ImageLayers.write(st.values, cur)
            renderSoon()
        }, { p -> mutLayer(l.id) { it.opacity = p / 100f }; refresh() }))
        // Fill fades the layer itself and keeps its effects; a canvas is only a group, so it has none.
        if (!l.isCanvas) bar.addView(opacityRow("Fill", l.fill, { p ->
            val cur = layers()
            cur.firstOrNull { it.id == l.id }?.fill = p / 100f
            ImageLayers.write(st.values, cur)
            renderSoon()
        }, { p -> mutLayer(l.id) { it.fill = p / 100f }; refresh() }))
        val second = when {
            l.isText -> tool("T", "Text", { editText(l) })
            l.isCanvas -> tool("+", "Add", { addIntoCanvas(l) })
            else -> tool("⇄", if (hasPicture(l)) "Replace" else "Picture", { pickImage(l.id) })
        }
        val clipped = l.clip || l.clipPart.isNotEmpty()
        val canBelow = sib.takeWhile { it.id != l.id }.any { !it.clip }
        val canPart = inside == null && elementRows().isNotEmpty()
        val canEnter = inside == null && !l.isCanvas && l.id != "overframe" && all.any { it.isCanvas }
        toolGrid(listOf(
            tool("✥", "Move", { handOver { startEdit(l, layers()) } }, main = true),
            second,
            tool("↳", if (clipped) "Unclip" else "Clip", if (clipped || canBelow || canPart) { { clipTap(l, canBelow, canPart) } } else null, lit = clipped),
            tool("✦", if ((l.isText || hasPicture(l)) && effectsOn(l)) "Effects •" else "Effects", if (l.isText || hasPicture(l)) { { handOver { editEffects(l) } } } else null),
            tool("◪", "Eraser", if (hasPicture(l)) { { handOver { startErase(l, layers()) } } } else null),
            tool("◐", if (l.blend.isEmpty()) "Blend" else "Blend •", if (android.os.Build.VERSION.SDK_INT >= 29) { { blendPick(l) } } else null),
            tool("✎", "Rename", { rename(l) }),
            tool("⧉", "Copy", { duplicate(l) }),
            if (l.isFrame) tool("▢", "Unframe", if (hasPicture(l)) { { unframe(l) } } else null)
            else tool("▣", "Frame", if (l.kind == "image" && inside == null) { { makeFrame(l) } } else null),
            tool("▤", if (inside != null) "Take out" else "Canvas", if (inside != null) { { moveOut(l) } } else if (canEnter) { { moveInto(l) } } else null),
            tool("✕", "Delete", { delete(l) }, color = Color.parseColor("#ff4d6d")),
        ))
    }

    private fun fmt(v: Float) = if (v == Math.rint(v.toDouble()).toFloat()) v.toInt().toString() else String.format(java.util.Locale.US, "%.2f", v)

    /** The Artwork menu's copy of the overframe picture: no index or visibility dot (the Overframe toggle does that). */
    private fun embeddedRow(l: Layer): View {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dpx(10), activity.dpx(8), activity.dpx(10), activity.dpx(8))
            background = Theme.card(activity.dpx(14).toFloat(), activity.dpx(4).toFloat(), activity.dpx(3).toFloat(), embedOpen)
        }
        val head = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(activity.tv(if (embedOpen) "▾" else "▸", 18f, PINK, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(activity.dpx(28), activity.dpx(40)))
        head.addView(thumb(l), LinearLayout.LayoutParams(activity.dpx(44), activity.dpx(44)))
        val mid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(activity.dpx(10), 0, activity.dpx(6), 0) }
        mid.addView(activity.tv(l.name, 14f, Color.WHITE, true).apply { setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END })
        mid.addView(activity.tv("Picture · ${(l.opacity * 100).toInt()}%", 11f, DIM))
        head.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.setOnClickListener { embedOpen = !embedOpen; refresh() }
        card.addView(head)
        if (!embedOpen) return card
        card.addView(opacityRow("Picture opacity", l.opacity, { p ->
            val cur = layers()
            cur.firstOrNull { it.id == l.id }?.opacity = p / 100f
            ImageLayers.write(st.values, cur)
            renderSoon()
        }, { p -> mutLayer(l.id) { it.opacity = p / 100f }; refresh() }), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
        fun pair(a: View, b: View?) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(a, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { if (b != null) rightMargin = activity.dpx(4) })
            if (b != null) row.addView(b, LinearLayout.LayoutParams(0, activity.dpx(38), 1f).apply { leftMargin = activity.dpx(4) })
            card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dpx(8) })
        }
        pair(activity.pillBtn("Move", PINK, true) { handOver { startEdit(l, layers()) } },
            activity.pillBtn(if (hasPicture(l)) "Replace" else "Choose picture", PINK) { pickImage(l.id) })
        if (hasPicture(l)) pair(activity.pillBtn("Layer Effects" + if (effectsOn(l)) "  ●" else "", PINK) { handOver { editEffects(l) } },
            activity.pillBtn("Eraser", PINK) { handOver { startErase(l, layers()) } })
        pair(activity.pillBtn("Rename", PINK) { rename(l) }, activity.pillBtn("Delete", Color.parseColor("#ff4d6d")) { delete(l) })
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
            folded.remove(p.id)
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
            sel = nc.id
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
        sel = c.id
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

    private fun chooseAdd() {
        ThemedBuilder(activity).setTitle("Add a layer")
            .setItems(arrayOf("Image", "Frame or canvas", "Text")) { _, i ->
                when (i) {
                    0 -> pickImage(null)
                    1 -> addFrame()
                    else -> addText()
                }
            }
            .setNegativeButton("Cancel", null).show()
    }

    fun show() {
        val d = Dialog(activity)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg = d
        val title = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, activity.dpx(6), activity.dpx(4), activity.dpx(8)) }
        title.addView(activity.tv("Layers", 15f, HOT, true).apply { isAllCaps = true; letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        title.addView(activity.pillBtn("+  Add", PINK, true) { chooseAdd() }, LinearLayout.LayoutParams(activity.dpx(86), activity.dpx(34)).apply { rightMargin = activity.dpx(10) })
        title.addView(Theme.actionPlate(activity, null) { d.dismiss() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dpx(34)))
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dpx(14), activity.dpx(4), activity.dpx(14), activity.dpx(10))
            background = Theme.dialog(activity.dpx(22).toFloat(), activity.dpx(4).toFloat(), activity.dpx(52).toFloat())
        }
        // Docked like the other menus: drag the chevron in the top strip (or the title) to resize (the height is shared with them).
        val grip = View(activity)
        root.addView(grip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dpx(14)))
        root.addView(title)
        // The list sits in a holder that clips it to the scroll area, so rows scroll under the header and toolbar.
        // The ScrollView's own padding leaves room for the rows' shadows inside that area.
        val listHolder = android.widget.FrameLayout(activity)
        listHolder.addView(ScrollView(activity).apply { scroller = this; clipChildren = false; clipToPadding = false; setPadding(activity.dpx(2), activity.dpx(4), activity.dpx(2), activity.dpx(8)); addView(list); Theme.unclip(this) }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(listHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        bar.setPadding(activity.dpx(10), activity.dpx(8), activity.dpx(10), activity.dpx(8))
        bar.background = CutDrawable(intArrayOf(Theme.plane2), cutTR = activity.dpx(14).toFloat(), strip = activity.dpx(2).toFloat(), opaque = true)
        root.addView(bar)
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
                sel = null
                onTop(-1)
            }
        }
        val screenH = activity.resources.displayMetrics.heightPixels
        // Taller than the other menus by default: the toolbar needs room under the list.
        val minH = minOf(activity.dpx(380), (screenH * 0.94f).toInt())
        val h0 = maxOf(if (Editor.dockH > 0) Editor.dockH else (screenH * 0.6f).toInt(), minH)
        d.setCanceledOnTouchOutside(false)
        d.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            // Touches above the panel reach the card (tap parts, pinch to zoom); only Done or Back closes it.
            addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        }
        Side.dock(d, fit = onTop) {
            val tall = activity.resources.displayMetrics.heightPixels
            val h = if (Editor.dockH > 0) Editor.dockH else (tall * 0.6f).toInt()
            d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(h, minOf(activity.dpx(380), (tall * 0.94f).toInt())))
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
                    val h = (startH + (startY - ev.rawY)).toInt().coerceIn(minH, (activity.resources.displayMetrics.heightPixels * 0.94f).toInt())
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
        val bWand = small("Wand") { }
        lateinit var wandUi: () -> Unit
        val bUndo = small("Undo") { editor.undoErase() }
        val bRedo = small("Redo") { editor.redoErase() }
        fun modeUi() {
            paintTog(bErase, !editor.restore && !editor.wand)
            paintTog(bRestore, editor.restore && !editor.wand)
            paintTog(bWand, editor.wand)
            wandUi()
            editor.changed()
        }
        bErase.setOnClickListener { editor.restore = false; editor.wand = false; modeUi() }
        bRestore.setOnClickListener { editor.restore = true; editor.wand = false; modeUi() }
        bWand.setOnClickListener { editor.restore = false; editor.wand = true; modeUi() }
        for (b in listOf(bErase, bRestore, bWand, bUndo, bRedo)) erRow.addView(b, LinearLayout.LayoutParams(0, activity.dpx(36), 1f).apply { setMargins(activity.dpx(2), 0, activity.dpx(2), 0) })
        er.addView(erRow)
        // The brush's settings, or the wand's.
        val brushSet = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        brushSet.addView(slider("Size", 100, ((editor.brush - 4f) / 1.56f).toInt().coerceIn(0, 100), { "${(4f + it * 1.56f).toInt()}" }) { editor.brush = 4f + it * 1.56f; editor.changed() })
        brushSet.addView(slider("Hardness", 100, editor.hardness.toInt(), { "$it" }) { editor.hardness = it.toFloat() })
        brushSet.addView(sw("Brush above finger", editor.aboveFinger) { editor.aboveFinger = it })
        val wandSet = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        wandSet.addView(slider("Tolerance", 150, editor.tolerance, { "$it" }) { editor.tolerance = it })
        wandSet.addView(activity.tv("Tap a colour to erase the area of it that is joined together.", 11f, DIM))
        er.addView(brushSet)
        er.addView(wandSet)
        wandUi = {
            brushSet.visibility = if (editor.wand) View.GONE else View.VISIBLE
            wandSet.visibility = if (editor.wand) View.VISIBLE else View.GONE
        }
        modeUi()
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
        }
        d.show()
        Side.dock(d, fill = false, fit = onTop) {
            d.window?.setLayout((activity.resources.displayMetrics.widthPixels * 0.96f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            d.window?.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        }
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

