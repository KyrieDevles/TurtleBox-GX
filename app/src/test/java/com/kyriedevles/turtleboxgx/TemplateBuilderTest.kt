package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TemplateBuilderTest {
    private val base = """<?xml version="1.0"?>
        |<style width="813" height="1185">
        |<data name="kind" default="a"><item name="A" value="a"/><item name="B" value="b"/></data>
        |<data name="cardmenu" type="multi_select" desc="Card"><item name="kind" value="kind"/></data>
        |<tiles><tile menu="cardmenu" label="Card" icon="card"/></tiles>
        |<layout>
        |<!-- art frame -->
        |<image index="1"><size when="'{{kind}}' == 'b'" left="1" top="2" width="3" height="4"/><size left="10" top="20" width="30" height="40"/><src>a.png</src></image>
        |<text index="2"><size left="0" top="0" width="100" height="20"/><font name="f.otf" style="normal" size="12"/><color>#000000</color><align>left</align><text>hi</text></text>
        |<image id="sticker" index="3"><size left="5" top="5" width="5" height="5"/><src>s.png</src></image>
        |</layout></style>""".trimMargin()

    @Test
    fun partsAreNamedLikeTemplatesNameThem() {
        val b = TemplateBuilder(base)
        assertEquals(listOf("art-frame", "#1", "sticker"), b.parts.map { it.key })
        assertEquals("art frame", b.parts[0].name)
        assertEquals("text 1", b.parts[1].name)
    }

    @Test
    fun editsBecomeATemplateThatApplies() {
        val b = TemplateBuilder(base)
        val layout = LayoutParser.parse(base)
        val ctx = Ctx(layout, mapOf("kind" to "a"))
        val art = b.parts[0]
        // kind a: the second (unconditional) size is the one in use, so that one changes.
        assertEquals(1, b.activeIndex(art, "size", ctx))
        b.setRect(art, ctx, 11f, 21f, 31f, 41f)
        b.setText(b.parts[2], "src", ctx, "t.png")
        b.setFontSize(b.parts[1], ctx, 14f)
        b.setText(b.parts[1], "align", ctx, "center")
        b.parts[2].hidden = true
        b.setIndex(b.parts[1], "5")
        assertEquals(3, b.changedCount)
        val xml = b.templateXml("mine", "Mine")
        assertTrue(xml, xml.contains("unitwidth=\"813\""))
        val merged = Templates.apply(base, Templates.info("mine", xml)).xml
        val l = LayoutParser.parse(merged)
        val e0 = l.elements[0]
        assertEquals(2, e0.sizes.size)
        assertEquals(1f, e0.sizes[0].value.left)
        assertEquals(11f, e0.sizes[1].value.left)
        assertEquals(41f, e0.sizes[1].value.height)
        assertEquals(14f, l.elements[1].fonts[0].value.size)
        assertEquals(5f, l.elements[1].index)
        assertEquals("t.png", l.elements[2].srcs[0].value)
        assertEquals("false", l.elements[2].visible?.trim())
        // Nothing else moved.
        assertEquals(100f, l.elements[1].sizes[0].value.width)
    }

    @Test
    fun newPartsAreAddedAndNamed() {
        val b = TemplateBuilder(base)
        val p = b.addPicture("Holo stamp", "holo.png", 10f, 20f, 30f, 40f)
        val t = b.addText("Set code", "font/x.otf", 20f, 0f, 0f, 100f, 30f, "{{code}}")
        assertEquals("holo-stamp", p.key)
        assertEquals(3, p.no)
        assertEquals(4, t.no)
        b.rename(p, "Foil stamp")
        assertEquals("foil-stamp", p.key)
        val merged = Templates.apply(base, Templates.info("mine", b.templateXml("mine", "Mine"))).xml
        val l = LayoutParser.parse(merged)
        assertEquals(5, l.elements.size)
        assertEquals("holo.png", l.elements[3].srcs[0].value)
        assertEquals("foil-stamp", l.elements[3].attrs["id"])
        assertEquals(4f, l.elements[3].index)
        assertEquals("{{code}}", l.elements[4].text.trim())
        b.remove(t)
        assertEquals(4, b.parts.size)
    }

    @Test
    fun blankLayoutIsAWholeTemplate() {
        val b = TemplateBuilder.blank(1920f, 1080f)
        assertEquals(0, b.parts.size)
        b.addPicture("Background", "bg.png", 0f, 0f, 1920f, 1080f)
        b.addText("Title", "font/x.otf", 64f, 100f, 100f, 800f, 100f, "Hello")
        val style = LayoutParser.parse(b.styleXml())
        assertEquals(1920f, style.width)
        assertEquals(2, style.elements.size)
        assertEquals("Background", style.elements[0].label?.trim())
        val xml = b.templateXml("poster", "Poster")
        assertTrue(xml, xml.contains("base=\"none\""))
        val merged = Templates.apply(base, Templates.info("poster", xml)).xml
        val l = LayoutParser.parse(merged)
        assertEquals(1080f, l.height)
        assertEquals(2, l.elements.size)
        assertEquals(64f, l.elements[1].fonts[0].value.size)
    }

    @Test
    fun resetForgetsAPart() {
        val b = TemplateBuilder(base)
        val ctx = Ctx(LayoutParser.parse(base), emptyMap())
        b.setRect(b.parts[2], ctx, 50f, 50f, 50f, 50f)
        b.reset(b.parts[2])
        assertEquals(0, b.changedCount)
        assertEquals(5f, b.rect(b.parts[2], ctx)!![0])
    }

    @Test
    fun settingsMenusAndTiles() {
        val b = TemplateBuilder(base)
        val layout = LayoutParser.parse(base)
        val s = b.addSetting("choice", "Foil kind", layout)
        assertEquals("foilkind", s.name)
        s.items.add("Gold" to "gold")
        val tg = b.addSetting("toggle", "Glow", layout)
        b.menuAdds.add("cardmenu" to s.name)
        val m = b.addSetting("menu", "Extras", layout)
        m.items.add(tg.name to tg.name)
        b.tilesAdd.add(TemplateBuilder.TileDef(m.name, "Extras", "star"))
        b.tilesHide.add("cardmenu")
        b.setAttr(b.parts[2], "click", m.name)
        assertTrue(b.hasChanges)
        val xml = b.templateXml("mine", "Mine")
        val l = LayoutParser.parse(Templates.apply(base, Templates.info("mine", xml)).xml)
        assertEquals(listOf("option1", "gold"), l.datas["foilkind"]!!.items.map { it.second })
        assertEquals(listOf("", "on"), l.datas["glow"]!!.items.map { it.second })
        assertEquals(listOf("kind", "foilkind"), l.datas["cardmenu"]!!.items.map { it.second })
        assertEquals(listOf("glow"), l.datas["extras"]!!.items.map { it.second })
        assertEquals("extras", l.elements[2].attrs["click"])
        assertTrue(l.tiles.any { it.menu == "extras" && it.icon == "star" })
        assertTrue(l.tiles.none { it.menu == "cardmenu" })
    }

    @Test
    fun variantsAndShownWhen() {
        val b = TemplateBuilder(base)
        val layout = LayoutParser.parse(base)
        val ctx = Ctx(layout, mapOf("kind" to "a"))
        val sticker = b.parts[2]
        b.addVariant(sticker, "src", ctx, "'{{kind}}' == 'b'")
        b.setText(sticker, "src", ctx, "b.png")
        b.pick(sticker, "src", null)
        assertEquals("s.png", b.text(sticker, "src", ctx))
        b.setVisible(sticker, "'{{kind}}' != ''")
        val text = b.parts[1]
        b.addVariant(text, "font", ctx, "'{{kind}}' == 'b'")
        b.moveVariant(text, "font", 0, 1)
        assertEquals("", b.entries(text, "font")[0].getAttribute("when"))
        b.moveVariant(text, "font", 1, -1)
        b.removeVariant(text, "font", 0)
        assertEquals(1, b.entries(text, "font").size)
        val l = LayoutParser.parse(Templates.apply(base, Templates.info("mine", b.templateXml("mine", "Mine"))).xml)
        assertEquals(listOf("b.png", "s.png"), l.elements[2].srcs.map { it.value })
        assertEquals("'{{kind}}' == 'b'", l.elements[2].srcs[0].whenExpr)
        assertEquals("'{{kind}}' != ''", l.elements[2].visible?.trim())
    }

    @Test
    fun aSavedTemplateOpensAgain() {
        val b = TemplateBuilder(base)
        val layout = LayoutParser.parse(base)
        val ctx = Ctx(layout, mapOf("kind" to "a"))
        b.setRect(b.parts[0], ctx, 11f, 21f, 31f, 41f)
        b.parts[2].hidden = true
        b.addPicture("Holo stamp", "holo.png", 10f, 20f, 30f, 40f)
        val s = b.addSetting("text", "Code", layout)
        s.default = "LOB"
        b.menuAdds.add("cardmenu" to s.name)
        b.tilesHide.add("cardmenu")
        b.author = "me"
        val xml = b.templateXml("mine", "Mine", base = "other").replace("</template>", "<set name=\"kind\" value=\"b\"/></template>")
        val o = TemplateBuilder(base)
        o.load("mine", xml)
        assertEquals("mine", o.editing)
        assertEquals("other", o.baseName)
        assertEquals("Mine", o.label)
        assertEquals("me", o.author)
        assertEquals(11f, o.rect(o.parts[0], ctx)!![0])
        assertTrue(o.parts[2].hidden)
        assertEquals("holo-stamp", o.parts[3].key)
        assertEquals("LOB", o.settings[0].default)
        assertEquals(listOf("cardmenu" to "code"), o.menuAdds.toList())
        assertEquals(1, o.extrasRoot.size)
        // Saved again, it says the same.
        val again = o.templateXml("mine", "Mine", base = "other")
        val m1 = Templates.apply(base, Templates.info("mine", xml)).xml
        val m2 = Templates.apply(base, Templates.info("mine", again)).xml
        assertEquals(m1, m2)
    }

    @Test
    fun aBlankTemplateOpensAgain() {
        val b = TemplateBuilder.blank(1920f, 1080f)
        b.addPicture("Background", "bg.png", 0f, 0f, 1920f, 1080f)
        b.addSetting("color", "Tint", null).default = "#ff0000"
        b.tilesAdd.add(TemplateBuilder.TileDef("tint", "Tint", "card"))
        val xml = b.templateXml("poster", "Poster")
        val o = TemplateBuilder.blank(1920f, 1080f)
        o.load("poster", xml)
        assertEquals(1, o.parts.size)
        assertEquals("Background", o.parts[0].name)
        assertEquals("#ff0000", o.settings[0].default)
        assertEquals(1, o.tilesAdd.size)
        assertEquals(Templates.apply(base, Templates.info("poster", xml)).xml, Templates.apply(base, Templates.info("poster", o.templateXml("poster", "Poster"))).xml)
    }
}
