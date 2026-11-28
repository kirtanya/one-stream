package com.kirtanya.reel.core

import com.kirtanya.reel.core.library.BulkDownload
import com.kirtanya.reel.core.library.BulkQuality
import com.kirtanya.reel.core.library.EpisodeOffer
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.sources.Quality
import com.kirtanya.reel.core.sources.Source
import com.kirtanya.reel.core.sources.SourceKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BulkDownloadTest {
    private fun torrent(name: String, res: Int?, hash: String = name) =
        Source(kind = SourceKind.TORRENT, title = name, provider = "p", quality = Quality(resolution = res), infoHash = hash)

    private val s1 = (1..5).map { EpisodeNumber(1, it) }

    @Test fun offerMarksWhatIsDoneRunningOrNotOutYet() {
        val offered = BulkDownload.offer(s1, aired = { it.episode <= 4 }, downloaded = setOf("s1e1"), downloading = setOf("s1e2"))
        assertEquals(listOf(EpisodeOffer.DOWNLOADED, EpisodeOffer.DOWNLOADING, EpisodeOffer.NEW, EpisodeOffer.NEW, EpisodeOffer.NOT_AIRED), offered.map { it.offer })
        assertEquals(setOf(EpisodeNumber(1, 3), EpisodeNumber(1, 4)), BulkDownload.defaultSelection(offered))
    }

    @Test fun fullHdFallsBackTo720ThenToTheTopPick() {
        val ranked = listOf(torrent("4k", 2160), torrent("720", 720), torrent("1080", 1080))
        assertEquals("1080", BulkDownload.pick(ranked, BulkQuality.FHD, emptySet())?.title)
        assertEquals("720", BulkDownload.pick(ranked.filter { it.title != "1080" }, BulkQuality.FHD, emptySet())?.title)
        assertEquals("4k", BulkDownload.pick(listOf(torrent("4k", 2160), torrent("sd", 480)), BulkQuality.FHD, emptySet())?.title)
        assertEquals("720", BulkDownload.pick(ranked, BulkQuality.HD, emptySet())?.title)
        assertEquals("4k", BulkDownload.pick(ranked, BulkQuality.BEST, emptySet())?.title)
    }

    @Test fun twoEpisodesNeverShareATorrent() {
        val ranked = listOf(torrent("pack", 1080, "ABC"), torrent("single", 1080, "def"))
        assertEquals("single", BulkDownload.pick(ranked, BulkQuality.FHD, setOf("abc"))?.title)
        assertNull(BulkDownload.pick(ranked, BulkQuality.FHD, setOf("abc", "def")))
    }

    @Test fun servicesAndExtrasAreNeverPicked() {
        val ranked = listOf(
            Source(kind = SourceKind.EXTERNAL, title = "service", provider = "p", quality = Quality(1080)),
            torrent("trailer", 1080).copy(extra = "Trailer"),
            torrent("real", 720),
        )
        assertEquals("real", BulkDownload.pick(ranked, BulkQuality.FHD, emptySet())?.title)
    }

    @Test fun startSeasonFollowsWhatIsDownloaded() {
        val sizes = mapOf(1 to 3, 2 to 4)
        assertEquals(1, BulkDownload.startSeason(listOf(1, 2), emptyList(), sizes::get))
        assertEquals(1, BulkDownload.startSeason(listOf(1, 2), listOf(EpisodeNumber(1, 1)), sizes::get))
        assertEquals(2, BulkDownload.startSeason(listOf(1, 2), (1..3).map { EpisodeNumber(1, it) }, sizes::get))
        assertEquals(2, BulkDownload.startSeason(listOf(1, 2), (1..4).map { EpisodeNumber(2, it) }, sizes::get))
    }

    @Test fun summaryNamesSeasonsOnlyWhenThereAreSeveral() {
        assertEquals("1 episode", BulkDownload.summary(listOf(EpisodeNumber(1, 1))))
        assertEquals("3 episodes · S1, S2", BulkDownload.summary(listOf(EpisodeNumber(2, 1), EpisodeNumber(1, 1), EpisodeNumber(1, 2))))
    }
}
