package com.nuvio.tv.data.livetv

import com.nuvio.app.features.iptv.IptvChannelMerge
import com.nuvio.app.features.iptv.IptvContentState
import com.nuvio.app.features.iptv.IptvEpgEntry
import com.nuvio.app.features.iptv.IptvEpgRepository
import com.nuvio.app.features.iptv.IptvHideRules
import com.nuvio.app.features.iptv.IptvMergedChannel
import com.nuvio.app.features.iptv.IptvPlaybackSession
import com.nuvio.app.features.iptv.IptvPlaylist
import com.nuvio.app.features.iptv.IptvRepository
import com.nuvio.app.features.iptv.IptvSettings
import com.nuvio.app.features.iptv.IptvTestResult
import com.nuvio.app.features.iptv.iptvErrorText
import com.nuvio.app.features.iptv.requestHeaders
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.livetv.core.GuideView
import com.nuvio.livetv.core.LiveChannel
import com.nuvio.livetv.core.MatchedGuide
import com.nuvio.livetv.core.Programme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LiveTvLoadState {
    data object NotConfigured : LiveTvLoadState
    data object Loading : LiveTvLoadState
    data class Ready(val snapshot: LiveTvSnapshot, val refreshing: Boolean) : LiveTvLoadState
    data class Failed(val message: String) : LiveTvLoadState
}

/** What the guide screen shows: every source's channels (copies merged) and their listings. */
data class LiveTvSnapshot(
    val channels: List<LiveChannel>,
    val guide: GuideView,
    val playlistFetchedAtMs: Long,
    val guideFetchedAtMs: Long?,
    val playlistError: String? = null,
    val guideError: String? = null,
)

