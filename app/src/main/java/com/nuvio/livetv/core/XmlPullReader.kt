package com.nuvio.livetv.core

/** Minimal char stream so platforms can feed a Reader, okio Source or String. Returns -1 at end. */
fun interface CharSource {
    fun read(buffer: CharArray, offset: Int, length: Int): Int

    companion object {
        fun of(text: String): CharSource {
            var pos = 0
            return CharSource { buf, off, len ->
                if (pos >= text.length) -1 else {
                    val n = minOf(len, text.length - pos)
                    for (k in 0 until n) buf[off + k] = text[pos + k]
                    pos += n
                    n
                }
            }
        }
    }
}

internal sealed interface XmlEvent {
    data class Start(val name: String, val attrs: Map<String, String>, val selfClosing: Boolean) : XmlEvent
    data class End(val name: String) : XmlEvent
    data class Text(val text: String) : XmlEvent
}

/**
 * Small streaming XML reader: enough for XMLTV. Handles attributes, entities, CDATA,
 * comments, processing instructions and DOCTYPE. A self-closing tag is reported as
 * Start(selfClosing = true) followed by End. Not a validating parser.
 */
internal class XmlPullReader(private val source: CharSource, bufferSize: Int = 64 * 1024) {
    private val buf = CharArray(bufferSize)
    private var pos = 0
    private var lim = 0
    private var eof = false
    private var pendingEnd: String? = null

    private fun fill(): Boolean {
        if (pos < lim) return true
        if (eof) return false
        val n = source.read(buf, 0, buf.size)
        if (n <= 0) { eof = true; lim = 0; pos = 0; return false }
        pos = 0; lim = n
        return true
    }

    private fun peek(): Int = if (fill()) buf[pos].code else -1
    private fun next(): Int = if (fill()) buf[pos++].code else -1

    fun nextEvent(): XmlEvent? {
        pendingEnd?.let { pendingEnd = null; return XmlEvent.End(it) }
        while (true) {
            val c = peek()
            if (c == -1) return null
            if (c != '<'.code) return XmlEvent.Text(readText())
            next() // '<'
            when (peek()) {
                '/'.code -> { next(); val name = readName(); skipUntil('>'); return XmlEvent.End(name) }
                '?'.code -> skipUntilSeq("?>")
                '!'.code -> {
                    next()
                    when (peek()) {
                        '-'.code -> { next(); next(); skipUntilSeq("-->") }
                        '['.code -> { repeat(7) { next() }; return XmlEvent.Text(readUntilSeq("]]>")) }
                        else -> skipDoctype()
                    }
                }
                else -> return readStartTag()
            }
        }
    }

    private fun readText(): String {
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c == -1 || c == '<'.code) break
            sb.append(next().toChar())
        }
        return decodeEntities(sb)
    }

    private fun isNameChar(c: Int) = c != -1 && !c.toChar().isWhitespace() && c != '>'.code && c != '/'.code && c != '='.code

    private fun readName(): String {
        val sb = StringBuilder()
        while (isNameChar(peek())) sb.append(next().toChar())
        return sb.toString()
    }

    private fun skipWs() { while (peek() != -1 && peek().toChar().isWhitespace()) next() }

    private fun readStartTag(): XmlEvent {
        val name = readName()
        val attrs = LinkedHashMap<String, String>()
        while (true) {
            skipWs()
            when (val c = peek()) {
                -1 -> return XmlEvent.Start(name, attrs, false)
                '>'.code -> { next(); return XmlEvent.Start(name, attrs, false) }
                '/'.code -> { next(); skipUntil('>'); pendingEnd = name; return XmlEvent.Start(name, attrs, true) }
                else -> {
                    if (!isNameChar(c)) { next(); continue }
                    val key = readName()
                    skipWs()
                    if (peek() != '='.code) { attrs[key] = ""; continue }
                    next(); skipWs()
                    val q = peek()
                    val value = StringBuilder()
                    if (q == '"'.code || q == '\''.code) {
                        next()
                        while (true) { val v = next(); if (v == -1 || v == q) break; value.append(v.toChar()) }
                    } else {
                        while (isNameChar(peek())) value.append(next().toChar())
                    }
                    attrs[key] = decodeEntities(value)
                }
            }
        }
    }

    private fun skipUntil(ch: Char) { while (true) { val c = next(); if (c == -1 || c == ch.code) return } }

    private fun skipUntilSeq(seq: String) { readUntilSeq(seq, keep = false) }

    private fun readUntilSeq(seq: String, keep: Boolean = true): String {
        val sb = StringBuilder()
        while (true) {
            val c = next()
            if (c == -1) break
            sb.append(c.toChar())
            if (sb.length >= seq.length && sb.endsWith(seq)) { sb.setLength(sb.length - seq.length); break }
            // When skipping, only the tail is needed to spot the terminator.
            if (!keep && sb.length > 4 * seq.length) sb.deleteRange(0, sb.length - seq.length)
        }
        return if (keep) sb.toString() else ""
    }

    private fun skipDoctype() {
        var depth = 0
        while (true) {
            when (next()) {
                -1 -> return
                '['.code -> depth++
                ']'.code -> depth--
                '>'.code -> if (depth <= 0) return
            }
        }
    }

    companion object {
        private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

        fun decodeEntities(input: CharSequence): String {
            if (input.indexOf('&') < 0) return input.toString()
            val out = StringBuilder(input.length)
            var i = 0
            while (i < input.length) {
                val c = input[i]
                if (c == '&') {
                    val semi = input.indexOf(';', i + 1)
                    if (semi in (i + 2)..(i + 12)) {
                        val ent = input.substring(i + 1, semi)
                        val decoded = when {
                            ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.let(::codePointToString)
                            ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.let(::codePointToString)
                            else -> NAMED[ent]
                        }
                        if (decoded != null) { out.append(decoded); i = semi + 1; continue }
                    }
                }
                out.append(c); i++
            }
            return out.toString()
        }

        private fun CharSequence.indexOf(ch: Char, from: Int = 0): Int {
            for (k in from until length) if (this[k] == ch) return k
            return -1
        }

        private fun codePointToString(cp: Int): String? {
            if (cp < 0 || cp > 0x10FFFF || cp in 0xD800..0xDFFF) return null
            return if (cp < 0x10000) cp.toChar().toString() else {
                val v = cp - 0x10000
                charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
            }
        }
    }
}
