package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadTest {
    private val base = """<style width="813" height="1185">
        <data name="cardname" default="Dragon"/><data name="atk" default="100"/><data name="level" default="10"/><data name="max" default="off"/>
        <layout><image id="artwork-image"><size left="1" top="2" width="3" height="4"/><src>a.png</src></image></layout></style>"""

    private val template = """<template name="t">
        <add><data name="atk_l" default="0"/><data name="level_l" default=""/></add>
        <spread when="'{{max}}' == 'on'" span="artwork-image">
          <side at="left" menu="left">
            <set name="cardname" value="{{cardname}} [L]"/>
            <set name="max" value="off"/>
            <set name="atk" value="{{atk_l}}"/>
            <set name="level" value="{{level_l}}" keep="true"/>
          </side>
        </spread></template>"""

    private fun layout(): Layout {
        val doc = com.kyriedevles.turtleboxgx.xml.MiniXml.parse(template)
        assertEquals("template", doc.tagName)
        return LayoutParser.parse(Templates.apply(base, Templates.Info("t", "T", template)).xml)
    }

    @Test
    fun headingStillNamesAnElementWithALongerNote() {
        val xml = """<style width="813" height="1185"><layout>
            <!-- ATK value (box = 4 digits wide) --><text><size left="1" top="2" width="3" height="4"/></text>
            <!-- CARDCOPY --><!-- A long note. --><text><size left="1" top="2" width="3" height="4"/></text></layout></style>"""
        val hide = """<template name="t"><hide target="atk-value"/><hide target="cardcopy"/></template>"""
        assertEquals(emptyList<String>(), Templates.apply(xml, Templates.Info("t", "T", hide)).notes)
    }

    @Test
    fun sidesSwapValues() {
        val l = layout()
        val s = l.spread!!
        assertFalse(s.active(Ctx(l, emptyMap())))
        val values = mapOf("max" to "on", "atk_l" to "900")
        val ctx = Ctx(l, values)
        assertTrue(s.active(ctx))
        val side = s.sides.single()
        assertEquals(-1, side.at)
        assertEquals("left", side.menu)
        val v = s.valuesFor(side, values, ctx)
        assertEquals("Dragon [L]", v["cardname"])
        assertEquals("900", v["atk"])
        assertEquals("off", v["max"])
        assertEquals(null, v["level"]) // nothing typed for the left card: the middle one's stays
        assertEquals("4", s.valuesFor(side, values + ("level_l" to "4"), Ctx(l, values + ("level_l" to "4")))["level"])
    }
}
