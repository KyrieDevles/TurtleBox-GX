package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** The full-screen solo test of a deck. */
class DuelDialog(private val activity: Activity, private val deck: Deck, private val store: DeckStore, private val fields: FieldFiles) {
    private var duel = Duel(deck)
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val dialog = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
    private val root = TurnAware { arrange() }.apply { setBackgroundColor(Theme.ground) }
    private lateinit var field: DuelView
    private lateinit var lpText: TextView
    private lateinit var opponentText: TextView
    private lateinit var table: LinearLayout
    /** What the next tapped card is wanted for, while one is. */
    private var picking = ""
    private val setup get() = fields.set.upright.setup
    private lateinit var tools: LinearLayout

    /** A box that says when the phone has been turned (the activity is not recreated on rotation). */
    private inner class TurnAware(private val turned: () -> Unit) : LinearLayout(activity) {
        private var last = activity.resources.configuration.orientation
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
            super.onConfigurationChanged(newConfig)
            if (newConfig.orientation != last) {
                last = newConfig.orientation
                post { turned() }
            }
        }
    }

    fun show() {
        dialog.setContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_BACK) {
                if (ev.action == KeyEvent.ACTION_UP) leave()
                true
            } else false
        }
        start()
        dialog.show()
        fields.problem?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
    }

    private fun leave() {
        ThemedBuilder(activity).setTitle("End the test?")
            .setPositiveButton("End") { _, _ -> dialog.dismiss() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun button(text: String, filled: Boolean = false, onClick: () -> Unit) = TextView(activity).apply {
        this.text = text
        gravity = Gravity.CENTER
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) Theme.onPink else Theme.text)
        background = if (filled) Theme.on(cut = dp(8).toFloat()) else Theme.off(cut = dp(8).toFloat())
        setPadding(dp(2), 0, dp(2), 0)
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: View) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(5), dp(4), dp(5), dp(4))
        views.forEach { addView(it, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), 0, dp(3), 0) }) }
    }

    private fun start() {
        duel = Duel(deck)
        duel.configure(fields.set.forScreen(Side.land(activity)).zones)
        duel.lp = setup.life
        duel.opponentLp = setup.life
        setup.trackers.forEach { duel.trackers[it] = 0 }
        repeat(setup.hand) { duel.draw() }
        setup.start.forEach { duel.run(it) }
        picking = ""
        lpText = button("") { askLp(mine = true) }
        opponentText = button("") { askLp(mine = false) }
        field = DuelView(activity, duel, store, fields)
        field.onChanged = { refreshTools(); refreshTable() }
        field.onPile = { pile(it) }
        field.onDeckDrop = { toDeck(it) }
        tools = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        table = LinearLayout(activity)
        arrange()
        field.post { field.animateShuffle() }
    }

    /**
     * Upright: buttons above and below the field. Sideways: the field takes the full height, with the top buttons, the
     * table's and the selected card's in a column on the left and the deck buttons on the right.
     */
    private fun arrange() {
        val land = Side.land(activity)
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        (field.parent as? ViewGroup)?.removeView(field)
        (tools.parent as? ViewGroup)?.removeView(tools)
        (table.parent as? ViewGroup)?.removeView(table)
        (lpText.parent as? ViewGroup)?.removeView(lpText)
        (opponentText.parent as? ViewGroup)?.removeView(opponentText)
        duel.configure(fields.set.forScreen(land).zones)
        root.removeAllViews()
        root.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        table.orientation = if (land) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val top = arrayOf(
            button("‹ Deck") { leave() }, lpText, opponentText,
            button("Undo") { if (!duel.undo()) toast("Nothing to undo") else { field.pick = null; picking = ""; field.select(0) } },
            button("Reset") { start() },
        )
        val bottom = arrayOf(
            button("Draw", true) { act { duel.draw() } },
            button("Shuffle") { duel.mark(); shuffle() },
            button("Search") { pile(Duel.DECK) },
            button("Token") { token() },
            button("Dice") { chance() },
            button("More") { shortcuts() },
        )
        if (land) {
            fun column(views: Array<out View>, vararg below: View) = android.widget.ScrollView(activity).apply {
                isFillViewport = true
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                    views.forEach { addView(it, LinearLayout.LayoutParams(match, dp(40)).apply { setMargins(0, dp(3), 0, dp(3)) }) }
                    below.forEach { addView(it, LinearLayout.LayoutParams(match, wrap)) }
                })
            }
            root.addView(column(top, tools, table), LinearLayout.LayoutParams(dp(104), match))
            root.addView(field, LinearLayout.LayoutParams(0, match, 1f))
            root.addView(column(bottom), LinearLayout.LayoutParams(dp(92), match))
        } else {
            root.addView(row(*top))
            root.addView(android.widget.HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                setPadding(dp(5), 0, dp(5), 0)
                addView(table)
            }, LinearLayout.LayoutParams(match, wrap))
            root.addView(field, LinearLayout.LayoutParams(match, 0, 1f))
            root.addView(tools, LinearLayout.LayoutParams(match, wrap))
            root.addView(row(*bottom))
        }
        refreshTools()
        refreshTable()
    }

    /** Does something to the table that Undo can take back. */
    private fun act(change: () -> Unit) {
        duel.mark()
        change()
        field.select(0)
    }

    /** The scores, the turn and phase, the table's counters and the field's own buttons. */
    private fun refreshTable() {
        lpText.text = "LP ${duel.lp}"
        opponentText.text = "Opp ${duel.opponentLp}"
        table.removeAllViews()
        val land = Side.land(activity)
        fun put(text: String, filled: Boolean = false, onClick: () -> Unit) = table.addView(
            button(text, filled, onClick).apply { setPadding(dp(10), 0, dp(10), 0); minWidth = dp(56) },
            LinearLayout.LayoutParams(if (land) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) },
        )
        val phases = setup.phases
        put("Turn ${duel.turnNumber} · ${phases[duel.phase.coerceIn(0, phases.size - 1)]}") {
            act {
                if (duel.phase >= phases.size - 1) {
                    duel.phase = 0
                    duel.turnNumber++
                } else duel.phase++
            }
        }
        for ((name, value) in duel.trackers.toList()) put("$name $value") { tracker(name) }
        for (b in fields.set.upright.buttons) put(b.name, true) {
            act { b.steps.forEach { duel.run(it) } }
            if (b.steps.any { it.action == "shuffle" }) field.animateShuffle()
        }
        put("+ Counter") { ask("Counter's name", "") { if (it.isNotEmpty()) act { duel.trackers.putIfAbsent(it, 0) } } }
    }

    private fun tracker(name: String) {
        val changes = listOf(1, -1, 5, -5)
        ThemedBuilder(activity).setTitle("$name: ${duel.trackers[name] ?: 0}")
            .setItems((changes.map { if (it > 0) "+$it" else "$it" } + "Set to 0" + "Remove").toTypedArray()) { _, i ->
                act {
                    when {
                        i < changes.size -> duel.trackers[name] = (duel.trackers[name] ?: 0) + changes[i]
                        i == changes.size -> duel.trackers[name] = 0
                        else -> duel.trackers.remove(name)
                    }
                }
            }.setNegativeButton("Close", null).show()
    }

    private fun ask(title: String, start: String, number: Boolean = false, done: (String) -> Unit) {
        val input = android.widget.EditText(activity).apply {
            setText(start)
            setSingleLine()
            if (number) inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSelection(text.length)
        }
        ThemedBuilder(activity).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ -> done(input.text.toString().trim()) }
            .setNegativeButton("Cancel", null).show()
    }

    /** A list of choices, each with what it does. */
    private fun menu(title: String, items: List<Pair<String, () -> Unit>>) {
        if (items.isEmpty()) return toast("Nothing to choose")
        ThemedBuilder(activity).setTitle(title)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun zones() = fields.set.forScreen(Side.land(activity)).zones.filter { it.usable }

    private fun name(z: FieldLayout.Zone) = z.label.ifEmpty { z.id }

    private fun token() {
        ask("Token's name", "Token") { typed ->
            val name = typed.ifEmpty { "Token" }
            duel.mark()
            if (duel.token(name)) field.select(0)
            else menu("Put it in…", zones().filter { !duel.isPile(it.id) }.map { z -> name(z) to { act { duel.token(name, z.id) } } })
        }
    }

    private fun shuffle() {
        duel.shuffle()
        field.select(0)
        field.animateShuffle()
    }

    private fun toDeck(c: DuelCard) {
        ThemedBuilder(activity).setTitle("Put ${c.name}…")
            .setItems(arrayOf("On top of the deck", "On the bottom of the deck", "Into the deck and shuffle")) { _, i ->
                duel.mark()
                duel.move(c.uid, Duel.DECK, bottom = i == 1)
                if (i == 2) shuffle() else field.select(0)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun shortcuts() {
        val items = arrayListOf<Pair<String, () -> Unit>>()
        items.add("Look at the top cards…" to { ask("How many cards?", "3", number = true) { n -> lookTop((n.toIntOrNull() ?: 0)) } })
        items.add("Reveal the top card" to { duel.top(Duel.DECK)?.let { look(it) } ?: toast("Deck is empty") })
        items.add("Shuffle, hand back and redraw (mulligan)" to {
            ask("Draw how many?", setup.hand.toString(), number = true) { n ->
                act {
                    duel.run(FieldLayout.Step("move", 0, Duel.HAND, Duel.DECK))
                    duel.shuffle()
                    repeat(n.toIntOrNull() ?: setup.hand) { duel.draw() }
                }
                field.animateShuffle()
            }
        })
        if (duel.has(Duel.GY)) items.add("Discard a random card" to { act { duel.run(FieldLayout.Step("random", 1, Duel.HAND, Duel.GY)) } })
        items.add("Untap all" to { act { duel.run(FieldLayout.Step("untap")) } })
        items.add("Move every card of a zone…" to {
            menu("From", zones().filter { duel.inZone(it.id).isNotEmpty() }.map { from ->
                name(from) to {
                    menu("To", zones().filter { it.id != from.id }.map { to -> name(to) to { act { duel.moveStack(from.id, to.id) } } })
                }
            })
        })
        if (duel.has(Duel.GY)) {
            items.add("Send top card to GY" to { act { duel.mill() } })
            items.add("Pot of Avarice" to { avarice() })
            items.add("Pot of Duality" to { duality() })
        }
        if (duel.has(Duel.BANISHED)) {
            items.add("Pot of Desires" to { duel.mark(); if (duel.desires()) field.select(0) else toast("The deck needs 12 cards") })
            for (n in listOf(3, 6)) items.add("Pot of Extravagance ($n)" to { duel.mark(); if (duel.extravagance(n)) field.select(0) else toast("Not enough cards") })
        }
        menu("More", items)
    }

    /** The top [n] cards, to reorder or take; the first in the list is the top one. */
    private fun lookTop(n: Int) {
        val uids = ArrayList(duel.inZone(Duel.DECK).takeLast(n.coerceAtLeast(0)).asReversed().map { it.uid })
        fun show() {
            val list = uids.mapNotNull { duel.card(it) }
            if (list.isEmpty()) return
            ThemedBuilder(activity).setTitle("Top of the deck first")
                .setItems(list.mapIndexed { i, c -> "${i + 1}. ${c.name}" }.toTypedArray()) { _, i ->
                    val c = list[i]
                    fun swap(with: Int) {
                        if (with in uids.indices) {
                            uids[i] = uids[with].also { uids[with] = c.uid }
                            act { duel.reorderTop(uids) }
                        }
                        show()
                    }
                    fun gone(change: () -> Unit) {
                        uids.remove(c.uid)
                        act(change)
                        show()
                    }
                    val items = arrayListOf<Pair<String, () -> Unit>>(
                        "Move up" to { swap(i - 1) }, "Move down" to { swap(i + 1) },
                        "Add to hand" to { gone { duel.move(c.uid, Duel.HAND) } },
                        "To the bottom" to { gone { duel.move(c.uid, Duel.DECK, bottom = true) } },
                        "View" to { look(c); show() },
                    )
                    if (duel.has(Duel.GY)) items.add("Send to GY" to { gone { duel.move(c.uid, Duel.GY) } })
                    menu(c.name, items)
                }.setNegativeButton("Done", null).show()
        }
        if (uids.isEmpty()) toast("Nothing to look at") else show()
    }

    private fun avarice() {
        val list = duel.inZone(Duel.GY).asReversed()
        if (list.size < 5) return toast("The GY needs 5 monsters")
        val picked = BooleanArray(list.size)
        ThemedBuilder(activity).setTitle("Pick 5 monsters")
            .setMultiChoiceItems(list.map { it.name }.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Shuffle back") { _, _ ->
                duel.mark()
                if (duel.avarice(list.filterIndexed { i, _ -> picked[i] }.map { it.uid })) {
                    field.select(0)
                    field.animateShuffle()
                } else toast("Pick exactly 5")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun duality() {
        val top = duel.inZone(Duel.DECK).takeLast(3).asReversed()
        if (top.isEmpty()) return toast("Deck is empty")
        ThemedBuilder(activity).setTitle("Add one to your hand")
            .setItems(top.map { it.name }.toTypedArray()) { _, i ->
                duel.mark()
                duel.move(top[i].uid, Duel.HAND)
                shuffle()
            }.setNegativeButton("Cancel", null).show()
    }

    /** The buttons for the selected card; an empty strip of the same height otherwise, so the field does not jump. */
    private fun refreshTools() {
        tools.removeAllViews()
        val land = Side.land(activity)
        fun hint(text: String) = tools.addView(TextView(activity).apply {
            this.text = text
            textSize = 12f
            setTextColor(Theme.label)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (land) ViewGroup.LayoutParams.WRAP_CONTENT else dp(52)))
        if (field.pick != null) return Unit.also { hint("Tap the card to $picking. Tap elsewhere to cancel.") }
        val c = duel.card(field.selected)
        if (c == null) {
            if (!field.wholeStack) {
                // The side column has no room for the hint and does not need to keep a strip free.
                if (!land) hint("Slide to move. Tap to change position. Hold a stack, GY or banished to see it.")
                return
            }
        }
        val list = ArrayList<View>()
        if (c != null) {
            list.add(button("View") { look(c) })
            if (c.zone != Duel.HAND) {
                list.add(button("Position") { positions(c) })
                list.add(button("Counter") { counters(c) })
            }
            if (c.back.isNotEmpty()) list.add(button("Other side") { act { c.otherSide = !c.otherSide }; field.select(c.uid) })
        }
        if (field.wholeStack || (c != null && c.zone != Duel.HAND && duel.inZone(c.zone).size > 1)) {
            list.add(button(if (field.wholeStack) "Stack: on" else "Stack: off", field.wholeStack) {
                field.wholeStack = !field.wholeStack
                field.select(c?.uid ?: 0)
            })
        }
        if (c != null) {
            if (duel.has(Duel.GY)) list.add(button("GY") { act { duel.move(c.uid, Duel.GY) } })
            list.add(button("More") { more(c) })
        }
        if (land) list.forEach { tools.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { setMargins(0, dp(3), 0, dp(3)) }) }
        else tools.addView(row(*list.toTypedArray()))
    }

    private fun positions(c: DuelCard) {
        val ways = listOf(
            "Upright" to 0, "Tapped right" to 90, "Tapped left" to Duel.DEFENSE, "Upside down" to 180,
            "Tilted right (45°)" to 45, "135°" to 135, "225°" to 225, "Tilted left (315°)" to 315,
        )
        val items = ways.map { (label, turn) -> label to { act { c.turn = turn }; field.select(c.uid) } } + listOf(
            "Face up" to { act { c.down = false; c.peek = false }; field.select(c.uid) },
            "Face down" to { act { c.down = true; c.peek = false }; field.select(c.uid) },
            "Face down, peek" to { act { c.down = true; c.peek = true }; field.select(c.uid) },
        )
        menu("Position", items)
    }

    /** Waits for a tap on another card, then does [what] with the two. */
    private fun another(c: DuelCard, what: String, change: (DuelCard) -> Unit) {
        picking = what
        field.pick = { other ->
            if (other != null && other.uid != c.uid && other.zone != Duel.HAND && !duel.isPile(other.zone)) act { change(other) }
            else field.select(0)
        }
        field.select(c.uid)
    }

    private fun more(c: DuelCard) {
        val items = arrayListOf<Pair<String, () -> Unit>>()
        fun move(label: String, change: () -> Unit) = items.add(label to { act(change) })
        if (c.zone != Duel.HAND) {
            if (c.host != 0) move("Detach") { c.host = 0 }
        }
        items.add("Put on top of a card…" to { another(c, "put it on") { duel.stack(c.uid, it.uid, under = false) } })
        items.add("Put under a card…" to { another(c, "put it under") { duel.stack(c.uid, it.uid, under = true) } })
        items.add("Tuck under a card (edge shows)…" to { another(c, "tuck it under") { duel.attach(c.uid, it.uid, equip = false) } })
        items.add("Attach to a card…" to { another(c, "attach it to") { duel.attach(c.uid, it.uid, equip = true) } })
        items.add("Lay crosswise over a card…" to {
            another(c, "cross") {
                duel.stack(c.uid, it.uid, under = false)
                c.turn = (it.turn + 90) % 360
            }
        })
        if (duel.has(Duel.BANISHED)) {
            move("Banish") { duel.move(c.uid, Duel.BANISHED) }
            move("Banish face-down") { duel.move(c.uid, Duel.BANISHED); c.down = true }
        }
        for (z in zones()) if (z.id != c.zone && z.kind.isNotEmpty()) move("To ${name(z)}") { duel.move(c.uid, z.id) }
        if (c.fromExtra) { if (duel.has(Duel.EXTRA)) move("Return to Extra Deck") { duel.move(c.uid, Duel.EXTRA) } }
        else if (!c.token) {
            move("Top of deck") { duel.move(c.uid, Duel.DECK) }
            move("Bottom of deck") { duel.move(c.uid, Duel.DECK, bottom = true) }
            items.add("Shuffle into deck" to { act { duel.move(c.uid, Duel.DECK) }; shuffle() })
        }
        if (c.zone != Duel.HAND) move("Copy as a token") { duel.duplicate(c.uid) }
        items.add("Reveal" to { look(c) })
        menu(c.name, items)
    }

    /** The zones the field adds of its own. */
    private fun ownZones() = fields.set.forScreen(Side.land(activity)).zones.filter { it.kind.isNotEmpty() }

    private fun counters(c: DuelCard) {
        fun change(what: () -> Unit) {
            act(what)
            field.select(c.uid)
        }
        val items = arrayListOf<Pair<String, () -> Unit>>(
            "Add one" to { change { c.counters++ } },
            "Remove one" to { change { c.counters = maxOf(0, c.counters - 1) } },
        )
        for ((name, n) in c.marks.toList()) {
            items.add("$name $n: add one" to { change { c.marks[name] = n + 1 } })
            items.add("$name $n: remove one" to { change { if (n <= 1) c.marks.remove(name) else c.marks[name] = n - 1 } })
        }
        items.add("New named counter or status…" to { ask("Name", "") { if (it.isNotEmpty()) change { c.marks[it] = (c.marks[it] ?: 0) + 1 } } })
        items.add("Note…" to { ask("Note on the card", c.note) { change { c.note = it } } })
        items.add("Remove all" to { change { c.counters = 0; c.marks.clear(); c.note = "" } })
        menu("Counters: ${c.counters}", items)
    }

    /**
     * A page of every card in a pile, or in a stack on the field, top card first. The deck lists by name, so its order
     * stays hidden.
     */
    private fun pile(zone: String) {
        fun cards() = duel.inZone(zone).let { l -> if (zone == Duel.DECK) l.sortedBy { it.name.lowercase() } else l.asReversed() }
        val title = when (zone) { Duel.DECK -> "Deck"; Duel.EXTRA -> "Extra Deck"; Duel.GY -> "Graveyard"; Duel.BANISHED -> "Banished"; else -> ownZones().firstOrNull { it.id == zone && it.kind == FieldLayout.PILE }?.let { name(it) } ?: "Overlays" }
        if (cards().isEmpty()) return toast("$title is empty")
        val stack = !duel.isPile(zone)
        val page = Dialog(activity, android.R.style.Theme_Black_NoTitleBar)
        var refill: () -> Unit = {}
        val box = TurnAware { refill() }.apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Theme.ground) }
        val heading = TextView(activity).apply { textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Theme.hot); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, 0, 0) }
        val head = LinearLayout(activity).apply { setPadding(0, dp(6), dp(8), dp(6)) }
        head.addView(heading, LinearLayout.LayoutParams(0, dp(44), 1f))
        head.addView(button("Close") { page.dismiss() }, LinearLayout.LayoutParams(dp(80), dp(44)))
        box.addView(head)
        val grid = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, dp(8), dp(12)) }
        box.addView(android.widget.ScrollView(activity).apply { addView(grid) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        fun fill() {
            grid.removeAllViews()
            val list = cards()
            // An empty pile, or a stack with nothing left under its top card, has no page any more.
            if (list.isEmpty() || (stack && list.size < 2)) return page.dismiss()
            heading.text = "$title · ${if (stack) list.size - 1 else list.size}"
            val wide = activity.resources.displayMetrics.widthPixels - dp(16)
            val columns = maxOf(4, wide / dp(96))
            val cardW = wide / columns - dp(6)
            list.chunked(columns).forEach { four ->
                val line = LinearLayout(activity)
                four.forEach { c ->
                    val cell = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                    cell.addView(ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.FIT_XY
                        setBackgroundColor(Color.parseColor("#8a8a92"))
                        setImageBitmap(store.picture(if (c.otherSide && c.back.isNotEmpty()) c.back else c.file))
                    }, LinearLayout.LayoutParams(cardW, (cardW * 1.46f).toInt()))
                    cell.addView(TextView(activity).apply {
                        text = (if (stack && c === list.first()) "Top · " else "") + c.name + (if (c.down) " (face-down)" else "")
                        textSize = 11f
                        setTextColor(Theme.label)
                        gravity = Gravity.CENTER
                        maxLines = 2
                    })
                    cell.setOnClickListener { pileCard(zone, c) { fill() } }
                    line.addView(cell, LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
                }
                grid.addView(line)
            }
        }
        page.setContentView(box, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        page.setOnDismissListener { field.select(0) }
        refill = { fill() }
        fill()
        page.show()
    }

    /** What can be done with one card of a pile or stack. */
    private fun pileCard(zone: String, c: DuelCard, done: () -> Unit) {
        fun out(to: String) {
            duel.mark()
            duel.move(c.uid, to)
            if (zone == Duel.DECK) shuffle() else field.select(0)
        }
        fun place(zones: List<String>) {
            val free = duel.freeZone(zones)
            if (free == null) toast("No free zone") else out(free)
        }
        val items = arrayListOf<Pair<String, () -> Unit>>("Add to hand" to { out(Duel.HAND) })
        if (Duel.MONSTERS.any { duel.has(it) }) items.add("To a Monster Zone" to { place(Duel.MONSTERS) })
        if (Duel.SPELLS.any { duel.has(it) }) items.add("To a Spell & Trap Zone" to { place(Duel.SPELLS) })
        for (z in ownZones()) if (z.id != zone) items.add("To ${name(z)}" to { out(z.id) })
        if (zone != Duel.GY && duel.has(Duel.GY)) items.add("Send to GY" to { out(Duel.GY) })
        if (zone != Duel.BANISHED && duel.has(Duel.BANISHED)) items.add("Banish" to { out(Duel.BANISHED) })
        if (c.fromExtra) {
            if (zone != Duel.EXTRA && duel.has(Duel.EXTRA)) items.add("Return to Extra Deck" to { out(Duel.EXTRA) })
        } else if (zone != Duel.DECK && !c.token) {
            items.add("Shuffle into deck" to { duel.mark(); duel.move(c.uid, Duel.DECK); shuffle() })
        }
        items.add("View" to { look(c) })
        ThemedBuilder(activity).setTitle(c.name)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second(); done() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun look(c: DuelCard) {
        val bmp = store.picture(if (c.otherSide && c.back.isNotEmpty()) c.back else c.file, large = true) ?: return toast(c.name)
        val d = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val v = ImageView(activity).apply {
            setImageBitmap(bmp)
            setBackgroundColor(Color.argb(210, 0, 0, 0))
            setPadding(dp(20), dp(20), dp(20), dp(20))
            setOnClickListener { d.dismiss() }
        }
        d.setContentView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
    }

    private fun askLp(mine: Boolean) {
        val changes = listOf(-1, -100, -500, -1000, -2000, 1, 100, 500, 1000)
        val now = if (mine) duel.lp else duel.opponentLp
        fun set(v: Int) = act { if (mine) duel.lp = maxOf(0, v) else duel.opponentLp = maxOf(0, v) }
        val items = changes.map { n -> (if (n > 0) "+$n" else "$n") to { set(now + n) } } + listOf(
            "Halve" to { set((now + 1) / 2) },
            "Set to…" to { ask("Score", now.toString(), number = true) { v -> v.toIntOrNull()?.let { set(it) } } },
            "Reset to ${setup.life}" to { set(setup.life) },
        )
        menu(if (mine) "Your score: $now" else "Opponent's score: $now", items)
    }

    private fun chance() {
        ThemedBuilder(activity).setTitle("Dice / coin")
            .setItems(arrayOf("Roll a die", "Toss a coin")) { _, i ->
                toast(if (i == 0) "Rolled ${(1..6).random()}" else if ((0..1).random() == 0) "Heads" else "Tails")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()
}
