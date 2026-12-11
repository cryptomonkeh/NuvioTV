package com.nuvio.tv.data.livetv

import com.nuvio.app.features.iptv.IptvEpgRepository
import com.nuvio.app.features.iptv.IptvMergedChannel
import com.nuvio.app.features.iptv.IptvRepository
import com.nuvio.app.features.iptv.IptvSportFixtureRules
import com.nuvio.app.features.iptv.IptvSportFixtures
import com.nuvio.app.features.iptv.IptvSportMatch
import com.nuvio.app.features.iptv.IptvWallProgramme
import com.nuvio.app.features.livescores.LiveCompetition
import com.nuvio.app.features.livescores.LiveMatch
import com.nuvio.app.features.livescores.LiveScoreCatalog
import com.nuvio.app.features.livescores.LiveScoreSettingsRepository
import com.nuvio.app.features.livescores.LiveTeam
import com.nuvio.app.features.livescores.MatchPhase
import com.nuvio.app.features.livescores.teamNameKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import javax.inject.Singleton

/** A channel that shows a match. [channelId] is the guide's channel id, so playing it is the same as from the guide. */
data class SportChannel(
    val channelId: String,
    val name: String,
    val programme: String,
    val maybe: Boolean,
    val onNow: Boolean,
)

data class SportMatch(val match: LiveMatch, val channels: List<SportChannel>, val favourite: Boolean)

data class SportSection(val title: String, val matches: List<SportMatch>)

data class SportsDay(
    val day: LocalDate,
    val sections: List<SportSection>,
    /** Some leagues have not answered yet. */
    val loading: Boolean,
)

/**
 * The Sports tab, from Nuvio HTPC's sports hub: fixtures and scores of the chosen leagues (ESPN, no key needed),
 * each with the channels in the user's own guide that show it ([IptvSportMatch.candidatesFor]).
 */
@Singleton
class LiveTvSports @Inject constructor(private val repository: LiveTvRepository) {

    companion object {
        /** Shown until the user picks their own leagues: the big US leagues plus the most-watched football. */
        val STARTER_LEAGUES = setOf("nfl", "nba", "nhl", "mlb", "ncaaf", "ufc", "eng.1", "uefa.champions", "usa.1")
        private const val HOUR = 3_600_000L
    }

    /** The leagues the tab shows: the user's pick, else Live Scores' followed ones, else [STARTER_LEAGUES]. */
    val leagueKeys: Flow<Set<String>> = combine(
        IptvRepository.settings.map { it.sportLeagues }.distinctUntilChanged(),
        LiveScoreSettingsRepository.state.map { it.followed }.distinctUntilChanged(),
    ) { chosen, followed -> chosen ?: followed.ifEmpty { STARTER_LEAGUES } }

    val favouriteTeams: Flow<List<LiveTeam>> = LiveScoreSettingsRepository.state.map { it.favourites }.distinctUntilChanged()

    /** Every league the picker offers (ESPN-backed only), in catalogue order. */
    val allLeagues: List<LiveCompetition> = LiveScoreCatalog.competitions.filter { it.espnPath != null }

    fun leagues(keys: Set<String>): List<LiveCompetition> = IptvSportFixtureRules.leagues(keys, emptySet())

    fun setLeagues(keys: Set<String>) = IptvRepository.setSportLeagues(keys)

    fun ensureLoaded() = LiveScoreSettingsRepository.ensureLoaded()

    fun toggleFavouriteTeam(team: LiveTeam) {
        val current = LiveScoreSettingsRepository.state.value.favourites
        if (current.any { it.sport == team.sport && it.id == team.id }) LiveScoreSettingsRepository.removeFavourite(team)
        else LiveScoreSettingsRepository.addFavourite(team)
    }

    fun days(today: LocalDate): List<LocalDate> = IptvSportFixtureRules.days(today)

    suspend fun keepFresh(leagues: List<LiveCompetition>, day: LocalDate) = IptvSportFixtures.keepFresh(leagues, day)

    suspend fun prefetch(leagues: List<LiveCompetition>, today: LocalDate, around: LocalDate, zone: ZoneId) =
        IptvSportFixtures.prefetch(leagues, IptvSportFixtureRules.days(today), around, zone)

