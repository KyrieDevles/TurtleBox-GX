package com.kyriedevles.turtleboxgx

/**
 * `<spread when="…" shared="…" label="…">`: while `when` holds, the card is drawn together with the extra cards listed
 * inside it (`<card at="x,y" label="…">`), each one placed by how many cards it sits from the main card at 0,0 (Rush
 * Duel Maximum: -1,0 and 1,0). Every card is a full card with its own settings; only what `shared` names (the artwork)
 * comes from the main card. A shared element is drawn once across all the cards, and image layers lie across them too.
 *
 * `<mode label="…" cards="…">` entries add a button that cycles which extra cards are shown.
 */
class Spread(val whenExpr: String, val shared: List<String>, mainLabel: String, extra: List<Card>, showMain: Boolean = true, val flip: Flip? = null, val flat: Boolean = false) {
    /** One card: [x] and [y] count cards right and down from the main one. */
    class Card(val x: Int, val y: Int, val label: String, val isBack: Boolean = false) {
        /** `<default name value>` inside `<card>`: what this card shows while it has no value of its own. */
        val defaults = LinkedHashMap<String, String>()

        /** `copy="main"`: every setting this card has no value of its own for is the main card's. */
        var copiesMain = false

        val isMain: Boolean get() = x == 0 && y == 0

        /** Where this card's own settings are kept in the card's values ("" for the main card). */
        val prefix: String get() = if (isMain) "" else if (isBack) "@back/" else "@$x,$y/"

        /** The same for a file name. */
        val filePrefix: String get() = if (isMain) "" else if (isBack) "back_" else "card_${x}_${y}_"
    }

    /** One `<mode>`: its button text and the extra cards it shows, by label (null = all of them, empty = none). */
    class Mode(val label: String, val cards: List<String>?, val showMain: Boolean = true)

    /**
     * `<flip>`: a double-sided card. The main card is the front and the one extra card the back; only one shows at a
     * time, and a button and a swipe turn it over. The values are as written and may be `{{names}}`.
     */
    class Flip(val style: String = "", val drag: String = "", val spin: String = "", val time: String = "", val revolution: String = "") {
        /** "turn", "lift" (the default) or "dip". */
        fun styleFor(ctx: Ctx): String = ctx.sub(style).trim().lowercase().takeIf { it == "turn" || it == "dip" } ?: "lift"

        /** Swiping turns the card, unless `drag="off"`. */
        fun dragFor(ctx: Ctx): Boolean = ctx.sub(drag).trim().lowercase() != "off"

        /** `spin="free"`, `"momentum"` or `"swap"`: a flicked card keeps spinning. */
        fun freeFor(ctx: Ctx): Boolean = ctx.sub(spin).trim().lowercase().let { it == "free" || it == "momentum" || it == "swap" }

        /** With "free" where it stops has some chance in it; with "momentum" only the flick decides. */
        fun randomFor(ctx: Ctx): Boolean = ctx.sub(spin).trim().lowercase() == "free"

        /** `spin="swap"`: a flicked card always stops on the side opposite the one it was flicked from. */
        fun swapFor(ctx: Ctx): Boolean = ctx.sub(spin).trim().lowercase() == "swap"

        /** `revolution="5"`: how many full turns a flicked spin makes; 0 (left out) goes by the flick. */
        fun revolutionsFor(ctx: Ctx): Int = ctx.sub(revolution).trim().toIntOrNull()?.coerceIn(0, 20) ?: 0

        /** How long one flip takes, in ms. */
        fun timeFor(ctx: Ctx): Int = ctx.sub(time).trim().toIntOrNull()?.coerceIn(100, 3000) ?: 600
    }

    /** The modes the button cycles through, in file order; the first is the default. Empty: no button. */
    var modes: List<Mode> = emptyList()

    /** The cards slide together when they first show, unless `animate="off"`. */
    var animate = true

    /** `time="1300"`: how long the cards take to come together, in ms; may be `{{names}}`. */
    var time = ""

    fun timeFor(ctx: Ctx): Int = ctx.sub(time).trim().toIntOrNull()?.coerceIn(100, 5000) ?: 1300

    /**
     * `button=`: "cycle" (default) goes to the next mode on a tap, "dropdown" lists the modes on a tap, "hybrid" goes
     * to the next on a tap and lists them when held.
     */
    var button = "cycle"

