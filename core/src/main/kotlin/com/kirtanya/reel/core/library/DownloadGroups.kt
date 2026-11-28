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

    data class Show<T>(val tmdbId: Int, val name: String, val seasons: List<Season<T>>) : Entry<T> {
        override val key: String get() = showKey(tmdbId)
        val items: List<T> get() = seasons.flatMap { it.items }
    }

    fun showKey(tmdbId: Int) = "show:$tmdbId"

    /** "The Night Manager · S2 E6" → "The Night Manager". */
    fun showName(label: String): String = label.substringBefore(" · ").trim().ifEmpty { label.trim() }

    fun <T> group(items: List<T>, keyOf: (T) -> String, originOf: (T) -> DownloadOrigin?): List<Entry<T>> {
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
            out += Show(origin.tmdbId, showName(origin.label), seasons)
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
