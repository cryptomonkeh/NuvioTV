package com.nuvio.livetv.core

/**
 * Reads extended M3U playlists (#EXTM3U / #EXTINF with tvg-* attributes, #EXTGRP,
 * #EXTVLCOPT headers and Kodi-style "url|User-Agent=..&Referer=.." headers).
 */
object M3uParser {
    fun parse(text: String): Playlist {
        val channels = ArrayList<LiveChannel>()
        val epgUrls = LinkedHashSet<String>()
        val usedIds = HashMap<String, Int>()
        var info: Map<String, String> = emptyMap()
        var title: String? = null
        var group: String? = null
        val headers = LinkedHashMap<String, String>()
        var pending = false

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim().removePrefix("﻿")
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U", ignoreCase = true) -> {
                    val attrs = parseAttributes(line.substringAfter("#EXTM3U").substringAfter("#extm3u"))
                    listOf("url-tvg", "x-tvg-url", "tvg-url").forEach { k ->
                        attrs[k]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach(epgUrls::add)
                    }
                }
                line.startsWith("#EXTINF", ignoreCase = true) -> {
                    val body = line.substringAfter(':', "")
                    val comma = findTitleComma(body)
                    info = parseAttributes(if (comma >= 0) body.substring(0, comma) else body)
                    title = if (comma >= 0) body.substring(comma + 1).trim() else null
                    group = null
                    headers.clear()
                    pending = true
                }
                line.startsWith("#EXTGRP:", ignoreCase = true) -> group = line.substring(8).trim().ifEmpty { null }
                line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                    val opt = line.substring(11)
                    val key = opt.substringBefore('=').trim().lowercase()
                    val value = opt.substringAfter('=', "").trim()
                    when (key) {
                        "http-user-agent" -> headers["User-Agent"] = value
                        "http-referrer", "http-referer" -> headers["Referer"] = value
                        "http-origin" -> headers["Origin"] = value
                    }
                }
                line.startsWith("#") -> Unit
                else -> {
                    if (!pending && title == null) {
                        // Bare URL without #EXTINF: still a channel.
                        info = emptyMap(); title = null
                    }
                    val (url, pipeHeaders) = splitPipeHeaders(line)
                    val name = (title?.takeIf { it.isNotBlank() } ?: info["tvg-name"] ?: url.substringAfterLast('/'))
                    val epgId = info["tvg-id"]?.trim()?.takeIf { it.isNotEmpty() }
                    val baseId = epgId ?: "name:" + ChannelMatcher.normalizeName(name)
                    val n = (usedIds[baseId] ?: 0) + 1
                    usedIds[baseId] = n
                    channels += LiveChannel(
                        id = if (n == 1) baseId else "$baseId#$n",
                        name = name,
                        streamUrl = url,
                        logoUrl = info["tvg-logo"]?.takeIf { it.isNotBlank() },
                        group = info["group-title"]?.takeIf { it.isNotBlank() } ?: group,
                        number = (info["tvg-chno"] ?: info["channel-number"] ?: info["tvg-num"])?.trim()?.takeIf { it.isNotEmpty() },
                        epgId = epgId,
                        headers = LinkedHashMap(headers).apply { putAll(pipeHeaders) },
                        catchupDays = info["catchup-days"]?.trim()?.toIntOrNull() ?: 0,
                    )
                    info = emptyMap(); title = null; group = null; headers.clear(); pending = false
                }
            }
        }
        return Playlist(channels, epgUrls.toList())
    }

    /** The title starts after the first comma that is not inside quotes. */
    private fun findTitleComma(s: String): Int {
        var quote: Char? = null
        for (i in s.indices) {
            val c = s[i]
            if (quote != null) { if (c == quote) quote = null }
            else if (c == '"' || c == '\'') quote = c
            else if (c == ',') return i
        }
        return -1
    }

    internal fun parseAttributes(s: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var i = 0
        while (i < s.length) {
            while (i < s.length && (s[i].isWhitespace() || s[i] == ',')) i++
            val keyStart = i
            while (i < s.length && s[i] != '=' && !s[i].isWhitespace()) i++
            val key = s.substring(keyStart, i).lowercase()
            if (i >= s.length || s[i] != '=') { if (i == keyStart) i++; continue }
            i++ // '='
            val value: String
            if (i < s.length && (s[i] == '"' || s[i] == '\'')) {
                val q = s[i]; val end = s.indexOf(q, i + 1).let { if (it < 0) s.length else it }
                value = s.substring(i + 1, end); i = end + 1
            } else {
                val vs = i
                while (i < s.length && !s[i].isWhitespace()) i++
                value = s.substring(vs, i)
            }
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun splitPipeHeaders(line: String): Pair<String, Map<String, String>> {
        val bar = line.indexOf('|')
        if (bar < 0) return line to emptyMap()
        val map = LinkedHashMap<String, String>()
        line.substring(bar + 1).split('&').forEach { kv ->
            val k = kv.substringBefore('=').trim(); val v = kv.substringAfter('=', "").trim()
            if (k.isNotEmpty() && v.isNotEmpty()) map[canonicalHeader(k)] = v
        }
        return line.substring(0, bar).trim() to map
    }

    private fun canonicalHeader(k: String): String = when (k.lowercase()) {
        "user-agent" -> "User-Agent"; "referer", "referrer" -> "Referer"; "origin" -> "Origin"; else -> k
    }
}
