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
        repeat(5) { duel.draw() }
        lpText = button("LP 8000") { askLp() }
        field = DuelView(activity, duel, store, fields)
        field.onChanged = { refreshTools() }
        field.onPile = { pile(it) }
        field.onDeckDrop = { toDeck(it) }
        tools = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        arrange()
        field.post { field.animateShuffle() }
    }

    /**
     * Upright: buttons above and below the field. Sideways: the field takes the full height, with Back, LP, Reset and
     * the selected card's buttons in a column on the left and the deck buttons on the right.
     */
    private fun arrange() {
        val land = Side.land(activity)
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        (field.parent as? ViewGroup)?.removeView(field)
        (tools.parent as? ViewGroup)?.removeView(tools)
        (lpText.parent as? ViewGroup)?.removeView(lpText)
        duel.configure(fields.set.forScreen(land).zones)
        root.removeAllViews()
        root.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        val top = arrayOf(button("‹ Deck") { leave() }, lpText, button("Reset") { start() })
        val bottom = arrayOf(
            button("Draw", true) { duel.draw(); field.select(0) },
            button("Shuffle") { shuffle() },
            button("Search") { pile(Duel.DECK) },
            button("Token") { if (!duel.token()) toast("No free Monster Zone") else field.select(0) },
            button("Dice") { chance() },
            button("More") { shortcuts() },
        )
        if (land) {
            fun column(views: Array<out View>, below: View? = null) = android.widget.ScrollView(activity).apply {
                isFillViewport = true
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                    views.forEach { addView(it, LinearLayout.LayoutParams(match, dp(40)).apply { setMargins(0, dp(3), 0, dp(3)) }) }
                    below?.let { addView(it, LinearLayout.LayoutParams(match, wrap)) }
                })
            }
            root.addView(column(top, tools), LinearLayout.LayoutParams(dp(104), match))
            root.addView(field, LinearLayout.LayoutParams(0, match, 1f))
            root.addView(column(bottom), LinearLayout.LayoutParams(dp(92), match))
        } else {
            root.addView(row(*top))
            root.addView(field, LinearLayout.LayoutParams(match, 0, 1f))
            root.addView(tools, LinearLayout.LayoutParams(match, wrap))
            root.addView(row(*bottom))
        }
        refreshTools()
    }

    private fun shuffle() {
        duel.shuffle()
        field.select(0)
        field.animateShuffle()
    }

    private fun toDeck(c: DuelCard) {
        ThemedBuilder(activity).setTitle("Put ${c.name}…")
            .setItems(arrayOf("On top of the deck", "On the bottom of the deck", "Into the deck and shuffle")) { _, i ->
                duel.move(c.uid, Duel.DECK, bottom = i == 1)
                if (i == 2) shuffle() else field.select(0)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun shortcuts() {
        val items = arrayOf("Send top card to GY", "Pot of Avarice", "Pot of Desires", "Pot of Duality", "Pot of Extravagance (3)", "Pot of Extravagance (6)")
        // A shortcut that needs a pile the field does not have is left out.
        val shown = items.indices.filter { i -> duel.has(if (i >= 4) Duel.BANISHED else if (i == 2) Duel.BANISHED else if (i == 3) Duel.DECK else Duel.GY) }
        ThemedBuilder(activity).setTitle("Shortcuts")
            .setItems(shown.map { items[it] }.toTypedArray()) { _, picked ->
                when (val i = shown[picked]) {
                    0 -> { duel.mill(); field.select(0) }
                    1 -> avarice()
                    2 -> if (duel.desires()) field.select(0) else toast("The deck needs 12 cards")
                    3 -> duality()
                    else -> if (duel.extravagance(if (i == 4) 3 else 6)) field.select(0) else toast("Not enough cards")
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun avarice() {
        val list = duel.inZone(Duel.GY).asReversed()
        if (list.size < 5) return toast("The GY needs 5 monsters")
        val picked = BooleanArray(list.size)
        ThemedBuilder(activity).setTitle("Pick 5 monsters")
            .setMultiChoiceItems(list.map { it.name }.toTypedArray(), picked) { _, i, on -> picked[i] = on }
            .setPositiveButton("Shuffle back") { _, _ ->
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
                duel.move(top[i].uid, Duel.HAND)
                shuffle()
            }.setNegativeButton("Cancel", null).show()
    }

    /** The buttons for the selected card; an empty strip of the same height otherwise, so the field does not jump. */
    private fun refreshTools() {
        tools.removeAllViews()
        val land = Side.land(activity)
        val c = duel.card(field.selected)
        if (c == null) {
            // The side column has no room for the hint and does not need to keep a strip free.
            if (land) return
            tools.addView(TextView(activity).apply {
                text = "Slide to move. Tap to change position. Hold a stack, GY or banished to see it."
                textSize = 12f
                setTextColor(Theme.label)
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
            return
        }
        fun done() = field.select(c.uid)
        val list = ArrayList<View>()
        list.add(button("View") { look(c) })
        if (c.back.isNotEmpty()) list.add(button("Other side") { c.otherSide = !c.otherSide; done() })
        if (c.zone != Duel.HAND) list.add(button("Counter") { counters(c) })
        if (duel.has(Duel.GY)) list.add(button("GY") { duel.move(c.uid, Duel.GY); field.select(0) })
        list.add(button("More") { more(c) })
        if (land) list.forEach { tools.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)).apply { setMargins(0, dp(3), 0, dp(3)) }) }
        else tools.addView(row(*list.toTypedArray()))
    }

    private fun more(c: DuelCard) {
        val items = arrayListOf<Pair<String, () -> Unit>>()
        if (duel.has(Duel.BANISHED)) {
            items.add("Banish" to { duel.move(c.uid, Duel.BANISHED) })
            items.add("Banish face-down" to { duel.move(c.uid, Duel.BANISHED); c.down = true })
        }
        for (z in ownZones()) if (z.id != c.zone) items.add("To ${name(z)}" to { duel.move(c.uid, z.id) })
        if (c.fromExtra) { if (duel.has(Duel.EXTRA)) items.add("Return to Extra Deck" to { duel.move(c.uid, Duel.EXTRA) }) }
        else if (!c.token) {
            items.add("Top of deck" to { duel.move(c.uid, Duel.DECK) })
            items.add("Bottom of deck" to { duel.move(c.uid, Duel.DECK, bottom = true) })
            items.add("Shuffle into deck" to { duel.move(c.uid, Duel.DECK); shuffle() })
        }
        ThemedBuilder(activity).setTitle(c.name)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second(); field.select(0) }
            .setNegativeButton("Cancel", null).show()
    }

    /** The zones the field adds of its own. */
    private fun ownZones() = fields.set.forScreen(Side.land(activity)).zones.filter { it.kind.isNotEmpty() }

    private fun name(z: FieldLayout.Zone) = z.label.ifEmpty { z.id }

    private fun counters(c: DuelCard) {
        ThemedBuilder(activity).setTitle("Counters: ${c.counters}")
            .setItems(arrayOf("Add one", "Remove one", "Remove all")) { _, i ->
                c.counters = when (i) { 0 -> c.counters + 1; 1 -> maxOf(0, c.counters - 1); else -> 0 }
                field.select(c.uid)
            }.setNegativeButton("Cancel", null).show()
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
            items.add("Shuffle into deck" to { duel.move(c.uid, Duel.DECK); shuffle() })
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

    private fun askLp() {
        val changes = listOf(-100, -500, -1000, -2000, 100, 500, 1000)
        val labels = changes.map { if (it > 0) "+$it" else "$it" } + "Halve" + "Reset to 8000"
        ThemedBuilder(activity).setTitle("LP ${duel.lp}")
            .setItems(labels.toTypedArray()) { _, i ->
                duel.lp = when {
                    i < changes.size -> maxOf(0, duel.lp + changes[i])
                    i == changes.size -> (duel.lp + 1) / 2
                    else -> 8000
                }
                lpText.text = "LP ${duel.lp}"
            }.setNegativeButton("Close", null).show()
    }

    private fun chance() {
        ThemedBuilder(activity).setTitle("Dice / coin")
            .setItems(arrayOf("Roll a die", "Toss a coin")) { _, i ->
                toast(if (i == 0) "Rolled ${(1..6).random()}" else if ((0..1).random() == 0) "Heads" else "Tails")
            }.setNegativeButton("Cancel", null).show()
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()
}
