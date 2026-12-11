package com.kyriedevles.turtleboxgx.web

import kotlin.js.Promise

/** Bytes as a Kotlin ByteArray (a view on the same memory in Kotlin/JS: Int8Array). */
fun ArrayBuffer.toBytes(): ByteArray = Int8Array(this).unsafeCast<ByteArray>()
fun Uint8Array.toBytes(): ByteArray = Int8Array(buffer, byteOffset, length).unsafeCast<ByteArray>()
fun ByteArray.toUint8(): Uint8Array {
    val i8 = this.unsafeCast<Int8Array>()
    return Uint8Array(i8.buffer, i8.byteOffset, i8.length)
}

fun utf8(b: ByteArray): String {
    val dec: dynamic = js("new TextDecoder('utf-8')")
    return dec.decode(b.toUint8()) as String
}

fun utf8Bytes(s: String): ByteArray {
    val enc: dynamic = js("new TextEncoder()")
    return (enc.encode(s) as Uint8Array).toBytes()
}

/** Inflates raw deflate data (a zip entry) with the browser's DecompressionStream. */
fun inflateRaw(data: ByteArray): Promise<ByteArray> {
    val u = data.toUint8()
    val f: dynamic = js("(function(u){ var ds = new DecompressionStream('deflate-raw'); return new Response(new Blob([u]).stream().pipeThrough(ds)).arrayBuffer(); })")
    return (f(u) as Promise<ArrayBuffer>).then { it.toBytes() }
}

fun deflateRaw(data: ByteArray): Promise<ByteArray> {
    val u = data.toUint8()
    val f: dynamic = js("(function(u){ var cs = new CompressionStream('deflate-raw'); return new Response(new Blob([u]).stream().pipeThrough(cs)).arrayBuffer(); })")
    return (f(u) as Promise<ArrayBuffer>).then { it.toBytes() }
}

/** All promises, in order. */
fun <T> allOf(list: List<Promise<T>>): Promise<List<T>> =
    Promise.all(list.toTypedArray()).then { it.toList() }

// ---- Small DOM builder ----

fun el(tag: String, cls: String? = null, text: String? = null, block: (dynamic) -> Unit = {}): dynamic {
    val e: dynamic = document.createElement(tag)
    if (cls != null) e.className = cls
    if (text != null) e.textContent = text
    block(e)
    return e
}

fun add(parent: dynamic, child: dynamic): dynamic { parent.appendChild(child); return child }
fun clear(e: dynamic) { while (e.firstChild != null) e.removeChild(e.firstChild) }

fun css(e: dynamic, s: String) { e.setAttribute("style", s) }

/** Offers [bytes] as a download named [name]. */
fun download(name: String, bytes: ByteArray, mime: String) {
    val f: dynamic = js("(function(u, n, m){ var b = new Blob([u], {type: m}); var a = document.createElement('a'); a.href = URL.createObjectURL(b); a.download = n; document.body.appendChild(a); a.click(); setTimeout(function(){ URL.revokeObjectURL(a.href); a.remove(); }, 2000); })")
    f(bytes.toUint8(), name, mime)
}

fun blobUrl(bytes: ByteArray, mime: String): String {
    val f: dynamic = js("(function(u, m){ return URL.createObjectURL(new Blob([u], {type: m})); })")
    return f(bytes.toUint8(), mime) as String
}

fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "gif" -> "image/gif"
    "svg" -> "image/svg+xml"
    "ttf" -> "font/ttf"
    "otf" -> "font/otf"
    else -> "application/octet-stream"
}

fun fmt(v: Float, digits: Int = 2): String {
    val f: dynamic = js("(function(v, d){ var s = v.toFixed(d); if (s.indexOf('.') >= 0) s = s.replace(/0+$/, '').replace(/\\.$/, ''); return s; })")
    return f(v, digits) as String
}

/** A promise of a promise is flattened by JS at run time; this gives it the right Kotlin type. */
fun <T> Promise<*>.flat(): Promise<T> = this.unsafeCast<Promise<T>>()
