package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.MiniXml
import com.kyriedevles.turtleboxgx.xml.XElement

/** The test field as `field.xml` describes it. Plain Kotlin; the built-in one is `assets/field/field.xml`. */
class FieldLayout(
    val width: Float,
    val height: Float,
    val cardWidth: Float,
    val cardHeight: Float,
    val background: String,
    val handColor: String,
    val lineColor: String,
    val back: String,
    val backColor: String,
    val labels: Boolean,
    val images: List<Picture>,
    val zones: List<Zone>,
) {
    class Picture(val src: String, val x: Float, val y: Float, val width: Float, val height: Float)

    /** [x], [y] are the card slot's top-left corner. [turned]: seen from across the table. */
    data class Zone(
        val id: String, val x: Float, val y: Float, val label: String, val color: String,
        val opacity: Float, val angle: Float, val turned: Boolean, val box: Float, val src: String,
        /** Only for zones of one's own: "slot", "pile", "row" or "free" (cards lie where they are dropped). "" for the zones in [IDS]. */
        val kind: String = "",
        /** The zone's size in field units; 0: the size of a card. */
        val width: Float = 0f,
        val height: Float = 0f,
        /** Cards put here are turned face-down. */
        val faceDown: Boolean = false,
        /** Cards here can be turned sideways by tapping. */
        val sideways: Boolean = false,
        /** The whole zone turned about its middle, in degrees clockwise. */
        val rot: Float = 0f,
    ) {
        /** The other side's piles are only there for the picture. */
        val usable: Boolean get() = !(id.startsWith(Duel.OPPONENT) && id.removePrefix(Duel.OPPONENT) in Duel.PILES)
    }

    fun with(zones: List<Zone>, cardWidth: Float = this.cardWidth, cardHeight: Float = this.cardHeight) =
        FieldLayout(width, height, cardWidth, cardHeight, background, handColor, lineColor, back, backColor, labels, images, zones)

    /** This arrangement as the text of a `field.xml`. */
    fun write(): String = buildString {
        fun n(v: Float) = if (v == Math.round(v).toFloat()) Math.round(v).toString() else v.toString()
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun a(name: String, value: String) {
            append(' ').append(name).append("=\"").append(esc(value)).append('"')
        }
        append("<field")
        a("width", n(width)); a("height", n(height)); a("cardwidth", n(cardWidth)); a("cardheight", n(cardHeight))
        a("background", background); a("handcolor", handColor); a("linecolor", lineColor)
        if (back.isNotEmpty()) a("back", back)
        a("backcolor", backColor)
        if (!labels) a("labels", "false")
        append(">\n")
        for (p in images) {
            append("  <image")
            a("src", p.src); a("x", n(p.x)); a("y", n(p.y)); a("width", n(p.width)); a("height", n(p.height))
            append("/>\n")
        }
        for (z in zones) {
            append("  <zone")
            a("id", z.id); a("x", n(z.x)); a("y", n(z.y)); a("label", z.label); a("color", z.color)
            if (z.opacity != 1f) a("opacity", z.opacity.toString())
            a("angle", n(z.angle)); a("turned", z.turned.toString())
            if (z.box > 0f) a("box", n(z.box))
            if (z.src.isNotEmpty()) a("src", z.src)
            if (z.kind.isNotEmpty()) a("kind", z.kind)
            if (z.width > 0f) a("width", n(z.width))
            if (z.height > 0f) a("height", n(z.height))
            if (z.faceDown) a("facedown", "true")
            if (z.sideways) a("sideways", "true")
            if (z.rot != 0f) a("rot", n(z.rot))
            append("/>\n")
        }
        append("</field>\n")
    }

    /** Every picture file the field names. */
    fun files(): Set<String> = (images.map { it.src } + zones.map { it.src } + back).filter { it.isNotEmpty() }.toSet()

    /** The upright arrangement and, when the file has one, the sideways one. [notes] says what was skipped. */
    class Arrangement(val upright: FieldLayout, val landscape: FieldLayout?, val notes: List<String>) {
        fun forScreen(land: Boolean): FieldLayout = if (land) landscape ?: upright else upright
        fun files() = upright.files() + (landscape?.files() ?: emptySet())
    }

    companion object {
        const val SLOT = "slot"
        const val PILE = "pile"
        const val ROW = "row"
        const val FREE = "free"
        val KINDS = listOf(SLOT, PILE, ROW, FREE)

        val IDS: Set<String> = (listOf(Duel.DECK, Duel.EXTRA, Duel.GY, Duel.BANISHED, Duel.FIELD) + Duel.EMZ + Duel.MONSTERS + Duel.SPELLS)
            .flatMap { if (it in Duel.EMZ) listOf(it) else listOf(it, Duel.OPPONENT + it) }.toSet()

        /** Throws with a readable message when the file cannot be used. */
        fun parse(xml: String): Arrangement {
            val root = MiniXml.parse(xml)
            val fields = if (root.tagName == "field") listOf(root) else root.kids().filter { it.tagName == "field" }
            require(fields.isNotEmpty()) { "there is no <field>" }
            val notes = ArrayList<String>()
            val land = fields.firstOrNull { it.getAttribute("orientation") == "landscape" }
            val upright = fields.firstOrNull { it !== land } ?: fields.first()
            return Arrangement(read(upright, notes), land?.takeIf { it !== upright }?.let { read(it, notes) }, notes)
        }

        private fun XElement.number(name: String, default: Float?): Float {
            val v = getAttribute(name).trim()
            if (v.isEmpty() && default != null) return default
            return requireNotNull(v.toFloatOrNull()?.takeIf { it.isFinite() }) { "<$tagName> needs a number in $name" }
        }

        private fun XElement.text(name: String, default: String) = getAttribute(name).trim().ifEmpty { default }

        private fun read(f: XElement, notes: MutableList<String>): FieldLayout {
            val width = f.number("width", null)
            val height = f.number("height", null)
            val cardW = f.number("cardwidth", null)
            val cardH = f.number("cardheight", null)
            require(width > 0 && height > 0 && cardW > 0 && cardH > 0) { "the sizes of <field> must be above 0" }
            val images = ArrayList<Picture>()
            val zones = ArrayList<Zone>()
            for (e in f.kids()) {
                when (e.tagName) {
                    "image" -> images.add(Picture(e.getAttribute("src").trim(), e.number("x", 0f), e.number("y", 0f), e.number("width", width), e.number("height", height)))
                    "zone" -> {
                        val id = e.getAttribute("id").trim()
                        val kind = if (id in IDS) "" else e.getAttribute("kind").trim()
                        if (id.isEmpty() || (id !in IDS && (kind !in KINDS || id == Duel.HAND))) notes.add("unknown zone “$id”")
                        else if (zones.any { it.id == id }) notes.add("zone “$id” is there twice")
                        else zones.add(
                            Zone(
                                id, e.number("x", null), e.number("y", null), e.getAttribute("label"), e.text("color", "#9a9a9a"),
                                e.number("opacity", 1f).coerceIn(0f, 1f),
                                e.number("angle", if (id.removePrefix(Duel.OPPONENT) == Duel.BANISHED) -90f else 0f),
                                e.text("turned", if (id.startsWith(Duel.OPPONENT)) "true" else "false") == "true",
                                e.number("box", 0f), e.getAttribute("src").trim(), kind,
                                e.number("width", 0f), e.number("height", 0f),
                                e.getAttribute("facedown") == "true", e.getAttribute("sideways") == "true",
                                e.number("rot", 0f),
                            ),
                        )
                    }
                    else -> notes.add("unknown tag <${e.tagName}>")
                }
            }
            return FieldLayout(
                width, height, cardW, cardH, f.text("background", "#161616"), f.text("handcolor", "#1d1d20"), f.text("linecolor", "#45b9ea"),
                f.getAttribute("back").trim(), f.text("backcolor", "#6b3f20"), f.text("labels", "true") != "false", images, zones,
            )
        }
    }
}
