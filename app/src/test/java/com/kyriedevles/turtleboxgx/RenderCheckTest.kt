package com.kyriedevles.turtleboxgx

import android.graphics.Bitmap
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draws a set of test cards with the real layout and assets, using Android's own graphics (Robolectric native
 * graphics), and saves them as PNGs so they can be looked at without a phone.
 *
 * Only runs in the "Render check" CI job: RENDER_LAYOUT (the layout XML), RENDER_ZIP (its asset zip) and RENDER_OUT
 * (where the PNGs go) must be set. Plain test runs leave this class out (see app/build.gradle.kts).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class RenderCheckTest {
    private val xml = File(System.getenv("RENDER_LAYOUT") ?: "")
    private val zip = File(System.getenv("RENDER_ZIP") ?: "")
    private val out = File(System.getenv("RENDER_OUT") ?: "build/render-check").apply { mkdirs() }

    /** One test card: a name and the values that differ from the layout's defaults. */
    private class Case(val name: String, val values: Map<String, String>, val layers: List<Layer> = emptyList())

    private val effectTwo = "2 Level 4 monsters\nOnce per turn, you can detach 1 material from this card; draw 1 card."

    private val cases = listOf(
        Case("01-default", emptyMap()),
        Case("02-name-tags", mapOf("cardname" to "<b><s>@Ignister</s></b> Dragon")),
        Case("03-name-script", mapOf("cardname" to "H<sub>2</sub>O <sup>Plus</sup> <sc>Small Caps</sc>")),
        Case("04-name-long", mapOf("cardname" to "Elemental HERO Flame Wingman - Infernal Rage of the Burning Sky")),
        Case("04b-name-zero-paradox", mapOf("cardname" to "D/D/D/D Super-Dimensional Sovereign Emperor Zero Paradox", "level" to "12")),
        Case("05-name-effects", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "predefined|Anime (Type Gold)")),
        Case("06-effect-paragraphs", mapOf("cardtext" to "2 Level 4 monsters\n<para align=right left=40>Once per turn, you can detach 1 material from this card; draw 1 card.")),
        Case("07-effect-tags", mapOf("cardtext" to "Normal <b>bold</b> <i>italic</i> <u>under</u> <s>strike</s> x<sup>2</sup> H<sub>2</sub>O <sc>Small Caps</sc> <caps>caps</caps> <fauxitalic>faux</fauxitalic> <fauxbold=40>fauxbold</fauxbold> <vscale=140>tall</vscale> K<kern=200>e</kern>rn <size=16>big</size> <color=#c00000>red</color>")),
        Case("08-effect-long", mapOf("cardtext" to (1..6).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand, then shuffle your Deck." })),
        Case("09-effect-two", mapOf("cardtext" to effectTwo)),
        Case(
            "10-text-layers",
            mapOf(
                "text_tl1" to "Point <b>text</b> <color=#0050c0>layer</color>", "mode_tl1" to "point", "sizepx_tl1" to "28", "color_tl1" to "#000000",
                "text_tl2" to "Box text layer that wraps inside its box, with <i>tags</i>.", "mode_tl2" to "box", "sizepx_tl2" to "14", "color_tl2" to "#000000", "boxinit_tl2" to "1",
            ),
            listOf(
                // On the light effect box, so black text shows.
                Layer("1", "Text 1", 100f, cx = 210f, cy = 478f, w = 300f, h = 30f, kind = "text"),
                Layer("2", "Text 2", 101f, cx = 210f, cy = 520f, w = 330f, h = 40f, kind = "text"),
            ),
        ),
    )

    @Test
    fun renderCards() {
        check(xml.isFile) { "RENDER_LAYOUT is not a file: $xml" }
        check(zip.isFile) { "RENDER_ZIP is not a file: $zip" }
        val layout = LayoutParser.parse(xml.readText())
        val cache = File(out, "cache").apply { mkdirs() }
        val fonts = Assets(zip, emptyMap(), cache).let { a -> try { a.fontFiles() } finally { a.close() } }
        val report = StringBuilder()
        for (c in cases) {
            try {
                val values = HashMap(c.values)
                if (c.layers.isNotEmpty()) ImageLayers.write(values, c.layers)
                TextLayers.sync(layout, values, fonts)
                val assets = Assets(zip, emptyMap(), cache)
                try {
                    val r = Renderer(layout, Ctx(layout, values), assets, values)
                    val bmp = r.render(2f)
                    File(out, "${c.name}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    report.append("${c.name}: ok, ${r.drawn} elements").append(if (assets.missing.isNotEmpty()) ", missing ${assets.missing.take(5)}" else "").append('\n')
                } finally {
                    assets.close()
                }
            } catch (e: Throwable) {
                report.append("${c.name}: FAILED ${e}\n${e.stackTrace.take(8).joinToString("\n") { "    at $it" }}\n")
            }
        }
        File(out, "report.txt").writeText(report.toString())
        println(report)
    }
}
