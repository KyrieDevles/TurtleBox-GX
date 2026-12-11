package com.kyriedevles.turtleboxgx

/**
 * The value of `<blend>` on an image element: one mode (`multiply`), or a list of modes, each with an optional opacity
 * in %, separated by commas (`color-dodge 66, multiply 64`). With a list the picture is drawn once per entry, in order,
 * as lauqerm's ygocarder draws its finishes. `normal` draws it plainly. Spaces, `-` and `_` in a name are ignored.
 */
object BlendList {
    data class Step(val mode: String, val opacity: Float)

    private val entry = Regex("^(.*?)(?:\\s+([0-9]+(?:\\.[0-9]+)?)\\s*%?)?$")

    fun parse(v: String?): List<Step> {
        if (v.isNullOrBlank()) return emptyList()
        val out = ArrayList<Step>()
        for (part in v.split(',', ';')) {
            val t = part.trim()
            if (t.isEmpty()) continue
            val m = entry.find(t) ?: continue
            val mode = m.groupValues[1].lowercase().replace(" ", "").replace("_", "").replace("-", "")
            if (mode.isEmpty()) continue
            val pct = m.groupValues[2].toFloatOrNull() ?: 100f
            out.add(Step(mode, (pct / 100f).coerceIn(0f, 1f)))
        }
        return out
    }
}