    val listOnTap: Boolean get() = button == "dropdown"
    val listOnHold: Boolean get() = button == "hybrid"

    val main = Card(0, 0, mainLabel.ifBlank { "Main" })

    /** Every card, in reading order (top to bottom, then left to right). */
    val cards: List<Card> = extra.filterNot { it.isMain }.distinctBy { it.x to it.y }
        // The main card is left out only when another card is there to show.
        .let { if (showMain || it.isEmpty()) listOf(main) + it else it }
        .sortedWith(compareBy<Card> { it.y }.thenBy { it.x })

    /** A `<flip>` showing one side at a time; [flat] is the same card with both sides laid out like a spread. */
    val stacked: Boolean = flip != null && !flat

    // The two sides of a flip card lie on top of each other, so its picture is one card.
    val minX = if (stacked) 0 else cards.minOf { it.x }
    val maxX = if (stacked) 0 else cards.maxOf { it.x }
    val minY = if (stacked) 0 else cards.minOf { it.y }
    val maxY = if (stacked) 0 else cards.maxOf { it.y }

    /** The picture's size in cards. */
    val cols = maxX - minX + 1
    val rows = maxY - minY + 1

    fun active(ctx: Ctx): Boolean = cards.size > 1 && (whenExpr.isBlank() || Expr.eval(whenExpr, ctx))

    /** The mode a card stored as [stored] is in: the one of that label, else the first. */
    fun modeFor(stored: String?): Mode? = modes.firstOrNull { it.label == stored } ?: modes.firstOrNull()

    /** The label after [stored]'s mode, going round. */
    fun nextMode(stored: String?): String? =
        modeFor(stored)?.let { modes[(modes.indexOf(it) + 1) % modes.size].label }

    private val trimmed = HashMap<String, Spread>()

    /** A flip's two sides next to each other: the back moves beside the front and keeps its own settings. */
    private val sideBySide: Spread by lazy {
        val backs = cards.filter { it.isBack }.map { old ->
            Card(1, 0, old.label, isBack = true).also {
                it.copiesMain = old.copiesMain
                it.defaults.putAll(old.defaults)
            }
        }
        Spread(whenExpr, shared, main.label, backs, flip = flip, flat = true).also { it.animate = animate }
    }

    /**
     * This spread with only the cards of the current mode. A mode with no extra cards still gives a spread (of the main
     * card alone), so shared artwork keeps covering its box without stretching.
     */
    fun inMode(stored: String?): Spread {
        if (flip != null) return if (stored == FLAT) sideBySide else this
        val mode = modeFor(stored) ?: return this
        val names = mode.cards?.map { it.lowercase() }
        val shown = cards.filter { it.isMain || names == null || it.label.lowercase() in names }
        if (shown.size == cards.size && mode.showMain) return this
        return trimmed.getOrPut(mode.label) { Spread(whenExpr, shared, main.label, shown, mode.showMain).also { it.animate = animate; it.time = time } }
    }

    fun cardAt(x: Int, y: Int): Card? = cards.firstOrNull { it.x == x && it.y == y }

    /** The elements drawn once across all the cards: the ones `shared` names by id. */
    fun sharedElements(layout: Layout): Set<Element> {
        val ids = shared.map { it.lowercase() }.toSet()
        return layout.elements.filter { it.attrs["id"]?.lowercase() in ids }.toSet()
    }

    /**
     * The settings every card takes from the main card: the settings and menus `shared` names (a menu brings everything
     * in it), and what a shared element is filled from (its `click` and the `{{names}}` in its pictures).
     */
    fun sharedSettings(layout: Layout): Set<String> {
        cache?.let { if (it.first === layout) return it.second }
        val out = HashSet<String>()
        fun add(name: String) {
            val d = layout.datas[name] ?: return
            if (!out.add(name)) return
            if (d.type == "multi_select" || d.type == "togglegrid") d.items.forEach { add(it.second) }
            d.gear?.let { add(it) }
        }
        shared.forEach { add(it) }
        val refs = Regex("\\{\\{\\s*([^{}]+?)\\s*\\}\\}")
        for (e in sharedElements(layout)) {
            e.attrs["click"]?.let { add(it) }
            e.srcs.forEach { s -> refs.findAll(s.value).forEach { add(it.groupValues[1]) } }
        }
        cache = layout to out
        return out
    }

