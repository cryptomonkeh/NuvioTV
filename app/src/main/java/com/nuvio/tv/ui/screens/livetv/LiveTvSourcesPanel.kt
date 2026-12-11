package com.nuvio.tv.ui.screens.livetv

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import com.nuvio.app.features.iptv.IptvPlaylist
import com.nuvio.app.features.iptv.IptvPlaylistType
import com.nuvio.tv.data.livetv.LiveTvRepository
import kotlinx.coroutines.launch
import com.nuvio.tv.ui.theme.NuvioTheme

/** The Sources tab: the user's providers, each with its state, and a form to add or change one. */
@Composable
internal fun LiveTvSourcesTab(
    sources: List<LiveTvRepository.SourceStatus>,
    onAdd: (IptvPlaylist) -> Unit,
    onUpdate: (IptvPlaylist) -> Unit,
    onRemove: (String) -> Unit,
    onRefresh: (String) -> Unit,
    onTest: suspend (IptvPlaylist) -> Pair<Boolean, String>,
    modifier: Modifier = Modifier,
) {
    // null = the list; a playlist with an empty id = adding; otherwise editing that one.
    var editing by remember { mutableStateOf<IptvPlaylist?>(null) }
    val showForm = editing != null || sources.isEmpty()
    BackHandler(enabled = editing != null) { editing = null }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        if (showForm) {
            SourceForm(
                initial = editing ?: IptvPlaylist(id = "", type = IptvPlaylistType.M3u, name = ""),
                firstSource = sources.isEmpty(),
                onSave = { p ->
                    if (p.id.isEmpty()) onAdd(p) else onUpdate(p)
                    editing = null
                },
                onCancel = if (sources.isEmpty()) null else ({ editing = null }),
                onTest = onTest,
            )
            return@Column
        }
        Text(
            text = "Your TV sources",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            text = "Channels from every source are combined into one guide. Logins stay on this TV and are never synced.",
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        val addRequester = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { addRequester.requestFocus() } }
        PanelButton(text = "+  Add a source", modifier = Modifier.focusRequester(addRequester)) {
            editing = IptvPlaylist(id = "", type = IptvPlaylistType.M3u, name = "")
        }
        sources.forEach { source ->
            SourceCard(
                source = source,
                onEdit = { editing = source.playlist },
                onRefresh = { onRefresh(source.playlist.id) },
                onRemove = { onRemove(source.playlist.id) },
            )
        }
    }
}

private fun IptvPlaylistType.label(): String = when (this) {
    IptvPlaylistType.M3u -> "M3U link"
    IptvPlaylistType.Xtream -> "Xtream login"
    IptvPlaylistType.Stalker -> "MAC portal"
    IptvPlaylistType.Addon -> "Add-on"
}

@Composable
private fun SourceCard(
    source: LiveTvRepository.SourceStatus,
    onEdit: () -> Unit,
    onRefresh: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by remember(source.playlist.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(NuvioTheme.radii.md))
            .padding(NuvioTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = source.playlist.name.ifBlank { source.playlist.type.label() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary
            )
            val status = when {
                source.loading -> "Updating…"
                source.error != null -> source.error
                source.channelCount != null -> "%,d channels".format(source.channelCount)
                else -> "Not loaded yet"
            }
            Text(
                text = "${source.playlist.type.label()} · $status",
                style = MaterialTheme.typography.bodyMedium,
                color = if (source.error != null && !source.loading) NuvioTheme.colors.Error else NuvioTheme.colors.TextSecondary,
                maxLines = 2
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            PanelButton(text = "Refresh", onClick = onRefresh)
            if (source.playlist.type != IptvPlaylistType.Addon) PanelButton(text = "Edit", onClick = onEdit)
            PanelButton(text = if (confirmRemove) "Press again to remove" else "Remove") {
                if (confirmRemove) onRemove() else confirmRemove = true
            }
        }
    }
}

