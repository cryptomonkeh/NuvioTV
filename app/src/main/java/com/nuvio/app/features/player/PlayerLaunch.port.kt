package com.nuvio.app.features.player

/** The fields of HTPC's PlayerLaunch that Live TV fills; the TV app maps it onto its own player route. */
data class PlayerLaunch(
    val title: String,
    val sourceUrl: String,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val logo: String? = null,
    val poster: String? = null,
    val streamTitle: String,
    val providerName: String,
    val contentType: String? = null,
    val videoId: String? = null,
    val parentMetaId: String,
    val parentMetaType: String,
    val disableProgressTracking: Boolean = false,
)
