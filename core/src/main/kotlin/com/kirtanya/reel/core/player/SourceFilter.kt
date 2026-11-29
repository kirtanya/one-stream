package com.kirtanya.reel.core.player

import com.kirtanya.reel.core.sources.Source
import com.kirtanya.reel.core.sources.SourceFacts

/**
 * The TV title page's two source filters (docs/DECISIONS.md 2026-11-29): an audio language drop-down (the user's preferred
 * languages from Settings, then "Any language") and one tab per addon / plugin ("All" first). Pure, so the rules are tested.
 */
object SourceFilter {
    const val ANY = "Any language"
    const val ALL = "All"

    /** "Multi" / "Dual audio" without a named language: could be any of them, so it stays under every language. */
    private val MULTI = setOf("Multi", "Dual audio")

    data class LanguageOption(val language: String, val note: String?, val count: Int)
    data class Tab(val provider: String, val count: Int)

    /** The name SourceFacts gives TMDB's `original_language`, for the two languages the app knows; null for others. */
    fun originalName(code: String?): String? = when (code?.lowercase()) { "hi" -> "Hindi"; "en" -> "English"; else -> null }

    /**
     * Whether [s] is in [language]. A release that names no language is in the title's [original] language (that's how
     * most English and Hindi releases are named); one that only says Multi / Dual audio counts for every language.
     */
    fun speaks(s: Source, language: String, original: String?): Boolean {
        if (language == ANY) return true
        val named = SourceFacts.languages(s)
        if (named.isEmpty()) return language == original
        return language in named || named.all { it in MULTI }
    }

    /** The drop-down: [wanted] (Settings order, best first) with their counts, then Any language. */
    fun languages(sources: List<Source>, wanted: List<String>, original: String?): List<LanguageOption> =
        wanted.distinct().map { l ->
            LanguageOption(l, if (l == original) "Preferred · original" else "Preferred", sources.count { speaks(it, l, original) })
        } + LanguageOption(ANY, null, sources.size)

    /** What the page opens on before the user picks: the best preferred language that has anything, else Any language. */
    fun defaultLanguage(options: List<LanguageOption>): String = options.firstOrNull { it.language != ANY && it.count > 0 }?.language ?: ANY

    /** The tab a source sits under: its addon / plugin's short name ("Torrentio"). */
    fun providerOf(s: Source): String = SourceFacts.providerLabel(s.provider)

    /** All first, then each addon by name (a stable order: tabs don't jump while answers arrive). */
    fun tabs(inLanguage: List<Source>): List<Tab> =
        listOf(Tab(ALL, inLanguage.size)) + inLanguage.groupingBy(::providerOf).eachCount().toSortedMap(String.CASE_INSENSITIVE_ORDER).map { (p, n) -> Tab(p, n) }

    /** [provider] while it still has a tab, else All (a language change can empty an addon's tab). */
    fun effectiveProvider(provider: String, tabs: List<Tab>): String = if (tabs.any { it.provider == provider }) provider else ALL

    fun apply(sources: List<Source>, language: String, provider: String, original: String?): List<Source> =
        sources.filter { speaks(it, language, original) && (provider == ALL || providerOf(it) == provider) }

    /** ◄ / ► on a source: the tab [delta] away from [provider], or null at either end (◄ on All leaves the panel). */
    fun step(tabs: List<Tab>, provider: String, delta: Int): String? {
        val i = tabs.indexOfFirst { it.provider == provider }.coerceAtLeast(0)
        return tabs.getOrNull(i + delta)?.provider
    }
}
