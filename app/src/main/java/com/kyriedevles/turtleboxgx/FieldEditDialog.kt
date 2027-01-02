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
    private val folder: android.net.Uri? = null,
) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
    private var field = fields.set.upright
    private var selected = ""
    /** The open Move window and the tool behind it; null while zones are only selected and dragged. */
    private var mover: LayerEditWindow? = null
    private var tool: LayerEditor? = null
    private var covered = 0
    private var changed = false
    /** The saved field being edited, "" until it is first saved. */
    private var fieldName = fields.name
    private var wantedPicture = ""
    private val view = EditView(activity)
    private val info = TextView(activity)
    fun show() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.ground) }
        root.addView(row(button("‹ Back") { leave() }, button("Test") { mover?.done(); if (save()) { dialog.dismiss(); onTest() } }, button("Save", true) { mover?.done(); if (save()) toast("Saved as $fieldName") }))
        root.addView(view, LinearLayout.LayoutParams(match, 0, 1f))
        info.textSize = 12f
        info.setTextColor(Theme.label)
        info.gravity = Gravity.CENTER
        root.addView(info, LinearLayout.LayoutParams(match, wrap))
        root.addView(row(button("+ Zone", true) { mover?.done(); add() }, button("Move") { move() }, button("Settings") { mover?.done(); settings() }))
        root.addView(row(button("Copy") { mover?.done(); copy() }, button("Delete") { mover?.done(); delete() }, button("More") { mover?.done(); more() }))
        dialog.setContentView(root, ViewGroup.LayoutParams(match, match))
        dialog.window?.setLayout(match, match)
        dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK) {
                if (ev.action == KeyEvent.ACTION_UP) mover?.done() ?: leave()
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
        info.text = if (z == null) "Tap a zone to select it. Drag to move it." else "${name(z)} · drag to move; Move to stretch or turn it"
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

    /** The layers' Move window on the selected zone: handles, rotation, pinch, Grid, Lock and Snap. */
    private fun move() {
        if (mover != null) return
        val z = zone() ?: return toast("Select a zone first")
        val box = boxOf(z)
        // A "canvas" layer gets the window without the picture buttons (Mirror, Flip, Skew, Fit, Fill).
        val layer = Layer(z.id, name(z), 0f, cx = box.centerX(), cy = box.centerY(), w = box.width(), h = box.height(), rot = z.rot, kind = "canvas")
        val editor = LayerEditor(layer, android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888), field.width, field.height)
        editor.lock = false
        val others = field.zones.filter { it.id != z.id }.map { boxOf(it) }
        editor.snapX = others.flatMap { listOf(it.left, it.centerX(), it.right) }.toFloatArray()
        editor.snapY = others.flatMap { listOf(it.top, it.centerY(), it.bottom) }.toFloatArray()
        editor.redraw = { view.invalidate() }
        tool = editor
        val window = LayerEditWindow(
            activity, editor, "Move · ${name(z)}",
            save = { field.zones.firstOrNull { it.id == z.id }?.let { fit(it, layer) } },
            onTop = { top ->
                val at = IntArray(2)
                view.getLocationOnScreen(at)
                covered = (at[1] + view.height - top).coerceIn(0, view.height / 2)
                view.invalidate()
            },
            onDone = {
                field.zones.firstOrNull { it.id == z.id }?.let { fit(it, layer) }
                tool = null
                mover = null
                covered = 0
                refresh()
            },
        )
        mover = window
        window.show()
    }

    /** Takes the zone's place, size and turn from the Move window's layer. */
    private fun fit(z: FieldLayout.Zone, l: Layer) {
        val old = boxOf(z)
        if (Math.abs(l.cx - old.centerX()) < 0.01f && Math.abs(l.cy - old.centerY()) < 0.01f &&
            Math.abs(l.w - old.width()) < 0.01f && Math.abs(l.h - old.height()) < 0.01f && l.rot == z.rot
        ) return
        // A card-sized zone stays card-sized unless it was stretched, so it still follows the card size.
        val sized = z.width > 0f || z.height > 0f || Math.abs(l.w - old.width()) >= 0.5f || Math.abs(l.h - old.height()) >= 0.5f
        val w = if (sized) l.w else 0f
        val h = if (sized) l.h else 0f
        put(z.copy(x = l.cx - (if (sized) w else field.cardWidth) / 2, y = l.cy - (if (sized) h else field.cardHeight) / 2, width = w, height = h, rot = l.rot % 360f))
    }

    private fun freeId(): String = generateSequence(1) { it + 1 }.map { "z$it" }.first { id -> field.zones.none { it.id == id } }

    private fun add() {
        val standard = FieldLayout.IDS.filter { id -> field.zones.none { it.id == id } && !id.startsWith(Duel.OPPONENT) }
        val own = listOf(
            "A slot (cards stack in place)", "A pile (opens as a page)", "A row (cards spread out)", "An open area (cards stay where dropped)",
            "A grid (cards in lines)", "A fan (cards held in an arc)",
        )
        ThemedBuilder(activity).setTitle("Add a zone")
            .setItems((own + standard.map { "Yu-Gi-Oh: ${standardName(it)}" }).toTypedArray()) { _, i ->
                val x = (field.width - field.cardWidth) / 2
                val y = (field.height - field.cardHeight) / 2
                val id: String
                val zone = if (i < own.size) {
                    id = freeId()
                    val kind = FieldLayout.KINDS[i]
                    val wide = kind in FieldLayout.SPREAD
                    val high = kind == FieldLayout.FREE || kind == FieldLayout.GRID
                    val w = when {
                        kind == FieldLayout.FREE -> field.width * 0.8f
                        wide -> minOf(field.width, field.cardWidth * 4)
                        else -> field.cardWidth
                    }
                    val h = if (high) maxOf(field.cardHeight, field.height * 0.4f) else field.cardHeight
                    FieldLayout.Zone(
                        id, (field.width - w) / 2, (field.height - h) / 2, listOf("Slot", "Pile", "Row", "Open area", "Grid", "Fan")[i], "#4da3ff", 1f, 0f,
                        false, 0f, "", kind, if (wide) w else 0f, if (high) h else if (wide) field.cardHeight else 0f, sideways = kind == FieldLayout.FREE,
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
            val kinds = mapOf(FieldLayout.SLOT to "Slot", FieldLayout.PILE to "Pile", FieldLayout.ROW to "Row", FieldLayout.FREE to "Open area", FieldLayout.GRID to "Grid", FieldLayout.FAN to "Fan")
            items.add("Type: ${kinds[z.kind]}" to { put(z.copy(kind = FieldLayout.KINDS[(FieldLayout.KINDS.indexOf(z.kind) + 1) % FieldLayout.KINDS.size])); settings() })
            items.add("Cards enter: ${if (z.faceDown) "face-down" else "as they are"}" to { put(z.copy(faceDown = !z.faceDown)); settings() })
            if (z.kind != FieldLayout.PILE) items.add("Tapping can turn sideways: ${if (z.sideways) "yes" else "no"}" to { put(z.copy(sideways = !z.sideways)); settings() })
        }
        val shade = listOf(1f, 0.5f, 0f)
        val at = shade.indexOfFirst { Math.abs(it - z.opacity) < 0.01f }
        items.add("Zone shading: ${Math.round(z.opacity * 100)}%" to { put(z.copy(opacity = shade[(at + 1) % shade.size])); settings() })
        if (z.kind != FieldLayout.PILE && z.id.removePrefix(Duel.OPPONENT) !in Duel.PILES) {
            items.add("Cards enter turned: ${turnName(z.enter)}" to { pickEnter(z) })
            items.add("Tapping switches: ${if (z.tap.isEmpty()) "usual" else "own list"}" to { pickTap(z) })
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

    private val turns = listOf(
        "Upright" to 0, "Tapped right" to 90, "Upside down" to 180, "Tapped left" to Duel.DEFENSE,
        "Tilted right" to 45, "135°" to 135, "225°" to 225, "Tilted left" to 315,
    )

    private fun turnName(turn: Int) = turns.firstOrNull { it.second == turn }?.first ?: "$turn°"

    private fun menu(title: String, items: List<Pair<String, () -> Unit>>) {
        ThemedBuilder(activity).setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun ask(title: String, start: String, number: Boolean = false, done: (String) -> Unit) {
        val input = EditText(activity).apply {
            setText(start)
            setSingleLine()
            if (number) inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            setSelection(text.length)
        }
        ThemedBuilder(activity).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun pickEnter(z: FieldLayout.Zone) = menu("Cards enter turned", turns.map { (label, turn) -> label to { put(z.copy(enter = turn)); settings() } })

    /** The positions a tap goes through, in the order listed. */
    private fun pickTap(z: FieldLayout.Zone) {
        val all = turns.map { (label, turn) -> label to "$turn" } + turns.map { (label, turn) -> "$label, face-down" to "${turn}d" }
        val now = z.tap.split(',').map { it.trim() }.toSet()
        val picked = BooleanArray(all.size) { all[it].second in now }
        ThemedBuilder(activity).setTitle("Tap switches between")
            .setMultiChoiceItems(all.map { it.first }.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("OK") { _, _ -> put(z.copy(tap = all.filterIndexed { i, _ -> picked[i] }.joinToString(",") { it.second })) }
            .setNeutralButton("Usual") { _, _ -> put(z.copy(tap = "")) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun more() {
        val items = arrayListOf<Pair<String, () -> Unit>>(
            "Fields (save as, open, rename)…" to { fieldsMenu() },
            "Game setup…" to { setupMenu() },
            "Custom buttons…" to { buttonsMenu() },
            "Playmat picture…" to { pictureMenu("mat") },
            "Card back picture…" to { pictureMenu("back") },
            "Share this field as a file" to { export() },
            "Open a shared field file" to { choose(REQ_IMPORT, "*/*") },
            "Smaller cards" to { resizeCards(0.9f) },
            "Bigger cards" to { resizeCards(1.1f) },
            "Start empty (only the deck)" to {
                val deck = field.zones.firstOrNull { it.id == Duel.DECK }
                    ?: FieldLayout.Zone(Duel.DECK, field.width - field.cardWidth, field.height - field.cardHeight, "Deck", "#ffc24b", 1f, 0f, false, 0f, "")
                selected = ""
                update(field.with(listOf(deck)))
            },
        )
        menu("Field", items)
    }

    private fun update(next: FieldLayout) {
        field = next
        changed = true
        refresh()
    }

    // ---- saved fields ----

    private fun unlessUnsaved(action: () -> Unit) {
        if (!changed) return action()
        ThemedBuilder(activity).setTitle("Drop the unsaved changes?")
            .setPositiveButton("Drop") { _, _ -> action() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun reopen(name: String) {
        FieldFiles.use(activity, name)
        dialog.dismiss()
        reload()
    }

    private fun fieldsMenu() {
        val items = arrayListOf<Pair<String, () -> Unit>>()
        for (name in FieldFiles.saved(activity)) items.add((if (name == fieldName) "● " else "Open ") + name to { unlessUnsaved { reopen(name) } })
        items.add("Save as a new field…" to {
            ask("Field's name", FieldFiles.freeName(activity, fieldName.ifEmpty { "My field" })) { typed ->
                fieldName = FieldFiles.freeName(activity, typed)
                if (save()) toast("Saved as $fieldName")
            }
        })
        if (fieldName.isNotEmpty()) {
            items.add("Rename “$fieldName”…" to {
                ask("New name", fieldName) { typed ->
                    val old = fieldName
                    if (FieldFiles.clean(typed) != old && typed.isNotEmpty()) {
                        fieldName = FieldFiles.freeName(activity, typed)
                        if (save()) FieldFiles.delete(activity, old) else fieldName = old
                        FieldFiles.use(activity, fieldName)
                    }
                }
            })
            items.add("Delete “$fieldName”" to {
                ThemedBuilder(activity).setTitle("Delete “$fieldName”?")
                    .setPositiveButton("Delete") { _, _ ->
                        FieldFiles.delete(activity, fieldName)
                        dialog.dismiss()
                        reload()
                    }.setNegativeButton("Cancel", null).show()
            })
        }
        items.add("Use field.xml or the built-in field" to { unlessUnsaved { reopen("") } })
        menu("Fields", items)
    }

    // ---- game setup and buttons ----

    private fun setup(next: FieldLayout.Setup) = update(field.with(setup = next))

    private fun setupMenu() {
        val s = field.setup
        fun list(text: String) = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        menu(
            "Game setup",
            listOf(
                "Starting score: ${s.life}" to { ask("Starting score", "${s.life}", true) { v -> v.toIntOrNull()?.let { setup(s.copy(life = it)) }; setupMenu() } },
                "Opening hand: ${s.hand}" to { ask("Cards in the opening hand", "${s.hand}", true) { v -> v.toIntOrNull()?.let { setup(s.copy(hand = it.coerceIn(0, 60))) }; setupMenu() } },
                "Turn phases" to { ask("Phases, separated by commas", s.phases.joinToString(", ")) { v -> setup(s.copy(phases = list(v).ifEmpty { FieldLayout.Setup().phases })); setupMenu() } },
                "Table counters" to { ask("Names, separated by commas", s.trackers.joinToString(", ")) { v -> setup(s.copy(trackers = list(v))); setupMenu() } },
                "Steps at the start (${s.start.size})" to { steps("At the start", { field.setup.start }) { setup(field.setup.copy(start = it)) } },
            ),
        )
    }

    private fun buttonsMenu() {
        val items = field.buttons.mapIndexed { i, b -> "${b.name} (${b.steps.size} steps)" to { buttonMenu(i) } }
        menu(
            "Custom buttons",
            items + ("+ New button" to {
                ask("Button's name", "Mill 3") { name ->
                    update(field.with(buttons = field.buttons + FieldLayout.Button(name.ifEmpty { "Button" }, emptyList())))
                    buttonMenu(field.buttons.size - 1)
                }
            }),
        )
    }

    private fun buttonMenu(i: Int) {
        val b = field.buttons.getOrNull(i) ?: return
        fun change(next: FieldLayout.Button) = update(field.with(buttons = field.buttons.mapIndexed { at, old -> if (at == i) next else old }))
        menu(
            b.name,
            listOf(
                "Steps (${b.steps.size})" to { steps(b.name, { field.buttons[i].steps }) { change(field.buttons[i].copy(steps = it)) } },
                "Rename…" to { ask("Button's name", b.name) { if (it.isNotEmpty()) change(b.copy(name = it)); buttonMenu(i) } },
                "Delete" to { update(field.with(buttons = field.buttons.filterIndexed { at, _ -> at != i })) },
            ),
        )
    }

    private fun places() = listOf(Duel.HAND to "Hand") + field.zones.filter { it.usable }.map { it.id to name(it) }

    private fun placeName(id: String) = places().firstOrNull { it.first == id }?.second ?: id

    private fun describe(s: FieldLayout.Step): String {
        val many = if (s.count <= 0) "all" else "${s.count}"
        return when (s.action) {
            "shuffle" -> "Shuffle ${placeName(s.from)}"
            "untap" -> "Untap all"
            "life" -> "Score ${if (s.count > 0) "+" else ""}${s.count}"
            else -> "${if (s.action == "random") "Random " else ""}$many: ${placeName(s.from)} → ${placeName(s.to)}${if (s.down) ", face-down" else ""}"
        }
    }

    private fun steps(title: String, read: () -> List<FieldLayout.Step>, write: (List<FieldLayout.Step>) -> Unit) {
        fun again() = steps(title, read, write)
        fun add(step: FieldLayout.Step) {
            write(read() + step)
            again()
        }
        val items = read().mapIndexed { i, s ->
            "${i + 1}. ${describe(s)}" to {
                menu(
                    describe(s),
                    listOf(
                        "Move up" to {
                            if (i > 0) write(read().toMutableList().also { java.util.Collections.swap(it, i, i - 1) })
                            again()
                        },
                        "Remove" to { write(read().filterIndexed { at, _ -> at != i }); again() },
                    ),
                )
            }
        }
        fun movement(action: String, down: Boolean) {
            menu("From", places().map { (from, label) ->
                label to {
                    menu("To", places().filter { it.first != from }.map { (to, toLabel) ->
                        toLabel to {
                            ask("How many cards? (0: all)", "1", true) { n -> add(FieldLayout.Step(action, n.toIntOrNull()?.coerceAtLeast(0) ?: 1, from, to, down)) }
                        }
                    })
                }
            })
        }
        val more = listOf(
            "+ Move cards" to { movement("move", false) },
            "+ Move cards face-down" to { movement("move", true) },
            "+ Move random cards" to { movement("random", false) },
            "+ Shuffle" to { menu("Shuffle", places().map { (id, label) -> label to { add(FieldLayout.Step("shuffle", 0, id)) } }) },
            "+ Untap all" to { add(FieldLayout.Step("untap")) },
            "+ Change the score" to { ask("Add (use - to take away)", "-1000", true) { n -> n.toIntOrNull()?.let { add(FieldLayout.Step("life", it)) } } },
        )
        menu(title, items + more)
    }

    // ---- pictures and files ----

    private fun pictureMenu(kind: String) {
        menu(
            if (kind == "mat") "Playmat picture" else "Card back picture",
            listOf(
                "Pick a picture…" to { wantedPicture = kind; choose(REQ_PICTURE, "image/*") },
                (if (kind == "mat") "No playmat picture" else "Default card back") to {
                    update(if (kind == "mat") field.with(images = emptyList()) else field.with(back = ""))
                },
            ),
        )
    }

    private fun choose(request: Int, type: String) {
        val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType(type)
        try { activity.startActivityForResult(intent, request) } catch (e: android.content.ActivityNotFoundException) { toast("No file picker found") }
    }

    private fun export() {
        val intent = android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE)
            .setType("application/zip").putExtra(android.content.Intent.EXTRA_TITLE, "${fieldName.ifEmpty { "field" }}.zip")
        try { activity.startActivityForResult(intent, REQ_EXPORT) } catch (e: android.content.ActivityNotFoundException) { toast("No file picker found") }
    }

    /** What the file picker came back with. */
    fun result(request: Int, uri: android.net.Uri) {
        try {
            when (request) {
                REQ_PICTURE -> {
                    val picture = "$wantedPicture-${System.currentTimeMillis()}.png"
                    val file = java.io.File(FieldFiles.pictureDir(activity).apply { mkdirs() }, picture)
                    activity.contentResolver.openInputStream(uri)!!.use { from -> file.outputStream().use { from.copyTo(it) } }
                    if (!fields.add(activity, picture)) {
                        file.delete()
                        return toast("Could not open that picture")
                    }
                    update(
                        if (wantedPicture == "mat") field.with(images = listOf(FieldLayout.Picture(picture, 0f, 0f, field.width, field.height)))
                        else field.with(back = picture),
                    )
                }
                REQ_EXPORT -> {
                    FieldFiles.export(activity, folder, field, activity.contentResolver.openOutputStream(uri)!!)
                    toast("Field shared")
                }
                REQ_IMPORT -> {
                    val bytes = activity.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    val title = androidx.documentfile.provider.DocumentFile.fromSingleUri(activity, uri)?.name?.substringBeforeLast('.') ?: "Shared field"
                    unlessUnsaved {
                        try {
                            FieldFiles.import(activity, bytes, title)
                            dialog.dismiss()
                            reload()
                        } catch (e: Exception) {
                            toast("Not a field file: ${e.message}")
                        }
                    }
                }
            }
        } catch (e: Exception) {
            toast("That did not work: ${e.message}")
        }
    }

    private fun resizeCards(by: Float) {
        val w = (field.cardWidth * by).coerceIn(field.width / 30, field.width / 4)
        field = field.with(field.zones, w, field.cardHeight * (w / field.cardWidth))
        changed = true
        refresh()
    }

    private fun save(): Boolean = try {
        if (fieldName.isEmpty()) fieldName = FieldFiles.freeName(activity, "My field")
        FieldFiles.save(activity, field, fieldName)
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

    /** The field with its zones: tap to select, drag to move; the Move window does the rest. */
    private inner class EditView(context: Context) : View(context) {
        private var scale = 1f
        private var originX = 0f
        private var originY = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private var start: FieldLayout.Zone? = null
        private var downX = 0f
        private var downY = 0f

        private fun screen(r: RectF) = RectF(originX + r.left * scale, originY + r.top * scale, originX + r.right * scale, originY + r.bottom * scale)

        private fun whole() = screen(RectF(0f, 0f, field.width, field.height))

        private fun holds(z: FieldLayout.Zone, x: Float, y: Float): Boolean {
            val r = screen(boxOf(z))
            val a = Math.toRadians(-z.rot.toDouble())
            val dx = x - r.centerX()
            val dy = y - r.centerY()
            val lx = r.centerX() + (dx * Math.cos(a) - dy * Math.sin(a)).toFloat()
            val ly = r.centerY() + (dx * Math.sin(a) + dy * Math.cos(a)).toFloat()
            return r.contains(lx, ly)
        }

        override fun onDraw(canvas: Canvas) {
            val edge = dp(10).toFloat()
            val tall = height - covered
            scale = minOf((width - 2 * edge) / field.width, (tall - 2 * edge) / field.height)
            originX = (width - field.width * scale) / 2
            originY = (tall - field.height * scale) / 2
            paint.style = Paint.Style.FILL
            paint.color = try { Color.parseColor(field.background) } catch (e: IllegalArgumentException) { Theme.ground }
            canvas.drawRect(whole(), paint)
            for (p in field.images) {
                val bmp = fields.picture(p.src) ?: continue
                paint.color = Color.WHITE
                canvas.drawBitmap(bmp, null, screen(RectF(p.x, p.y, p.x + p.width, p.y + p.height)), paint)
            }
            for (z in field.zones.sortedBy { it.kind != FieldLayout.FREE }) {
                // The zone in the Move window is drawn where the window has it now.
                val moving = tool?.layer?.takeIf { it.id == z.id }
                val r = screen(if (moving != null) RectF(moving.cx - moving.w / 2, moving.cy - moving.h / 2, moving.cx + moving.w / 2, moving.cy + moving.h / 2) else boxOf(z))
                val c = try { Color.parseColor(z.color) } catch (e: IllegalArgumentException) { Color.GRAY }
                canvas.save()
                canvas.rotate(moving?.rot ?: z.rot, r.centerX(), r.centerY())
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
                canvas.restore()
            }
            tool?.draw(canvas, whole(), density)
        }

        /** To a grid of a sixteenth of a card, and to another zone's edge or centre line when that is close. */
        private fun snapped(v: Float, size: Float, others: List<Pair<Float, Float>>): Float {
            if (!LayerEditor.snapOn) return v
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
            tool?.let {
                it.touch(e, whole(), density)
                invalidate()
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    // The smallest zone under the finger, so a large area never covers the zones inside it.
                    selected = field.zones.filter { holds(it, e.x, e.y) }.minByOrNull { widthOf(it) * heightOf(it) }?.id ?: ""
                    start = zone()
                    refresh()
                }
                MotionEvent.ACTION_MOVE -> {
                    val from = start ?: return true
                    if (Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) < dp(4)) return true
                    val others = field.zones.filter { it.id != from.id }.map { boxOf(it) }
                    val box = boxOf(from)
                    val left = snapped(box.left + (e.x - downX) / scale, box.width(), others.map { it.left to it.width() }).coerceIn(0f, maxOf(0f, field.width - box.width()))
                    val top = snapped(box.top + (e.y - downY) / scale, box.height(), others.map { it.top to it.height() }).coerceIn(0f, maxOf(0f, field.height - box.height()))
                    put(from.copy(x = from.x + left - box.left, y = from.y + top - box.top))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> start = null
            }
            return true
        }
    }

    companion object {
        const val REQ_PICTURE = 1021
        const val REQ_IMPORT = 1022
        const val REQ_EXPORT = 1023
    }
}
