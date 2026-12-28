package com.kyriedevles.turtleboxgx

/**
 * `<spread when="…" span="element-id">`: while `when` holds, the card is drawn with one more card on each side of it
 * (Rush Duel Maximum). Every side is the same layout with some values replaced (its `<set>`s). The elements named in
 * `span` (the artwork) are drawn once across all three, and image layers lie across all three too.
 */
class Spread(val whenExpr: String, val span: List<String>, val sides: List<Side>) {
    /** `keep`: an empty new value leaves the middle card's value. */
    class Set(val name: String, val value: String, val keep: Boolean)

    /** One side card: `at` is -1 (left) or 1 (right); a tap anywhere on it opens `menu`, when given. */
    class Side(val at: Int, val menu: String?, val sets: List<Set>)

    fun active(ctx: Ctx): Boolean = sides.isNotEmpty() && (whenExpr.isBlank() || Expr.eval(whenExpr, ctx))

    /** The card values of [side]: the card's own, with the side's replacements (all read from the middle card). */
    fun valuesFor(side: Side, values: Map<String, String>, ctx: Ctx): HashMap<String, String> {
        val out = HashMap(values)
        for (s in side.sets) {
            // `keep`: nothing typed for this side (every {{name}} in the value is empty) leaves the middle card's value.
            val refs = Regex("\\{\\{[^{}]+\\}\\}").findAll(s.value).map { ctx.sub(it.value) }.toList()
            if (s.keep && (if (refs.isEmpty()) s.value.isBlank() else refs.all { it.isBlank() })) continue
            out[s.name] = ctx.sub(s.value)
        }
        return out
    }
}
