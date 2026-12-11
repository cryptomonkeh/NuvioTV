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
import com.nuvio.tv.data.livetv.LiveTvSettings
import com.nuvio.tv.ui.theme.NuvioTheme

/**
 * Where the user pastes their provider's M3U link and, optionally, an XMLTV guide link.
 * Links are masked once saved because they usually contain the account password.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun LiveTvSourcesPanel(
    settings: LiveTvSettings,
    onSave: (playlistUrl: String, guideUrl: String) -> Unit,
    onHideVodChange: (Boolean) -> Unit,
    onCancel: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var playlist by remember(settings.playlistUrl) { mutableStateOf(settings.playlistUrl) }
    var guide by remember(settings.guideUrl) { mutableStateOf(settings.guideUrl) }
    val firstField = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { firstField.requestFocus() } }

    Column(
        modifier = modifier
            .widthIn(max = 900.dp)
            .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(NuvioTheme.radii.lg))
            .padding(NuvioTheme.spacing.xl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Text(
            text = "Live TV sources",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary
        )
        Text(
            text = "Paste the M3U playlist link from your IPTV provider. The guide link is optional when the playlist already names one. Both links stay on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        LinkField(
            label = "Playlist link (M3U)",
            value = playlist,
            onValueChange = { playlist = it },
            placeholder = "http://provider.example/get.php?username=…",
            surfaceRequester = firstField
        )
        LinkField(
            label = "Guide link (XMLTV, optional)",
            value = guide,
            onValueChange = { guide = it },
            placeholder = "Leave empty to use the playlist's own guide",
            surfaceRequester = remember { FocusRequester() }
        )
        ToggleRow(
            text = "Hide films and series from the channel list",
            checked = settings.hideVod,
            onToggle = { onHideVodChange(!settings.hideVod) }
        )
        Spacer(Modifier.height(NuvioTheme.spacing.xs))
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            PanelButton(text = "Save", enabled = playlist.isNotBlank()) { onSave(playlist.trim(), guide.trim()) }
            if (onCancel != null) PanelButton(text = "Cancel", onClick = onCancel)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun LinkField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    surfaceRequester: FocusRequester,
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
                    // Show the link only while editing; it usually contains the account password.
                    visualTransformation = if (editing || value.isEmpty()) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done, autoCorrectEnabled = false),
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
private fun ToggleRow(text: String, checked: Boolean, onToggle: () -> Unit) {
    Surface(
        onClick = onToggle,
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = NuvioTheme.colors.FocusBackground
        ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(NuvioTheme.radii.md)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            Icon(
                imageVector = if (checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = NuvioTheme.colors.TextPrimary
            )
            Text(text = text, style = MaterialTheme.typography.bodyMedium, color = NuvioTheme.colors.TextPrimary)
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
