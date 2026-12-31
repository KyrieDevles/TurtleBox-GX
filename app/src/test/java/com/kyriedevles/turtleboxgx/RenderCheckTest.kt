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
        // Smooth fit (fit steps off) and fit steps at several text lengths.
        Case("12-smooth-short", mapOf("fitsteps_effect" to "off", "cardtext" to effectTwo)),
        Case("13-smooth-medium", mapOf("fitsteps_effect" to "off", "cardtext" to (1..3).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand, then shuffle your Deck." })),
        Case("14-smooth-long", mapOf("fitsteps_effect" to "off", "cardtext" to (1..9).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand, then shuffle your Deck." })),
        Case("15-steps-medium", mapOf("cardtext" to (1..3).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand, then shuffle your Deck." })),
        Case("16-steps-very-long", mapOf("cardtext" to (1..9).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand, then shuffle your Deck." })),
        Case(
            "17-pendulum-long",
            mapOf(
                "cardtype" to "effect", "pendulum" to "normal", "cardpleft" to "4", "cardpright" to "4",
                "cardptext" to (1..3).joinToString(" ") { "Once per turn: You can target 1 card in your Pendulum Zone; destroy it." },
                "cardtext" to (1..5).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand." },
            ),
        ),
        Case(
            "18-pendulum-smooth",
            mapOf(
                "cardtype" to "effect", "pendulum" to "normal", "cardpleft" to "4", "cardpright" to "4", "fitsteps_effect" to "off", "fitsteps_pendulum" to "off",
                "cardptext" to (1..3).joinToString(" ") { "Once per turn: You can target 1 card in your Pendulum Zone; destroy it." },
                "cardtext" to (1..5).joinToString(" ") { "If this card is Special Summoned: you can add 1 Level 4 or lower monster from your Deck to your hand." },
            ),
        ),
        Case("05-name-effects", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "predefined|Anime (Type Gold)")),
        Case("30-fx-blend", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#d09b0e;outline=1;olw=12;olcolor=#ff0000;olblend=multiply;shadow=1;shang=135;shdist=8;shblur=3;shcolor=#0040ff;shblend=linearburn;glow=1;glblur=8;glcolor=#ffff00;glblend=screen")),
        Case("31-fx-overlays", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#888888;coverlay=1;cocolor=#ff0000;coblend=overlay;grad=1;gstops=0.000|#000000,1.000|#ffffff;gstyle=diamond;gblend=softlight;satin=1;satcolor=#000080;satblend=multiply;satcontour=ring")),
        Case("32-fx-glows", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#202020;glow=1;glblur=10;glstops=0.000|#ff0000,0.500|#ffff00,1.000|#00ffff;gltech=precise;iglow=1;igblur=6;igsource=center;igcolor=#ffffff;ishadow=1;isang=120;isdist=4;isblur=3;ischoke=40;iscontour=cone;isblend=multiply;isnoise=30")),
        Case("33-fx-strokes", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#ffffff;outline=1;olw=14;olgstops=0.000|#ff00aa,1.000|#0033ff;olpos=out;olcount=2;olw2=24;olcolor2=#000000;olopacity2=60;olblend2=multiply")),
        Case("34-fx-bevel-inner", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#c8a040;bevel=1;bvsize=6;bvdepth=200")),
        Case("35-fx-bevel-emboss", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#c0c0c0;bevel=1;bvstyle=emboss;bvtech=hard;bvsize=8;bvdepth=150;bvgloss=ring")),
        Case("36-fx-bevel-pillow-texture", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#70a0c0;bevel=1;bvstyle=pillow;bvsize=8;bvtexture=Type 2;bvtexdepth=200")),
        Case("37-fx-bevel-stroke", mapOf("cardname" to "The Grandwalker Dragon", "namestyle" to "custom|fill=#202020;outline=1;olw=16;olcolor=#d0a030;bevel=1;bvstyle=stroke;bvsize=8;bvdepth=200")),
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
        // A "template.xml" among the extra files is applied to the layout; its pictures come from RENDER_TEMPLATE_DIR.
        var source = xml.readText()
        val templateDir = System.getenv("RENDER_TEMPLATE_DIR")?.let(::File)?.takeIf { it.isDirectory }
        extra["template.xml"]?.let { bytes ->
            val applied = Templates.apply(source, Templates.info(templateDir?.name ?: "trial", String(bytes)))
            applied.notes.forEach { println(it) }
            source = applied.xml
        }
        val layout = LayoutParser.parse(source)
        val cache = File(out, "cache").apply { mkdirs() }
        val fonts = Assets(zip, extra, cache).let { a -> try { a.fontFiles() } finally { a.close() } }
        val report = StringBuilder()
        // Rush Maximum: three cards from one, with one picture across them.
        val maximum = if (layout.spreads.isEmpty()) null else Case(
            "19-maximum",
            mapOf(
                "cardtype" to "effect", "rdmaximum" to "rdmaximum", "cardcode_image" to "maxart.png", "cardname" to "Sky Emperor Dragon Tree",
                "cardlevel" to "10", "atkvalue" to "2000", "defvalue" to "0", "rdmaxatk" to "4000", "cardtext" to "Middle card effect text.",
                "@-1,0/cardtype" to "effect", "@-1,0/cardtext" to "Left card effect text.",
                "@-1,0/atkvalue" to "900", "@-1,0/defvalue" to "0", "@-1,0/cardlevel" to "4",
                "@1,0/cardtype" to "effect", "@1,0/cardtext" to "Right card effect text.",
                "@1,0/atkvalue" to "600", "@1,0/defvalue" to "0", "@1,0/cardlevel" to "3",
            ),
        )
        for (c in listOfNotNull(maximum) + cases) {
            try {
                val values = HashMap(c.values)
                if (c.layers.isNotEmpty()) ImageLayers.write(values, c.layers)
                // The test cards are written for a 421-wide layout, like cards saved before the 813 px one.
                LayoutUnits.ensure(values, layout)
                TextLayers.sync(layout, values, fonts)
                val assets = Assets(zip, extra, cache, templateDir?.name, templateDir)
                try {
                    val ctx = Ctx(layout, values)
                    val spread = layout.spreadFor(ctx)
                    val r = if (spread == null) Renderer(layout, ctx, assets, values) else SpreadDraw.renderer(layout, spread, spread.cards.first(), values, assets)
                    // Always 842 px wide, whatever the layout's width, so renders can be compared across layouts.
                    var bmp = r.render(842f / layout.width)
                    if (spread != null) bmp = SpreadDraw.join(bmp, spread.cards.first(), layout, spread, values, assets, 842f / layout.width).bitmap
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

    /** Opens the Layer Effects panel and every effect section, plain and with every extra choice on, to catch crashes. */
    @Test
    fun openEveryEffectSection() {
        check(xml.isFile) { "RENDER_LAYOUT is not a file: $xml" }
        val layout = LayoutParser.parse(xml.readText())
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val tiles = listOf("Color", "Bevel & Emboss", "Emboss (old)", "Stroke", "Inner Shadow", "Inner Glow", "Satin", "Color Overlay", "Gradient Overlay", "Pattern Overlay", "Outer Glow", "Drop Shadow")
        val styles = listOf(
            "custom|fill=#ffffff",
            "custom|outline=1;olcount=2;olgstops=0|#000000,1|#ffffff;olpattern=Type 1;shadow=1;shang=120;shdist=4;ishadow=1;isang=90;iglow=1;igstops=0|#000000,1|#ffffff;" +
                "glow=1;glstops=0|#000000,1|#ffffff;grad=1;gcount=2;coverlay=1;cocount=2;pattern=Type 1;bevel=1;bvstyle=stroke;bvcontour=ring;bvtexture=Type 2",
        )
        fun all(v: android.view.View): List<android.view.View> =
            listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        for (style in styles) {
            val state = CardState()
            state.values["namestyle"] = style
            NameStyleEditor(activity, layout, state, "namestyle", {}, null) {}.show()
            val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            fun views() = all(dialog.window!!.decorView).filter { it.isShown }
            fun click(what: String, match: (android.view.View) -> Boolean) = checkNotNull(views().firstOrNull(match)) { "No $what" }.performClick()
            fun text(t: String) = click(t) { (it as? android.widget.TextView)?.text?.toString() == t && it.hasOnClickListeners() }
            fun described(t: String) = click(t) { it.contentDescription?.toString() == t }
            // Pictures of the menu for the render-check download.
            fun snap(file: String) {
                val d = activity.resources.displayMetrics.density
                val v = dialog.window!!.decorView
                val w = (390 * d).toInt()
                val h = (600 * d).toInt()
                v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                v.layout(0, 0, w, h)
                val bm = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(bm)
                c.drawColor(android.graphics.Color.BLACK)
                c.scale(2f, 2f)
                v.draw(c)
                File(out, file).outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            if (style == styles.last()) {
                snap("menu-1-tiles.png")
                described("Stroke settings")
                snap("menu-2-stroke.png")
                text("☰ Effects")
                snap("menu-3-list.png")
                text("Bevel & Emboss")
                snap("menu-4-bevel.png")
                text("‹ Tiles")
            }
            // Each tile's page, and back.
            for (name in tiles) {
                described((if (name == "Color") "Blending: Color" else name) + " settings")
                text("‹ Tiles")
            }
            // Every page again from the effect list, including Contour and Texture, and each "+".
            described("Drop Shadow settings")
            for (name in tiles.drop(1) + listOf("Contour", "Texture")) {
                text("☰ Effects")
                text(name)
            }
            for (name in listOf("Stroke", "Inner Shadow", "Color Overlay", "Gradient Overlay", "Drop Shadow")) {
                text("☰ Effects")
                described("Add another $name")
            }
            // Every diamond, on and off.
            text("‹ Tiles")
            for (name in tiles.drop(1)) repeat(2) {
                views().firstOrNull { it.contentDescription?.toString().let { d -> d == "$name on" || d == "$name off" } }?.performClick()
                views().firstOrNull { (it as? android.widget.TextView)?.text?.toString() == "‹ Tiles" }?.performClick()
            }
            dialog.dismiss()
        }
    }

    /**
     * RENDER_SET: a saved card set (.msoe-set) to open, draw and save the way the app does (Open set, then Save set),
     * reporting any error and the times. Its pictures are also tried at a large size (each one swapped for a noisy
     * picture of 623 × 590 and of 2000 × 2000), in case a small copy was sent.
     */
    /** The main screen upright, turned to landscape, and turned back, to look at the arrangement. */
    @Test
    @Config(qualifiers = "w400dp-h800dp-port-xhdpi")
    fun turnTheScreen() {
        val c = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup()
        fun snap(file: String) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            val v = c.get().window.decorView
            val m = c.get().resources.displayMetrics
            v.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(m.widthPixels, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(m.heightPixels, android.view.View.MeasureSpec.EXACTLY),
            )
            v.layout(0, 0, m.widthPixels, m.heightPixels)
            val b = Bitmap.createBitmap(m.widthPixels, m.heightPixels, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            File(out, file).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        snap("screen-1-portrait.png")
        org.robolectric.RuntimeEnvironment.setQualifiers("w800dp-h400dp-land-xhdpi")
        c.configurationChange()
        snap("screen-2-landscape.png")
        org.robolectric.RuntimeEnvironment.setQualifiers("w400dp-h800dp-port-xhdpi")
        c.configurationChange()
        snap("screen-3-back.png")
    }

    @Test
    fun openAndSaveSet() {
        val setFile = System.getenv("RENDER_SET")?.let(::File)?.takeIf { it.isFile } ?: return
        check(xml.isFile) { "RENDER_LAYOUT is not a file: $xml" }
        val layout = LayoutParser.parse(xml.readText())
        val cache = File(out, "cache").apply { mkdirs() }
        val report = StringBuilder("Set ${setFile.length()} bytes\n")
        fun noisy(w: Int, h: Int): ByteArray {
            val rnd = java.util.Random(1)
            val px = IntArray(w * h) { rnd.nextInt() or (0xff shl 24) }
            val b = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        val original = setFile.readBytes()
        val trials = listOf<Pair<String, (CardSet) -> CardSet>>(
            "as sent" to { it },
            "pictures 623x590" to { s -> CardSet(s.values, s.files.mapValues { noisy(623, 590) }) },
            "pictures 2000x2000" to { s -> CardSet(s.values, s.files.mapValues { noisy(2000, 2000) }) },
        )
        for ((name, change) in trials) {
            var step = "read"
            try {
                val t0 = System.currentTimeMillis()
                val set = change(CardSet.read(original))
                report.append("[$name] ${set.values.size} values, files ${set.files.map { "'${it.key}' ${it.value.size} B" }}\n")
                step = "open"
                val st = CardState.from(set)
                LayoutUnits.ensure(st.values, layout)
                val fonts = Assets(zip.takeIf { it.isFile }, emptyMap(), cache).let { a -> try { a.fontFiles() } finally { a.close() } }
                TextLayers.sync(layout, st.values, fonts)
                step = "draw"
                val assets = Assets(zip.takeIf { it.isFile }, st.files, cache)
                try {
                    val r = Renderer(layout, Ctx(layout, st.values), assets, st.values)
                    val bmp = r.render(842f / layout.width)
                    if (name == "as sent") File(out, "set-as-sent.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    report.append("  drawn: ${r.drawn} elements" + (if (assets.missing.isNotEmpty()) ", missing ${assets.missing.take(8)}" else "") + "\n")
                } finally {
                    assets.close()
                }
                step = "save"
                val t1 = System.currentTimeMillis()
                val bytes = SetWriter.build(layout, st)
                val t2 = System.currentTimeMillis()
                step = "read the saved set back"
                val back = CardSet.read(bytes)
                val lost = st.values.keys.filter { it !in back.values }
                report.append("  saved ${bytes.size} B in ${t2 - t1} ms (whole run ${t2 - t0} ms); read back ${back.values.size} values, files ${back.files.keys}" + (if (lost.isNotEmpty()) ", LOST $lost" else "") + "\n")
                step = "save again"
                SetWriter.build(layout, CardState.from(back))
                report.append("  saved again: ok\n")
            } catch (e: Throwable) {
                report.append("  FAILED at $step: $e\n${e.stackTrace.take(12).joinToString("\n") { "    at $it" }}\n")
            }
        }
        val rt = Runtime.getRuntime()
        report.append("Memory used ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB of ${rt.maxMemory() / 1048576} MB\n")
        File(out, "set-report.txt").writeText(report.toString())
        println(report)
    }
}
