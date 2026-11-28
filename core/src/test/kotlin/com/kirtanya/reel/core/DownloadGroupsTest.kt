package com.kirtanya.reel.core

import com.kirtanya.reel.core.library.DownloadGroups
import com.kirtanya.reel.core.library.DownloadOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
