package com.nuvio.tv.data.livetv

import com.nuvio.livetv.core.EpgChannel
import com.nuvio.livetv.core.LiveChannel
import com.nuvio.livetv.core.LiveGuide
import com.nuvio.livetv.core.LiveOnly
import com.nuvio.livetv.core.M3uParser
import com.nuvio.livetv.core.PlaylistGuideFilter
import com.nuvio.livetv.core.Programme
import com.nuvio.livetv.core.XmltvGuide
import com.nuvio.livetv.core.XmltvParser

/** What the guide screen shows: the playable channels and their matched listings. */
data class LiveTvSnapshot(
    val channels: List<LiveChannel>,
    val guide: LiveGuide,
    val playlistFetchedAtMs: Long,
    val guideFetchedAtMs: Long?,
    val usingPlaylistGuide: Boolean,
    val playlistError: String? = null,
    val guideError: String? = null,
    val hiddenVodCount: Int = 0,
)

/** Turns a playlist link and an optional guide link into a [LiveTvSnapshot]. Blocking: call off the main thread. */
class LiveTvPipeline(
    private val loader: LiveTvSourceLoader,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Returns null in [LiveTvSourceLoader.Mode.CACHE_ONLY] when the playlist was never downloaded. */
    fun load(
        playlistUrl: String,
        guideUrlOverride: String?,
        mode: LiveTvSourceLoader.Mode,
        hideVod: Boolean = true,
    ): LiveTvSnapshot? {
        val pl = loader.fetch(playlistUrl, PLAYLIST_MAX_AGE_MS, mode) ?: return null
        val parsed = M3uParser.parse(LiveTvSourceLoader.readString(pl.file))
        val playlist = if (hideVod) LiveOnly.filter(parsed) else parsed
        if (parsed.channels.isEmpty()) throw LiveTvSourceLoader.LoadException("That link has no channels in it")

        val guideUrls = guideUrlOverride?.trim()?.takeIf { it.isNotEmpty() }?.let(::listOf)
            ?: playlist.epgUrls.take(MAX_GUIDE_URLS)
        val now = clock()
        val epgChannels = ArrayList<EpgChannel>()
        val programmes = ArrayList<Programme>()
        var guideFetchedAt: Long? = null
        var guideError: String? = null
        for (url in guideUrls) {
            try {
                val g = loader.fetch(url, GUIDE_MAX_AGE_MS, mode) ?: continue
                if (g.error != null) guideError = g.error
                val filter = PlaylistGuideFilter(playlist.channels, now - PAST_MS, now + AHEAD_MS)
                val parsedGuide = LiveTvSourceLoader.openText(g.file).use { reader ->
                    XmltvParser.parse(LiveTvSourceLoader.charSource(reader), filter)
                }
                epgChannels += parsedGuide.channels
                programmes += parsedGuide.programmes
                guideFetchedAt = maxOf(guideFetchedAt ?: 0L, g.fetchedAtMs)
            } catch (e: Exception) {
                guideError = (e as? LiveTvSourceLoader.LoadException)?.message ?: "The guide file couldn't be read"
            }
        }
        if (guideUrls.isEmpty()) guideError = "No guide link. Add one in Sources, or ask your provider for its XMLTV link."
        return LiveTvSnapshot(
            channels = playlist.channels,
            guide = LiveGuide(playlist.channels, XmltvGuide(epgChannels.distinctBy { it.id }, programmes)),
            playlistFetchedAtMs = pl.fetchedAtMs,
            guideFetchedAtMs = guideFetchedAt,
            usingPlaylistGuide = guideUrlOverride.isNullOrBlank() && guideUrls.isNotEmpty(),
            playlistError = pl.error,
            guideError = guideError,
            hiddenVodCount = parsed.channels.size - playlist.channels.size,
        )
    }

    companion object {
        const val HOUR_MS = 60L * 60_000L
        const val PLAYLIST_MAX_AGE_MS = 12 * HOUR_MS
        const val GUIDE_MAX_AGE_MS = 6 * HOUR_MS
        const val PAST_MS = 2 * HOUR_MS
        const val AHEAD_MS = 72 * HOUR_MS
        const val MAX_GUIDE_URLS = 3
    }
}
