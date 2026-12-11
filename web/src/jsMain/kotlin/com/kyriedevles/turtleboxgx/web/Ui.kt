package com.kyriedevles.turtleboxgx.web

import kotlin.js.Promise

/** A new element with a class and text. */
fun h(tag: String, cls: String? = null, text: String? = null): dynamic {
    val e: dynamic = document.createElement(tag)
    if (cls != null) e.className = cls
    if (text != null) e.textContent = text
    return e
}

fun on(e: dynamic, ev: String, f: (dynamic) -> Unit) { e.addEventListener(ev, f) }

fun btn(text: String, cls: String = "btn", click: () -> Unit): dynamic {
    val b = h("button", cls, text)
    b.type = "button"
    on(b, "click") { ev -> ev.stopPropagation(); click() }
    return b
}

fun later(ms: Int, f: () -> Unit): Int = window.setTimeout(f, ms) as Int

object Ui {
    private var toastTimer = 0

    fun toast(msg: String) {
        var t: dynamic = document.getElementById("toast")
        if (t == null) { t = h("div", "toast"); t.id = "toast"; document.body.appendChild(t) }
        t.textContent = msg
        t.classList.add("show")
        window.clearTimeout(toastTimer)
        toastTimer = later(2600) { t.classList.remove("show") }
    }

    /** A dialog over the page. Buttons: (label, primary, action); an action returning false keeps it open. Returns close(). */
    fun modal(title: String, body: dynamic, buttons: List<Triple<String, Boolean, () -> Boolean>> = listOf(Triple("Close", false) { true }), wide: Boolean = false, onClose: () -> Unit = {}): () -> Unit {
        val back = h("div", "modal-back")
        val box = h("div", if (wide) "modal wide" else "modal")
        box.appendChild(h("div", "modal-bar"))
        box.appendChild(h("h2", "modal-title", title))
        val inner = h("div", "modal-body")
        inner.appendChild(body)
        box.appendChild(inner)
        var closed = false
        fun close() { if (closed) return; closed = true; back.remove(); onClose() }
        if (buttons.isNotEmpty()) {
            val row = h("div", "modal-buttons")
            for ((label, primary, act) in buttons) row.appendChild(btn(label, if (primary) "btn hot" else "btn") { if (act()) close() })
            box.appendChild(row)
        }
        back.appendChild(box)
        on(back, "mousedown") { ev -> if (ev.target === back) close() }
        document.body.appendChild(back)
        return ::close
    }

    /** A list of choices; [pick] gets the index. */
    fun choose(title: String, labels: List<String>, selected: Int, pick: (Int) -> Unit) {
        val list = h("div", "choice-list")
        var close: () -> Unit = {}
        for ((i, l) in labels.withIndex()) {
            list.appendChild(btn(l, if (i == selected) "choice on" else "choice") { close(); pick(i) })
        }
        close = modal(title, list, listOf(Triple("Cancel", false) { true }))
    }

    fun confirm(title: String, msg: String, okLabel: String, ok: () -> Unit) {
        modal(title, h("p", "muted", msg), listOf(Triple("Cancel", false) { true }, Triple(okLabel, true) { ok(); true }))
    }

    fun ask(title: String, hint: String, start: String, ok: (String) -> Unit) {
        val box = h("div")
        box.appendChild(h("p", "muted", hint))
        val input = h("input", "field")
        input.value = start
        box.appendChild(input)
        modal(title, box, listOf(Triple("Cancel", false) { true }, Triple("OK", true) { ok(input.value as String); true }))
        later(30) { input.focus(); input.select() }
    }

    /** Opens the file chooser. */
    fun pickFiles(accept: String, multiple: Boolean = false, got: (List<dynamic>) -> Unit) {
        val input = h("input")
        input.type = "file"
        input.accept = accept
        input.multiple = multiple
        input.style.display = "none"
        on(input, "change") {
            val fs: dynamic = input.files
            val out = ArrayList<dynamic>()
            for (i in 0 until (fs.length as Int)) out.add(fs[i])
            input.remove()
            if (out.isNotEmpty()) got(out)
        }
        document.body.appendChild(input)
        input.click()
    }

    fun readFile(f: dynamic): Promise<ByteArray> =
        (f.arrayBuffer() as Promise<ArrayBuffer>).then { it.toBytes() }
}
