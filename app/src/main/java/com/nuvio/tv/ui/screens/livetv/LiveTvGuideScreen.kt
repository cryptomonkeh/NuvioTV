package com.nuvio.tv.ui.screens.livetv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.livetv.core.GridCell
import com.nuvio.livetv.core.GuideNavigator
import com.nuvio.livetv.core.GuideTime
import com.nuvio.livetv.core.GuideWindow
import com.nuvio.livetv.core.LiveChannel
import com.nuvio.livetv.core.Programme
import com.nuvio.tv.data.livetv.LiveTvLoadState
import com.nuvio.tv.data.livetv.LiveTvSnapshot
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.launch
import java.util.Date

private val CHANNEL_COLUMN = 260.dp
private val ROW_HEIGHT = 64.dp
private val CELL_GAP = 3.dp

/** Where focus should land after the window moves or the user steps to another row. */
private data class FocusTarget(val channelId: String, val anchorMs: Long)

private data class FocusedItem(val channel: LiveChannel, val programme: Programme?)

@Composable
fun LiveTvGuideScreen(
    viewModel: LiveTvGuideViewModel = hiltViewModel(),
    showBuiltInHeader: Boolean = true,
    onPlay: (streamUrl: String, title: String, headers: Map<String, String>, logoUrl: String?) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val sources by viewModel.sources.collectAsStateWithLifecycle()
    val sportsState by viewModel.sportsState.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()

    val playChannel: (String) -> Unit = { id ->
        viewModel.play(id) { launch ->
            onPlay(launch.sourceUrl, launch.title, launch.sourceHeaders, launch.logo)
        }
    }
    LaunchedEffect(notice) {
        if (notice?.error == true) {
            kotlinx.coroutines.delay(6_000)
            viewModel.dismissNotice()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuvioTheme.colors.Background)
            .padding(top = NuvioTheme.spacing.xl, start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxl)
    ) {
        Column(Modifier.fillMaxSize()) {
            TabBar(
                showTitle = showBuiltInHeader,
                tab = tab,
                enabled = state.load != LiveTvLoadState.NotConfigured,
                onTab = viewModel::selectTab,
            )
            Spacer(Modifier.height(NuvioTheme.spacing.md))
            when (tab) {
                LiveTvTab.Sources -> LiveTvSourcesTab(
                    sources = sources,
                    onAdd = viewModel::addSource,
                    onUpdate = viewModel::updateSource,
                    onRemove = viewModel::removeSource,
                    onRefresh = viewModel::refreshSource,
                    onTest = viewModel::test,
                )
                LiveTvTab.Sports -> LiveTvSportsTab(
                    state = sportsState,
                    onDay = viewModel::selectSportsDay,
                    onLeagues = viewModel::setLeagues,
                    onToggleTeam = viewModel::toggleFavouriteTeam,
                    onPlay = playChannel,
                )
                LiveTvTab.Guide -> when (val load = state.load) {
                    LiveTvLoadState.NotConfigured, LiveTvLoadState.Loading -> CenteredMessage("Loading your channels…")
                    is LiveTvLoadState.Failed -> FailedView(
                        message = load.message,
                        onRetry = viewModel::refresh,
                        onSources = { viewModel.selectTab(LiveTvTab.Sources) }
                    )
                    is LiveTvLoadState.Ready -> GuideContent(
                        state = state,
                        snapshot = load.snapshot,
                        refreshing = load.refreshing,
                        onFilter = viewModel::selectFilter,
                        onShiftWindow = viewModel::shiftWindow,
                        onJumpToNow = viewModel::jumpToNow,
                        onRefresh = viewModel::refresh,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onPlay = { channel -> playChannel(channel.id) }
                    )
                }
            }
        }
        notice?.let { n ->
            Text(
                text = n.text,
                style = MaterialTheme.typography.titleSmall,
                color = NuvioTheme.colors.TextPrimary,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = NuvioTheme.spacing.xl)
                    .background(
                        if (n.error) NuvioTheme.colors.Error.copy(alpha = 0.9f) else NuvioTheme.colors.BackgroundElevated,
                        RoundedCornerShape(NuvioTheme.radii.md)
                    )
                    .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm)
            )
        }
    }
}

