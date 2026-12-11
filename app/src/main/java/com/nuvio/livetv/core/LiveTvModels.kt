package com.nuvio.livetv.core

// Pure Kotlin on purpose: no java.* imports, so these files compile in KMP commonMain
// (NuvioMobile / NuvioDesktop) and in the Android-only NuvioTV app unchanged.

/** One playable channel from a playlist (M3U) or a media server / tuner. */
data class LiveChannel(
    /** Stable key used for favorites and recents. */
    val id: String,
    val name: String,
    val streamUrl: String,
    val logoUrl: String? = null,
    val group: String? = null,
    /** Channel number as the source gives it, e.g. "5", "5.1", "102". */
    val number: String? = null,
    /** Guide id (M3U tvg-id) used to find listings in the XMLTV file. */
    val epgId: String? = null,
    /** HTTP headers the stream needs (User-Agent, Referer). */
    val headers: Map<String, String> = emptyMap(),
    val catchupDays: Int = 0,
)

/** A channel entry from an XMLTV file. */
data class EpgChannel(
    val id: String,
    val displayNames: List<String>,
    val iconUrl: String? = null,
    val number: String? = null,
)

/** One programme (show) on one channel. Times are epoch milliseconds, UTC. */
data class Programme(
    val channelId: String,
    val startMs: Long,
    val endMs: Long,
    val title: String,
    val subTitle: String? = null,
    val description: String? = null,
    val categories: List<String> = emptyList(),
    /** Display form, e.g. "S2 E5". */
    val episode: String? = null,
    val iconUrl: String? = null,
    val isNew: Boolean = false,
    val isLive: Boolean = false,
    val rating: String? = null,
) {
    val durationMs: Long get() = endMs - startMs
    fun isAiringAt(timeMs: Long): Boolean = timeMs >= startMs && timeMs < endMs

    /** 0.0..1.0 share of the programme that has aired at [nowMs]. */
    fun progressAt(nowMs: Long): Float = when {
        durationMs <= 0L || nowMs <= startMs -> 0f
        nowMs >= endMs -> 1f
        else -> (nowMs - startMs).toFloat() / durationMs.toFloat()
    }
}

data class Playlist(
    val channels: List<LiveChannel>,
    /** Guide URLs announced in the playlist header (url-tvg / x-tvg-url). */
    val epgUrls: List<String> = emptyList(),
)

data class XmltvGuide(
    val channels: List<EpgChannel>,
    val programmes: List<Programme>,
)

/** Decides which programmes to keep while parsing, to bound memory on TV boxes. */
fun interface ProgrammeFilter {
    fun keep(channelId: String, startMs: Long, endMs: Long): Boolean

    companion object {
        val ALL = ProgrammeFilter { _, _, _ -> true }

        /** Keep programmes that overlap [fromMs, toMs) and, if given, belong to [channelIds]. */
        fun window(fromMs: Long, toMs: Long, channelIds: Set<String>? = null) =
            ProgrammeFilter { id, start, end ->
                end > fromMs && start < toMs && (channelIds == null || id in channelIds)
            }
    }
}
