package com.kirtanya.reel.core

import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.player.PlayerEpisodes
import com.kirtanya.reel.core.tmdb.Episode
import com.kirtanya.reel.core.tmdb.SeasonSummary
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlayerEpisodesTest {
    private val today = LocalDate.of(2026, 12, 5)
    private val seasons = listOf(
        SeasonSummary(1, "Season 1", 3, null, 2024),
        SeasonSummary(2, "Season 2", 3, null, 2026),
        SeasonSummary(0, "Specials", 2, null, null),
    )
    private fun ep(s: Int, n: Int, air: String?, name: String = "Name $n", min: Int? = 45) = Episode(s, n, name, "", null, air, min)
    private val s2 = listOf(
        ep(2, 2, "2026-11-20"),
        ep(2, 1, "2026-11-13"),
        ep(2, 3, "2026-12-11"),
    )

    @Test fun `season chips in order with specials last and the shown one picked`() {
        val page = PlayerEpisodes.page(seasons, 2, s2, EpisodeNumber(2, 1), today)
        assertEquals(listOf("Season 1", "Season 2", "Specials"), page.seasons.map { it.label })
        assertEquals(listOf(false, true, false), page.seasons.map { it.selected })
    }

    @Test fun `one season shows no chips`() {
        val page = PlayerEpisodes.page(listOf(SeasonSummary(1, "Season 1", 8, null, null)), 1, emptyList(), EpisodeNumber(1, 1), today)
        assertTrue(page.seasons.isEmpty())
    }

    @Test fun `playing season is listed even when TMDB has not got it yet`() {
        val list = PlayerEpisodes.seasonsToList(seasons.take(1), EpisodeNumber(3, 1))
        assertEquals(listOf(1, 3), list.map { it.number })
    }

    @Test fun `episodes in order with playing, watched, part watched and upcoming`() {
        val page = PlayerEpisodes.page(
            seasons, 2, s2 + ep(2, 4, null), EpisodeNumber(2, 2), today,
            watched = { it == EpisodeNumber(2, 1) },
            leftMin = { if (it == EpisodeNumber(2, 1)) 10 else null },
            lastAired = 2 to 2,
        )
        assertEquals(listOf("1 · Name 1", "2 · Name 2", "3 · Name 3", "4 · Name 4"), page.rows.map { it.title })
        assertEquals(listOf("45 min · Watched", "45 min · Playing", "Airs 11 Dec", "Not out yet"), page.rows.map { it.detail })
        assertEquals(listOf(true, false, false, false), page.rows.map { it.playable })
        assertTrue(page.rows[1].current)
    }

    @Test fun `minutes left for a started episode`() {
        val page = PlayerEpisodes.page(seasons, 2, s2, EpisodeNumber(1, 3), today, leftMin = { if (it.episode == 2) 12 else null })
        assertEquals("45 min · 12 min left", page.rows[1].detail)
        assertEquals("45 min", page.rows[0].detail)
    }

    @Test fun `next year's date carries the year`() {
        val page = PlayerEpisodes.page(seasons, 2, listOf(ep(2, 1, "2027-01-08")), EpisodeNumber(1, 3), today)
        assertEquals("Airs 8 Jan 2027", page.rows[0].detail)
        assertFalse(page.rows[0].playable)
    }

    @Test fun `generic names and missing runtime stay short`() {
        val page = PlayerEpisodes.page(seasons, 2, listOf(ep(2, 1, "2026-01-01", name = "Episode 1", min = null)), EpisodeNumber(1, 3), today)
        assertEquals("Episode 1", page.rows[0].title)
        assertEquals("", page.rows[0].detail)
    }

    @Test fun `loading and empty`() {
        assertEquals(PlayerEpisodes.LOADING, PlayerEpisodes.page(seasons, 2, null, EpisodeNumber(2, 1), today).note)
        assertEquals(PlayerEpisodes.NONE, PlayerEpisodes.page(seasons, 2, emptyList(), EpisodeNumber(2, 1), today).note)
    }
}
