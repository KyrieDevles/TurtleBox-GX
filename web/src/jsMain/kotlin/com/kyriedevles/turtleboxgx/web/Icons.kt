package com.kyriedevles.turtleboxgx.web

/** The Android app's line icons (its HotIcon paths, 24 × 24), as SVG, stroked in pink. */
object Icons {
    private val shapes = mapOf(
        "save" to """<path d="M5 3H16L19 6V21H5Z M8 3V9H15V3"/><rect x="8" y="13" width="8" height="8"/>""",
        "eye" to """<path d="M2 12Q12 -2 22 12Q12 26 2 12Z"/><circle cx="12" cy="12" r="3"/>""",
        "image" to """<rect x="3" y="4" width="18" height="16" rx="2"/><circle cx="9" cy="10" r="1.5"/><path d="M21 16L16 11L7 20"/>""",
        "clear" to """<path d="M5 7H19 M9 7V4H15V7 M7 7L8 21H16L17 7 M10 11V17 M14 11V17"/>""",
        "card" to """<rect x="5" y="3" width="14" height="18" rx="2"/><path d="M9 8H15 M9 12H15"/>""",
        "layouts" to """<path d="M4 7H20 M4 12H20 M4 17H14"/>""",
        "text" to """<path d="M4 6H20 M4 11H20 M4 16H14"/>""",
        "name" to """<path d="M5 19L12 5L19 19 M8 14H16"/>""",
        "stats" to """<path d="M12 3L20 6V12C20 17 16 20 12 21C8 20 4 17 4 12V6Z"/>""",
        "frame" to """<rect x="4" y="4" width="16" height="16" rx="2"/><rect x="8" y="8" width="8" height="8" rx="1"/>""",
        "layers" to """<path d="M12 3L21 8L12 13L3 8Z M3 12L12 17L21 12 M3 16L12 21L21 16"/>""",
        "star" to """<path d="M12 3L14.6 8.6L20.6 9.3L16.1 13.4L17.3 19.4L12 16.4L6.7 19.4L7.9 13.4L3.4 9.3L9.4 8.6Z"/>""",
        "link" to """<path d="M7 17L17 7 M9 7H17V15"/>""",
        "plus" to """<path d="M12 5V19 M5 12H19"/>""",
        "zoom" to """<circle cx="10" cy="10" r="6.5"/><path d="M14.8 14.8L20.5 20.5"/>""",
        "tag" to """<rect x="3" y="8" width="18" height="8" rx="2"/>""",
        "up" to """<path d="M6 15L12 9L18 15"/>""",
        "down" to """<path d="M6 9L12 15L18 9"/>""",
        "right" to """<path d="M9 6L15 12L9 18"/>""",
        "sets" to """<rect x="3" y="3" width="8" height="8" rx="1"/><rect x="13" y="3" width="8" height="8" rx="1"/><rect x="3" y="13" width="8" height="8" rx="1"/><rect x="13" y="13" width="8" height="8" rx="1"/>""",
        "folder" to """<path d="M3 6H9L11 8H21V19H3Z"/>""",
        "download" to """<path d="M12 4V15 M7 10L12 15L17 10 M5 20H19"/>""",
    )

    fun has(kind: String) = shapes.containsKey(kind)

    /** An SVG element for icon [kind] (a circle for unknown names). */
    fun el(kind: String, cls: String = "icon"): dynamic {
        val holder = document.createElement("span")
        holder.className = cls
        val body = shapes[kind] ?: """<circle cx="12" cy="12" r="6"/>"""
        holder.innerHTML = """<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">$body</svg>"""
        return holder
    }
}
