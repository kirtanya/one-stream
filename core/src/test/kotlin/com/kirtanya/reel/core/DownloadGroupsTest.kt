package com.kirtanya.reel.core

import com.kirtanya.reel.core.library.DownloadColumns
import com.kirtanya.reel.core.library.DownloadGroups
import com.kirtanya.reel.core.library.DownloadOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DownloadGroupsTest {
    private data class Row(val id: String, val origin: DownloadOrigin?)
    private fun ep(id: String, show: Int, s: Int?, e: Int?) = Row(id, DownloadOrigin("tv", show, s, e, "Show $show · S$s E$e"))
    private fun film(id: String) = Row(id, DownloadOrigin("movie", 9, label = "A film"))
    private fun group(rows: List<Row>) = DownloadGroups.group(rows, { it.id }, { it.origin })

    @Test fun episodesOfOneShowBecomeOneRowAtTheFirstOnesPlace() {
        val rows = listOf(film("f"), ep("b", 1, 1, 2), Row("link", null), ep("a", 1, 1, 1), ep("c", 1, 2, 1))
        val out = group(rows)
        assertEquals(listOf("f", "show:1", "link"), out.map { it.key })
        val show = assertIs<DownloadGroups.Show<Row>>(out[1])
        assertEquals("Show 1", show.name)
        assertEquals(listOf(1, 2), show.seasons.map { it.number })
        assertEquals(listOf("a", "b"), show.seasons[0].items.map { it.id })
    }

    @Test fun aShowWithOneDownloadStaysAPlainRow() {
        val out = group(listOf(ep("a", 1, 1, 1), ep("x", 2, 1, 1), ep("y", 2, 1, 2)))
        assertEquals(listOf("a", "show:2"), out.map { it.key })
    }

    @Test fun seasonPacksAndUnknownSeasonsGoLast() {
        val show = assertIs<DownloadGroups.Show<Row>>(group(listOf(ep("n", 1, null, null), ep("p", 1, 2, null), ep("e", 1, 2, 3)))[0])
        assertEquals(listOf(2, null), show.seasons.map { it.number })
        assertEquals(listOf("e", "p"), show.seasons[0].items.map { it.id })
    }

    @Test fun focusOrderOpensOnlyOpenShows() {
        val out = group(listOf(ep("a", 1, 1, 1), ep("b", 1, 1, 2), film("f")))
        assertEquals(listOf("show:1", "f"), DownloadGroups.focusOrder(out, emptySet()) { it.id })
        assertEquals(listOf("show:1", "a", "b", "f"), DownloadGroups.focusOrder(out, setOf(1)) { it.id })
    }

    @Test fun wording() {
        assertEquals("Season 1 · 8 episodes · 3 ready", DownloadGroups.summary(listOf(1), 8, 3))
        assertEquals("2 seasons · 14 episodes · all ready", DownloadGroups.summary(listOf(1, 2), 14, 14))
        assertEquals("2 seasons · 2 episodes", DownloadGroups.summary(listOf(1, null), 2, 0))
        assertEquals("Season 2 · 1 episode", DownloadGroups.seasonTitle(2, 1))
        assertEquals("The Night Manager", DownloadGroups.showName("The Night Manager · S2 E6"))
    }
}

class DownloadColumnsTest {
    private data class Row(val id: String, val origin: DownloadOrigin?, val busy: Boolean)
    private fun ep(id: String, s: Int, e: Int, busy: Boolean) = Row(id, DownloadOrigin("tv", 1, s, e, "Northline · S$s E$e"), busy)
    private fun split(rows: List<Row>) = DownloadColumns.split(rows, { it.busy }, { it.id }) { it.origin }

    @Test fun eachColumnGroupsItsOwnEpisodes() {
        val rows = listOf(ep("a", 1, 1, false), ep("b", 1, 2, false), ep("c", 1, 3, false), ep("d", 2, 1, true), ep("e", 2, 2, true))
        val cols = split(rows)
        val left = assertIs<DownloadGroups.Show<Row>>(cols.downloading.single())
        val right = assertIs<DownloadGroups.Show<Row>>(cols.downloaded.single())
        assertEquals(listOf("d", "e"), left.items.map { it.id })
        assertEquals(listOf("a", "b", "c"), right.items.map { it.id })
        // Both rows are focusable on the same page: their keys must differ.
        assertEquals(listOf("dl:show:1", "done:show:1"), listOf(left.key, right.key))
    }

    @Test fun aShowWithOneEpisodeInAColumnIsAPlainRowThere() {
        val cols = split(listOf(ep("a", 1, 1, false), ep("b", 1, 2, false), ep("d", 2, 1, true)))
        assertEquals(listOf("d"), cols.downloading.map { it.key })
        assertIs<DownloadGroups.Single<Row>>(cols.downloading.single())
        assertIs<DownloadGroups.Show<Row>>(cols.downloaded.single())
    }

    @Test fun rowLabels() {
        assertEquals("Northline · Season 2 · Episode 1", DownloadColumns.rowLabel(DownloadOrigin("tv", 1, 2, 1, "Northline · S2 E1")))
        assertEquals("Dune: Part Two", DownloadColumns.rowLabel(DownloadOrigin("movie", 5, label = "Dune: Part Two")))
        assertEquals("Season pack", DownloadColumns.rowLabel(DownloadOrigin("tv", 1, 2, null, "Season pack")))
        assertNull(DownloadColumns.rowLabel(null))
        assertEquals("Episode 2", DownloadColumns.episodeLabel(DownloadOrigin("tv", 1, 1, 2, "Northline · S1 E2"), "x.mkv"))
        assertEquals("x.mkv", DownloadColumns.episodeLabel(null, "x.mkv"))
    }

    @Test fun groupSummaries() {
        assertEquals("Season 2 · 2 episodes", DownloadColumns.groupSummary(listOf(2), 2))
        assertEquals("2 seasons · 5 episodes", DownloadColumns.groupSummary(listOf(1, 2), 5))
        assertEquals("1 season · 3 episodes", DownloadColumns.groupSummary(listOf(null), 3))
    }

    @Test fun remoteFollowsItsRowOrTheNeighbourInTheSameColumn() {
        val cols = listOf(listOf("all", "a", "b"), listOf("c", "d"))
        // Still on the page (it moved columns): follow it.
        assertEquals("b", DownloadColumns.focusTarget(cols, "b", 0, 2))
        // Gone: the row now at its place, clamped to the end of the same column.
        assertEquals("b", DownloadColumns.focusTarget(cols, "x", 0, 2))
        assertEquals("d", DownloadColumns.focusTarget(cols, "x", 1, 5))
        // Its column is empty now: the other column's first.
        assertEquals("c", DownloadColumns.focusTarget(listOf(emptyList(), listOf("c", "d")), "x", 0, 0))
        assertNull(DownloadColumns.focusTarget(listOf(emptyList(), emptyList()), null, 0, 0))
    }
}
