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
        if (zone == c.zone && !bottom && zone !in PILES) return
        cards.remove(c)
        if (c.token && (zone in PILES || zone == HAND)) return
        if (zone in PILES || zone == HAND) c.reset()
        c.zone = zone
        if (bottom) cards.add(0, c) else cards.add(c)
    }

    /** A token in the first free monster zone; false when all five are taken. */
    fun token(): Boolean {
        val free = MONSTERS.firstOrNull { top(it) == null } ?: return false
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
    }
}
