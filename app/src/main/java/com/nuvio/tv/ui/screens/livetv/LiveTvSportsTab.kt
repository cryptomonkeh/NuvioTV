package com.nuvio.tv.ui.screens.livetv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.app.features.livescores.LiveCompetition
import com.nuvio.app.features.livescores.LiveMatch
import com.nuvio.app.features.livescores.LiveTeam
import com.nuvio.app.features.livescores.MatchPhase
import com.nuvio.tv.data.livetv.SportMatch
import com.nuvio.tv.ui.theme.NuvioTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SHORT_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d", Locale.getDefault())

private fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    today.plusDays(1) -> "Tomorrow"
    else -> day.format(SHORT_DAY)
}

/**
 * The Sports tab: a day strip, then that day's matches in the chosen leagues with live scores, each with the
 * channels in the user's guide that show it. Select on a match plays the best channel.
 */
@Composable
internal fun LiveTvSportsTab(
    state: SportsUiState?,
    onDay: (LocalDate) -> Unit,
    onLeagues: (Set<String>) -> Unit,
    onToggleTeam: (LiveTeam) -> Unit,
    onPlay: (channelId: String) -> Unit,
) {
    if (state == null) {
        Text("Loading sports…", style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary)
        return
    }
    var picking by remember { mutableStateOf(false) }
    BackHandler(enabled = picking) { picking = false }
    if (picking) {
        LeaguePicker(
            all = state.allLeagues,
            chosen = state.leagueKeys,
            onDone = { keys ->
                onLeagues(keys)
                picking = false
            },
        )
        return
    }

    val todayRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { todayRequester.requestFocus() } }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                items(state.days, key = { it.toString() }) { d ->
                    GuideChip(
                        text = dayLabel(d, state.today),
                        selected = d == state.day,
                        onClick = { onDay(d) },
                        modifier = if (d == state.day) Modifier.focusRequester(todayRequester) else Modifier
                    )
                }
            }
            PanelButton(text = "Leagues (${state.leagueKeys.size})") { picking = true }
        }
        Spacer(Modifier.height(NuvioTheme.spacing.md))

        val result = state.result
        val favouriteKeys = remember(state.favouriteTeams) { state.favouriteTeams.map { it.sport to it.id }.toSet() }
        when {
            state.leagueKeys.isEmpty() -> EmptyNote(
                "No leagues picked",
                "Press Leagues and pick the sports you watch. Their matches show here with the channels showing them."
            )
            result == null || (result.sections.isEmpty() && result.loading) -> EmptyNote("Loading", "Looking up the fixtures…")
            result.sections.isEmpty() -> EmptyNote(
                "Nothing on",
                if (state.day == state.today) "No matches in your leagues today." else "No matches in your leagues on ${dayLabel(state.day, state.today)}."
            )
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
                result.sections.forEach { section ->
                    item(key = "h:" + section.title) {
                        Text(
                            text = "${section.title} · ${section.matches.size} ${if (section.matches.size == 1) "match" else "matches"}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = NuvioTheme.colors.TextPrimary,
                            modifier = Modifier.padding(top = NuvioTheme.spacing.sm)
                        )
                    }
                    items(section.matches, key = { section.title + "|" + it.match.feed + it.match.id }) { m ->
                        MatchRow(
                            item = m,
                            favouriteKeys = favouriteKeys,
                            onPlay = onPlay,
                            onToggleTeam = onToggleTeam,
                        )
                    }
                }
                if (result.loading) item(key = "more") {
                    Text("Loading more…", style = MaterialTheme.typography.labelMedium, color = NuvioTheme.colors.TextTertiary)
                }
            }
        }
    }
}

@Composable
private fun EmptyNote(title: String, body: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = NuvioTheme.spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = NuvioTheme.colors.TextPrimary)
        Spacer(Modifier.height(NuvioTheme.spacing.xs))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = NuvioTheme.colors.TextSecondary)
    }
}

private fun LiveMatch.isLive() = phase == MatchPhase.Live || phase == MatchPhase.HalfTime

private fun LiveMatch.statusText(): String = when (phase) {
    MatchPhase.Live -> clock?.takeIf { it.isNotBlank() } ?: "Live"
    MatchPhase.HalfTime -> "Half-time"
    MatchPhase.Finished -> "Full time"
    MatchPhase.Postponed -> "Postponed"
    MatchPhase.Before -> startEpochMs?.let {
        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT))
    } ?: "Time to be confirmed"
}

@Composable
private fun MatchRow(
    item: SportMatch,
    favouriteKeys: Set<Pair<Any, String>>,
    onPlay: (String) -> Unit,
    onToggleTeam: (LiveTeam) -> Unit,
) {
    val m = item.match
    val showScore = m.phase != MatchPhase.Before && m.homeScore != null && m.awayScore != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (m.isLive()) NuvioTheme.colors.SurfaceVariant else NuvioTheme.colors.BackgroundCard,
                RoundedCornerShape(NuvioTheme.radii.md)
            )
            .padding(horizontal = NuvioTheme.spacing.md, vertical = NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = listOfNotNull(m.competitionName, m.statusText()).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = if (m.isLive()) NuvioTheme.colors.Error else NuvioTheme.colors.TextTertiary,
                maxLines = 1
            )
            Text(
                text = if (showScore) "${m.home.name}  ${m.homeScore} – ${m.awayScore}  ${m.away.name}"
                else (m.headline ?: "${m.home.name}  v  ${m.away.name}"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = NuvioTheme.colors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val where = when {
                item.channels.isNotEmpty() -> null
                m.phase == MatchPhase.Finished || m.phase == MatchPhase.Postponed -> m.result
                m.broadcasts.isNotEmpty() -> "On ${m.broadcasts.joinToString(", ")} · not found in your channels"
                else -> "Not found in your channels"
            }
            where?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = NuvioTheme.colors.TextSecondary, maxLines = 1)
            }
        }
        Spacer(Modifier.width(NuvioTheme.spacing.md))
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            item.channels.take(3).forEachIndexed { i, ch ->
                val label = (if (i == 0) "▶ Watch on " else "") + ch.name + (if (ch.maybe) " (maybe)" else "")
                PanelButton(text = label) { onPlay(ch.channelId) }
            }
            if (m.home.id.isNotBlank() && m.away.id.isNotBlank()) {
                listOf(m.home, m.away).forEach { team ->
                    val on = (team.sport to team.id) in favouriteKeys
                    GuideChip(
                        text = (if (on) "★ " else "☆ ") + team.shortName,
                        selected = on,
                        onClick = { onToggleTeam(team) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LeaguePicker(all: List<LiveCompetition>, chosen: Set<String>, onDone: (Set<String>) -> Unit) {
    var picked by remember(chosen) { mutableStateOf(chosen) }
    val doneRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { doneRequester.requestFocus() } }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pick your leagues", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = NuvioTheme.colors.TextPrimary)
                Text(
                    "Their fixtures and live scores show on the Sports tab. Press a league to add or remove it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
            PanelButton(text = "Done (${picked.size})", modifier = Modifier.focusRequester(doneRequester)) { onDone(picked) }
        }
        all.groupBy { it.sport }.forEach { (sport, leagues) ->
            Text(sport.label, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextSecondary)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                leagues.forEach { c ->
                    val on = c.key in picked
                    GuideChip(
                        text = (if (on) "✓ " else "") + c.name,
                        selected = on,
                        onClick = { picked = if (on) picked - c.key else picked + c.key }
                    )
                }
            }
        }
        Box(Modifier.height(NuvioTheme.spacing.xl))
    }
}