    /** Changes when one of [day]'s own fetches lands. */
    fun dayVersion(leagues: List<LiveCompetition>, day: LocalDate): Flow<List<Long>> =
        IptvSportFixtures.loaded.map { IptvSportFixtures.dayVersion(leagues, day, it) }.distinctUntilChanged()

    /** [day]'s matches grouped for the tab: your teams, live now, each kick-off time, then results. */
    fun build(
        leagues: List<LiveCompetition>,
        day: LocalDate,
        now: Long,
        favourites: List<LiveTeam>,
        favouriteChannelIds: Set<String>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SportsDay {
        val matches = IptvSportFixtures.day(leagues, day, zone)
        val loading = !IptvSportFixtures.settled(leagues, day)
        if (matches.isEmpty()) return SportsDay(day, emptyList(), loading)

        val pool = repository.pool()
        val idOf = java.util.IdentityHashMap<IptvMergedChannel, String>(pool.size * 2)
        pool.forEach { idOf[it.channel] = it.id }
        val starts = matches.mapNotNull { it.startEpochMs }
        val programmes = if (starts.isEmpty()) emptyList() else {
            val from = minOf(starts.min(), now) - 3 * HOUR
            val to = starts.max() + 3 * HOUR
            val found = ArrayList<IptvWallProgramme>()
            for (entry in pool) {
                val guide = entry.channel.sources.firstNotNullOfOrNull { s ->
                    IptvEpgRepository.guideEntries(entry.playlist, s).takeIf { it.isNotEmpty() }
                }.orEmpty()
                guide.forEach { if (it.endMs > from && it.startMs < to) found += IptvWallProgramme(entry.channel, it) }
            }
            found
        }
        val usual = pool.filter { it.id in favouriteChannelIds }.map { it.channel.primary.uid }
        val names = IptvSportMatch.ChannelNames.of(pool.map { it.channel })
        val favKeys = favourites.mapTo(HashSet()) { teamNameKey(it.name) }

        fun channelsFor(match: LiveMatch): List<SportChannel> =
            if (match.phase == MatchPhase.Finished || match.phase == MatchPhase.Postponed) emptyList()
            else IptvSportMatch.candidatesFor(match, programmes, now, usual, names = names).mapNotNull { c ->
                val ch = c.programme.channel
                val id = idOf[ch] ?: return@mapNotNull null
                SportChannel(
                    channelId = id,
                    name = ch.primary.name.ifBlank { "Channel ${ch.primary.num}" },
                    programme = c.programme.entry.title,
                    maybe = c.level == IptvSportMatch.Level.Maybe,
                    onNow = c.programme.onNow(now),
                )
            }

        fun ui(m: LiveMatch) = SportMatch(
            match = m,
            channels = channelsFor(m),
            favourite = teamNameKey(m.home.name) in favKeys || teamNameKey(m.away.name) in favKeys,
        )

        val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        fun live(m: LiveMatch) = m.phase == MatchPhase.Live || m.phase == MatchPhase.HalfTime
        fun over(m: LiveMatch) = m.phase == MatchPhase.Finished || m.phase == MatchPhase.Postponed
        fun slot(m: LiveMatch) = m.startEpochMs?.takeIf { it > 0 }
            ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(clock) } ?: "Time to be confirmed"

        val all = matches.map(::ui)
        val sections = buildList {
            val mine = all.filter { it.favourite }
            if (mine.isNotEmpty()) add(SportSection("Your teams", mine))
            val rest = all.filterNot { it.favourite }
            rest.filter { live(it.match) }.takeIf { it.isNotEmpty() }?.let { add(SportSection("Live now", it)) }
            rest.filter { it.match.phase == MatchPhase.Before }
                .sortedBy { it.match.startEpochMs ?: Long.MAX_VALUE }
                .groupBy { slot(it.match) }
                .forEach { (time, group) -> add(SportSection(time, group)) }
            rest.filter { over(it.match) }.takeIf { it.isNotEmpty() }?.let { add(SportSection("Results", it)) }
        }
        return SportsDay(day, sections, loading)
    }
}
