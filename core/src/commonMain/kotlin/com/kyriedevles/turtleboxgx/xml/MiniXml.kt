package com.kyriedevles.turtleboxgx.xml

/**
 * A small XML reader and writer in plain Kotlin, so the layout and template code runs on Android and in the browser.
 * It covers what layouts use: elements, attributes, text, comments, CDATA, the five named entities and numeric
 * character references. The prolog (`<?xml ?>`), processing instructions and a DOCTYPE are skipped.
 */
class XmlError(message: String, val line: Int, val column: Int) : Exception(message)

/** One token of the document. */
internal sealed class Tok {
    class Start(val name: String, val attrs: List<Pair<String, String>>, val empty: Boolean, val line: Int, val col: Int) : Tok()
    class End(val name: String, val line: Int, val col: Int) : Tok()
    class Text(val text: String) : Tok()
    class Comment(val text: String) : Tok()
}

internal class Lexer(private val s: String) {
    private var i = 0
    private var line = 1
    private var lineStart = 0

    private fun err(msg: String): Nothing = throw XmlError(msg, line, i - lineStart + 1)

    private fun advance(to: Int) {
        while (i < to) {
            if (s[i] == '\n') { line++; lineStart = i + 1 }
            i++
        }
    }

    fun tokens(): List<Tok> {
        val out = ArrayList<Tok>()
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) { out.add(Tok.Text(text.toString())); text.clear() }
        }
        while (i < s.length) {
            val c = s[i]
            if (c != '<') {
                if (c == '&') text.append(entity()) else { text.append(c); advance(i + 1) }
                continue
            }
            when {
                s.startsWith("<!--", i) -> {
                    flush()
                    val e = s.indexOf("-->", i + 4).takeIf { it >= 0 } ?: err("Unclosed comment")
                    out.add(Tok.Comment(s.substring(i + 4, e)))
                    advance(e + 3)
                }
                s.startsWith("<![CDATA[", i) -> {
                    val e = s.indexOf("]]>", i + 9).takeIf { it >= 0 } ?: err("Unclosed CDATA")
                    text.append(s, i + 9, e)
                    advance(e + 3)
                }
                s.startsWith("<?", i) -> {
                    flush()
                    val e = s.indexOf("?>", i + 2).takeIf { it >= 0 } ?: err("Unclosed processing instruction")
                    advance(e + 2)
                }
                s.startsWith("<!", i) -> {
                    flush()
                    // DOCTYPE: skip to the matching '>' (an internal subset in [ ] is skipped as a whole).
                    var j = i + 2
                    var bracket = 0
                    while (j < s.length) {
                        val ch = s[j]
                        if (ch == '[') bracket++ else if (ch == ']') bracket-- else if (ch == '>' && bracket <= 0) break
                        j++
                    }
                    if (j >= s.length) err("Unclosed declaration")
                    advance(j + 1)
                }
                s.startsWith("</", i) -> {
                    flush()
                    val l = line
                    val col = i - lineStart + 1
                    advance(i + 2)
                    val name = name()
                    skipSpace()
                    if (i >= s.length || s[i] != '>') err("Expected '>' after </$name")
                    advance(i + 1)
                    out.add(Tok.End(name, l, col))
                }
                else -> {
                    flush()
                    val l = line
                    val col = i - lineStart + 1
                    advance(i + 1)
                    val name = name()
                    val attrs = ArrayList<Pair<String, String>>()
                    while (true) {
                        skipSpace()
                        if (i >= s.length) err("Unclosed tag <$name")
                        if (s[i] == '/') {
                            if (i + 1 >= s.length || s[i + 1] != '>') err("Expected '/>' in <$name")
                            advance(i + 2)
                            out.add(Tok.Start(name, attrs, true, l, col))
                            break
                        }
                        if (s[i] == '>') {
                            advance(i + 1)
                            out.add(Tok.Start(name, attrs, false, l, col))
                            break
                        }
                        val an = name()
                        skipSpace()
                        if (i >= s.length || s[i] != '=') err("Attribute '$an' in <$name> has no value")
                        advance(i + 1)
                        skipSpace()
                        if (i >= s.length || (s[i] != '"' && s[i] != '\'')) err("Attribute '$an' in <$name> must be quoted")
                        val q = s[i]
                        advance(i + 1)
                        val v = StringBuilder()
                        while (true) {
                            if (i >= s.length) err("Unclosed attribute '$an' in <$name>")
                            val ch = s[i]
                            if (ch == q) { advance(i + 1); break }
                            if (ch == '<') err("'<' inside attribute '$an' in <$name>")
                            if (ch == '&') v.append(entity()) else { v.append(ch); advance(i + 1) }
                        }
                        if (attrs.any { it.first == an }) err("Attribute '$an' repeated in <$name>")
                        attrs.add(an to v.toString())
                    }
                }
            }
        }
        flush()
        return out
    }

    private fun skipSpace() {
        while (i < s.length && s[i].isWhitespace()) advance(i + 1)
    }

    private fun name(): String {
        val st = i
        while (i < s.length) {
            val ch = s[i]
            if (ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' || ch == ':' || ch.code > 127) i++ else break
        }
        if (i == st) err("Expected a name")
        return s.substring(st, i)
    }

    private fun entity(): String {
        val e = s.indexOf(';', i)
        if (e < 0 || e - i > 12) err("Unescaped '&' (write &amp;)")
        val body = s.substring(i + 1, e)
        val r = when {
            body == "lt" -> "<"
            body == "gt" -> ">"
            body == "amp" -> "&"
            body == "quot" -> "\""
            body == "apos" -> "'"
            body.startsWith("#x") || body.startsWith("#X") -> body.substring(2).toIntOrNull(16)?.let { codePoint(it) }
            body.startsWith("#") -> body.substring(1).toIntOrNull()?.let { codePoint(it) }
            else -> null
        } ?: err("Unknown entity &$body;")
        advance(e + 1)
        return r
    }

    private fun codePoint(cp: Int): String = if (cp < 0x10000) cp.toChar().toString() else {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
}

/** A pull parser with the parts of the XmlPullParser API the layout reader uses. */
class XPull(xml: String) {
    companion object {
        const val END_DOCUMENT = 1
        const val START_TAG = 2
        const val END_TAG = 3
        const val TEXT = 4
    }

    // Comments are dropped: the pull API does not report them (the layout reader finds labels separately).
    private val toks: List<Tok> = Lexer(xml.trimStart('﻿')).tokens().filter { it !is Tok.Comment }
    private var pos = -1
    var eventType = 0; private set
    var depth = 0; private set
    private var cur: Tok? = null
    private var pendingEnd: Tok.Start? = null
    var lineNumber = 1; private set
    var columnNumber = 1; private set

    init {
        check()
        eventType = 0
        next()
    }

    /** Well-formedness: tags must nest and there must be one root. */
    private fun check() {
        val st = ArrayList<String>()
        var roots = 0
        for (t in toks) when (t) {
            is Tok.Start -> {
                if (st.isEmpty()) roots++
                if (roots > 1) throw XmlError("More than one root element", t.line, t.col)
                if (!t.empty) st.add(t.name)
            }
            is Tok.End -> {
                if (st.isEmpty() || st.last() != t.name) throw XmlError("Closing </${t.name}> does not match <${st.lastOrNull() ?: ""}>", t.line, t.col)
                st.removeAt(st.size - 1)
            }
            is Tok.Text -> if (st.isEmpty() && t.text.isNotBlank()) throw XmlError("Text outside the root element", 1, 1)
            else -> {}
        }
        if (st.isNotEmpty()) throw XmlError("<${st.last()}> is never closed", 1, 1)
        if (roots == 0) throw XmlError("No root element", 1, 1)
    }

    /** The current tag's name ("" when not on a tag). */
    val name: String
        get() = when (val c = cur) {
            is Tok.Start -> c.name
            is Tok.End -> c.name
            else -> ""
        }

    val isEmptyElementTag: Boolean get() = (cur as? Tok.Start)?.empty == true

    val attributeCount: Int get() = (cur as? Tok.Start)?.attrs?.size ?: -1
    fun getAttributeName(i: Int): String = (cur as Tok.Start).attrs[i].first
    fun getAttributeValue(i: Int): String = (cur as Tok.Start).attrs[i].second
    fun getAttributeValue(@Suppress("UNUSED_PARAMETER") ns: String?, n: String): String? =
        (cur as? Tok.Start)?.attrs?.firstOrNull { it.first == n }?.second

    val text: String? get() = (cur as? Tok.Text)?.text

    fun next(): Int {
        // An empty element tag reports START_TAG then END_TAG, as XmlPullParser does.
        pendingEnd?.let { s ->
            pendingEnd = null
            cur = Tok.End(s.name, s.line, s.col)
            eventType = END_TAG
            return eventType
        }
        if (eventType == END_TAG) depth--
        pos++
        if (pos >= toks.size) {
            cur = null
            eventType = END_DOCUMENT
            return eventType
        }
        val t = toks[pos]
        cur = t
        when (t) {
            is Tok.Start -> {
                depth++
                lineNumber = t.line; columnNumber = t.col
                if (t.empty) pendingEnd = t
                eventType = START_TAG
            }
            is Tok.End -> {
                lineNumber = t.line; columnNumber = t.col
                eventType = END_TAG
            }
            is Tok.Text -> eventType = TEXT
            else -> eventType = TEXT
        }
        return eventType
    }

    /** On a START_TAG: the element's text, leaving the parser on its END_TAG. Text must not contain elements. */
    fun nextText(): String {
        if (eventType != START_TAG) throw XmlError("nextText() needs a start tag", lineNumber, columnNumber)
        val sb = StringBuilder()
        var e = next()
        while (e == TEXT) {
            sb.append(text ?: "")
            e = next()
        }
        if (e != END_TAG) throw XmlError("<$name> found where only text was expected", lineNumber, columnNumber)
        return sb.toString()
    }
}

/** A minimal DOM for template merging. */
sealed class XNode {
    var parent: XElement? = null
}

class XText(var text: String) : XNode()
class XComment(var text: String) : XNode()

class XElement(var tagName: String) : XNode() {
    val attrs = LinkedHashMap<String, String>()
    val children = ArrayList<XNode>()

    fun getAttribute(n: String): String = attrs[n] ?: ""
    fun hasAttribute(n: String): Boolean = n in attrs
    fun setAttribute(n: String, v: String) { attrs[n] = v }
    fun removeAttribute(n: String) { attrs.remove(n) }

    /** Child elements only. */
    fun kids(): List<XElement> = children.filterIsInstance<XElement>()

    fun appendChild(n: XNode): XNode {
        n.parent?.removeChild(n)
        n.parent = this
        children.add(n)
        return n
    }

    fun insertBefore(n: XNode, ref: XNode?): XNode {
        if (ref == null) return appendChild(n)
        n.parent?.removeChild(n)
        val at = children.indexOf(ref)
        n.parent = this
        if (at < 0) children.add(n) else children.add(at, n)
        return n
    }

    fun removeChild(n: XNode) {
        if (children.remove(n)) n.parent = null
    }

    fun replaceChild(newNode: XNode, old: XNode) {
        val at = children.indexOf(old)
        if (at < 0) return
        newNode.parent?.removeChild(newNode)
        children[children.indexOf(old)] = newNode
        newNode.parent = this
        old.parent = null
    }

    /** The node after [n] among this element's children, or null. */
    fun nextSiblingOf(n: XNode): XNode? {
        val at = children.indexOf(n)
        return if (at < 0 || at + 1 >= children.size) null else children[at + 1]
    }

    /** A deep copy, not attached anywhere. */
    fun copy(): XElement {
        val e = XElement(tagName)
        e.attrs.putAll(attrs)
        for (c in children) e.appendChild(
            when (c) {
                is XElement -> c.copy()
                is XText -> XText(c.text)
                is XComment -> XComment(c.text)
            },
        )
        return e
    }

    fun textContent(): String = buildString {
        for (c in children) when (c) {
            is XText -> append(c.text)
            is XElement -> append(c.textContent())
            else -> {}
        }
    }
}

object MiniXml {
    /** Parses a whole document; returns its root element. Throws [XmlError]. */
    fun parse(xml: String): XElement {
        XPull(xml) // well-formedness check with line numbers
        val toks = Lexer(xml.trimStart('﻿')).tokens()
        var root: XElement? = null
        val stack = ArrayList<XElement>()
        for (t in toks) when (t) {
            is Tok.Start -> {
                val e = XElement(t.name)
                for ((k, v) in t.attrs) e.attrs[k] = v
                if (stack.isEmpty()) root = e else stack.last().appendChild(e)
                if (!t.empty) stack.add(e)
            }
            is Tok.End -> stack.removeAt(stack.size - 1)
            is Tok.Text -> stack.lastOrNull()?.appendChild(XText(t.text))
            is Tok.Comment -> stack.lastOrNull()?.appendChild(XComment(t.text))
        }
        return root ?: throw XmlError("No root element", 1, 1)
    }

    fun escapeText(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            else -> append(c)
        }
    }

    fun escapeAttr(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\n' -> append("&#10;")
            '\r' -> append("&#13;")
            '\t' -> append("&#9;")
            else -> append(c)
        }
    }

    /** Writes [root] back as a document (with an XML declaration, no added whitespace). */
    fun serialize(root: XElement): String {
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        write(root, sb)
        return sb.toString()
    }

    private fun write(n: XNode, sb: StringBuilder) {
        when (n) {
            is XText -> sb.append(escapeText(n.text))
            is XComment -> sb.append("<!--").append(n.text).append("-->")
            is XElement -> {
                sb.append('<').append(n.tagName)
                for ((k, v) in n.attrs) sb.append(' ').append(k).append("=\"").append(escapeAttr(v)).append('"')
                if (n.children.isEmpty()) {
                    sb.append("/>")
                } else {
                    sb.append('>')
                    for (c in n.children) write(c, sb)
                    sb.append("</").append(n.tagName).append('>')
                }
            }
        }
    }
}
