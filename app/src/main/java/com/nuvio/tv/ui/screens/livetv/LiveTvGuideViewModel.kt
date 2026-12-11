package com.nuvio.tv.ui.screens.livetv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.features.iptv.IptvPlaylist
import com.nuvio.app.features.iptv.IptvPlaylistType
import com.nuvio.app.features.iptv.asIptvError
import com.nuvio.app.features.iptv.iptvErrorText
import com.nuvio.app.features.livescores.LiveCompetition
import com.nuvio.app.features.livescores.LiveTeam
import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.livetv.core.ChannelOrdering
import com.nuvio.livetv.core.GuideTime
import com.nuvio.livetv.core.GuideWindow
import com.nuvio.livetv.core.LiveChannel
import com.nuvio.tv.data.livetv.LiveTvLoadState
import com.nuvio.tv.data.livetv.LiveTvRepository
import com.nuvio.tv.data.livetv.LiveTvSettingsDataStore
import com.nuvio.tv.data.livetv.LiveTvSports
import com.nuvio.tv.data.livetv.SportsDay
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Which channels the list shows. */
sealed interface ChannelFilter {
    data object All : ChannelFilter
    data object Favorites : ChannelFilter
    data class Group(val name: String) : ChannelFilter
}

enum class LiveTvTab(val label: String) { Guide("Guide"), Sports("Sports"), Sources("Sources") }

data class SportsUiState(
    val today: LocalDate,
    val day: LocalDate,
    val days: List<LocalDate>,
    val leagueKeys: Set<String>,
    val allLeagues: List<LiveCompetition>,
    val favouriteTeams: List<LiveTeam>,
    /** Null while the day is being worked out. */
    val result: SportsDay?,
)

data class LiveTvGuideUiState(
    val load: LiveTvLoadState = LiveTvLoadState.Loading,
    val favorites: Set<String> = emptySet(),
    val nowMs: Long = System.currentTimeMillis(),
    val window: GuideWindow = GuideWindow.startingAt(System.currentTimeMillis(), LiveTvGuideViewModel.WINDOW_MS),
    val filter: ChannelFilter = ChannelFilter.All,
    val groups: List<String> = emptyList(),
    val channels: List<LiveChannel> = emptyList(),
)

/** A short line over the screen: a channel opening, or why it could not. */
data class LiveTvNotice(val text: String, val error: Boolean)

