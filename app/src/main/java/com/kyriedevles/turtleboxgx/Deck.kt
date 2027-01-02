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

/** One physical card in a test game. [zone] is one of the names in [Duel] or a zone of the field's own. */
class DuelCard(val uid: Int, var name: String, val file: String, val back: String, val fromExtra: Boolean, val token: Boolean = false) {
    var zone = Duel.DECK
    /** How far the card is turned from the way its zone lies, in degrees clockwise (0 upright, 180 upside down). */
    var turn = 0
    var down = false
    /** Face-down, but shown to its owner. */
    var peek = false
    var otherSide = false
    var counters = 0
    /** Counters with names of their own, and a short note. */
    val marks = LinkedHashMap<String, Int>()
    var note = ""
    /** The uid of the card this one is tucked under or attached to, or 0. */
    var host = 0
    /** With a [host]: attached (its side shows) rather than tucked (its foot shows). */
    var equip = false

    /** Where its middle is in an open area, as parts of the area's width and height. */
    var px = 0.5f
    var py = 0.5f

    /** Sideways, as a Defense Position card is. */
    var def: Boolean
        get() = turn == Duel.DEFENSE || turn == 90
        set(v) { turn = if (v) Duel.DEFENSE else 0 }

    fun reset() {
        turn = 0
        down = false
        peek = false
        otherSide = false
        counters = 0
        marks.clear()
        note = ""
        host = 0
    }

    fun copy() = DuelCard(uid, name, file, back, fromExtra, token).also {
        it.zone = zone
        it.turn = turn
        it.down = down
        it.peek = peek
        it.otherSide = otherSide
        it.counters = counters
        it.marks.putAll(marks)
        it.note = note
        it.host = host
        it.equip = equip
        it.px = px
        it.py = py
    }

    fun state() = "$uid,$name,$zone,$turn,$down,$peek,$otherSide,$counters,$marks,$note,$host,$equip,$px,$py"
}

/** The field of a solo test: no rules are enforced, cards go wherever they are put. */
class Duel(deck: Deck, private val random: kotlin.random.Random = kotlin.random.Random.Default) {
    /** Every card; cards in the same zone are ordered, the last one on top. */
    val cards = ArrayList<DuelCard>()
    var lp = 8000
    var opponentLp = 8000
    /** Named scores and counters that belong to the table. */
    val trackers = LinkedHashMap<String, Int>()
    var turnNumber = 1
    var phase = 0

    /** The zones the field shows; cards are only put into these on their own. Null: all of them. */
    var available: Set<String>? = null
    private var nextUid = 1

    /** Set from the field's own zones: extra piles, zones that turn cards face-down and zones that allow sideways. */
    var ownPiles: Set<String> = emptySet()
    var faceDownZones: Set<String> = emptySet()
    var sidewaysZones: Set<String> = emptySet()
    /** How cards lie when they enter a zone, and the positions a tap goes through there. */
    private var entering: Map<String, Int> = emptyMap()
    private var tapping: Map<String, List<String>> = emptyMap()

    fun isPile(zone: String) = zone in PILES || zone in ownPiles

    private fun canTurn(zone: String) = isMonsterZone(zone) || zone in sidewaysZones

    fun has(zone: String) = available?.contains(zone) != false

