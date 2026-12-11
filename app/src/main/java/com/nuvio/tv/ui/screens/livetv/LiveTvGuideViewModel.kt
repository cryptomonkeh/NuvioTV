package com.nuvio.tv.ui.screens.livetv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.livetv.core.ChannelOrdering
import com.nuvio.livetv.core.GuideTime
import com.nuvio.livetv.core.GuideWindow
import com.nuvio.livetv.core.LiveChannel
import com.nuvio.tv.data.livetv.LiveTvLoadState
import com.nuvio.tv.data.livetv.LiveTvRepository
import com.nuvio.tv.data.livetv.LiveTvSettings
import com.nuvio.tv.data.livetv.LiveTvSettingsDataStore
import com.nuvio.tv.data.livetv.LiveTvPipeline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Which channels the list shows. */
sealed interface ChannelFilter {
    data object All : ChannelFilter
    data object Favorites : ChannelFilter
    data class Group(val name: String) : ChannelFilter
}

data class LiveTvGuideUiState(
    val load: LiveTvLoadState = LiveTvLoadState.NotConfigured,
    val settings: LiveTvSettings = LiveTvSettings(),
    val nowMs: Long = System.currentTimeMillis(),
    val window: GuideWindow = GuideWindow.startingAt(System.currentTimeMillis(), LiveTvGuideViewModel.WINDOW_MS),
    val filter: ChannelFilter = ChannelFilter.All,
    val groups: List<String> = emptyList(),
    val channels: List<LiveChannel> = emptyList(),
)

@HiltViewModel
class LiveTvGuideViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val settingsStore: LiveTvSettingsDataStore,
) : ViewModel() {

    companion object {
        const val WINDOW_MS = 2 * 60 * GuideTime.MINUTE_MS
        private const val TICK_MS = 30_000L
    }

    private val now = MutableStateFlow(System.currentTimeMillis())
    private val window = MutableStateFlow(GuideWindow.startingAt(now.value, WINDOW_MS))
    private val filter = MutableStateFlow<ChannelFilter?>(null)

    init {
        repository.start()
        viewModelScope.launch {
            while (true) {
                delay(TICK_MS)
                now.value = System.currentTimeMillis()
            }
        }
    }

    val uiState: StateFlow<LiveTvGuideUiState> = combine(
        repository.state, settingsStore.settings, now, window, filter
    ) { load, settings, nowMs, win, chosen ->
        val all = (load as? LiveTvLoadState.Ready)?.snapshot?.channels.orEmpty()
        val groups = ChannelOrdering.groups(all)
        val effective = chosen ?: settings.lastGroup?.let { last ->
            when {
                last == FAVORITES_KEY && settings.favorites.isNotEmpty() -> ChannelFilter.Favorites
                last in groups -> ChannelFilter.Group(last)
                else -> null
            }
        } ?: ChannelFilter.All
        val visible = when (effective) {
            ChannelFilter.All -> all
            ChannelFilter.Favorites -> all.filter { it.id in settings.favorites }
            is ChannelFilter.Group -> ChannelOrdering.filter(all, group = effective.name)
        }
        LiveTvGuideUiState(
            load = load,
            settings = settings,
            nowMs = nowMs,
            window = win,
            filter = effective,
            groups = groups,
            channels = ChannelOrdering.sort(
                visible,
                settings.favorites,
                // Keep the provider's order unless most channels carry a channel number.
                if (visible.count { it.number != null } * 2 > visible.size) ChannelOrdering.Order.NUMBER
                else ChannelOrdering.Order.PLAYLIST,
            ),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LiveTvGuideUiState())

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
        val earliest = GuideTime.floorTo(System.currentTimeMillis() - LiveTvPipeline.PAST_MS)
        val latest = System.currentTimeMillis() + LiveTvPipeline.AHEAD_MS - WINDOW_MS
        val start = (current.startMs + deltaMs).coerceIn(earliest, maxOf(earliest, latest))
        window.value = GuideWindow(start, start + WINDOW_MS)
    }

    fun jumpToNow() {
        now.value = System.currentTimeMillis()
        window.value = GuideWindow.startingAt(now.value, WINDOW_MS)
    }

    fun toggleFavorite(channelId: String) {
        viewModelScope.launch { settingsStore.toggleFavorite(channelId) }
    }

    fun saveSources(playlistUrl: String, guideUrl: String) {
        viewModelScope.launch { settingsStore.setSources(playlistUrl, guideUrl) }
    }

    fun setHideVod(hide: Boolean) {
        viewModelScope.launch { settingsStore.setHideVod(hide) }
    }

    fun refresh() = repository.refresh()
}

internal const val FAVORITES_KEY = "\u0000favorites"
