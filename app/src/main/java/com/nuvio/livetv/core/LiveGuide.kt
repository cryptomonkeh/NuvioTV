package com.nuvio.livetv.core

/** What a guide screen asks of its listings. */
interface GuideView {
    fun logo(channel: LiveChannel): String?
    fun nowNext(channel: LiveChannel, nowMs: Long): Pair<Programme?, Programme?>
    fun row(channel: LiveChannel, window: GuideWindow): List<GridCell>
    fun coverage(): Float
}

/** Listings already matched per channel id, as HTPC's engine hands them over. */
class MatchedGuide(private val channels: List<LiveChannel>, programmes: List<Programme>) : GuideView {
    val index = GuideIndex(programmes)
    override fun logo(channel: LiveChannel): String? = channel.logoUrl
    override fun nowNext(channel: LiveChannel, nowMs: Long) = index.nowNext(channel.id, nowMs)
    override fun row(channel: LiveChannel, window: GuideWindow): List<GridCell> = GuideGrid.row(index, channel.id, window)
    override fun coverage(): Float =
        if (channels.isEmpty()) 0f else channels.count { index.all(it.id).isNotEmpty() }.toFloat() / channels.size
}

/** Everything a guide screen needs: channels, their matched listings, now/next and grid rows. */
class LiveGuide(val channels: List<LiveChannel>, guide: XmltvGuide) : GuideView {
    val index = GuideIndex(guide.programmes)
    private val epgChannels = guide.channels.associateBy { it.id }
    private val epgFor: Map<String, String> = ChannelMatcher.match(channels, guide.channels)

    fun epgId(channel: LiveChannel): String? = epgFor[channel.id]

    /** Playlist logo first, XMLTV icon as fallback. */
    override fun logo(channel: LiveChannel): String? = channel.logoUrl ?: epgId(channel)?.let { epgChannels[it]?.iconUrl }

    override fun nowNext(channel: LiveChannel, nowMs: Long): Pair<Programme?, Programme?> =
        epgId(channel)?.let { index.nowNext(it, nowMs) } ?: (null to null)

    override fun row(channel: LiveChannel, window: GuideWindow): List<GridCell> = GuideGrid.row(index, epgId(channel), window)

    /** Share of channels with at least one listing, shown in settings so a bad guide URL is obvious. */
    override fun coverage(): Float =
        if (channels.isEmpty()) 0f else channels.count { c -> epgId(c)?.let { index.all(it).isNotEmpty() } == true }.toFloat() / channels.size
}
