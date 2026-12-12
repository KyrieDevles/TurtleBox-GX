package com.kyriedevles.turtleboxgx.web

import kotlin.js.Promise

/**
 * Finds pictures and fonts for a card, in the same order as the Android app: the card's own files, then the active
 * template's files (its zip, or `templates/<name>/` inside the layout zip), then the layout zip. Names match exactly,
 * then ignoring case. Loading is asynchronous: a picture or font that is not ready yet is started, and [onReady] is
 * called when it arrives so the card can be drawn again.
 */
class WebAssets(
    private val layoutZip: ZipReader?,
    var setFiles: MutableMap<String, ByteArray>,
    private val templateName: String? = null,
    private val templateZip: ZipReader? = null,
    var onReady: () -> Unit = {},
    /** Templates the active one builds on (base="name"), nearest first, with their zips: looked in after its own. */
    private val parents: List<Pair<String, ZipReader?>> = emptyList(),
) {
    private val parentIndex: List<HashMap<String, String>> = parents.map { (_, z) -> HashMap<String, String>().also { m -> z?.entries?.keys?.forEach { m[it.lowercase()] = it } } }
    private val zipIndex = HashMap<String, String>()
    private val tplIndex = HashMap<String, String>()
    private val images = HashMap<String, dynamic>()
    private val pending = HashSet<String>()
    private val fonts = HashMap<String, WebFont?>()
    private val fontPending = HashSet<String>()
    val missing = LinkedHashSet<String>()
    private var readyTimer = 0

    init {
        layoutZip?.entries?.keys?.forEach { zipIndex[it.lowercase()] = it }
        templateZip?.entries?.keys?.forEach { tplIndex[it.lowercase()] = it }
    }

    private fun clean(n: String) = n.trim().replace('\\', '/').removePrefix("./").trimStart('/')

    /** The file's bytes, or null when it is nowhere. */
    fun bytes(raw: String): Promise<ByteArray?> {
        val name = clean(raw)
        if (name.isEmpty()) return Promise.resolve(null)
        setFiles[name]?.let { return Promise.resolve(it) }
        setFiles.entries.firstOrNull { it.key.equals(name, true) }?.let { return Promise.resolve(it.value) }
        val key = name.lowercase()
        if (templateName != null) {
            tplIndex[key]?.let { n -> templateZip!!.entries[n]?.let { return templateZip.read(it).then { b -> b } } }
            zipIndex["templates/${templateName.lowercase()}/$key"]?.let { n -> layoutZip!!.entries[n]?.let { return layoutZip.read(it).then { b -> b } } }
            for ((i, pz) in parents.withIndex()) {
                val z = pz.second
                if (z != null) parentIndex[i][key]?.let { n -> z.entries[n]?.let { return z.read(it).then { b -> b } } }
                zipIndex["templates/${pz.first.lowercase()}/$key"]?.let { n -> layoutZip!!.entries[n]?.let { return layoutZip.read(it).then { b -> b } } }
            }
        }
        val actual = zipIndex[key] ?: return Promise.resolve(null)
        val e = layoutZip!!.entries[actual] ?: return Promise.resolve(null)
        return layoutZip.read(e).then { b -> b }
    }

    fun has(raw: String): Boolean {
        val name = clean(raw)
        if (name.isEmpty()) return false
        if (setFiles.keys.any { it.equals(name, true) }) return true
        val key = name.lowercase()
        if (templateName != null && (key in tplIndex || "templates/${templateName.lowercase()}/$key" in zipIndex)) return true
        if (templateName != null) for ((i, pz) in parents.withIndex()) if (key in parentIndex[i] || "templates/${pz.first.lowercase()}/$key" in zipIndex) return true
        return key in zipIndex
    }

    private fun ready() {
        if (readyTimer != 0) return
        readyTimer = window.setTimeout({ readyTimer = 0; onReady() }, 40)
    }

    /** True while pictures or fonts are still loading. */
    val busy: Boolean get() = pending.isNotEmpty() || fontPending.isNotEmpty()

    /** A decoded picture (an ImageBitmap), or null when missing or not loaded yet. */
    /** [report] false: a menu's choice picture, which is not a missing card file when absent (e.g. a "None" icon). */
    fun image(raw: String, report: Boolean = true): dynamic {
        val name = clean(raw)
        if (name.isEmpty()) return null
        if (images.containsKey(name)) {
            val hit: dynamic = images[name]
            if (hit == null && report && !has(name)) missing.add(name)
            return hit
        }
        if (name in pending) return null
        if (!has(name)) {
            if (report) missing.add(name)
            images[name] = null
            return null
        }
        pending.add(name)
        bytes(name).then { b ->
            if (b == null) {
                images[name] = null; missing.add(name); pending.remove(name); ready()
            } else {
                val f: dynamic = js("(function(u, m){ return createImageBitmap(new Blob([u], {type: m})); })")
                (f(b.toUint8(), mimeOf(name)) as Promise<dynamic>).then<Unit>({ bmp: dynamic ->
                    images[name] = bmp; pending.remove(name); ready()
                }, { _: Throwable ->
                    images[name] = null; missing.add("$name (cannot decode)"); pending.remove(name); ready()
                })
            }
        }
        return null
    }

    /** Uses [canvas] for a picture until it is forgotten (the eraser's live result). */
    fun override(raw: String, canvas: dynamic) { images[clean(raw)] = canvas; WebMip.forget(clean(raw)) }

    /** Forgets a picture (after the card's file changed). */
    fun forget(raw: String) {
        val n = clean(raw)
        images.remove(n)
        WebMip.forget(n)
        missing.remove(n)
        missing.remove("$n (cannot decode)")
    }

    /** A loaded font, or null when missing or still loading. */
    fun font(raw: String): WebFont? {
        val name = clean(raw)
        if (name.isEmpty()) return null
        if (fonts.containsKey(name)) return fonts[name]
        if (name in fontPending) return null
        if (!has(name)) {
            missing.add(name)
            fonts[name] = null
            return null
        }
        fontPending.add(name)
        bytes(name).then { b ->
            if (b == null) {
                fonts[name] = null; missing.add(name); fontPending.remove(name); ready()
            } else {
                val family = "tbx-" + (name.hashCode().toUInt().toString(36)) + "-" + b.size
                val info = FontInfo.parse(b)
                val f: dynamic = js("(function(fam, u){ var ff = new FontFace(fam, u); return ff.load().then(function(x){ document.fonts.add(x); return x; }); })")
                (f(family, b.toUint8()) as Promise<dynamic>).then<Unit>({ _: dynamic ->
                    fonts[name] = WebFont(family, info); fontPending.remove(name); Measure.clearCache(); ready()
                }, { _: Throwable ->
                    fonts[name] = null; missing.add("$name (cannot load font)"); fontPending.remove(name); ready()
                })
            }
        }
        return null
    }

    /** Every font file this card can use: its own first, then the layout's. */
    fun fontFiles(): List<String> {
        fun isFont(n: String) = n.endsWith(".ttf", true) || n.endsWith(".otf", true)
        val out = LinkedHashMap<String, String>()
        setFiles.keys.filter(::isFont).forEach { if (it.lowercase() !in out) out[it.lowercase()] = it }
        zipIndex.values.filter(::isFont).forEach { if (it.lowercase() !in out) out[it.lowercase()] = it }
        return out.values.filterNot { it.startsWith("templates/", true) || it.startsWith("__MACOSX", true) }
    }

    /** All files of the layout zip under [prefix] (for picture lists). */
    fun layoutFiles(prefix: String = ""): List<String> = zipIndex.values.filter { it.startsWith(prefix, true) }.sorted()
}