/** Guide, Sports and Sources, always at the top: one press of Up from anywhere reaches them. */
@Composable
private fun TabBar(showTitle: Boolean, tab: LiveTvTab, enabled: Boolean, onTab: (LiveTvTab) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (showTitle) {
            Text(
                text = "Live TV",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary,
                modifier = Modifier.padding(end = NuvioTheme.spacing.xl)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            LiveTvTab.entries.forEach { t ->
                if (enabled || t == LiveTvTab.Sources) {
                    GuideChip(text = t.label, selected = t == tab, onClick = { onTab(t) }, large = true)
                }
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text = text, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary)
    }
}

@Composable
private fun FailedView(message: String, onRetry: () -> Unit, onSources: () -> Unit) {
    val retry = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { retry.requestFocus() } }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Live TV couldn't load", style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary)
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        Text(text = message, style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
        Spacer(Modifier.height(NuvioTheme.spacing.lg))
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            PanelButton(text = "Try again", modifier = Modifier.focusRequester(retry), onClick = onRetry)
            PanelButton(text = "Sources", onClick = onSources)
        }
    }
}

@Composable
private fun GuideContent(
    state: LiveTvGuideUiState,
    snapshot: LiveTvSnapshot,
    refreshing: Boolean,
    onFilter: (ChannelFilter) -> Unit,
    onShiftWindow: (Long) -> Unit,
    onJumpToNow: () -> Unit,
    onRefresh: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onPlay: (LiveChannel) -> Unit,
) {
    val context = LocalContext.current
    val timeFormat = remember(context) { android.text.format.DateFormat.getTimeFormat(context) }
    val fmt: (Long) -> String = { ms -> timeFormat.format(Date(ms)) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val guide = snapshot.guide
    val channels = state.channels
    val window = state.window

    var pendingFocus by remember { mutableStateOf<FocusTarget?>(null) }
    var focused by remember { mutableStateOf<FocusedItem?>(null) }

    // First arrival, or a filter change that removed the focused channel: focus the top row at "now".
    LaunchedEffect(channels.firstOrNull()?.id, state.filter) {
        if (channels.isNotEmpty() && (focused == null || channels.none { it.id == focused?.channel?.id })) {
            listState.scrollToItem(0)
            pendingFocus = FocusTarget(channels.first().id, state.nowMs)
        }
    }

    fun stepRow(fromIndex: Int, delta: Int, anchorMs: Long): Boolean {
        val target = fromIndex + delta
        if (target !in channels.indices) return delta > 0 // swallow Down on the last row; let Up leave the grid
        pendingFocus = FocusTarget(channels[target].id, anchorMs)
        val visible = listState.layoutInfo.visibleItemsInfo
        val first = visible.firstOrNull()?.index ?: 0
        val last = visible.lastOrNull()?.index ?: 0
        if (target <= first || target >= last) {
            scope.launch { listState.scrollToItem((target - if (delta > 0) visible.size - 2 else 1).coerceAtLeast(0)) }
        }
        return true
    }

    Column(modifier = Modifier.fillMaxSize()) {
        GuideHeader(
            status = when {
                refreshing -> "Updating…"
                snapshot.playlistError != null -> "Showing saved channels: ${snapshot.playlistError}"
                snapshot.guideError != null -> "Guide: ${snapshot.guideError}"
                else -> "${channels.size} channels · guide updated ${snapshot.guideFetchedAtMs?.let(fmt) ?: "never"}"
            },
            onJumpToNow = {
                onJumpToNow()
                focused?.channel?.let { pendingFocus = FocusTarget(it.id, System.currentTimeMillis()) }
            },
            onRefresh = onRefresh
        )
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        FilterChips(
            filter = state.filter,
            groups = state.groups,
            hasFavorites = state.favorites.isNotEmpty(),
            onFilter = onFilter
        )
        Spacer(Modifier.height(NuvioTheme.spacing.sm))
        InfoPanel(item = focused, nowMs = state.nowMs, fmt = fmt)
        Spacer(Modifier.height(NuvioTheme.spacing.sm))

        if (channels.isEmpty()) {
            CenteredMessage(
                if (state.filter == ChannelFilter.Favorites) "No favourites yet. Hold Select on a channel to add it."
                else "No channels here."
            )
            return@Column
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val gridWidth = maxWidth - CHANNEL_COLUMN
            val dpPerMinute = gridWidth / (window.durationMinutes())
            Column {
                TimeRuler(window = window, dpPerMinute = dpPerMinute, fmt = fmt)
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(channels, key = { _, c -> c.id }) { rowIndex, channel ->
                        val row = remember(guide, channel.id, window) { guide.row(channel, window) }
                        GuideRow(
                            channel = channel,
                            logo = remember(guide, channel.id) { guide.logo(channel) },
                            isFavorite = channel.id in state.favorites,
                            row = row,
                            window = window,
                            nowMs = state.nowMs,
                            dpPerMinute = dpPerMinute,
                            fmt = fmt,
                            pendingFocus = pendingFocus,
                            onFocusConsumed = { pendingFocus = null },
                            onFocused = { programme -> focused = FocusedItem(channel, programme) },
                            onPlay = { onPlay(channel) },
                            onToggleFavorite = { onToggleFavorite(channel.id) },
                            onKey = { cellIndex, key ->
                                val cell = row[cellIndex]
                                val anchor = if (state.nowMs in cell.startMs until cell.endMs) state.nowMs else cell.startMs
                                when (key) {
                                    Key.DirectionUp -> stepRow(rowIndex, -1, anchor)
                                    Key.DirectionDown -> stepRow(rowIndex, 1, anchor)
                                    Key.DirectionRight -> when (val m = GuideNavigator.right(row, cellIndex)) {
                                        is GuideNavigator.Move.ShiftWindow -> {
                                            onShiftWindow(m.deltaMs)
                                            pendingFocus = FocusTarget(channel.id, m.anchorMs)
                                            true
                                        }
                                        is GuideNavigator.Move.Focus -> false
                                    }
                                    Key.DirectionLeft -> when (val m = GuideNavigator.left(row, cellIndex, window, state.nowMs)) {
                                        is GuideNavigator.Move.ShiftWindow -> {
                                            onShiftWindow(m.deltaMs)
                                            pendingFocus = FocusTarget(channel.id, m.anchorMs)
                                            true
                                        }
                                        is GuideNavigator.Move.Focus -> false
                                    }
                                    else -> false
                                }
                            }
                        )
                    }
                }
            }
            if (window.contains(state.nowMs)) {
                Box(
                    modifier = Modifier
                        .offset(x = CHANNEL_COLUMN + dpPerMinute * window.minutesFromStart(state.nowMs))
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(NuvioTheme.colors.FocusRing)
                )
            }
        }
    }
}