    private var cache: Pair<Layout, Set<String>>? = null

    /** True for a stored value that belongs to the whole picture, whichever card is being edited. */
    private fun isWhole(key: String, settings: Set<String>): Boolean =
        key in settings || key == "template" || key == MODE_KEY || key == LayoutUnits.KEY || key == ElementOverrides.KEY ||
            key == "imglayers" || key.startsWith("style_il") || textLayerKey.containsMatchIn(key)

    /** [values] (the whole card's) as [card] sees them: reading and writing go to that card's own settings. */
    fun view(layout: Layout, card: Card, values: MutableMap<String, String>): MutableMap<String, String> {
        if (card.isMain) return values
        val settings = sharedSettings(layout)
        // A card default is read from the main card: {{cardname}} there is the main card's name.
        val fallback = { name: String ->
            card.defaults[name]?.let { Ctx(layout, values).sub(it) } ?: if (card.copiesMain) values[name] else null
        }
        return CardValues(values, card.prefix, fallback) { isWhole(it, settings) }
    }

    companion object {
        /** The card value holding the chosen `<mode>`'s label. */
        const val MODE_KEY = "spreadmode"

        /** [MODE_KEY]'s value while a flip card shows both sides. */
        const val FLAT = "flat"

        private val textLayerKey = Regex("_tl[0-9a-z]+$")
    }
}

/**
 * The value of [name] for a card: its own, else what a side card of a spread takes from its `<default>` or the main
 * card. For places that read stored values without going through [Ctx].
 */
fun Map<String, String>.inherited(name: String): String? = this[name] ?: (this as? CardValues)?.fallback?.invoke(name)

/** One card's window on the stored values: its own keys carry [prefix], shared ones do not. */
class CardValues(
    private val base: MutableMap<String, String>,
    private val prefix: String,
    /** The card's default for a setting, or null. Not a stored value: [get] does not return it, [Ctx] uses it. */
    val fallback: (String) -> String?,
    private val shared: (String) -> Boolean,
) : AbstractMutableMap<String, String>() {
    private fun stored(key: String) = if (shared(key)) key else prefix + key

    override fun get(key: String): String? = base[stored(key)]
    override fun containsKey(key: String): Boolean = base.containsKey(stored(key))
    override fun put(key: String, value: String): String? = base.put(stored(key), value)
    override fun remove(key: String): String? = base.remove(stored(key))

    /** A copy of this card's entries (removing through its iterator removes the stored value). */
    override val entries: MutableSet<MutableMap.MutableEntry<String, String>>
        get() {
            val list = ArrayList<MutableMap.MutableEntry<String, String>>()
            for ((k, v) in base.entries.map { it.key to it.value }) {
                val name = if (k.startsWith(prefix)) k.substring(prefix.length) else if (!k.startsWith("@") && shared(k)) k else continue
                list.add(Entry(name, v))
            }
            return object : AbstractMutableSet<MutableMap.MutableEntry<String, String>>() {
                override val size: Int get() = list.size
                override fun add(element: MutableMap.MutableEntry<String, String>): Boolean {
                    put(element.key, element.value)
                    return true
                }
                override fun iterator(): MutableIterator<MutableMap.MutableEntry<String, String>> {
                    val inner = list.iterator()
                    return object : MutableIterator<MutableMap.MutableEntry<String, String>> {
                        var last: MutableMap.MutableEntry<String, String>? = null
                        override fun hasNext() = inner.hasNext()
                        override fun next() = inner.next().also { last = it }
                        override fun remove() {
                            val e = last ?: return
                            inner.remove()
                            this@CardValues.remove(e.key)
                        }
                    }
                }
            }
        }

    private inner class Entry(override val key: String, private var v: String) : MutableMap.MutableEntry<String, String> {
        override val value: String get() = v
        override fun setValue(newValue: String): String {
            val old = v
            v = newValue
            this@CardValues.put(key, newValue)
            return old
        }
        override fun equals(other: Any?) = other is Map.Entry<*, *> && other.key == key && other.value == v
        override fun hashCode() = key.hashCode() xor v.hashCode()
    }
}
