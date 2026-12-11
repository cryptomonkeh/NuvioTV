package com.nuvio.tv.data.livetv

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

sealed interface LiveTvLoadState {
    data object NotConfigured : LiveTvLoadState
    data object Loading : LiveTvLoadState
    data class Ready(val snapshot: LiveTvSnapshot, val refreshing: Boolean) : LiveTvLoadState
    data class Failed(val message: String) : LiveTvLoadState
}

/**
 * Owns the playlist and guide for the active profile. Shows the cached copy at once, then refreshes
 * from the network when it is stale. Uses its own HTTP client: the app's shared client reports
 * request URLs as crash breadcrumbs, and IPTV links contain the account password.
 */
@Singleton
class LiveTvRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val settingsStore: LiveTvSettingsDataStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val loader = LiveTvSourceLoader(client, File(context.filesDir, "live_tv_cache"))
    private val pipeline = LiveTvPipeline(loader)

    private val _state = MutableStateFlow<LiveTvLoadState>(LiveTvLoadState.NotConfigured)
    val state: StateFlow<LiveTvLoadState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var started = false

    private data class Sources(val playlist: String, val guide: String, val hideVod: Boolean)

    /** Starts watching the settings. Safe to call more than once. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            settingsStore.settings
                .map { Sources(it.playlistUrl.trim(), it.guideUrl.trim(), it.hideVod) }
                .distinctUntilChanged()
                .collect { load(it, force = false) }
        }
    }

    fun refresh() {
        val s = settingsStore.settings.value
        load(Sources(s.playlistUrl.trim(), s.guideUrl.trim(), s.hideVod), force = true)
    }

    private fun load(sources: Sources, force: Boolean) {
        loadJob?.cancel()
        if (sources.playlist.isEmpty()) {
            _state.value = LiveTvLoadState.NotConfigured
            return
        }
        loadJob = scope.launch {
            val guideOverride = sources.guide.ifEmpty { null }
            if (!force) {
                val cached = runCatching {
                    withContext(Dispatchers.IO) {
                        pipeline.load(sources.playlist, guideOverride, LiveTvSourceLoader.Mode.CACHE_ONLY, sources.hideVod)
                    }
                }.getOrNull()
                _state.value = if (cached != null) LiveTvLoadState.Ready(cached, refreshing = true) else LiveTvLoadState.Loading
            } else {
                _state.value = when (val current = _state.value) {
                    is LiveTvLoadState.Ready -> current.copy(refreshing = true)
                    else -> LiveTvLoadState.Loading
                }
            }
            val mode = if (force) LiveTvSourceLoader.Mode.NETWORK else LiveTvSourceLoader.Mode.PREFER_CACHE
            _state.value = try {
                val snap = withContext(Dispatchers.IO) {
                    pipeline.load(sources.playlist, guideOverride, mode, sources.hideVod)
                }
                if (snap != null) LiveTvLoadState.Ready(snap, refreshing = false) else LiveTvLoadState.Loading
            } catch (e: LiveTvSourceLoader.LoadException) {
                LiveTvLoadState.Failed(e.message ?: "Couldn't load the playlist")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Live TV load failed: ${e.javaClass.simpleName}")
                LiveTvLoadState.Failed("Couldn't read the playlist")
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "Live TV guide too large for this device")
                LiveTvLoadState.Failed("The guide is too large for this device. Try a smaller guide link from your provider.")
            }
        }
    }

    fun clearCache() {
        scope.launch(Dispatchers.IO) { loader.clear() }
    }

    private companion object {
        const val TAG = "LiveTvRepository"
    }
}
