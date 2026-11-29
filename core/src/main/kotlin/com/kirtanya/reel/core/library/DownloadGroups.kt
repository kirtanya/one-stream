package com.kirtanya.reel.core.library

/**
 * Downloads page: a show's episodes sit under the show, then by season, instead of one flat row each.
 * A show with one download stays a plain row; two or more become one show row that opens into its seasons.
 * The show takes the place of its first download in the page's order.
 */
object DownloadGroups {
    data class Season<T>(val number: Int?, val items: List<T>)

    sealed interface Entry<T> { val key: String }

    data class Single<T>(val item: T, override val key: String) : Entry<T>

    /** [keyPrefix] tells a show's row in one TV column from the same show's row in the other (both are focusable). */
    data class Show<T>(val tmdbId: Int, val name: String, val seasons: List<Season<T>>, val keyPrefix: String = "") : Entry<T> {
        override val key: String get() = keyPrefix + showKey(tmdbId)
        val items: List<T> get() = seasons.flatMap { it.items }
    }

    fun showKey(tmdbId: Int) = "show:$tmdbId"

    /** "The Night Manager · S2 E6" → "The Night Manager". */
    fun showName(label: String): String = label.substringBefore(" · ").trim().ifEmpty { label.trim() }

    fun <T> group(items: List<T>, keyOf: (T) -> String, originOf: (T) -> DownloadOrigin?, keyPrefix: String = ""): List<Entry<T>> {
        val showOf = items.associateWith { originOf(it)?.takeIf { o -> o.type == "tv" } }
        val byShow = items.filter { showOf[it] != null }.groupBy { showOf.getValue(it)!!.tmdbId }
        val placed = mutableSetOf<Int>()
        val out = mutableListOf<Entry<T>>()
        for (item in items) {
            val origin = showOf[item]
            val members = origin?.let { byShow[it.tmdbId] }
            if (origin == null || members == null || members.size < 2) { out += Single(item, keyOf(item)); continue }
            if (!placed.add(origin.tmdbId)) continue
            val seasons = members.groupBy { showOf.getValue(it)!!.season }
                .toSortedMap(nullsLast(naturalOrder()))
                .map { (n, eps) -> Season(n, eps.sortedWith(compareBy(nullsLast(naturalOrder())) { showOf.getValue(it)!!.episode })) }
            out += Show(origin.tmdbId, showName(origin.label), seasons, keyPrefix)
        }
        return out
    }

    /** The focusable rows in page order: a show's row, then its episodes when it is open. */
    fun <T> focusOrder(entries: List<Entry<T>>, open: Set<Int>, keyOf: (T) -> String): List<String> = entries.flatMap { e ->
        when (e) {
            is Single -> listOf(e.key)
            is Show -> listOf(e.key) + if (e.tmdbId in open) e.items.map(keyOf) else emptyList()
        }
    }

    /** "2 seasons · 14 episodes · 9 ready", "Season 1 · 8 episodes · all ready". */
    fun summary(seasons: List<Int?>, episodes: Int, ready: Int): String = buildString {
        val known = seasons.filterNotNull()
        append(if (known.size == 1 && seasons.size == 1) "Season ${known[0]}" else "${seasons.size} seasons")
        append(" · $episodes ${if (episodes == 1) "episode" else "episodes"}")
        append(when (ready) { 0 -> ""; episodes -> " · all ready"; else -> " · $ready ready" })
    }

    fun seasonTitle(number: Int?, episodes: Int): String =
        "${number?.let { "Season $it" } ?: "Other"} · $episodes ${if (episodes == 1) "episode" else "episodes"}"
}

/**
 * TV Downloads: downloads and the stream cache are one thing, shown in two columns (docs/DECISIONS.md, 2026-11-29).
 * Left = still in progress, right = finished or played. Each column groups its own shows, so a show whose episodes are
 * split between the two has a row in each, and a show with one episode in a column is a plain row there.
 */
object DownloadColumns {
    data class Columns<T>(val downloading: List<DownloadGroups.Entry<T>>, val downloaded: List<DownloadGroups.Entry<T>>)

    const val LEFT_PREFIX = "dl:"
    const val RIGHT_PREFIX = "done:"

    fun <T> split(items: List<T>, inProgress: (T) -> Boolean, keyOf: (T) -> String, originOf: (T) -> DownloadOrigin?): Columns<T> {
        val (left, right) = items.partition(inProgress)
        return Columns(
            DownloadGroups.group(left, keyOf, originOf, LEFT_PREFIX),
            DownloadGroups.group(right, keyOf, originOf, RIGHT_PREFIX),
        )
    }

    /** A plain row's name: "The Night Manager · Season 2 · Episode 1" for an episode, the title for a film, null without a known title. */
    fun rowLabel(origin: DownloadOrigin?): String? {
        origin ?: return null
        val season = origin.season
        val episode = origin.episode
        return if (origin.type == "tv" && season != null && episode != null) "${DownloadGroups.showName(origin.label)} · Season $season · Episode $episode" else origin.label
    }

    /** An episode's name under its season header: "Episode 2" (the origin's own label when the episode number is unknown). */
    fun episodeLabel(origin: DownloadOrigin?, fallback: String): String =
        origin?.episode?.let { "Episode $it" } ?: origin?.label ?: fallback

    /** A show row's second line: "Season 2 · 2 episodes", "2 seasons · 5 episodes". */
    fun groupSummary(seasons: List<Int?>, episodes: Int): String {
        val known = seasons.filterNotNull()
        val seasonsText = if (seasons.size == 1 && known.size == 1) "Season ${known[0]}" else "${seasons.size} ${if (seasons.size == 1) "season" else "seasons"}"
        return "$seasonsText · $episodes ${if (episodes == 1) "episode" else "episodes"}"
    }

    /**
     * Where the remote goes when the row it was on moved to the other column or went away: the same row if it is still on
     * the page, else the row now at its old place in the same column, else the other column's first. [columns] are the
     * focusable keys of each column in page order; [column] / [index] say where the row was.
     */
    fun focusTarget(columns: List<List<String>>, key: String?, column: Int, index: Int): String? {
        if (key != null && columns.any { key in it }) return key
        val same = columns.getOrNull(column).orEmpty()
        if (same.isNotEmpty()) return same[index.coerceIn(0, same.size - 1)]
        return columns.firstOrNull { it.isNotEmpty() }?.first()
    }
}
