package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SpreadTest {
    private val base = """<style width="813" height="1185">
        <data name="cardname" default="Dragon"/><data name="max" default="off"/><data name="stack" default="off"/>
        <data name="cardcode" default=""/><data name="cardcode_image" default="{{cardcode}}.png" type="image"/>
        <data name="artwork" type="multi_select"><item name="image_type" value="image_type"/></data>
        <data name="image_type" default=""/>
        <layout><image id="artwork-image" click="cardcode_image"><size left="1" top="2" width="3" height="4"/><src>{{cardcode_image}}</src></image></layout></style>"""

    private val template = """<template name="t">
        <spread when="'{{max}}' == 'on'" shared="artwork-image,artwork" label="Center">
          <card at="1,0" label="Right"/>
          <card at="-1,0" label="Left"/>
        </spread>
        <spread when="'{{stack}}' == 'on'" shared="artwork-image"><card at="0,1" label="Bottom"/></spread></template>"""

    private fun layout() = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", template)).xml)

    @Test
    fun headingStillNamesAnElementWithALongerNote() {
        val xml = """<style width="813" height="1185"><layout>
            <!-- ATK value (box = 4 digits wide) --><text><size left="1" top="2" width="3" height="4"/></text>
            <!-- CARDCOPY --><!-- A long note. --><text><size left="1" top="2" width="3" height="4"/></text></layout></style>"""
        val hide = """<template name="t"><hide target="atk-value"/><hide target="cardcopy"/></template>"""
        assertEquals(emptyList<String>(), Templates.apply(xml, Templates.Info("t", "T", hide)).notes)
    }

    @Test
    fun firstSpreadThatHoldsIsUsedAndCardsAreInReadingOrder() {
        val l = layout()
        assertNull(l.spreadFor(Ctx(l, emptyMap())))
        val max = l.spreadFor(Ctx(l, mapOf("max" to "on", "stack" to "on")))!!
        assertEquals(listOf("Left", "Center", "Right"), max.cards.map { it.label })
        assertEquals(-1, max.minX)
        assertEquals(3, max.cols)
        assertEquals(1, max.rows)
        val stack = l.spreadFor(Ctx(l, mapOf("stack" to "on")))!!
        assertEquals(listOf("Main", "Bottom"), stack.cards.map { it.label })
        assertEquals(1, stack.cols)
        assertEquals(2, stack.rows)
    }

    @Test
    fun everyCardKeepsItsOwnSettingsExceptTheSharedOnes() {
        val l = layout()
        val values = linkedMapOf("max" to "on", "cardname" to "Tree", "cardcode_image" to "art.png")
        val s = l.spreadFor(Ctx(l, values))!!
        val left = s.cardAt(-1, 0)!!
        val v = s.view(l, left, values)
        // A new card is blank: its own settings fall back to the layout's defaults.
        assertEquals("Dragon", Ctx(l, v).value("cardname"))
        assertEquals("art.png", v["cardcode_image"])
        assertFalse(v.containsKey("max"))
        v["cardname"] = "Tree [L]"
        v["image_type"] = "noframe"
        v["style_iltl1"] = "x"
        assertEquals("Tree [L]", values["@-1,0/cardname"])
        assertEquals("Tree", values["cardname"])
        assertEquals("noframe", values["image_type"])
        assertEquals("x", values["style_iltl1"])
        assertEquals("Tree [L]", v.entries.single { it.key == "cardname" }.value)
        v.remove("cardname")
        assertNull(values["@-1,0/cardname"])
        assertEquals("Tree", values["cardname"])
        assertEquals("Tree", s.view(l, s.main, values)["cardname"])
    }

    @Test
    fun cardDefaultFollowsTheMainCardUntilTheCardHasItsOwn() {
        val t = template.replace("<card at=\"1,0\" label=\"Right\"/>",
            "<card at=\"1,0\" label=\"Right\"><default name=\"cardname\" value=\"{{cardname}} (R)\"/></card>")
        val l = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t)).xml)
        val values = linkedMapOf("max" to "on", "cardname" to "Tree")
        val s = l.spreadFor(Ctx(l, values))!!
        val v = s.view(l, s.cardAt(1, 0)!!, values)
        assertEquals("Tree (R)", Ctx(l, v).value("cardname"))
        // Not stored: the set does not freeze the name.
        assertNull(v["cardname"])
        values["cardname"] = "Bush"
        assertEquals("Bush (R)", Ctx(l, v).value("cardname"))
        v["cardname"] = "Own"
        assertEquals("Own", Ctx(l, v).value("cardname"))
        v["cardname"] = ""
        assertEquals("Bush (R)", Ctx(l, v).value("cardname"))
        assertEquals("Dragon", Ctx(l, s.view(l, s.cardAt(-1, 0)!!, values)).value("cardname"))
    }

    @Test
    fun modesPickWhichSideCardsAreShown() {
        val t = template.replace("<card at=\"1,0\" label=\"Right\"/>",
            "<mode label=\"Maximum\"/><mode label=\"Off\" cards=\"\"/><mode label=\"Pair\" cards=\"right\"/><mode label=\"Only\" cards=\"Right\" main=\"off\"/><card at=\"1,0\" label=\"Right\"/>")
        val l = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t)).xml)
        fun labels(mode: String?) = l.spreadFor(Ctx(l, if (mode == null) mapOf("max" to "on") else mapOf("max" to "on", "spreadmode" to mode)))!!.cards.map { it.label }
        assertEquals(listOf("Left", "Center", "Right"), labels(null))
        assertEquals(listOf("Center"), labels("Off"))
        assertEquals(listOf("Center", "Right"), labels("Pair"))
        assertEquals(listOf("Left", "Center", "Right"), labels("gone"))
        assertEquals(listOf("Right"), labels("Only"))
        val rule = l.spreadRuleFor(Ctx(l, mapOf("max" to "on")))!!
        assertEquals("cycle", rule.button)
        val menu = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t.replace("<spread when=\"'{{max}}'", "<spread button=\"dropdown\" when=\"'{{max}}'"))).xml)
        org.junit.Assert.assertTrue(menu.spreadRuleFor(Ctx(menu, mapOf("max" to "on")))!!.listOnTap)
        assertEquals("Off", rule.nextMode(null))
        assertEquals("Only", rule.nextMode("Pair"))
        assertEquals("Maximum", rule.nextMode("Only"))
        assertNull(l.spreadFor(Ctx(l, mapOf("spreadmode" to "Off"))))
    }

    @Test
    fun aCopyCardFollowsTheMainCardExceptWhereItHasItsOwn() {
        val t = template.replace("<card at=\"1,0\" label=\"Right\"/>",
            "<card at=\"1,0\" label=\"Right\" copy=\"main\"><default name=\"max\" value=\"copy\"/></card>")
        val l = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t)).xml)
        val values = linkedMapOf("max" to "on", "cardname" to "Tree", "box_x" to "1,2,3,4")
        val s = l.spreadFor(Ctx(l, values))!!
        val v = s.view(l, s.cardAt(1, 0)!!, values)
        assertEquals("Tree", Ctx(l, v).value("cardname"))
        assertEquals("1,2,3,4", v.inherited("box_x"))
        // A <default> wins over the main card's value, and nothing is stored on the copy.
        assertEquals("copy", Ctx(l, v).value("max"))
        assertNull(v["cardname"])
        v["cardname"] = "Own"
        values["cardname"] = "Bush"
        assertEquals("Own", Ctx(l, v).value("cardname"))
        // A card without copy="main" stays blank.
        assertEquals("Dragon", Ctx(l, s.view(l, s.cardAt(-1, 0)!!, values)).value("cardname"))
    }

    @Test
    fun aFlipIsOneCardWideAndItsBackKeepsItsOwnSettings() {
        val t = """<template name="t"><flip when="'{{max}}' == 'on'" style="{{stack}}" spin="free" time="900">
            <card label="Reverse"/></flip></template>"""
        val l = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t)).xml)
        val values = linkedMapOf("max" to "on", "cardname" to "Tree", "stack" to "dip")
        val s = l.spreadFor(Ctx(l, values))!!
        assertEquals(listOf("Front", "Reverse"), s.cards.map { it.label })
        assertEquals(1, s.cols)
        assertEquals(1, s.rows)
        val flip = s.flip!!
        assertEquals("dip", flip.styleFor(Ctx(l, values)))
        assertEquals(true, flip.dragFor(Ctx(l, values)))
        assertEquals(true, flip.freeFor(Ctx(l, values)))
        assertEquals(900, flip.timeFor(Ctx(l, values)))
        assertEquals(true, flip.randomFor(Ctx(l, values)))
        val momentum = Spread.Flip(spin = "momentum")
        assertEquals(true, momentum.freeFor(Ctx(l, values)))
        assertEquals(false, momentum.randomFor(Ctx(l, values)))
        val swap = Spread.Flip(spin = "swap")
        assertEquals(true, swap.freeFor(Ctx(l, values)))
        assertEquals(true, swap.swapFor(Ctx(l, values)))
        // Flicked from the front (0) or the back (1), either way round: always the other side.
        for (leaving in 0..1) for (at in -3..3) for (halves in 1..8) for (dir in listOf(1, -1)) {
            val to = FlipMotion.landing(at, halves, dir, leaving)
            assertEquals(1, Math.floorMod(to - leaving, 2))
        }
        assertEquals(4, FlipMotion.landing(0, 4, 1, null))
        // Five revolutions are ten half turns, and one more to end on the other side.
        assertEquals(10, FlipMotion.landing(0, 10, 1, null))
        assertEquals(11, FlipMotion.landing(0, 10, 1, 0))
        assertEquals(5, Spread.Flip(revolution = "5").revolutionsFor(Ctx(l, values)))
        assertEquals(0, swap.revolutionsFor(Ctx(l, values)))
        val back = s.view(l, s.cards[1], values)
        assertEquals("Dragon", Ctx(l, back).value("cardname"))
        back["cardname"] = "Root"
        assertEquals("Root", values["@back/cardname"])
        // Both sides laid out: two cards across, the back with the same values.
        values[Spread.MODE_KEY] = Spread.FLAT
        val flat = l.spreadFor(Ctx(l, values))!!
        assertEquals(2, flat.cols)
        assertEquals(1, flat.rows)
        assertEquals("Root", Ctx(l, flat.view(l, flat.cardAt(1, 0)!!, values)).value("cardname"))
        values.remove(Spread.MODE_KEY)
        assertEquals("Tree", values["cardname"])
    }

    @Test
    fun aSpreadSaysHowItsCardsComeTogether() {
        val t = """<template name="t"><spread time="2000"><card at="1,0"/></spread></template>"""
        val l = LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", t)).xml)
        val s = l.spreadFor(Ctx(l, emptyMap()))!!
        assertEquals(true, s.animate)
        assertEquals(2000, s.timeFor(Ctx(l, emptyMap())))
        assertEquals(1300, layout().spreadFor(Ctx(l, mapOf("max" to "on")))!!.timeFor(Ctx(l, emptyMap())))
    }
}
