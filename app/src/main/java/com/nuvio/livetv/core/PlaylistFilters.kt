package com.nuvio.livetv.core

/** A [ProgrammeFilter] that also sees each XMLTV channel as the parser reads it (channels come first in XMLTV). */
interface ChannelAwareFilter : ProgrammeFilter {
    fun onChannel(channel: EpgChannel)
}

/**
 * Keeps programmes overlapping [fromMs, toMs) whose XMLTV channel matches a playlist channel.
 * Provider guides often list tens of thousands of channels; this keeps only the ones the user can play.
 */
class PlaylistGuideFilter(
    private val playlist: List<LiveChannel>,
    private val fromMs: Long,
    private val toMs: Long,
) : ChannelAwareFilter {
    private val seen = ArrayList<EpgChannel>()
    private var wanted: Set<String>? = null

    override fun onChannel(channel: EpgChannel) {
        seen.add(channel)
        wanted = null
    }

    override fun keep(channelId: String, startMs: Long, endMs: Long): Boolean {
        if (endMs <= fromMs || startMs >= toMs) return false
        if (seen.isEmpty()) return true
        val w = wanted ?: ChannelMatcher.match(playlist, seen).values.toHashSet().also { wanted = it }
        return channelId in w
    }
}

/** Xtream-style "get.php?type=m3u_plus" playlists mix films and series with live channels. */
object LiveOnly {
    private val VOD_PATH = Regex("/(movie|movies|series|vod)/", RegexOption.IGNORE_CASE)
    private val VOD_EXT = Regex("\\.(mp4|mkv|avi|mov|wmv|m4v|webm)(\\?.*)?$", RegexOption.IGNORE_CASE)

    fun isLikelyVod(channel: LiveChannel): Boolean =
        VOD_PATH.containsMatchIn(channel.streamUrl) || VOD_EXT.containsMatchIn(channel.streamUrl)

    fun filter(playlist: Playlist): Playlist = playlist.copy(channels = playlist.channels.filterNot(::isLikelyVod))
}
