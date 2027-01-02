package com.kyriedevles.turtleboxgx

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** The Deck tab: the deck's cards and counts, adding cards, and the way into the test. */
class DeckPage(
    private val activity: Activity,
    private val box: LinearLayout,
    private val prefs: SharedPreferences,
    private val store: DeckStore,
    /** "pictures" and "sets" open the file picker; "current" takes the card being edited. */
    private val onAdd: (String) -> Unit,
    private val onTest: (Deck) -> Unit,
    private val onField: (Deck) -> Unit,
) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private var section = Deck.MAIN

    val deckId: String
        get() = prefs.getString("deck", null)?.takeIf { it in store.ids() }
            ?: store.ids().firstOrNull()?.also { prefs.edit().putString("deck", it).apply() }
            ?: store.newId().also { store.save(it, Deck("My deck")); prefs.edit().putString("deck", it).apply() }

    private fun label(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(text: String, filled: Boolean, onClick: () -> Unit) = label(text, 13f, if (filled) Theme.onPink else Theme.text, true).apply {
        gravity = Gravity.CENTER
        background = if (filled) Theme.on(cut = dp(8).toFloat()) else Theme.off(cut = dp(8).toFloat())
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onClick() }
    }

    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val match = ViewGroup.LayoutParams.MATCH_PARENT

    fun refresh() {
        box.removeAllViews()
        val id = deckId
        val deck = store.load(id)
        val head = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("${deck.name}  ▾", 18f, Theme.hot, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { decks() }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        head.addView(button("FIELD", false) { onField(deck) }, LinearLayout.LayoutParams(wrap, dp(44)).apply { rightMargin = dp(6) })
        head.addView(button("TEST", true) {
            if (deck.total(Deck.MAIN) == 0) toast("Add cards to the Main Deck first.") else onTest(deck)
        }, LinearLayout.LayoutParams(wrap, dp(44)))
        box.addView(head)

        val tabs = LinearLayout(activity)
        Deck.SECTIONS.forEachIndexed { i, s ->
            tabs.addView(button("$s · ${deck.total(s)}", s == section) { section = s; refresh() },
                LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) leftMargin = dp(6) })
        }
        box.addView(tabs, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(10) })

        val shown = deck.entries.filter { it.section == section }
        if (shown.isEmpty()) {
            box.addView(label("No cards here yet.", 14f, Theme.muted), LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(14) })
        }
        for (kind in Deck.KINDS) {
            val of = shown.filter { it.kind == kind }
            if (of.isEmpty()) continue
            box.addView(label("${kind.uppercase()}S · ${of.sumOf { it.count }}", 12f, Theme.label), LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(14) })
            of.forEach { box.addView(row(id, deck, it), LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(6) }) }
        }
        box.addView(button("+ ADD CARDS", true) { addSheet() }, LinearLayout.LayoutParams(match, dp(48)).apply { topMargin = dp(16) })
    }

    private fun row(id: String, deck: Deck, e: DeckEntry) = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Theme.plane)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        addView(ImageView(activity).apply { setImageBitmap(store.picture(e.file)) }, LinearLayout.LayoutParams(dp(34), dp(50)))
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            addView(label(e.name, 15f, Color.WHITE, true).apply { maxLines = 2 })
            addView(label(e.source, 12f, Theme.muted))
            setOnClickListener { edit(id, deck, e) }
        }
        addView(texts, LinearLayout.LayoutParams(0, wrap, 1f))
        addView(button("−", false) {
            if (e.count > 1) {
                e.count--
                store.save(id, deck)
                refresh()
            } else remove(id, deck, e)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(label(e.count.toString(), 15f, Color.WHITE, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(30), wrap))
        addView(button("+", false) {
            if (e.count < Deck.MAX_COPIES) e.count++
            store.save(id, deck)
            refresh()
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
    }

    private fun remove(id: String, deck: Deck, e: DeckEntry) {
        ThemedBuilder(activity).setTitle("Remove ${e.name}?")
            .setPositiveButton("Remove") { _, _ ->
                deck.entries.remove(e)
                store.save(id, deck)
                store.drop(listOf(e.file, e.back))
                refresh()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun edit(id: String, deck: Deck, e: DeckEntry) {
        ThemedBuilder(activity).setTitle(e.name)
            .setItems(arrayOf("Rename", "Move to another deck part", "Change kind", "Remove")) { _, i ->
                when (i) {
                    0 -> ask("Card name", e.name) { e.name = it; store.save(id, deck); refresh() }
                    1 -> choose("Goes into", Deck.SECTIONS) { e.section = it; store.save(id, deck); refresh() }
                    2 -> choose("Card kind", Deck.KINDS) { e.kind = it; store.save(id, deck); refresh() }
                    else -> remove(id, deck, e)
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun choose(title: String, options: List<String>, done: (String) -> Unit) {
        ThemedBuilder(activity).setTitle(title).setItems(options.toTypedArray()) { _, i -> done(options[i]) }.setNegativeButton("Cancel", null).show()
    }

    private fun ask(title: String, value: String, done: (String) -> Unit) {
        val input = EditText(activity).apply { setText(value); setSingleLine(true); selectAll() }
        ThemedBuilder(activity).setTitle(title).setView(input)
            .setPositiveButton("OK") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("Cancel", null).show()
    }

    private fun decks() {
        val ids = store.ids()
        val names = ids.map { val d = store.load(it); "${d.name} · ${d.total(Deck.MAIN)}" }
        val actions = listOf("+ New deck", "Rename this deck", "Delete this deck")
        ThemedBuilder(activity).setTitle("Decks")
            .setItems((names + actions).toTypedArray()) { _, i ->
                val cur = deckId
                when (i - ids.size) {
                    0 -> ask("New deck", "Deck ${ids.size + 1}") { name ->
                        val n = store.newId()
                        store.save(n, Deck(name))
                        prefs.edit().putString("deck", n).apply()
                        refresh()
                    }
                    1 -> {
                        val d = store.load(cur)
                        ask("Deck name", d.name) { d.name = it; store.save(cur, d); refresh() }
                    }
                    2 -> ThemedBuilder(activity).setTitle("Delete ${store.load(cur).name}?")
                        .setPositiveButton("Delete") { _, _ -> store.delete(cur); refresh() }
                        .setNegativeButton("Cancel", null).show()
                    else -> {
                        prefs.edit().putString("deck", ids[i]).apply()
                        refresh()
                    }
                }
            }.setNegativeButton("Close", null).show()
    }

    /** Where new cards go, what they are and how many; kept in prefs so it survives the file picker. */
    private fun addSheet() {
        val sheet = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        fun choices(title: String, options: List<String>, key: String, current: String) {
            sheet.addView(label(title, 12f, Theme.label), LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = dp(10) })
            val row = LinearLayout(activity)
            var chosen = current
            fun fill() {
                row.removeAllViews()
                options.forEach { o ->
                    row.addView(button(o, o == chosen) { chosen = o; prefs.edit().putString(key, o).apply(); fill() },
                        LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
                }
            }
            prefs.edit().putString(key, current).apply()
            fill()
            sheet.addView(row, LinearLayout.LayoutParams(match, wrap).apply { topMargin = dp(4) })
        }
        choices("Goes into", Deck.SECTIONS, "deckAddSection", section)
        choices("Card kind", Deck.KINDS, "deckAddKind", prefs.getString("deckAddKind", null) ?: "Monster")
        choices("Copies of each", listOf("1", "2", "3"), "deckAddCopies", "1")
        var dialog: android.app.AlertDialog? = null
        for ((text, what) in listOf("From pictures…" to "pictures", "From set files…" to "sets", "Current card" to "current")) {
            sheet.addView(button(text, what == "pictures") { dialog?.dismiss(); onAdd(what) },
                LinearLayout.LayoutParams(match, dp(46)).apply { topMargin = dp(10) })
        }
        dialog = ThemedBuilder(activity).setTitle("Add cards").setView(android.widget.ScrollView(activity).apply { addView(sheet) })
            .setNegativeButton("Close", null).show()
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()
}
