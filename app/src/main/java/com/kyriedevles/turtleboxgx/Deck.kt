package com.kyriedevles.turtleboxgx

/** A deck for the solo test and the state of one test game. Plain Kotlin, no Android, so it is unit tested. */
data class DeckEntry(
    val id: Int,
    var name: String,
    var section: String,
    var kind: String,
    var count: Int,
    /** Picture file of the card's face; [back] is the other side of a double-sided card ("" for none). */
    val file: String,
    val back: String = "",
    val source: String = "",
)

class Deck(var name: String, val entries: MutableList<DeckEntry> = ArrayList()) {
    fun total(section: String): Int = entries.filter { it.section == section }.sumOf { it.count }

    fun nextId(): Int = (entries.maxOfOrNull { it.id } ?: 0) + 1

    /** First line the deck's name, then one tab-separated line per card. */
    fun write(): String = buildString {
        append(clean(name)).append('\n')
        for (e in entries) {
            append(listOf(e.id.toString(), clean(e.name), e.section, e.kind, e.count.toString(), e.file, e.back, clean(e.source)).joinToString("\t")).append('\n')
        }
    }

    companion object {
        const val MAIN = "Main"
        const val EXTRA = "Extra"
        const val SIDE = "Side"
        val SECTIONS = listOf(MAIN, EXTRA, SIDE)
        val KINDS = listOf("Monster", "Spell", "Trap")
        const val MAX_COPIES = 99

        private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

        fun read(text: String): Deck {
            val lines = text.split('\n')
            val d = Deck(lines.firstOrNull().orEmpty().ifBlank { "My deck" })
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                if (f.size < 8) continue
                val id = f[0].toIntOrNull() ?: continue
                d.entries.add(DeckEntry(id, f[1], f[2], f[3], (f[4].toIntOrNull() ?: 1).coerceIn(1, MAX_COPIES), f[5], f[6], f[7]))
            }
            return d
        }
    }
}

/** One physical card in a test game. [zone] is one of the names in [Duel]. */
class DuelCard(val uid: Int, val name: String, val file: String, val back: String, val fromExtra: Boolean, val token: Boolean = false) {
    var zone = Duel.DECK
    var def = false
    var down = false
    var otherSide = false
    var counters = 0

    /** Where its middle is in an open area, as parts of the area's width and height. */
    var px = 0.5f
    var py = 0.5f

    fun reset() {
        def = false
        down = false
        otherSide = false
        counters = 0
    }
}

