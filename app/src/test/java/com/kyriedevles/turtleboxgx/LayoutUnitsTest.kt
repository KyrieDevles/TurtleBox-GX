package com.kyriedevles.turtleboxgx

import com.kyriedevles.turtleboxgx.xml.MiniXml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutUnitsTest {
    private val k = 2f

    @Test
    fun inlineTags() {
        assertEquals("<size=27.44><baseline=-1.04>©</baseline></size>2020", LayoutUnits.scaleInline("<size=13.72><baseline=-0.52>©</baseline></size>2020", k))
        assertEquals("<size=60%>x</size><leading=20>y", LayoutUnits.scaleInline("<size=60%>x</size><leading=10>y", k))
        assertEquals("<kern=-20>AV", LayoutUnits.scaleInline("<kern=-20>AV", k))
    }

    @Test
    fun fitStepsAndBoxes() {
        assertEquals("25.16 / 25.66 / 7", LayoutUnits.scaleFitStep("12.58 / 12.83 / 7", k))
        assertEquals("2,4,6,8", LayoutUnits.scaleBox("1,2,3,4", k))
        assertEquals("", LayoutUnits.scaleBox("", k))
    }

    @Test
    fun treeScalesUnitsOnly() {
        val xml = """<template width="421"><data name="baseline_x" default="0.5"/><data name="fs" default="10"/><data name="b" type="box" default="1,2,3,4"/><data name="other" default="50"/>
            |<data name="c" default="&lt;size=5&gt;©"/><layout><text index="2"><size left="1" top="2" width="3" height="4"/><font name="f.otf" size="10"/>
            |<sizepx>{{fs}}</sizepx><baseline>2</baseline><tracking>15</tracking><hscale>90</hscale><fitstep1>10 / 11 / 5</fitstep1><text>a&lt;size=3&gt;b</text></text></layout></template>""".trimMargin()
        val root = MiniXml.parse(xml)
        LayoutUnits.scaleTree(root, k, rootSize = true)
        val out = MiniXml.serialize(root)
        assertTrue(out, out.contains("width=\"842\""))
        assertTrue(out, out.contains("name=\"baseline_x\" default=\"1\""))
        assertTrue(out, out.contains("name=\"fs\" default=\"20\""))
        assertTrue(out, out.contains("default=\"2,4,6,8\""))
        assertTrue(out, out.contains("name=\"other\" default=\"50\""))
        assertTrue(out, out.contains("left=\"2\" top=\"4\" width=\"6\" height=\"8\""))
        assertTrue(out, out.contains("size=\"20\""))
        assertTrue(out, out.contains("<baseline>4</baseline>"))
        assertTrue(out, out.contains("<tracking>15</tracking>"))
        assertTrue(out, out.contains("<hscale>90</hscale>"))
        assertTrue(out, out.contains("<fitstep1>20 / 22 / 5</fitstep1>"))
        assertTrue(out, out.contains("size=6"))
        assertTrue(out, out.contains("size=10"))
    }

    @Test
    fun cardValuesMigrate() {
        val layout = LayoutParser.parse("""<?xml version="1.0"?><style width="842" height="1227.26" legacywidth="421"><data name="eb" type="box" default=""/><layout><text index="1" boxdata="eb"><size left="0" top="0" width="10" height="10"/><sizepx>{{mysize}}</sizepx><text>{{t}}</text></text></layout></style>""")
        val v = mutableMapOf(
            "imglayers" to "id1\tA\t3\t1\t1\t100\t200\t50\t60\t15\t0\t0",
            "eb" to "1,2,3,4",
            "mysize" to "12",
            "sizepx_tlx" to "24",
            "tracking_tlx" to "20",
            "boxsave_tlx" to "10|90|100|5|12|1|240|90",
            "t" to "<size=7>Hi",
            "hscale_tlx" to "95",
        )
        assertTrue(LayoutUnits.ensure(v, layout))
        assertEquals("id1\tA\t3\t1\t1\t200\t400\t100\t120\t15\t0\t0", v["imglayers"])
        assertEquals("2,4,6,8", v["eb"])
        assertEquals("24", v["mysize"])
        assertEquals("48", v["sizepx_tlx"])
        assertEquals("20", v["tracking_tlx"])
        assertEquals("95", v["hscale_tlx"])
        assertEquals("20|90|100|5|24|2|480|180", v["boxsave_tlx"])
        assertEquals("<size=14>Hi", v["t"])
        assertEquals("842", v[LayoutUnits.KEY])
        // Recorded now: a second pass changes nothing.
        assertFalse(LayoutUnits.ensure(v, layout))
        assertEquals("48", v["sizepx_tlx"])
    }

    @Test
    fun oldTemplateFollowsBase() {
        val base = """<?xml version="1.0"?><style width="842" height="1227.26" legacywidth="421"><layout><image id="art" index="1"><size left="0" top="0" width="10" height="10"/><src>a.png</src></image></layout></style>"""
        val old = Templates.info("o", """<template label="O"><patch target="art"><size left="5" top="5" width="5" height="5"/></patch></template>""")
        assertTrue(Templates.apply(base, old).xml.contains("left=\"10\" top=\"10\" width=\"10\" height=\"10\""))
        val px = Templates.info("p", """<template label="P" unitwidth="842"><patch target="art"><size left="5" top="5" width="5" height="5"/></patch></template>""")
        assertTrue(Templates.apply(base, px).xml.contains("left=\"5\" top=\"5\" width=\"5\" height=\"5\""))
    }
}
