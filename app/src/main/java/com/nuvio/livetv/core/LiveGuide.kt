package com.nuvio.livetv.core

/** Everything a guide screen needs: channels, their matched listings, now/next and grid rows. */
class LiveGuide(val channels: List<LiveChannel>, guide: XmltvGuide) {
    val index = GuideIndex(guide.programmes)
    private val epgChannels = guide.channels.associateBy { it.id }
    private val epgFor: Map<String, String> = ChannelMatcher.match(channels, guide.channels)

    fun epgId(channel: LiveChannel): String? = epgFor[channel.id]

    /** Playlist logo first, XMLTV icon as fallback. */
    fun logo(channel: LiveChannel): String? = channel.logoUrl ?: epgId(channel)?.let { epgChannels[it]?.iconUrl }

    fun nowNext(channel: LiveChannel, nowMs: Long) =
        epgId(channel)?.let { index.nowNext(it, nowMs) } ?: (null to null)

    fun row(channel: LiveChannel, window: GuideWindow): List<GridCell> = GuideGrid.row(index, epgId(channel), window)

    /** Share of channels with at least one listing, shown in settings so a bad guide URL is obvious. */
    fun coverage(): Float =
        if (channels.isEmpty()) 0f else channels.count { c -> epgId(c)?.let { index.all(it).isNotEmpty() } == true }.toFloat() / channels.size
}