/** The field of a solo test: no rules are enforced, cards go wherever they are put. */
class Duel(deck: Deck, private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    /** Every card; cards in the same zone are ordered, the last one on top. */
    val cards = ArrayList<DuelCard>()
    var lp = 8000

    /** The zones the field shows; cards are only put into these on their own. Null: all of them. */
    var available: Set<String>? = null

    /** Set from the field's own zones: extra piles, zones that turn cards face-down and zones that allow sideways. */
    var ownPiles: Set<String> = emptySet()
    var faceDownZones: Set<String> = emptySet()
    var sidewaysZones: Set<String> = emptySet()

    fun isPile(zone: String) = zone in PILES || zone in ownPiles

    private fun canTurn(zone: String) = isMonsterZone(zone) || zone in sidewaysZones

    fun has(zone: String) = available?.contains(zone) != false

    fun configure(zones: List<FieldLayout.Zone>) {
        available = zones.map { it.id }.toSet()
        ownPiles = zones.filter { it.kind == FieldLayout.PILE }.map { it.id }.toSet()
        faceDownZones = zones.filter { it.faceDown }.map { it.id }.toSet()
        sidewaysZones = zones.filter { it.sideways && it.kind != FieldLayout.PILE }.map { it.id }.toSet()
    }
    private var nextUid = 1

    init {
        for (e in deck.entries) {
            if (e.section == Deck.SIDE) continue
            repeat(e.count) {
                val extra = e.section == Deck.EXTRA
                cards.add(DuelCard(nextUid++, e.name, e.file, e.back, extra).also { c -> c.zone = if (extra) EXTRA else DECK })
            }
        }
        shuffle()
    }

    fun inZone(zone: String): List<DuelCard> = cards.filter { it.zone == zone }

    fun top(zone: String): DuelCard? = cards.lastOrNull { it.zone == zone }

    fun card(uid: Int): DuelCard? = cards.firstOrNull { it.uid == uid }

    fun shuffle() {
        val order = inZone(DECK).shuffled(random)
        cards.removeAll { it.zone == DECK }
        cards.addAll(order)
    }

    fun draw(): DuelCard? = top(DECK)?.also { move(it.uid, HAND) }

    /** Puts the card on top of [zone] ([bottom]: under it). A token leaving the field is gone. */
    fun move(uid: Int, zone: String, bottom: Boolean = false) {
        val c = card(uid) ?: return
        if (zone == c.zone && !bottom && !isPile(zone)) return
        cards.remove(c)
        if (c.token && (isPile(zone) || zone == HAND)) return
        if (isPile(zone) || zone == HAND) c.reset()
        // Spell & Trap and Field Zones have no Defense Position.
        if (!canTurn(zone)) c.def = false
        if (zone in faceDownZones) c.down = true
        if (zone != c.zone) {
            c.px = 0.5f
            c.py = 0.5f
        }
        c.zone = zone
        if (bottom) cards.add(0, c) else cards.add(c)
    }

    /** Lays the card at a spot of an open area, over the cards already there. */
    fun place(uid: Int, zone: String, px: Float, py: Float) {
        val c = card(uid) ?: return
        if (c.zone != zone) move(uid, zone) else {
            cards.remove(c)
            cards.add(c)
        }
        c.px = px.coerceIn(0f, 1f)
        c.py = py.coerceIn(0f, 1f)
    }

    /**
     * The next battle position of a card on the field: Attack, Defense, face-down Defense and round again; in the other
     * zones face-up and face-down.
     */
    fun cycle(uid: Int) {
        val c = card(uid) ?: return
        when {
            isPile(c.zone) || c.zone == HAND -> return
            !canTurn(c.zone) -> c.down = !c.down
            !c.def && !c.down -> c.def = true
            c.def && !c.down -> c.down = true
            else -> {
                c.def = false
                c.down = false
            }
        }
    }

    /** Sends the top card of the deck to the GY. */
    fun mill() {
        top(DECK)?.let { move(it.uid, GY) }
    }

    /** Pot of Desires: banish the top 10 face-down, draw 2. False when the deck is too small. */
    fun desires(): Boolean {
        if (inZone(DECK).size < 12) return false
        repeat(10) {
            val c = top(DECK)!!
            move(c.uid, BANISHED)
            c.down = true
        }
        repeat(2) { draw() }
        return true
    }

    /** Pot of Extravagance: banish [count] (3 or 6) random Extra Deck cards face-down, draw 1 for each 3. */
    fun extravagance(count: Int): Boolean {
        if (inZone(EXTRA).size < count || inZone(DECK).size < count / 3) return false
        inZone(EXTRA).shuffled(random).take(count).forEach {
            move(it.uid, BANISHED)
            it.down = true
        }
        repeat(count / 3) { draw() }
        return true
    }

    /** Pot of Avarice: shuffle these 5 back (Extra Deck monsters go back there), then draw 2. */
    fun avarice(uids: List<Int>): Boolean {
        if (uids.size != 5) return false
        for (uid in uids) {
            val c = card(uid) ?: continue
            move(uid, if (c.fromExtra) EXTRA else DECK)
        }
        shuffle()
        repeat(2) { draw() }
        return true
    }

    /** The first empty one of [zones] that the field has. */
    fun freeZone(zones: List<String>): String? = zones.firstOrNull { available?.contains(it) != false && top(it) == null }

    /** A token in the first free monster zone; false when all five are taken. */
    fun token(): Boolean {
        val free = freeZone(MONSTERS) ?: return false
        cards.add(DuelCard(nextUid++, "Token", "", "", false, token = true).also { it.zone = free; it.def = true })
        return true
    }

    companion object {
        const val DECK = "deck"
        const val EXTRA = "extra"
        const val HAND = "hand"
        const val GY = "gy"
        const val BANISHED = "ban"
        const val FIELD = "field"
        val EMZ = listOf("emz1", "emz2")
        val MONSTERS = (1..5).map { "m$it" }
        val SPELLS = (1..5).map { "s$it" }
        val PILES = setOf(DECK, EXTRA, GY, BANISHED)

        /** The other side of the mat: its zones carry this prefix. */
        const val OPPONENT = "o:"

        fun isMonsterZone(zone: String): Boolean = zone.removePrefix(OPPONENT).let { it in MONSTERS || it in EMZ }
    }
}
