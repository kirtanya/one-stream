package com.kirtanya.reel.core

import com.kirtanya.reel.core.player.SourceFilter
import com.kirtanya.reel.core.sources.Quality
import com.kirtanya.reel.core.sources.Source
import com.kirtanya.reel.core.sources.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The TV title page's language drop-down and addon tabs. */
class SourceFilterTest {
    private fun src(name: String, provider: String, n: Int = name.hashCode()) = Source(
        kind = SourceKind.TORRENT, title = name, provider = provider, quality = Quality(resolution = 1080), infoHash = "%040x".format(n and 0x7fffffff),
    )

    private val plain = src("Film.2024.1080p.WEB", "Torrentio")
    private val hindi = src("Film.2024.1080p.Hindi.WEB", "MediaFusion")
    private val dual = src("Film.2024.1080p.Hindi.English.WEB", "Torrentio")
    private val multi = src("Film.2024.1080p.MULTI.WEB", "Comet")
    private val all = listOf(plain, hindi, dual, multi)

    @Test fun anUnnamedReleaseIsInTheOriginalLanguageAndMultiIsInEvery() {
        assertTrue(SourceFilter.speaks(plain, "English", original = "English"))
        assertFalse(SourceFilter.speaks(plain, "Hindi", original = "English"))
        assertFalse(SourceFilter.speaks(plain, "English", original = null))
        assertTrue(SourceFilter.speaks(multi, "Hindi", original = "English"))
        assertTrue(SourceFilter.speaks(dual, "English", original = "English"))
        assertFalse(SourceFilter.speaks(hindi, "English", original = "English"))
        assertTrue(SourceFilter.speaks(hindi, SourceFilter.ANY, original = "English"))
    }

    @Test fun theDropDownListsPreferredLanguagesWithCountsThenAny() {
        val options = SourceFilter.languages(all, listOf("English", "Hindi"), original = "English")
        assertEquals(listOf("English", "Hindi", SourceFilter.ANY), options.map { it.language })
        assertEquals(listOf(3, 3, 4), options.map { it.count })
        assertEquals("Preferred · original", options[0].note)
        assertEquals("Preferred", options[1].note)
        assertNull(options[2].note)
        assertEquals("English", SourceFilter.defaultLanguage(options))
    }

    @Test fun thePageOpensOnAnyLanguageWhenNoPreferredOneHasSources() {
        val options = SourceFilter.languages(listOf(hindi), listOf("English"), original = "Korean".let { SourceFilter.originalName("ko") })
        assertEquals(SourceFilter.ANY, SourceFilter.defaultLanguage(options))
        assertEquals(SourceFilter.ANY, SourceFilter.defaultLanguage(SourceFilter.languages(emptyList(), listOf("English", "Hindi"), "English")))
    }

    @Test fun tabsAreAllThenEachAddonByNameWithCounts() {
        val tabs = SourceFilter.tabs(all)
        assertEquals(listOf("All" to 4, "Comet" to 1, "MediaFusion" to 1, "Torrentio" to 2), tabs.map { it.provider to it.count })
        assertEquals(listOf(plain, dual), SourceFilter.apply(all, "English", "Torrentio", original = "English"))
        assertEquals(listOf(hindi, dual, multi), SourceFilter.apply(all, "Hindi", SourceFilter.ALL, original = "English"))
    }

    @Test fun aTabThatLostItsSourcesFallsBackToAll() {
        val englishTabs = SourceFilter.tabs(SourceFilter.apply(all, "English", SourceFilter.ALL, "English"))
        assertEquals(SourceFilter.ALL, SourceFilter.effectiveProvider("MediaFusion", englishTabs))
        assertEquals("Comet", SourceFilter.effectiveProvider("Comet", englishTabs))
    }

    @Test fun leftAndRightStepThroughTheTabsAndStopAtTheEnds() {
        val tabs = SourceFilter.tabs(all)
        assertEquals("Comet", SourceFilter.step(tabs, SourceFilter.ALL, 1))
        assertEquals("Torrentio", SourceFilter.step(tabs, "MediaFusion", 1))
        assertNull(SourceFilter.step(tabs, "Torrentio", 1))
        assertEquals(SourceFilter.ALL, SourceFilter.step(tabs, "Comet", -1))
        assertNull(SourceFilter.step(tabs, SourceFilter.ALL, -1))
    }
}