@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTvGuideViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val sports: LiveTvSports,
    private val settingsStore: LiveTvSettingsDataStore,
) : ViewModel() {

    companion object {
        const val WINDOW_MS = 2 * 60 * GuideTime.MINUTE_MS
        /** How far back and ahead the guide can be scrolled. */
        const val PAST_MS = 3 * 60 * GuideTime.MINUTE_MS
        const val AHEAD_MS = 7 * 24 * 60 * GuideTime.MINUTE_MS
        private const val TICK_MS = 30_000L
    }

    private val zone: ZoneId = ZoneId.systemDefault()
    private val now = MutableStateFlow(System.currentTimeMillis())
    private val window = MutableStateFlow(GuideWindow.startingAt(now.value, WINDOW_MS))
    private val filter = MutableStateFlow<ChannelFilter?>(null)
    private val _tab = MutableStateFlow<LiveTvTab?>(null)
    private val sportsDay = MutableStateFlow<LocalDate?>(null)
    private val _notice = MutableStateFlow<LiveTvNotice?>(null)
    val notice: StateFlow<LiveTvNotice?> = _notice.asStateFlow()

    val sources: StateFlow<List<LiveTvRepository.SourceStatus>> = repository.sourceStatus

    /** The tab shown: Sources until a source exists, then where the user last was (Guide at first). */
    val tab: StateFlow<LiveTvTab> = combine(_tab, repository.state) { chosen, load ->
        when {
            load == LiveTvLoadState.NotConfigured -> LiveTvTab.Sources
            chosen != null -> chosen
            else -> LiveTvTab.Guide
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvTab.Guide)

    fun selectTab(t: LiveTvTab) { _tab.value = t }

    val uiState: StateFlow<LiveTvGuideUiState> = combine(
        repository.state,
        repository.settings.map { it.favourites.toSet() }.distinctUntilChanged(),
        settingsStore.settings.map { it.lastGroup }.distinctUntilChanged(),
        combine(now, window, filter) { n, w, f -> Triple(n, w, f) },
    ) { load, favorites, lastGroup, (nowMs, win, chosen) ->
        val all = (load as? LiveTvLoadState.Ready)?.snapshot?.channels.orEmpty()
        val groups = ChannelOrdering.groups(all)
        val effective = chosen ?: lastGroup?.let { last ->
            when {
                last == FAVORITES_KEY && favorites.isNotEmpty() -> ChannelFilter.Favorites
                last in groups -> ChannelFilter.Group(last)
                else -> null
            }
        } ?: ChannelFilter.All
        val visible = when (effective) {
            ChannelFilter.All -> all
            ChannelFilter.Favorites -> all.filter { it.id in favorites }
            is ChannelFilter.Group -> ChannelOrdering.filter(all, group = effective.name)
        }
        LiveTvGuideUiState(
            load = load,
            favorites = favorites,
            nowMs = nowMs,
            window = win,
            filter = effective,
            groups = groups,
            channels = ChannelOrdering.sort(
                visible,
                favorites,
                // Keep the provider's order unless most channels carry a channel number.
                if (visible.count { it.number != null } * 2 > visible.size) ChannelOrdering.Order.NUMBER
                else ChannelOrdering.Order.PLAYLIST,
            ),
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveTvGuideUiState())

    // region Guide

    fun selectFilter(f: ChannelFilter) {
        filter.value = f
        viewModelScope.launch {
            settingsStore.setLastGroup(
                when (f) {
                    ChannelFilter.All -> null
                    ChannelFilter.Favorites -> FAVORITES_KEY
                    is ChannelFilter.Group -> f.name
                }
            )
        }
    }

    fun shiftWindow(deltaMs: Long) {
        val current = window.value
        val earliest = GuideTime.floorTo(System.currentTimeMillis() - PAST_MS)
        val latest = System.currentTimeMillis() + AHEAD_MS - WINDOW_MS
        val start = (current.startMs + deltaMs).coerceIn(earliest, maxOf(earliest, latest))
        window.value = GuideWindow(start, start + WINDOW_MS)
    }

    fun jumpToNow() {
        now.value = System.currentTimeMillis()
        window.value = GuideWindow.startingAt(now.value, WINDOW_MS)
    }

    fun toggleFavorite(channelId: String) = repository.toggleFavourite(channelId)

    fun refresh() = repository.refresh()

    /** Opens [channelId]: portal links renewed first, so the player gets a link that works. */
    fun play(channelId: String, onReady: (PlayerLaunch) -> Unit) {
        val name = repository.channel(channelId)?.second?.primary?.name ?: "channel"
        _notice.value = LiveTvNotice("Opening $name…", error = false)
        viewModelScope.launch {
            val launch = try {
                withContext(Dispatchers.IO) { repository.launch(channelId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _notice.value = LiveTvNotice("$name didn't open: ${iptvErrorText(e.asIptvError())}", error = true)
                return@launch
            }
            if (launch == null) {
                _notice.value = LiveTvNotice("$name isn't in your channels any more. Try Refresh.", error = true)
                return@launch
            }
            _notice.value = null
            onReady(launch)
        }
    }

    fun dismissNotice() { _notice.value = null }

    // endregion

    // region Sources

    fun addSource(playlist: IptvPlaylist) {
        repository.addSource(playlist)
        _tab.value = LiveTvTab.Guide
    }

    fun updateSource(playlist: IptvPlaylist) = repository.updateSource(playlist)

    fun removeSource(id: String) = repository.removeSource(id)

    fun refreshSource(id: String) = repository.refreshSource(id)

    /** Checks a source before it is saved. Returns a line to show: what was found, or what went wrong. */
    suspend fun test(playlist: IptvPlaylist): Pair<Boolean, String> = try {
        val result = withContext(Dispatchers.IO) { repository.test(playlist) }
        val account = result.account
        true to when {
            result.channelCount != null -> "Works: ${result.channelCount} channels found."
            account != null -> buildString {
                append("Works: login accepted")
                account.status?.let { append(" (").append(it).append(')') }
                account.expiresAtSeconds?.let {
                    append(", ends ").append(Instant.ofEpochSecond(it).atZone(zone).toLocalDate())
                }
                append('.')
            }
            else -> "Works."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        false to iptvErrorText(e.asIptvError())
    }

    /** The first version kept one M3U link in its own settings; move it over once. */
    private suspend fun migrateOldSource() {
        // The store answers with defaults before it has read the disk, so wait briefly for a saved link.
        val old = kotlinx.coroutines.withTimeoutOrNull(5_000) {
            settingsStore.settings.first { it.playlistUrl.isNotBlank() }
        } ?: return
        if (repository.settings.value.playlists.isNotEmpty()) return
        repository.addSource(
            IptvPlaylist(
                id = "",
                type = IptvPlaylistType.M3u,
                name = "My channels",
                url = old.playlistUrl.trim(),
                epgUrl = old.guideUrl.trim().ifBlank { null },
            )
        )
        settingsStore.setSources("", "")
    }

    // endregion

    // region Sports

    private val today = now.map { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }.distinctUntilChanged()

    private data class SportsInputs(val keys: Set<String>, val day: LocalDate, val today: LocalDate, val active: Boolean)

    private val sportsInputs = combine(sports.leagueKeys, sportsDay, today, tab) { keys, chosen, t, tb ->
        SportsInputs(keys, chosen ?: t, t, tb == LiveTvTab.Sports)
    }.distinctUntilChanged()

    val sportsState: StateFlow<SportsUiState?> = sportsInputs.flatMapLatest { input ->
        val leagues = sports.leagues(input.keys)
        val base = SportsUiState(
            today = input.today,
            day = input.day,
            days = sports.days(input.today),
            leagueKeys = input.keys,
            allLeagues = sports.allLeagues,
            favouriteTeams = emptyList(),
            result = null,
        )
        if (!input.active) return@flatMapLatest flowOf(base)
        combine(
            sports.dayVersion(leagues, input.day),
            repository.state,
            sports.favouriteTeams,
            now,
            repository.settings.map { it.favourites.toSet() }.distinctUntilChanged(),
        ) { _, _, teams, nowMs, favChannels ->
            base.copy(
                favouriteTeams = teams,
                result = sports.build(leagues, input.day, nowMs, teams, favChannels, zone),
            )
        }.onStart { emit(base) }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private suspend fun keepSportsFresh() {
        sportsInputs.collectLatest { input ->
            if (!input.active) return@collectLatest
            val leagues = sports.leagues(input.keys)
            if (leagues.isEmpty()) return@collectLatest
            coroutineScope {
                launch { sports.keepFresh(leagues, input.day) }
                launch {
                    // The rest of the day strip once the shown day has had a moment, so moving along it is instant.
                    delay(4_000)
                    sports.prefetch(leagues, input.today, input.day, zone)
                }
            }
        }
    }

    fun selectSportsDay(day: LocalDate) { sportsDay.value = day }

    fun setLeagues(keys: Set<String>) = sports.setLeagues(keys)

    fun toggleFavouriteTeam(team: LiveTeam) = sports.toggleFavouriteTeam(team)

    // endregion

    init {
        repository.start()
        sports.ensureLoaded()
        viewModelScope.launch { migrateOldSource() }
        viewModelScope.launch {
            while (true) {
                delay(TICK_MS)
                now.value = System.currentTimeMillis()
            }
        }
        viewModelScope.launch { keepSportsFresh() }
    }
}

internal const val FAVORITES_KEY = "\u0000favorites"