private fun GuideWindow.durationMinutes(): Float = (endMs - startMs).toFloat() / GuideTime.MINUTE_MS

@Composable
private fun GuideHeader(
    status: String,
    onJumpToNow: () -> Unit,
    onRefresh: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            PanelButton(text = "Back to now", onClick = onJumpToNow)
            PanelButton(text = "Refresh", onClick = onRefresh)
        }
    }
}

@Composable
private fun FilterChips(
    filter: ChannelFilter,
    groups: List<String>,
    hasFavorites: Boolean,
    onFilter: (ChannelFilter) -> Unit,
) {
    val chips = buildList {
        add(ChannelFilter.All to "All")
        if (hasFavorites) add(ChannelFilter.Favorites to "Favourites")
        groups.forEach { add(ChannelFilter.Group(it) to it) }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
        items(chips, key = { it.second + it.first.javaClass.simpleName }) { (f, label) ->
            GuideChip(text = label, selected = f == filter, onClick = { onFilter(f) })
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun GuideChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) NuvioTheme.colors.SurfaceVariant else NuvioTheme.colors.BackgroundCard,
            contentColor = if (selected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
            focusedContainerColor = NuvioTheme.colors.FocusBackground,
            focusedContentColor = NuvioTheme.colors.FocusContent
        ),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(NuvioTheme.radii.full)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
    ) {
        Text(
            text = text,
            style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
            maxLines = 1,
            modifier = Modifier.padding(
                horizontal = if (large) NuvioTheme.spacing.lg else NuvioTheme.spacing.md,
                vertical = if (large) NuvioTheme.spacing.sm else NuvioTheme.spacing.xs
            )
        )
    }
}

