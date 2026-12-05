package com.kirtanya.reel.desktop

import com.kirtanya.reel.core.tmdb.TitleSummary
import com.kirtanya.reel.core.tmdb.TmdbParser
import com.kirtanya.reel.core.tmdb.TmdbPaths
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Minimal TMDB client for the spike: the same paths and parser as the phone/TV app (:core). */
object Tmdb {
    private val client = OkHttpClient()

    /** The read token lives in a local file (never committed, never printed): the repo's tmdb.key, or the app's support folder. */
    private val token: String by lazy {
        val candidates = listOfNotNull(
            System.getProperty("onestream.tmdbKeyFile")?.let(::File),
            File(System.getProperty("user.home"), "Library/Application Support/One Stream/tmdb.key"),
        )
        candidates.firstOrNull { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("No TMDB token file found")
    }

    private fun get(path: String): String {
        val req = Request.Builder().url("https://api.themoviedb.org/3/$path").header("Authorization", "Bearer $token").build()
        client.newCall(req).execute().use { res ->
            check(res.isSuccessful) { "TMDB HTTP ${res.code}" }
            return res.body!!.string()
        }
    }

    fun trending(): List<TitleSummary> = TmdbParser.parseList(get(TmdbPaths.trending(null)))
}