    fun configure(zones: List<FieldLayout.Zone>) {
        available = zones.map { it.id }.toSet()
        ownPiles = zones.filter { it.kind == FieldLayout.PILE }.map { it.id }.toSet()
        faceDownZones = zones.filter { it.faceDown }.map { it.id }.toSet()
        sidewaysZones = zones.filter { it.sideways && it.kind != FieldLayout.PILE }.map { it.id }.toSet()
        entering = zones.filter { it.enter != 0 }.associate { it.id to it.enter }
        tapping = zones.filter { it.tap.isNotEmpty() }.associate { z -> z.id to z.tap.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
    }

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

    fun shuffle(zone: String = DECK) {
        val order = inZone(zone).shuffled(random)
        cards.removeAll { it.zone == zone }
        cards.addAll(order)
    }

    fun draw(): DuelCard? = top(DECK)?.also { move(it.uid, HAND) }

    /**
     * Puts the card on top of [zone] ([bottom]: under it). A token leaving the field is gone. Cards tucked under or
     * attached to it come along on the field and stay behind when it leaves.
     */
    fun move(uid: Int, zone: String, bottom: Boolean = false) {
        val c = card(uid) ?: return
        if (zone == c.zone && !bottom && !isPile(zone)) return
        val leaving = isPile(zone) || zone == HAND
        val carried = cards.filter { it.host == uid }
        cards.remove(c)
        if (c.token && leaving) {
            carried.forEach { it.host = 0 }
            return
        }
        if (zone != c.zone) {
            // A card keeps lying sideways between zones that both allow it.
            val keep = c.def && canTurn(c.zone) && canTurn(zone)
            c.turn = entering[zone] ?: if (keep) c.turn else 0
            c.px = 0.5f
            c.py = 0.5f
            c.host = 0
        }
        if (leaving) {
            c.reset()
        }
        if (zone in faceDownZones) c.down = true
        c.zone = zone
        if (bottom) cards.add(0, c) else cards.add(c)
        for (a in carried) {
            if (leaving) a.host = 0 else {
                cards.remove(a)
                a.zone = zone
                a.px = c.px
                a.py = c.py
                cards.add(cards.indexOf(c), a)
            }
        }
    }

    /** Lays the card at a spot of an open area, over the cards already there. */
    fun place(uid: Int, zone: String, px: Float, py: Float) {
        val c = card(uid) ?: return
        val carried = cards.filter { it.host == uid }
        if (c.zone != zone) move(uid, zone) else {
            c.host = 0
            cards.removeAll(carried)
            cards.remove(c)
            cards.addAll(carried)
            cards.add(c)
        }
        c.px = px.coerceIn(0f, 1f)
        c.py = py.coerceIn(0f, 1f)
        carried.forEach { it.px = c.px; it.py = c.py }
    }

    /** Moves every card of a zone, keeping their order, positions and attachments. */
    fun moveStack(from: String, to: String) {
        if (from == to) return
        val stack = inZone(from)
        if (stack.isEmpty()) return
        if (isPile(to) || to == HAND) {
            stack.forEach { move(it.uid, to) }
            return
        }
        cards.removeAll(stack)
        for (c in stack) {
            if (!(canTurn(from) && canTurn(to))) c.turn = entering[to] ?: 0
            c.zone = to
            if (to in faceDownZones) c.down = true
            cards.add(c)
        }
    }

    /** Puts [uid] into [other]'s zone, directly over it or directly under it. */
    fun stack(uid: Int, other: Int, under: Boolean) {
        val t = card(other) ?: return
        val c = card(uid) ?: return
        if (c === t) return
        if (c.zone != t.zone) move(uid, t.zone)
        if (card(uid) == null) return
        c.host = 0
        c.px = t.px
        c.py = t.py
        cards.remove(c)
        cards.add(cards.indexOf(t) + if (under) 0 else 1, c)
    }

    /** Tucks [uid] under [other] ([equip]: attaches it), so that it follows that card. */
    fun attach(uid: Int, other: Int, equip: Boolean) {
        val t = card(other) ?: return
        val c = card(uid) ?: return
        // Never a ring: a card cannot follow one of its own followers.
        var up: DuelCard? = t
        while (up != null) {
            if (up.uid == uid) return
            up = card(up.host)
        }
        val carried = cards.filter { it.host == uid }
        stack(uid, other, under = true)
        if (card(uid) == null) return
        c.host = other
        c.equip = equip
        for (a in carried) {
            cards.remove(a)
            a.zone = c.zone
            a.px = c.px
            a.py = c.py
            cards.add(cards.indexOf(c), a)
        }
    }

    /**
     * The next position of a card on the field. A zone with its own list goes through that; otherwise Attack, Defense,
     * face-down Defense and round again, and in zones without Defense face-up and face-down.
     */
    fun cycle(uid: Int) {
        val c = card(uid) ?: return
        if (isPile(c.zone) || c.zone == HAND) return
        val list = tapping[c.zone]
        when {
            list != null -> {
                val next = list[(list.indexOf("${c.turn}${if (c.down) "d" else ""}") + 1) % list.size]
                c.turn = next.removeSuffix("d").toIntOrNull() ?: 0
                c.down = next.endsWith("d")
                c.peek = false
            }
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

    /** Puts the top cards of the deck in this order, the first of [uids] on top. */
    fun reorderTop(uids: List<Int>) {
        val picked = uids.mapNotNull { card(it) }.filter { it.zone == DECK }
        cards.removeAll(picked)
        cards.addAll(picked.asReversed())
    }

    /** One custom-button step. */
    fun run(step: FieldLayout.Step) {
        val list = inZone(step.from)
        val n = if (step.count <= 0) list.size else minOf(step.count, list.size)
        when (step.action) {
            "shuffle" -> shuffle(step.from)
            "move", "random" -> {
                if (step.from == step.to || !(step.to == HAND || has(step.to))) return
                val picked = if (step.action == "random") list.shuffled(random).take(n) else list.takeLast(n).asReversed()
                for (c in picked) {
                    move(c.uid, step.to)
                    if (step.down) c.down = true
                }
            }
            "untap" -> cards.forEach { if (!isPile(it.zone) && it.zone != HAND) it.turn = entering[it.zone] ?: 0 }
            "life" -> lp = maxOf(0, lp + step.count)
        }
    }

    // ---- undo ----

    private class Memory(
        val cards: List<DuelCard>, val lp: Int, val opponentLp: Int, val trackers: Map<String, Int>,
        val turn: Int, val phase: Int, val state: String,
    )

    private val past = ArrayList<Memory>()

    private fun state() = cards.joinToString(";") { it.state() } + "|$lp|$opponentLp|$trackers|$turnNumber|$phase"

    /** Remembers how things are, before something the player does. Doing nothing afterwards costs no undo step. */
    fun mark() {
        val now = state()
        if (past.lastOrNull()?.state == now) return
        past.add(Memory(cards.map { it.copy() }, lp, opponentLp, LinkedHashMap(trackers), turnNumber, phase, now))
        if (past.size > 100) past.removeAt(0)
    }

    fun undo(): Boolean {
        val now = state()
        while (past.isNotEmpty()) {
            val m = past.removeAt(past.size - 1)
            if (m.state == now) continue
            cards.clear()
            cards.addAll(m.cards)
            lp = m.lp
            opponentLp = m.opponentLp
            trackers.clear()
            trackers.putAll(m.trackers)
            turnNumber = m.turn
            phase = m.phase
            return true
        }
        return false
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

    /** A token in [zone], or else in the first free monster zone; false when there is no room. */
    fun token(name: String = "Token", zone: String? = null): Boolean {
        val free = zone ?: freeZone(MONSTERS) ?: return false
        cards.add(DuelCard(nextUid++, name, "", "", false, token = true).also { it.zone = free; it.turn = entering[free] ?: if (canTurn(free)) DEFENSE else 0 })
        return true
    }

    /** A copy of a card on top of it, as a token. */
    fun duplicate(uid: Int) {
        val c = card(uid) ?: return
        cards.add(DuelCard(nextUid++, c.name, c.file, c.back, false, token = true).also { it.zone = c.zone; it.turn = c.turn; it.px = c.px; it.py = c.py })
    }

    companion object {
        const val DECK = "deck"
        const val EXTRA = "extra"
        const val HAND = "hand"
        const val GY = "gy"
        const val BANISHED = "ban"
        const val FIELD = "field"
        /** Sideways as a Defense Position card lies (turned left). */
        const val DEFENSE = 270
        val EMZ = listOf("emz1", "emz2")
        val MONSTERS = (1..5).map { "m$it" }
        val SPELLS = (1..5).map { "s$it" }
        val PILES = setOf(DECK, EXTRA, GY, BANISHED)

        /** The other side of the mat: its zones carry this prefix. */
        const val OPPONENT = "o:"

        fun isMonsterZone(zone: String): Boolean = zone.removePrefix(OPPONENT).let { it in MONSTERS || it in EMZ }
    }
}
