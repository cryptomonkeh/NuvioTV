package com.nuvio.livetv.core

/** Links playlist channels to XMLTV channel ids: tvg-id first, then name, then unique number. */
object ChannelMatcher {
    private val QUALITY = setOf("hd", "fhd", "uhd", "sd", "4k", "hevc", "h265", "1080p", "720p", "backup", "east", "west")

    /** Lower-case, accents and punctuation dropped, quality tags and "US:" style prefixes removed. */
    fun normalizeName(name: String): String {
        var s = name.lowercase().trim()
        // "US: CNN", "UK | BBC One", "[US] ESPN"
        s = s.replace(Regex("^\\[?[a-z]{2,3}\\]?\\s*[:|\\-]\\s*"), "")
        s = s.replace(Regex("^\\[[a-z]{2,3}]\\s*"), "")
        val words = s.split(Regex("[^\\p{L}\\p{N}+]+")).filter { it.isNotEmpty() && it !in QUALITY }
        return words.joinToString("")
    }

    /** Returns playlist channel id -> XMLTV channel id. */
    fun match(channels: List<LiveChannel>, epg: List<EpgChannel>): Map<String, String> {
        val byId = epg.associateBy { it.id }
        val byIdLower = epg.groupBy { it.id.lowercase() }
        val byName = HashMap<String, MutableSet<String>>()
        epg.forEach { e -> (e.displayNames + e.id).forEach { n -> byName.getOrPut(normalizeName(n)) { LinkedHashSet() }.add(e.id) } }
        val byNumber = epg.filter { it.number != null }.groupBy { it.number!! }
        val out = LinkedHashMap<String, String>()
        for (c in channels) {
            val tvg = c.epgId
            val hit = when {
                tvg != null && tvg in byId -> tvg
                tvg != null && byIdLower[tvg.lowercase()]?.size == 1 -> byIdLower[tvg.lowercase()]!!.first().id
                else -> {
                    val key = normalizeName(c.name)
                    byName[key]?.singleOrNull()
                        ?: c.number?.let { n -> byNumber[n]?.singleOrNull()?.id }
                }
            }
            if (hit != null) out[c.id] = hit
        }
        return out
    }
}