@Composable
private fun SourceForm(
    initial: IptvPlaylist,
    firstSource: Boolean,
    onSave: (IptvPlaylist) -> Unit,
    onCancel: (() -> Unit)?,
    onTest: suspend (IptvPlaylist) -> Pair<Boolean, String>,
) {
    var type by remember(initial) { mutableStateOf(initial.type.takeIf { it != IptvPlaylistType.Addon } ?: IptvPlaylistType.M3u) }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var url by remember(initial) { mutableStateOf(initial.url.orEmpty()) }
    var server by remember(initial) { mutableStateOf(initial.server.orEmpty()) }
    var username by remember(initial) { mutableStateOf(initial.username.orEmpty()) }
    var password by remember(initial) { mutableStateOf(initial.password.orEmpty()) }
    var epg by remember(initial) { mutableStateOf(initial.epgUrl.orEmpty()) }
    var testLine by remember(initial) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val firstField = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }

    fun draft(): IptvPlaylist {
        val fallbackName = when (type) {
            IptvPlaylistType.M3u -> hostOf(url) ?: "My channels"
            else -> hostOf(server) ?: "My channels"
        }
        return initial.copy(
            type = type,
            name = name.trim().ifBlank { fallbackName },
            url = url.trim().takeIf { type == IptvPlaylistType.M3u && it.isNotEmpty() },
            server = server.trim().takeIf { type != IptvPlaylistType.M3u && it.isNotEmpty() },
            username = username.trim().takeIf { type != IptvPlaylistType.M3u && it.isNotEmpty() },
            password = password.takeIf { type == IptvPlaylistType.Xtream && it.isNotEmpty() },
            epgUrl = epg.trim().ifBlank { null },
        )
    }
    val complete = when (type) {
        IptvPlaylistType.M3u -> url.isNotBlank()
        IptvPlaylistType.Xtream -> server.isNotBlank() && username.isNotBlank() && password.isNotBlank()
        else -> server.isNotBlank() && username.isNotBlank()
    }

    Column(
        modifier = Modifier
            .widthIn(max = 960.dp)
            .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(NuvioTheme.radii.lg))
            .padding(NuvioTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Text(
            text = when {
                firstSource -> "Set up Live TV"
                initial.id.isEmpty() -> "Add a source"
                else -> "Change ${initial.name}"
            },
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            text = "Pick what your IPTV provider gave you, fill it in, then press Check. It stays on this TV.",
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            listOf(IptvPlaylistType.M3u, IptvPlaylistType.Xtream, IptvPlaylistType.Stalker).forEachIndexed { i, t ->
                GuideChip(
                    text = t.label(),
                    selected = t == type,
                    modifier = if (i == 0) Modifier.focusRequester(firstField) else Modifier,
                    onClick = { type = t; testLine = null }
                )
            }
        }
        when (type) {
            IptvPlaylistType.M3u -> LinkField(
                label = "Playlist link",
                value = url,
                onValueChange = { url = it; testLine = null },
                placeholder = "http://provider.example/get.php?username=…",
                surfaceRequester = remember { FocusRequester() },
                secret = true
            )
            IptvPlaylistType.Xtream -> {
                LinkField("Server address", server, { server = it; testLine = null }, "http://provider.example:8080", remember { FocusRequester() })
                LinkField("Username", username, { username = it; testLine = null }, "", remember { FocusRequester() }, keyboardType = KeyboardType.Text)
                LinkField("Password", password, { password = it; testLine = null }, "", remember { FocusRequester() }, secret = true, keyboardType = KeyboardType.Password)
            }
            else -> {
                LinkField("Portal address", server, { server = it; testLine = null }, "http://portal.example/c/", remember { FocusRequester() })
                LinkField("MAC address", username, { username = it; testLine = null }, "00:1A:79:…", remember { FocusRequester() }, keyboardType = KeyboardType.Text)
            }
        }
        LinkField("Name (optional)", name, { name = it }, "Shown on the Sources tab", remember { FocusRequester() }, keyboardType = KeyboardType.Text)
        LinkField(
            label = "Guide link (optional)",
            value = epg,
            onValueChange = { epg = it },
            placeholder = "Leave empty to use the provider's own guide",
            surfaceRequester = remember { FocusRequester() },
            secret = true
        )
        testLine?.let { (ok, text) ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (ok) NuvioTheme.colors.Success else NuvioTheme.colors.Error
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            PanelButton(text = if (testing) "Checking…" else "Check", enabled = complete && !testing) {
                testing = true
                testLine = null
                scope.launch {
                    testLine = onTest(draft())
                    testing = false
                }
            }
            PanelButton(text = "Save", enabled = complete) { onSave(draft()) }
            if (onCancel != null) PanelButton(text = "Cancel", onClick = onCancel)
        }
    }
}

private fun hostOf(link: String): String? =
    runCatching { java.net.URI(link.trim()).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LinkField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    surfaceRequester: FocusRequester,
    secret: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Uri,
) {
    var editing by remember { mutableStateOf(false) }
    val fieldRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(editing) {
        if (editing) {
            runCatching { fieldRequester.requestFocus() }
            keyboard?.show()
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge, color = NuvioTheme.colors.TextSecondary)
        Surface(
            onClick = { editing = true },
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(surfaceRequester),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundElevated,
                focusedContainerColor = NuvioTheme.colors.BackgroundElevated
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape = RoundedCornerShape(NuvioTheme.radii.md)
                ),
                focusedBorder = Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(NuvioTheme.radii.md)
                )
            ),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
        ) {
            Box(modifier = Modifier.padding(NuvioTheme.spacing.md)) {
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusProperties { canFocus = editing }
                        .focusRequester(fieldRequester)
                        .onFocusChanged {
                            if (!it.isFocused && editing) {
                                editing = false
                                keyboard?.hide()
                            }
                        },
                    singleLine = true,
                    // Links and passwords show only while editing; a link usually carries the account password.
                    visualTransformation = if (!secret || editing || value.isEmpty()) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = {
                        editing = false
                        keyboard?.hide()
                        runCatching { surfaceRequester.requestFocus() }
                    }),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = NuvioTheme.colors.TextPrimary),
                    cursorBrush = SolidColor(if (editing) NuvioTheme.colors.Primary else Color.Transparent),
                    decorationBox = { inner ->
                        if (value.isEmpty()) {
                            Text(text = placeholder, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextTertiary)
                        }
                        inner()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun PanelButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.BackgroundElevated,
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.FocusContent
        ),
        shape = ButtonDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md))
    ) {
        Text(text = text)
    }
}
