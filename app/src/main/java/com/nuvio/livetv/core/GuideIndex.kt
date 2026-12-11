package com.nuvio.livetv.core

/** Programmes per XMLTV channel, sorted, with binary-search lookups. */
class GuideIndex(programmes: List<Programme>) {
    private val byChannel: Map<String, List<Programme>> =
        programmes.groupBy { it.channelId }.mapValues { (_, v) -> v.sortedBy { it.startMs } }

    val channelIds: Set<String> get() = byChannel.keys

    fun all(epgId: String): List<Programme> = byChannel[epgId].orEmpty()

    /** First index whose programme ends after [timeMs]. */
    private fun firstEndingAfter(list: List<Programme>, timeMs: Long): Int {
        var lo = 0; var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (list[mid].endMs <= timeMs) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun at(epgId: String, timeMs: Long): Programme? {
        val list = byChannel[epgId] ?: return null
        return list.getOrNull(firstEndingAfter(list, timeMs))?.takeIf { it.isAiringAt(timeMs) }
    }

    /** What's on now and what's next. Either can be null. */
    fun nowNext(epgId: String, nowMs: Long): Pair<Programme?, Programme?> {
        val list = byChannel[epgId] ?: return null to null
        val i = firstEndingAfter(list, nowMs)
        val cur = list.getOrNull(i)
        return if (cur != null && cur.isAiringAt(nowMs)) cur to list.getOrNull(i + 1) else null to cur
    }

    /** Programmes overlapping [fromMs, toMs). */
    fun between(epgId: String, fromMs: Long, toMs: Long): List<Programme> {
        val list = byChannel[epgId] ?: return emptyList()
        val out = ArrayList<Programme>()
        var i = firstEndingAfter(list, fromMs)
        while (i < list.size && list[i].startMs < toMs) { out += list[i]; i++ }
        return out
    }

    /** Last time any listing covers, to tell the user how far ahead the guide reaches. */
    fun latestEndMs(): Long? = byChannel.values.mapNotNull { it.lastOrNull()?.endMs }.maxOrNull()
}
