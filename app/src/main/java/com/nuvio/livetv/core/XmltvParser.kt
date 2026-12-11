package com.nuvio.livetv.core

/**
 * Streaming XMLTV reader. Feed it the decompressed file (platforms unwrap .gz first).
 * Programmes rejected by [ProgrammeFilter] are skipped without building objects.
 */
object XmltvParser {
    private const val UNKNOWN_END = Long.MIN_VALUE
    private const val DEFAULT_LAST_MS = 30L * 60_000L

    fun parse(text: String, filter: ProgrammeFilter = ProgrammeFilter.ALL): XmltvGuide =
        parse(CharSource.of(text), filter)

    fun parse(source: CharSource, filter: ProgrammeFilter = ProgrammeFilter.ALL): XmltvGuide {
        val reader = XmlPullReader(source)
        val channels = ArrayList<EpgChannel>()
        val raw = ArrayList<Programme>()
        while (true) {
            val ev = reader.nextEvent() ?: break
            if (ev !is XmlEvent.Start) continue
            when (ev.name) {
                "channel" -> readChannel(reader, ev)?.let { channels.add(it); (filter as? ChannelAwareFilter)?.onChannel(it) }
                "programme" -> readProgramme(reader, ev, filter)?.let(raw::add)
            }
        }
        return XmltvGuide(channels, normalize(raw, filter))
    }

    private fun readChannel(r: XmlPullReader, start: XmlEvent.Start): EpgChannel? {
        val id = start.attrs["id"]?.trim().orEmpty()
        val names = ArrayList<String>()
        var icon: String? = null
        var number: String? = null
        if (!start.selfClosing) forEachChild(r, "channel") { child ->
            when (child.name) {
                "display-name" -> readText(r, child).takeIf { it.isNotBlank() }?.let(names::add)
                "icon" -> { if (icon == null) icon = child.attrs["src"]?.takeIf { it.isNotBlank() }; skip(r, child) }
                "lcn" -> number = readText(r, child).takeIf { it.isNotBlank() }
                else -> skip(r, child)
            }
        }
        if (id.isEmpty()) return null
        // Many grabbers put the channel number as a purely numeric display-name.
        if (number == null) number = names.firstOrNull { n -> n.isNotEmpty() && n.all { it.isDigit() || it == '.' } }
        return EpgChannel(id, names.filterNot { it == number }.ifEmpty { names }, icon, number)
    }

    private fun readProgramme(r: XmlPullReader, start: XmlEvent.Start, filter: ProgrammeFilter): Programme? {
        val channel = start.attrs["channel"]?.trim().orEmpty()
        val startMs = XmltvTime.parse(start.attrs["start"])
        val endMs = XmltvTime.parse(start.attrs["stop"]) ?: UNKNOWN_END
        if (channel.isEmpty() || startMs == null) { skip(r, start); return null }
        val probeEnd = if (endMs == UNKNOWN_END) startMs + 1 else endMs
        if (!filter.keep(channel, startMs, probeEnd) && endMs != UNKNOWN_END) { skip(r, start); return null }
        var title: String? = null
        var sub: String? = null
        var desc: String? = null
        val cats = ArrayList<String>()
        var onscreen: String? = null
        var ns: String? = null
        var icon: String? = null
        var isNew = false
        var isLive = false
        var rating: String? = null
        if (!start.selfClosing) forEachChild(r, "programme") { c ->
            when (c.name) {
                "title" -> readText(r, c).let { if (title == null && it.isNotBlank()) title = it }
                "sub-title" -> readText(r, c).let { if (sub == null && it.isNotBlank()) sub = it }
                "desc" -> readText(r, c).let { if (desc == null && it.isNotBlank()) desc = it }
                "category" -> readText(r, c).takeIf { it.isNotBlank() && it !in cats }?.let(cats::add)
                "episode-num" -> {
                    val sys = c.attrs["system"]
                    val v = readText(r, c)
                    if (sys == "onscreen" && onscreen == null) onscreen = v
                    else if (sys == "xmltv_ns" && ns == null) ns = v
                }
                "icon" -> { if (icon == null) icon = c.attrs["src"]?.takeIf { it.isNotBlank() }; skip(r, c) }
                "new" -> { isNew = true; skip(r, c) }
                "live" -> { isLive = true; skip(r, c) }
                "rating" -> readText(r, c).takeIf { it.isNotBlank() }?.let { if (rating == null) rating = it }
                else -> skip(r, c)
            }
        }
        return Programme(
            channelId = channel, startMs = startMs, endMs = endMs,
            title = title ?: "No title", subTitle = sub, description = desc, categories = cats,
            episode = onscreen?.takeIf { it.isNotBlank() } ?: ns?.let(::xmltvNsToDisplay),
            iconUrl = icon, isNew = isNew, isLive = isLive, rating = rating,
        )
    }

    /** "1.4.0/1" (zero-based season.episode.part) -> "S2 E5". */
    fun xmltvNsToDisplay(value: String): String? {
        val parts = value.split('.')
        fun num(i: Int): Int? = parts.getOrNull(i)?.substringBefore('/')?.trim()?.toIntOrNull()?.plus(1)
        val s = num(0); val e = num(1)
        return when {
            s != null && e != null -> "S$s E$e"
            e != null -> "E$e"
            s != null -> "S$s"
            else -> null
        }
    }

    /** Fills missing stop times, drops empty slots, trims overlaps so the grid never stacks cells. */
    private fun normalize(raw: List<Programme>, filter: ProgrammeFilter): List<Programme> {
        val out = ArrayList<Programme>(raw.size)
        raw.groupBy { it.channelId }.forEach { (_, list) ->
            val sorted = list.sortedBy { it.startMs }
            for (i in sorted.indices) {
                val p = sorted[i]
                val nextStart = sorted.getOrNull(i + 1)?.startMs
                var end = if (p.endMs == UNKNOWN_END) nextStart ?: (p.startMs + DEFAULT_LAST_MS) else p.endMs
                if (nextStart != null && nextStart > p.startMs && end > nextStart) end = nextStart
                if (end <= p.startMs) continue
                if (p.endMs == UNKNOWN_END && !filter.keep(p.channelId, p.startMs, end)) continue
                out += if (end == p.endMs) p else p.copy(endMs = end)
            }
        }
        return out
    }

    private inline fun forEachChild(r: XmlPullReader, parent: String, block: (XmlEvent.Start) -> Unit) {
        while (true) {
            when (val ev = r.nextEvent() ?: return) {
                is XmlEvent.Start -> block(ev)
                is XmlEvent.End -> if (ev.name == parent) return
                is XmlEvent.Text -> Unit
            }
        }
    }

    /** Text of an element and its descendants; consumes through its end tag. */
    private fun readText(r: XmlPullReader, start: XmlEvent.Start): String {
        if (start.selfClosing) { r.nextEvent(); return "" }
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (val ev = r.nextEvent() ?: break) {
                is XmlEvent.Start -> depth++
                is XmlEvent.End -> depth--
                is XmlEvent.Text -> sb.append(ev.text)
            }
        }
        return sb.toString().trim()
    }

    private fun skip(r: XmlPullReader, start: XmlEvent.Start) {
        var depth = 1
        while (depth > 0) {
            when (r.nextEvent() ?: return) {
                is XmlEvent.Start -> depth++
                is XmlEvent.End -> depth--
                is XmlEvent.Text -> Unit
            }
        }
    }
}
