package com.kyriedevles.turtleboxgx.web

import com.kyriedevles.turtleboxgx.Ctx
import com.kyriedevles.turtleboxgx.Layout
import kotlin.js.Promise

/** The card being edited: its values and the files stored with it (artwork, layers, imported fonts). */
class CardState(val values: LinkedHashMap<String, String> = LinkedHashMap(), val files: LinkedHashMap<String, ByteArray> = LinkedHashMap()) {
    fun copy() = CardState(LinkedHashMap(values), LinkedHashMap(files))
}

/** Reads and writes .msoe-set files, the same as the Android app (a zip with a `set` XML and the card's files). */
object SetIO {
    fun read(bytes: ByteArray): Promise<CardState> {
        val z = ZipReader(bytes)
        val names = z.entries.keys.filter { !it.endsWith("/") }
        return allOf(names.map { n -> z.read(z.entries[n]!!) }).then { list ->
            val files = LinkedHashMap<String, ByteArray>()
            for ((i, n) in names.withIndex()) files[n] = list[i]
            val set = files.remove("set") ?: throw IllegalArgumentException("This file has no \"set\" entry.")
            val st = CardState(CardSetXml.read(utf8(set).trimStart('﻿')), files)
            // Cards saved before the Artwork menu change: the removed Extended values become Normal.
            if (st.values["image_type"] in setOf("white", "white50", "extendedfull")) st.values["image_type"] = ""
            st
        }
    }

    private fun esc(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun setXml(layout: Layout, state: CardState): String {
        val ctx = Ctx(layout, state.values)
        val sb = StringBuilder("<?xml version='1.0' encoding='UTF-8' ?><save><style>")
        for (k in listOf("app-version", "author", "desc", "icon", "md5", "name", "url", "version")) {
            sb.append("<$k>").append(esc(layout.styleInfo[k] ?: "")).append("</$k>")
        }
        sb.append("</style>")
        val written = HashSet<String>()
        for (d in layout.datas.values) {
            if (d.type == "multi_select" || d.type == "button" || d.type == "fitstatus") continue
            if (TextLayers.isOrphan(d.name, state.values)) continue
            written.add(d.name)
            sb.append("<data><key>").append(esc(d.name)).append("</key><value>")
                .append(esc(state.values[d.name] ?: ctx.value(d.name))).append("</value></data>")
        }
        for ((k, v) in state.values) {
            if (k in written) continue
            sb.append("<data><key>").append(esc(k)).append("</key><value>").append(esc(v)).append("</value></data>")
        }
        sb.append("</save>")
        return sb.toString()
    }

    fun build(layout: Layout, state: CardState): Promise<ByteArray> =
        ZipWriter.write(listOf("set" to utf8Bytes(setXml(layout, state))) + state.files.map { it.key to it.value })

    fun fileName(state: CardState): String =
        (state.values["cardname"] ?: "card").replace(Regex("<[^>]*>"), "").replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().ifEmpty { "card" }
}
