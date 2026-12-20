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

    /** RENDER_EXTRA: a zip of asset files to try (a new font, say), found before the layout zip's own, as a card's are. */
    private val extra: Map<String, ByteArray> = System.getenv("RENDER_EXTRA")?.let(::File)?.takeIf { it.isFile }?.let { f ->
        java.util.zip.ZipFile(f).use { z -> z.entries().toList().filterNot { it.isDirectory }.associate { e -> e.name to z.getInputStream(e).use { it.readBytes() } } }
    } ?: emptyMap()

    /** One test card: a name and the values that differ from the layout's defaults. */
    private class Case(val name: String, val values: Map<String, String>, val layers: List<Layer> = emptyList())

    private val effectTwo = "2 Level 4 monsters\nOnce per turn, you can detach 1 material from this card; draw 1 card."

    private val cases = listOf(
        Case("01-default", emptyMap()),
        Case("02-name-tags", mapOf("cardname" to "<b><s>@Ignister</s></b> Dragon")),
        Case("03-name-script", mapOf("cardname" to "H<sub>2</sub>O <sup>Plus</sup> <sc>Small Caps</sc>")),
        Case("04-name-long", mapOf("cardname" to "Elemental HERO Flame Wingman - Infernal Rage of the Burning Sky")),
        Case("04b-name-zero-paradox", mapOf("cardname" to "D/D/D/D Super-Dimensional Sovereign Emperor Zero Paradox", "level" to "12")),
        // The official proxy DOOD-AE085, for comparing the whole layout.
        Case(
            "20-proxy-zero-paradox",
            mapOf(
                "cardname" to "D/D/D/D Super-Dimensional Sovereign Emperor Zero Paradox",
                "cardtype" to "effect", "pendulum" to "normal", "cardattr" to "dark", "cardlevel" to "12",
                "race" to "[Fiend/Pendulum/Effect]", "atkvalue" to "3000", "defvalue" to "3000",
                "cardpleft" to "10", "cardpright" to "10", "cardnum" to "DOOD-AE085",
                "cardptext" to "You can target 1 card in your opponent's Pendulum Zone; Special Summon this card, and if you do, place that card in your Pendulum Zone, but destroy it during the End Phase of the next turn. You can only use this effect of \"D/D/D/D Super-Dimensional Sovereign Emperor Zero Paradox\" once per turn.",
                "cardtext" to "Cannot be Normal Summoned/Set. Must be Special Summoned by its own effect. When you Pendulum Summon a monster(s), while the total Pendulum Scales in your Pendulum Zones are higher than the total Levels of the Pendulum Summoned monsters: You can Special Summon this card from your hand, and if you do, destroy as many other cards on the field as possible, then you can place this card in your Pendulum Zone. Once per turn, if another face-up \"D/D/D\" monster(s) you control leaves the field by Spell Card or effect: This card's ATK becomes 6000.",
            ),
        ),
        // The official proxy CR13-AE099 (a Fusion monster).
        Case(
            "21-proxy-timaeus",
            mapOf(
                "cardname" to "Timaeus the United Magical Dragon",
                "cardtype" to "fusion", "cardattr" to "light", "cardlevel" to "10",
                "race" to "[Dragon/Fusion/Effect]", "atkvalue" to "2800", "defvalue" to "1800", "cardnum" to "",
                "cardtext" to "\"Dark Magician\" or \"Dark Magician Girl\" + 1 Dragon or Spellcaster monster\nAfter this card is Special Summoned, it is unaffected by other cards' effects until the end of your next turn. You can only use each of the following effects of \"Timaeus the United Magical Dragon\" once per turn. If this card battles, during damage calculation: You can make this card gain 100 ATK for each Spell in the GYs and banishment. During your opponent's turn (Quick Effect): You can target 1 Spell/Trap on the field; destroy it.",
            ),
        ),
        // Skewed text layers: H skew 20° on a point layer, V skew -10° on a box layer.
        Case(
            "11-skew",
            mapOf(
                "text_tl1" to "Skewed point text", "mode_tl1" to "point", "sizepx_tl1" to "28", "color_tl1" to "#000000",
                "text_tl2" to "Box text, skewed the other way, still wrapping inside its box.", "mode_tl2" to "box", "sizepx_tl2" to "14", "color_tl2" to "#c00000", "boxinit_tl2" to "1",
            ),
            listOf(
                Layer("1", "Text 1", 100f, cx = 210f, cy = 478f, w = 300f, h = 30f, kind = "text", skx = 20f),
                Layer("2", "Text 2", 101f, cx = 210f, cy = 525f, w = 300f, h = 40f, kind = "text", sky = -10f),
            ),
        ),
        // A Link monster: "LINK-" label and rating.
        Case(
            "22-link",
            mapOf(
                "cardname" to "Decode Talker", "cardtype" to "link", "cardattr" to "dark",
                "race" to "[Cyberse/Link/Effect]", "atkvalue" to "2300", "defvalue" to "3", "def" to "none", "lnk" to "lnk",
                "link1" to "link-1", "link3" to "link-3", "link6" to "link-6",
                "cardtext" to "2+ Effect Monsters\nGains 500 ATK for each monster it points to.",
            ),
        ),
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
        val fonts = Assets(zip, extra, cache).let { a -> try { a.fontFiles() } finally { a.close() } }
        val report = StringBuilder()
        for (c in cases) {
            try {
                val values = HashMap(c.values)
                if (c.layers.isNotEmpty()) ImageLayers.write(values, c.layers)
                // The test cards are written for a 421-wide layout, like cards saved before the 813 px one.
                LayoutUnits.ensure(values, layout)
                TextLayers.sync(layout, values, fonts)
                val assets = Assets(zip, extra, cache)
                try {
                    val r = Renderer(layout, Ctx(layout, values), assets, values)
                    // Always 842 px wide, whatever the layout's width, so renders can be compared across layouts.
                    val bmp = r.render(842f / layout.width)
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
