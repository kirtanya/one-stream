package com.kirtanya.reel.core.library

import com.kirtanya.reel.core.homedisk.DownloadPlacement
import com.kirtanya.reel.core.launcher.LauncherPage
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.sources.QualityBucket
import com.kirtanya.reel.core.sources.Source
import com.kirtanya.reel.core.sources.SourceKind

/** Bulk "Download episodes": how sources are picked for the episodes you tick. */
enum class BulkSourceMode(val label: String, val note: String) {
    AUTO("Choose automatically", "The best source for each episode, in the quality you pick."),
    EACH("I'll choose each", "The source list opens for each episode in turn."),
}

/** The quality bulk downloads look for (Auto mode). */
enum class BulkQuality(val label: String, val note: String) {
    FHD("1080p", "Falls back to 720p when an episode has no 1080p"),
    HD("720p", "Smaller files, quicker to download"),
    BEST("Best available", "Whatever ranks first, 4K included"),
}

/** Where one episode stands in the picker. */
enum class EpisodeOffer { NEW, DOWNLOADED, DOWNLOADING, NOT_AIRED }

/** One row of the picker. */
data class OfferedEpisode(val number: EpisodeNumber, val offer: EpisodeOffer) {
    val selectable get() = offer == EpisodeOffer.NEW
}

object BulkDownload {
    /**
     * Each episode of a season with what the picker can do with it: [downloaded] and [downloading] are episode keys
     * (`s1e2`, see [key]); an episode is NOT_AIRED when [aired] says so.
     */
    fun offer(episodes: List<EpisodeNumber>, aired: (EpisodeNumber) -> Boolean, downloaded: Set<String>, downloading: Set<String>): List<OfferedEpisode> =
        episodes.map { n ->
            OfferedEpisode(
                n,
                when {
                    key(n) in downloaded -> EpisodeOffer.DOWNLOADED
                    key(n) in downloading -> EpisodeOffer.DOWNLOADING
                    !aired(n) -> EpisodeOffer.NOT_AIRED
                    else -> EpisodeOffer.NEW
                },
            )
        }

    /** What the picker ticks when it opens: every episode of the season you can still download. */
    fun defaultSelection(offered: List<OfferedEpisode>): Set<EpisodeNumber> = offered.filter { it.selectable }.map { it.number }.toSet()

    /**
     * The season the picker opens on from Downloads: the one after the newest downloaded episode's season when that
     * season is complete, else that season. [seasons] in order; [downloaded] the show's downloaded or downloading episodes.
     */
    fun startSeason(seasons: List<Int>, downloaded: List<EpisodeNumber>, seasonSize: (Int) -> Int?): Int? {
        if (seasons.isEmpty()) return null
        val newest = downloaded.maxWithOrNull(compareBy({ it.season }, { it.episode })) ?: return seasons.first()
        val size = seasonSize(newest.season)
        val complete = size != null && downloaded.count { it.season == newest.season } >= size
        if (!complete) return newest.season
        return seasons.firstOrNull { it > newest.season } ?: newest.season
    }

    /**
     * Auto mode's pick for one episode: from [ranked] (SourceRanker order), the first downloadable source in [quality]
     * (1080p falls back to 720p, then to the ranker's top), skipping torrents already taken by another episode of this
     * batch or an existing download ([usedHashes], lower case) so two episodes never share a season pack's torrent.
     */
    fun pick(ranked: List<Source>, quality: BulkQuality, usedHashes: Set<String>, underFatLimit: Boolean = false): Source? {
        val usable = ranked.filter {
            it.kind != SourceKind.EXTERNAL && !it.isExtra && LauncherPage.downloadable(it) && it.infoHash?.lowercase() !in usedHashes
        }
        if (usable.isEmpty()) return null
        fun firstIn(vararg buckets: QualityBucket) = usable.firstOrNull { QualityBucket.of(it.quality) in buckets }
        val best = when (quality) {
            BulkQuality.FHD -> firstIn(QualityBucket.FHD) ?: firstIn(QualityBucket.HD)
            BulkQuality.HD -> firstIn(QualityBucket.HD) ?: firstIn(QualityBucket.FHD)
            BulkQuality.BEST -> null
        } ?: usable.first()
        return if (underFatLimit) DownloadPlacement.preferUnderLimit(usable, best) else best
    }

    /** "s2e5": the picker's episode key. */
    fun key(n: EpisodeNumber) = "s${n.season}e${n.episode}"

    /** "3 episodes · S1, S2" for the picker's button line. */
    fun summary(selected: Collection<EpisodeNumber>): String {
        val n = selected.size
        val seasons = selected.map { it.season }.distinct().sorted()
        val count = if (n == 1) "1 episode" else "$n episodes"
        return if (seasons.size > 1) "$count · " + seasons.joinToString(", ") { "S$it" } else count
    }
}
