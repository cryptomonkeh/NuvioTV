package com.nuvio.app.features.livescores

import com.nuvio.app.port.PortKeyValue
import com.nuvio.app.port.PortPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** On TV and phone the score card is drawn by the app over the player, so it listens here. */
internal object LiveScorePlatform {
    private val _overPlayer = MutableStateFlow<Pair<ScoreEvent, ScoreLook>?>(null)
    val overPlayer: StateFlow<Pair<ScoreEvent, ScoreLook>?> = _overPlayer.asStateFlow()

    fun showOnPlayers(event: ScoreEvent?, look: ScoreLook, durationMs: Long) {
        _overPlayer.value = event?.let { it to look }
    }

    fun chime(favourite: Boolean) = PortPlatform.chime(favourite)
}

internal object LiveScoreStorage {
    fun getString(key: String): String? = PortKeyValue.get("live_scores", key)
    fun putString(key: String, value: String) = PortKeyValue.put("live_scores", key, value)
}
