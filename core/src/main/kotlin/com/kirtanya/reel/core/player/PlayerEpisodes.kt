package com.kirtanya.reel.core.player

import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.tmdb.Episode
import com.kirtanya.reel.core.tmdb.SeasonSummary
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A season chip on the player's Episodes page: "Season 2" (or the season's own name for specials). */
data class PlayerSeasonChip(val number: Int, val label: String, val selected: Boolean)

/**
 * One episode on the player's Episodes page: [title] "3 · The Rains of Castamere", [detail] "52 min · Watched".
 * [playable] false = not out yet (shown, dimmed, takes no pick).
 */
data class PlayerEpisodeRow(
    val episode: EpisodeNumber,
    val title: String,
    val detail: String,
    val current: Boolean,
    val playable: Boolean,
) {
    val key: String get() = "ep:${episode.season}:${episode.episode}"
}

/**
 * What the Episodes page shows: [seasons] chips (empty for a one-season show, nothing to pick), the shown season's
 * [rows], or [note] while it loads / when TMDB had nothing.
 */
data class PlayerEpisodePage(val seasons: List<PlayerSeasonChip>, val season: Int, val rows: List<PlayerEpisodeRow>, val note: String?)

/**
 * The player's Episodes page: every season and episode of the playing show, so another episode can be picked
 * without leaving the player (like the big streaming apps). Pure so it can be tested; the panel only draws it.
 */
object PlayerEpisodes {
    const val LOADING = "Loading episodes…"
    const val NONE = "No episode list for this season"

    private val AIRS = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
    private val AIRS_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    /**
     * [episodes] null = still loading. [watched] / [leftMin] look up the user's history per episode;
     * [lastAired] is the show's latest aired episode, the fallback when an episode has no air date.
     */
    fun page(
        seasons: List<SeasonSummary>,
        season: Int,
        episodes: List<Episode>?,
        current: EpisodeNumber,
        today: LocalDate,
        watched: (EpisodeNumber) -> Boolean = { false },
        leftMin: (EpisodeNumber) -> Int? = { null },
        lastAired: Pair<Int, Int>? = null,
    ): PlayerEpisodePage {
        val listed = seasonsToList(seasons, current)
        val chips = if (listed.size < 2) emptyList() else listed.map { PlayerSeasonChip(it.number, chipLabel(it), it.number == season) }
        if (episodes == null) return PlayerEpisodePage(chips, season, emptyList(), LOADING)
        val rows = episodes.sortedBy { it.number }.map { e -> row(e, current, today, watched, leftMin, lastAired) }
        return PlayerEpisodePage(chips, season, rows, if (rows.isEmpty()) NONE else null)
    }

    /** Regular seasons in order, specials last; the playing season always there (TMDB may not list it yet). */
    fun seasonsToList(seasons: List<SeasonSummary>, current: EpisodeNumber): List<SeasonSummary> {
        val withEpisodes = seasons.filter { it.episodeCount > 0 || it.number == current.season }
        val regular = withEpisodes.filter { it.number > 0 }.sortedBy { it.number }
        val specials = withEpisodes.filter { it.number == 0 }
        val out = regular + specials
        return if (out.any { it.number == current.season }) out
        else (out + SeasonSummary(current.season, "Season ${current.season}", 0, null, null)).sortedBy { if (it.number == 0) Int.MAX_VALUE else it.number }
    }

    /** "Season 2"; specials keep TMDB's name ("Specials"). Short on purpose: the chips sit in a 340 dp panel. */
    fun chipLabel(s: SeasonSummary): String = if (s.number == 0) s.name.ifBlank { "Specials" } else "Season ${s.number}"

    private fun row(
        e: Episode,
        current: EpisodeNumber,
        today: LocalDate,
        watched: (EpisodeNumber) -> Boolean,
        leftMin: (EpisodeNumber) -> Int?,
        lastAired: Pair<Int, Int>?,
    ): PlayerEpisodeRow {
        val n = EpisodeNumber(e.season, e.number)
        val isCurrent = n == current
        val airDate = e.airDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val aired = if (airDate != null) !airDate.isAfter(today) else com.kirtanya.reel.core.playback.hasAired(n, lastAired)
        val title = if (e.name.isBlank() || e.name == "Episode ${e.number}") "Episode ${e.number}" else "${e.number} · ${e.name}"
        val status = when {
            isCurrent -> "Playing"
            !aired -> airDate?.let { "Airs " + (if (it.year == today.year) AIRS else AIRS_YEAR).format(it) } ?: "Not out yet"
            watched(n) -> "Watched"
            else -> leftMin(n)?.takeIf { it > 0 }?.let { "$it min left" }
        }
        // Runtime first (how long it is), then where the user is with it.
        val runtime = e.runtimeMin?.takeIf { it > 0 && aired }?.let { "$it min" }
        val detail = listOfNotNull(runtime, status).joinToString(" · ")
        return PlayerEpisodeRow(n, title, detail, isCurrent, playable = aired && !isCurrent)
    }
}