@Composable
private fun InfoPanel(item: FocusedItem?, nowMs: Long, fmt: (Long) -> String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .background(NuvioTheme.colors.BackgroundCard, RoundedCornerShape(NuvioTheme.radii.md))
            .padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm)
    ) {
        if (item == null) return@Column
        val p = item.programme
        Text(
            text = p?.title ?: item.channel.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        val meta = buildList {
            add(item.channel.name)
            if (p != null) {
                add("${fmt(p.startMs)} – ${fmt(p.endMs)}")
                if (p.isAiringAt(nowMs)) add("${((p.endMs - nowMs) / GuideTime.MINUTE_MS).coerceAtLeast(1)} min left")
                p.episode?.let { add(it) }
                p.subTitle?.let { add(it) }
                p.rating?.let { add(it) }
                if (p.isNew) add("New")
                if (p.isLive) add("Live")
            } else {
                add("No guide listing")
            }
        }.joinToString(" · ")
        Text(text = meta, style = MaterialTheme.typography.labelMedium, color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        p?.description?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = NuvioTheme.colors.TextTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TimeRuler(window: GuideWindow, dpPerMinute: Dp, fmt: (Long) -> String) {
    Row(modifier = Modifier.fillMaxWidth().height(28.dp)) {
        Spacer(Modifier.width(CHANNEL_COLUMN))
        window.slots().forEach { slot ->
            Text(
                text = fmt(slot),
                style = MaterialTheme.typography.labelMedium,
                color = NuvioTheme.colors.TextSecondary,
                maxLines = 1,
                modifier = Modifier.width(dpPerMinute * (GuideTime.SLOT_MS / GuideTime.MINUTE_MS).toFloat())
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun GuideRow(
    channel: LiveChannel,
    logo: String?,
    isFavorite: Boolean,
    row: List<GridCell>,
    window: GuideWindow,
    nowMs: Long,
    dpPerMinute: Dp,
    fmt: (Long) -> String,
    pendingFocus: FocusTarget?,
    onFocusConsumed: () -> Unit,
    onFocused: (Programme?) -> Unit,
    onPlay: () -> Unit,
    onToggleFavorite: () -> Unit,
    onKey: (cellIndex: Int, key: Key) -> Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(ROW_HEIGHT)
            .padding(vertical = CELL_GAP / 2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = onPlay,
            onLongClick = onToggleFavorite,
            modifier = Modifier
                .width(CHANNEL_COLUMN - CELL_GAP)
                .fillMaxHeight()
                .onFocusChanged { if (it.isFocused) onFocused(null) },
            colors = ClickableSurfaceDefaults.colors(
                containerColor = NuvioTheme.colors.BackgroundCard,
                focusedContainerColor = NuvioTheme.colors.FocusBackground,
                focusedContentColor = NuvioTheme.colors.FocusContent
            ),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(NuvioTheme.radii.sm)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = NuvioTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                channel.number?.let {
                    Text(text = it, style = MaterialTheme.typography.labelMedium, color = NuvioTheme.colors.TextTertiary, maxLines = 1)
                }
                Box(modifier = Modifier.size(width = 48.dp, height = 32.dp), contentAlignment = Alignment.Center) {
                    if (logo != null) AsyncImage(model = logo, contentDescription = null, modifier = Modifier.fillMaxSize())
                }
                Text(
                    text = channel.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isFavorite) {
                    Icon(Icons.Default.Star, contentDescription = "Favourite", modifier = Modifier.size(16.dp), tint = NuvioTheme.colors.Rating)
                }
            }
        }
        Spacer(Modifier.width(CELL_GAP))
        row.forEachIndexed { index, cell ->
            ProgrammeCell(
                cell = cell,
                width = dpPerMinute * ((cell.endMs - cell.startMs).toFloat() / GuideTime.MINUTE_MS),
                nowMs = nowMs,
                fmt = fmt,
                requestFocus = pendingFocus != null && pendingFocus.channelId == channel.id &&
                    index == GuideNavigator.indexAt(row, pendingFocus.anchorMs.coerceIn(window.startMs, window.endMs - 1)),
                onFocusConsumed = onFocusConsumed,
                onFocused = { onFocused(cell.programme) },
                onClick = onPlay,
                onLongClick = onToggleFavorite,
                onKey = { key -> onKey(index, key) }
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun ProgrammeCell(
    cell: GridCell,
    width: Dp,
    nowMs: Long,
    fmt: (Long) -> String,
    requestFocus: Boolean,
    onFocusConsumed: () -> Unit,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onKey: (Key) -> Boolean,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            runCatching { requester.requestFocus() }
            onFocusConsumed()
        }
    }
    val p = cell.programme
    val airing = p?.isAiringAt(nowMs) == true
    val past = p != null && p.endMs <= nowMs
    Box(modifier = Modifier.width(width).fillMaxHeight().padding(end = CELL_GAP)) {
        Surface(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(requester)
                .onFocusChanged { if (it.isFocused) onFocused() }
                .onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && onKey(e.key) },
            colors = ClickableSurfaceDefaults.colors(
                containerColor = when {
                    p == null -> NuvioTheme.colors.Background
                    airing -> NuvioTheme.colors.SurfaceVariant
                    else -> NuvioTheme.colors.BackgroundCard
                },
                contentColor = if (past) NuvioTheme.colors.TextTertiary else NuvioTheme.colors.TextPrimary,
                focusedContainerColor = NuvioTheme.colors.FocusBackground,
                focusedContentColor = NuvioTheme.colors.FocusContent
            ),
            border = ClickableSurfaceDefaults.border(
                border = Border(
                    border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                    shape = RoundedCornerShape(NuvioTheme.radii.sm)
                ),
                focusedBorder = Border(
                    border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                    shape = RoundedCornerShape(NuvioTheme.radii.sm)
                )
            ),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(NuvioTheme.radii.sm)),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f)
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = NuvioTheme.spacing.sm),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = (if (cell.continuesBefore) "‹ " else "") + (p?.title ?: "No listings"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (p == null) NuvioTheme.colors.TextTertiary else Color.Unspecified,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (p != null) {
                    Text(
                        text = "${fmt(p.startMs)} – ${fmt(p.endMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NuvioTheme.colors.TextTertiary,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
