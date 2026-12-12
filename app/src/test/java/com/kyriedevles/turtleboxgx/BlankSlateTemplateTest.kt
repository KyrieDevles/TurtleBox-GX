package com.kyriedevles.turtleboxgx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankSlateTemplateTest {
    private val base = """<?xml version="1.0"?><style width="421" height="613.63"><data name="basething" default="x"/><layout><image index="1"><src>a.png</src></image></layout></style>"""

    @Test
    fun patchTemplateKeepsBase() {
        val t = Templates.info("p", """<template label="P"><hide target="#0"/></template>""")
        val r = Templates.apply(base, t).xml
        assertTrue(r.contains("basething"))
        assertFalse(Templates.isBlankSlate(t.xml))
    }

    @Test
    fun baseNoneReplacesBase() {
        val x = """<template label="Mine" base="none" width="300"><data name="own" default="y"/><layout><text index="2"><text>Hi</text></text></layout></template>"""
        val t = Templates.info("mine", x)
        assertTrue(Templates.isBlankSlate(x))
        assertEquals("Mine", t.label)
        val r = Templates.apply(base, t)
        assertFalse(r.xml.contains("basething"))
        assertTrue(r.xml.contains("\"own\""))
        assertTrue(r.xml.contains("width=\"300\""))
        assertTrue(r.xml.contains("height=\"613.63\""))
        assertTrue(r.xml.contains("is_mine"))
        assertTrue(r.notes.isEmpty())
    }

    @Test
    fun styleRootIsAWholeLayout() {
        val x = """<style width="500" height="700"><styleinfo><label>Other game</label></styleinfo><layout/></style>"""
        val t = Templates.info("other", x)
        assertEquals("Other game", t.label)
        val r = Templates.apply(base, t).xml
        assertFalse(r.contains("basething"))
        assertTrue(r.contains("is_other"))
        assertTrue(r.contains("width=\"500\""))
    }

    @Test
    fun baseNamesAnotherTemplate() {
        val rush = Templates.info("rush", """<template label="Rush"><add><data name="rushonly" default="r"/></add></template>""")
        val max = Templates.info("max", """<template label="Max" base="Rush"><add><data name="maxonly" default="m"/></add></template>""")
        val all = mapOf("rush" to rush, "max" to max)
        val r = Templates.applyChain(base, max, all)
        assertTrue(r.xml.contains("basething"))
        assertTrue(r.xml.contains("rushonly"))
        assertTrue(r.xml.contains("maxonly"))
        assertTrue(r.xml.contains("is_rush"))
        assertTrue(r.xml.contains("is_max"))
        assertEquals(listOf("rush"), Templates.parents("max", all))
    }

    @Test
    fun loopsAndMissingBasesFallBack() {
        val a = Templates.info("a", """<template base="b"/>""")
        val b = Templates.info("b", """<template base="a"/>""")
        val all = mapOf("a" to a, "b" to b)
        val r = Templates.applyChain(base, a, all)
        assertTrue(r.xml.contains("basething"))
        assertTrue(r.notes.any { it.contains("leads back") })
        val m = Templates.info("m", """<template base="nope"/>""")
        assertTrue(Templates.applyChain(base, m, mapOf("m" to m)).notes.any { it.contains("no template 'nope'") })
    }
}