/**
 * The guide's data, from Nuvio HTPC's Live TV engine ([IptvRepository]): M3U, Xtream and Stalker sources,
 * XMLTV and provider guides, copies of a channel merged into one row, hidden groups respected.
 * Logins stay in the app's private files and are never synced.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvRepository @Inject constructor() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings: StateFlow<IptvSettings> get() = IptvRepository.settings

    private class Source(val playlist: IptvPlaylist, val state: IptvContentState)

    private fun sources(playlists: List<IptvPlaylist>): Flow<List<Source>> =
        if (playlists.isEmpty()) flowOf(emptyList())
        else combine(playlists.map { p -> IptvRepository.contentState(p.id).map { Source(p, it) } }) { it.toList() }

    val state: StateFlow<LiveTvLoadState> = IptvRepository.settings
        .map { it.playlists }
        .distinctUntilChanged()
        .flatMapLatest { playlists ->
            combine(
                sources(playlists),
                IptvEpgRepository.version,
                IptvRepository.settings.map { it.hidden }.distinctUntilChanged(),
            ) { list, _, _ -> build(playlists, list) }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, LiveTvLoadState.Loading)

    private val merged = HashMap<String, Pair<IptvPlaylist, IptvMergedChannel>>()

    /** Every merged channel of the last build, in guide order, for the sports tab's "watch on" search. */
    @Volatile
    private var pool: List<PoolEntry> = emptyList()

    class PoolEntry(val id: String, val playlist: IptvPlaylist, val channel: IptvMergedChannel)

    /** One row of the Sources tab. */
    data class SourceStatus(
        val playlist: IptvPlaylist,
        val channelCount: Int?,
        val loading: Boolean,
        val error: String?,
    )

    val sourceStatus: StateFlow<List<SourceStatus>> = IptvRepository.settings
        .map { it.playlists }
        .distinctUntilChanged()
        .flatMapLatest { playlists ->
            sources(playlists).map { list ->
                list.map { s ->
                    SourceStatus(
                        playlist = s.playlist,
                        channelCount = s.state.content?.channels?.size,
                        loading = s.state.loading,
                        error = s.state.error?.let(::iptvErrorText),
                    )
                }
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    fun pool(): List<PoolEntry> = pool

    private fun build(playlists: List<IptvPlaylist>, list: List<Source>): LiveTvLoadState {
        if (playlists.isEmpty()) return LiveTvLoadState.NotConfigured
        val loaded = list.filter { it.state.content != null }
        if (loaded.isEmpty()) {
            val error = list.firstNotNullOfOrNull { it.state.error }
            return if (error == null || list.any { it.state.loading }) LiveTvLoadState.Loading
            else LiveTvLoadState.Failed(iptvErrorText(error))
        }
        val channels = ArrayList<LiveChannel>()
        val programmes = ArrayList<Programme>()
        val lookup = HashMap<String, Pair<IptvPlaylist, IptvMergedChannel>>()
        val entries = ArrayList<PoolEntry>()
        var guideAt: Long? = null
        for (source in loaded) {
            val content = IptvHideRules.visible(source.state.content!!, IptvRepository.hidden(source.playlist.id))
            val names = content.categoryNames
            IptvEpgRepository.guideState(source.playlist.id).value.guide?.fetchedAt?.let { at ->
                guideAt = maxOf(guideAt ?: 0L, at)
            }
            for (channel in IptvChannelMerge.merge(content.channels)) {
                val primary = channel.primary
                val id = IptvRepository.channelRef(source.playlist.id, primary.key)
                lookup[id] = source.playlist to channel
                entries += PoolEntry(id, source.playlist, channel)
                channels += LiveChannel(
                    id = id,
                    name = primary.name.ifBlank { "#${primary.num}" },
                    streamUrl = primary.url.orEmpty(),
                    logoUrl = channel.sources.firstNotNullOfOrNull { it.logo?.takeIf(String::isNotBlank) },
                    group = names[primary.categoryId],
                    number = primary.num.takeIf { it > 0 }?.toString(),
                    epgId = primary.epgId,
                    headers = primary.requestHeaders(),
                    catchupDays = primary.archiveDays,
                )
                val entries = channel.sources.firstNotNullOfOrNull { s ->
                    IptvEpgRepository.guideEntries(source.playlist, s).takeIf { it.isNotEmpty() }
                }.orEmpty()
                entries.mapTo(programmes) { it.toProgramme(id) }
            }
        }
        synchronized(merged) {
            merged.clear()
            merged.putAll(lookup)
        }
        pool = entries
        return LiveTvLoadState.Ready(
            LiveTvSnapshot(
                channels = channels,
                guide = MatchedGuide(channels, programmes),
                playlistFetchedAtMs = loaded.minOf { it.state.content!!.fetchedAt },
                guideFetchedAtMs = guideAt,
                playlistError = list.firstNotNullOfOrNull { it.state.error }?.let(::iptvErrorText),
            ),
            refreshing = list.any { it.state.loading },
        )
    }

    private fun IptvEpgEntry.toProgramme(channelId: String) = Programme(
        channelId = channelId,
        startMs = startMs,
        endMs = endMs,
        title = title,
        description = desc,
        categories = listOfNotNull(kind),
        episode = episode,
        iconUrl = image,
        isNew = isNew,
        isLive = isLive,
    )

    fun start() {
        IptvRepository.ensureLoaded()
        IptvRepository.refreshAllInBackground(force = false)
    }

    fun refresh() = IptvRepository.refreshAllInBackground(force = true)

    fun channel(id: String): Pair<IptvPlaylist, IptvMergedChannel>? = synchronized(merged) { merged[id] }

    fun isFavourite(id: String): Boolean = id in IptvRepository.settings.value.favourites

    fun toggleFavourite(id: String) {
        val (playlist, channel) = channel(id) ?: return
        IptvRepository.toggleFavourite(playlist.id, channel)
    }

    /** What the player opens for [id]: portal links renewed, the channel's other copies queued as fallbacks. */
    suspend fun launch(id: String): PlayerLaunch? {
        val (playlist, channel) = channel(id) ?: return null
        val primary = channel.primary
        val alternates = mapOf(primary.uid to channel.alternates)
        // Portals and add-ons hand out a short-lived link per play; M3U and Xtream links are used as listed.
        if (!IptvPlaybackSession.needsLink(playlist, primary)) {
            return IptvPlaybackSession.launchFor(playlist = playlist, channel = primary, alternates = alternates)
        }
        val candidates = IptvPlaybackSession.linkCandidates(playlist, primary, fresh = true)
        return IptvPlaybackSession.launchFor(
            playlist = playlist,
            channel = primary,
            candidates = candidates,
            alternates = alternates,
        )
    }

    fun addSource(playlist: IptvPlaylist): IptvPlaylist {
        val added = IptvRepository.addPlaylist(playlist)
        IptvRepository.refreshInBackground(added.id, force = true)
        return added
    }

    fun updateSource(playlist: IptvPlaylist) {
        IptvRepository.updatePlaylist(playlist)
        IptvRepository.refreshInBackground(playlist.id, force = true)
    }

    fun removeSource(id: String) = IptvRepository.removePlaylist(id)

    fun refreshSource(id: String) = IptvRepository.refreshInBackground(id, force = true)

    suspend fun test(playlist: IptvPlaylist): IptvTestResult = IptvRepository.test(playlist)
}
