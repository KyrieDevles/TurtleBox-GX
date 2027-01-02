package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * The in-app editor of the test field. It edits the upright arrangement (a sideways screen shows the same one, scaled)
 * and saves it in the app; [reload] reopens it after the saved field has been removed.
 */
class FieldEditDialog(
    private val activity: Activity,
    private val fields: FieldFiles,
    private val reload: () -> Unit,
    private val onTest: () -> Unit,
) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
    private var field = fields.set.upright
    private var selected = ""
    private var snap = true
    private var changed = false
    private val view = EditView(activity)
    private val info = TextView(activity)
    private lateinit var snapButton: TextView

    fun show() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.ground) }
        root.addView(row(button("‹ Back") { leave() }, button("Test") { if (save()) { dialog.dismiss(); onTest() } }, button("Save", true) { if (save()) toast("Field saved") }))
        root.addView(view, LinearLayout.LayoutParams(match, 0, 1f))
        info.textSize = 12f
        info.setTextColor(Theme.label)
        info.gravity = Gravity.CENTER
        root.addView(info, LinearLayout.LayoutParams(match, wrap))
        snapButton = button("Snap: on") {
            snap = !snap
            snapButton.text = if (snap) "Snap: on" else "Snap: off"
        }
        root.addView(row(button("+ Zone", true) { add() }, button("Settings") { settings() }, button("Copy") { copy() }))
        root.addView(row(snapButton, button("Delete") { delete() }, button("More") { more() }))
        dialog.setContentView(root, ViewGroup.LayoutParams(match, match))
        dialog.window?.setLayout(match, match)
        dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK) {
                if (ev.action == KeyEvent.ACTION_UP) leave()
                true
            } else false
        }
        refresh()
        dialog.show()
        fields.problem?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
    }

    private fun button(text: String, filled: Boolean = false, onClick: () -> Unit) = TextView(activity).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) Theme.onPink else Theme.text)
        background = if (filled) Theme.on(cut = dp(8).toFloat()) else Theme.off(cut = dp(8).toFloat())
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(activity).apply {
        setPadding(dp(5), dp(4), dp(5), dp(4))
        views.forEach { addView(it, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }) }
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()

    private fun zone() = field.zones.firstOrNull { it.id == selected }

    private fun refresh() {
        val z = zone()
        info.text = if (z == null) "Tap a zone to select it. Drag to move it." else "${name(z)} · drag to move; side dots stretch one way, corner dots both"
        view.invalidate()
    }

    private fun name(z: FieldLayout.Zone) = z.label.ifEmpty { z.id }

    private fun widthOf(z: FieldLayout.Zone) = if (z.width > 0f) z.width else if (Math.abs(z.angle % 180f) == 90f) field.cardHeight else field.cardWidth
    private fun heightOf(z: FieldLayout.Zone) = if (z.height > 0f) z.height else if (Math.abs(z.angle % 180f) == 90f) field.cardWidth else field.cardHeight

    /** The zone's drawn box. A card-sized sideways zone is centred on the card slot that [FieldLayout.Zone.x] names. */
    private fun boxOf(z: FieldLayout.Zone): RectF {
        val w = widthOf(z)
        val h = heightOf(z)
        val cx = z.x + (if (z.width > 0f) z.width else field.cardWidth) / 2
        val cy = z.y + (if (z.height > 0f) z.height else field.cardHeight) / 2
        return RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    private fun put(z: FieldLayout.Zone) {
        field = field.with(field.zones.map { if (it.id == z.id) z else it })
        changed = true
        refresh()
    }

    private fun freeId(): String = generateSequence(1) { it + 1 }.map { "z$it" }.first { id -> field.zones.none { it.id == id } }

    private fun add() {
        val standard = FieldLayout.IDS.filter { id -> field.zones.none { it.id == id } && !id.startsWith(Duel.OPPONENT) }
        val own = listOf("A slot (cards stack in place)", "A pile (opens as a page)", "A row (cards spread out)", "An open area (cards stay where dropped)")
        ThemedBuilder(activity).setTitle("Add a zone")
            .setItems((own + standard.map { "Yu-Gi-Oh: ${standardName(it)}" }).toTypedArray()) { _, i ->
                val x = (field.width - field.cardWidth) / 2
                val y = (field.height - field.cardHeight) / 2
                val id: String
                val zone = if (i < own.size) {
                    id = freeId()
                    val kind = FieldLayout.KINDS[i]
                    val row = kind == FieldLayout.ROW
                    val open = kind == FieldLayout.FREE
                    val w = if (open) field.width * 0.8f else if (row) minOf(field.width, field.cardWidth * 4) else field.cardWidth
                    val h = if (open) maxOf(field.cardHeight, field.height * 0.4f) else field.cardHeight
                    FieldLayout.Zone(
                        id, (field.width - w) / 2, (field.height - h) / 2, listOf("Slot", "Pile", "Row", "Open area")[i], "#4da3ff", 1f, 0f, false, 0f, "",
                        kind, if (row || open) w else 0f, if (open) h else 0f, sideways = open,
                    )
                } else {
                    id = standard[i - own.size]
                    FieldLayout.Zone(id, x, y, standardName(id), "#9a9a9a", 1f, if (id == Duel.BANISHED) -90f else 0f, false, 0f, "")
                }
                field = field.with(field.zones + zone)
                selected = id
                changed = true
                refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun standardName(id: String) = when (id) {
        Duel.DECK -> "Deck"
        Duel.EXTRA -> "Extra"
        Duel.GY -> "GY"
        Duel.BANISHED -> "Banished"
        Duel.FIELD -> "Field"
        in Duel.EMZ -> "EMZ " + id.takeLast(1)
        in Duel.MONSTERS -> "Monster " + id.drop(1)
        else -> "Spell " + id.drop(1)
    }

    private fun settings() {
        val z = zone() ?: return toast("Select a zone first")
        val items = arrayListOf<Pair<String, () -> Unit>>()
        items.add("Name: ${name(z)}" to { rename(z) })
        val colors = listOf("Grey" to "#9a9a9a", "Blue" to "#4da3ff", "Red" to "#ff7a6b", "Green" to "#5fd0a0", "Purple" to "#b08cff", "Yellow" to "#ffc24b", "White" to "#ffffff")
        val color = colors.indexOfFirst { it.second.equals(z.color, true) }
        items.add("Colour: ${colors.getOrNull(color)?.first ?: "own"}" to { put(z.copy(color = colors[(color + 1) % colors.size].second)); settings() })
        if (z.kind.isNotEmpty()) {
            val kinds = mapOf(FieldLayout.SLOT to "Slot", FieldLayout.PILE to "Pile", FieldLayout.ROW to "Row", FieldLayout.FREE to "Open area")
            items.add("Type: ${kinds[z.kind]}" to { put(z.copy(kind = FieldLayout.KINDS[(FieldLayout.KINDS.indexOf(z.kind) + 1) % FieldLayout.KINDS.size])); settings() })
            items.add("Cards enter: ${if (z.faceDown) "face-down" else "as they are"}" to { put(z.copy(faceDown = !z.faceDown)); settings() })
            if (z.kind != FieldLayout.PILE) items.add("Tapping can turn sideways: ${if (z.sideways) "yes" else "no"}" to { put(z.copy(sideways = !z.sideways)); settings() })
        }
        ThemedBuilder(activity).setTitle("Zone settings")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setPositiveButton("Done", null).show()
    }

    private fun rename(z: FieldLayout.Zone) {
        val input = EditText(activity).apply { setText(z.label); setSingleLine(); setSelection(text.length) }
        ThemedBuilder(activity).setTitle("Zone name").setView(input)
            .setPositiveButton("OK") { _, _ -> put(z.copy(label = input.text.toString().trim())) }
            .setNegativeButton("Cancel", null).show()
    }

    /** A copy is always a zone of one's own: the standard ids exist only once. */
    private fun copy() {
        val z = zone() ?: return toast("Select a zone first")
        if (z.id.removePrefix(Duel.OPPONENT) in Duel.PILES && z.kind.isEmpty()) return toast("Add a pile of your own with + Zone")
        val id = freeId()
        val x = minOf(field.width - widthOf(z), z.x + field.cardWidth / 2).coerceAtLeast(0f)
        val y = minOf(field.height - heightOf(z), z.y + field.cardHeight / 4).coerceAtLeast(0f)
        field = field.with(
            field.zones + z.copy(id = id, x = x, y = y, kind = z.kind.ifEmpty { FieldLayout.SLOT }, sideways = z.sideways || Duel.isMonsterZone(z.id), turned = false, box = 0f),
        )
        selected = id
        changed = true
        refresh()
    }

    private fun delete() {
        val z = zone() ?: return toast("Select a zone first")
        if (z.id == Duel.DECK) return toast("The deck has to stay")
        field = field.with(field.zones.filter { it.id != z.id })
        selected = ""
        changed = true
        refresh()
    }

    private fun more() {
        val items = arrayListOf<Pair<String, () -> Unit>>(
            "Smaller cards" to { resizeCards(0.9f) },
            "Bigger cards" to { resizeCards(1.1f) },
            "Start empty (only the deck)" to {
                val deck = field.zones.firstOrNull { it.id == Duel.DECK }
                    ?: FieldLayout.Zone(Duel.DECK, field.width - field.cardWidth, field.height - field.cardHeight, "Deck", "#ffc24b", 1f, 0f, false, 0f, "")
                field = field.with(listOf(deck))
                selected = ""
                changed = true
                refresh()
            },
        )
        if (fields.edited) items.add("Remove my saved field" to {
            ThemedBuilder(activity).setTitle("Remove the saved field?")
                .setMessage("The test goes back to field.xml in your folder, or the built-in field.")
                .setPositiveButton("Remove") { _, _ ->
                    FieldFiles.forget(activity)
                    dialog.dismiss()
                    reload()
                }.setNegativeButton("Cancel", null).show()
        })
        ThemedBuilder(activity).setTitle("Field")
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun resizeCards(by: Float) {
        val w = (field.cardWidth * by).coerceIn(field.width / 30, field.width / 4)
        field = field.with(field.zones, w, field.cardHeight * (w / field.cardWidth))
        changed = true
        refresh()
    }

    private fun save(): Boolean = try {
        FieldFiles.save(activity, field)
        changed = false
        true
    } catch (e: java.io.IOException) {
        toast("Not saved: ${e.message}")
        false
    }

    private fun leave() {
        if (!changed) return dialog.dismiss()
        ThemedBuilder(activity).setTitle("Leave without saving?")
            .setPositiveButton("Leave") { _, _ -> dialog.dismiss() }
            .setNegativeButton("Cancel", null).show()
    }

    /** The field with its zones: drag one to move it, drag the selected one's side or corner dots to stretch it. */
    private inner class EditView(context: Context) : View(context) {
        private var scale = 1f
        private var originX = 0f
        private var originY = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var start: FieldLayout.Zone? = null
        /** The edges being dragged: -1 left / top, 1 right / bottom, 0 none. */
        private var edgeX = 0
        private var edgeY = 0
        private var downX = 0f
        private var downY = 0f

        private fun screen(r: RectF) = RectF(originX + r.left * scale, originY + r.top * scale, originX + r.right * scale, originY + r.bottom * scale)

        /** The four corners and four sides, each with the edges it moves. */
        private fun handles(r: RectF): List<Triple<Int, Int, Pair<Float, Float>>> =
            listOf(-1, 0, 1).flatMap { hx ->
                listOf(-1, 0, 1).filter { hx != 0 || it != 0 }.map { hy ->
                    Triple(hx, hy, Pair(r.centerX() + hx * r.width() / 2, r.centerY() + hy * r.height() / 2))
                }
            }

        override fun onDraw(canvas: Canvas) {
            val edge = dp(10).toFloat()
            scale = minOf((width - 2 * edge) / field.width, (height - 2 * edge) / field.height)
            originX = (width - field.width * scale) / 2
            originY = (height - field.height * scale) / 2
            paint.style = Paint.Style.FILL
            paint.color = try { Color.parseColor(field.background) } catch (e: IllegalArgumentException) { Theme.ground }
            canvas.drawRect(screen(RectF(0f, 0f, field.width, field.height)), paint)
            for (p in field.images) {
                val bmp = fields.picture(p.src) ?: continue
                paint.color = Color.WHITE
                canvas.drawBitmap(bmp, null, screen(RectF(p.x, p.y, p.x + p.width, p.y + p.height)), paint)
            }
            for (z in field.zones.sortedBy { it.kind != FieldLayout.FREE }) {
                val r = screen(boxOf(z))
                val c = try { Color.parseColor(z.color) } catch (e: IllegalArgumentException) { Color.GRAY }
                paint.style = Paint.Style.FILL
                paint.color = c
                paint.alpha = if (z.id == selected) 130 else 70
                canvas.drawRect(r, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (if (z.id == selected) 3f else 1.5f) * density
                paint.color = if (z.id == selected) Color.WHITE else c
                canvas.drawRect(r, paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                paint.textSize = 9 * density
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(name(z), r.centerX(), r.centerY() + 3 * density, paint)
            }
            // Over every zone, so a neighbour never hides a handle.
            zone()?.let { z ->
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                for ((_, _, at) in handles(screen(boxOf(z)))) canvas.drawCircle(at.first, at.second, 5 * density, paint)
            }
        }

        /** To a grid of a sixteenth of a card, and to another zone's edge or centre line when that is close. */
        private fun snapped(v: Float, size: Float, others: List<Pair<Float, Float>>): Float {
            if (!snap) return v
            val reach = dp(8) / scale
            var best = v
            var far = reach
            for ((at, length) in others) for (to in listOf(at, at + length / 2 - size / 2, at + length - size)) {
                if (Math.abs(to - v) < far) {
                    far = Math.abs(to - v)
                    best = to
                }
            }
            if (far < reach) return best
            val grid = field.cardWidth / 16
            return Math.round(v / grid) * grid
        }

        @Suppress("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    val box = zone()?.let { screen(boxOf(it)) }
                    fun far(x: Float, y: Float) = Math.hypot((e.x - x).toDouble(), (e.y - y).toDouble())
                    // The nearest handle, unless the finger is closer to the middle: a small zone can still be moved.
                    val handle = box?.let { r -> handles(r).minByOrNull { far(it.third.first, it.third.second) } }
                        ?.takeIf { far(it.third.first, it.third.second) < dp(20) && far(it.third.first, it.third.second) < far(box.centerX(), box.centerY()) }
                    edgeX = handle?.first ?: 0
                    edgeY = handle?.second ?: 0
                    // The smallest zone under the finger, so a large area never covers the zones inside it.
                    if (handle == null) selected = field.zones.filter { screen(boxOf(it)).contains(e.x, e.y) }
                        .minByOrNull { widthOf(it) * heightOf(it) }?.id ?: ""
                    start = zone()
                    refresh()
                }
                MotionEvent.ACTION_MOVE -> {
                    val from = start ?: return true
                    if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) < dp(4)) return true
                    val dx = (e.x - downX) / scale
                    val dy = (e.y - downY) / scale
                    val others = field.zones.filter { it.id != from.id }.map { boxOf(it) }
                    val box = boxOf(from)
                    if (edgeX != 0 || edgeY != 0) {
                        // Only the dragged edges move; the opposite ones stay where they are.
                        val minW = field.cardWidth / 2
                        val minH = field.cardHeight / 2
                        val r = RectF(box)
                        if (edgeX < 0) r.left = snapped(box.left + dx, 0f, others.map { it.left to it.width() }).coerceIn(0f, maxOf(0f, box.right - minW))
                        if (edgeX > 0) r.right = snapped(box.right + dx, 0f, others.map { it.left to it.width() }).coerceIn(minOf(field.width, box.left + minW), field.width)
                        if (edgeY < 0) r.top = snapped(box.top + dy, 0f, others.map { it.top to it.height() }).coerceIn(0f, maxOf(0f, box.bottom - minH))
                        if (edgeY > 0) r.bottom = snapped(box.bottom + dy, 0f, others.map { it.top to it.height() }).coerceIn(minOf(field.height, box.top + minH), field.height)
                        put(from.copy(x = r.left, y = r.top, width = r.width(), height = r.height()))
                    } else {
                        val left = snapped(box.left + dx, box.width(), others.map { it.left to it.width() }).coerceIn(0f, maxOf(0f, field.width - box.width()))
                        val top = snapped(box.top + dy, box.height(), others.map { it.top to it.height() }).coerceIn(0f, maxOf(0f, field.height - box.height()))
                        put(from.copy(x = from.x + left - box.left, y = from.y + top - box.top))
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> start = null
            }
            return true
        }
    }
}
