package com.nuvio.tv.data.livetv

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

data class LiveTvSettings(
    val playlistUrl: String = "",
    val guideUrl: String = "",
    val favorites: Set<String> = emptySet(),
    val hideVod: Boolean = true,
    val lastGroup: String? = null,
) {
    val isConfigured: Boolean get() = playlistUrl.isNotBlank()
}

/**
 * Per-profile live TV settings. The feature name is deliberately not in
 * ProfileSettingsSyncService.syncedFeatures: IPTV links carry account credentials and stay on the device.
 */
@Singleton
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LiveTvSettingsDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
) {
    companion object {
        const val FEATURE = "live_tv_settings"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    private val playlistUrlKey = stringPreferencesKey("playlist_url")
    private val guideUrlKey = stringPreferencesKey("guide_url")
    private val favoritesKey = stringSetPreferencesKey("favorites")
    private val hideVodKey = booleanPreferencesKey("hide_vod")
    private val lastGroupKey = stringPreferencesKey("last_group")

    val settings: StateFlow<LiveTvSettings> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { p ->
            LiveTvSettings(
                playlistUrl = p[playlistUrlKey].orEmpty(),
                guideUrl = p[guideUrlKey].orEmpty(),
                favorites = p[favoritesKey].orEmpty(),
                hideVod = p[hideVodKey] ?: true,
                lastGroup = p[lastGroupKey],
            )
        }
    }.stateIn(scope, SharingStarted.Eagerly, LiveTvSettings())

    suspend fun setSources(playlistUrl: String, guideUrl: String) {
        store().edit {
            it[playlistUrlKey] = playlistUrl.trim()
            it[guideUrlKey] = guideUrl.trim()
        }
    }

    suspend fun toggleFavorite(channelId: String) {
        store().edit {
            val current = it[favoritesKey].orEmpty()
            it[favoritesKey] = if (channelId in current) current - channelId else current + channelId
        }
    }

    suspend fun setHideVod(hide: Boolean) {
        store().edit { it[hideVodKey] = hide }
    }

    suspend fun setLastGroup(group: String?) {
        store().edit { if (group == null) it.remove(lastGroupKey) else it[lastGroupKey] = group }
    }
}
