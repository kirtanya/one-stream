package com.kirtanya.reel.data

import android.util.Log
import android.widget.Toast
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.core.library.BulkDownload
import com.kirtanya.reel.core.library.BulkQuality
import com.kirtanya.reel.core.library.DownloadOrigin
import com.kirtanya.reel.core.library.MyListDownload
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.tmdb.TitleDetails
import com.kirtanya.reel.core.tmdb.TitleRef
import com.kirtanya.reel.ui.nav.Dest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where one episode of an automatic bulk download stands. */
enum class BulkStep { WAITING, SEARCHING, STARTED, NO_SOURCE }

data class BulkItem(val number: EpisodeNumber, val step: BulkStep = BulkStep.WAITING)

/** One show's automatic bulk download, for the picker's progress card. */
data class AutoRun(val ref: TitleRef, val items: List<BulkItem>) {
    val done get() = items.none { it.step == BulkStep.WAITING || it.step == BulkStep.SEARCHING }
    val finished get() = items.count { it.step != BulkStep.WAITING && it.step != BulkStep.SEARCHING }
    val searching get() = items.firstOrNull { it.step == BulkStep.SEARCHING }?.number
}

/** "I'll choose each": the episodes still to pick a source for, the current one first. */
data class EachRun(val ref: TitleRef, val queue: List<EpisodeNumber>, val total: Int, val picked: Int = 0) {
    val current get() = queue.firstOrNull()
    val position get() = total - queue.size + 1
}

/**
 * Bulk "Download episodes" (docs/DECISIONS.md 0.16.31). Auto searches each ticked episode in turn, exactly as the Sources
 * page does, and starts [BulkDownload.pick]'s source through the Sources page's own route; "choose each" opens the Sources
 * page for every episode in turn (the nav roots collect [asks]) and moves on once that episode is downloading.
 */
class BulkDownloader(private val app: ReelApp) {
    private val _auto = MutableStateFlow<AutoRun?>(null)
    val auto: StateFlow<AutoRun?> = _auto.asStateFlow()

    private val _each = MutableStateFlow<EachRun?>(null)
    val each: StateFlow<EachRun?> = _each.asStateFlow()

    private val _asks = MutableSharedFlow<Dest.Sources>(extraBufferCapacity = 1)
    val asks: SharedFlow<Dest.Sources> = _asks.asSharedFlow()

    private var job: Job? = null

    /** Picks and starts a source for each of [episodes] (one search at a time: the TV's CPU and the addons both like that). */
    fun auto(d: TitleDetails, episodes: List<EpisodeNumber>, quality: BulkQuality) {
        if (episodes.isEmpty()) return
        val sorted = episodes.sortedWith(compareBy({ it.season }, { it.episode }))
        // A run for the same show takes the new episodes on; a different show's run finishes first (its items stay listed).
        _auto.update { run ->
            if (run != null && run.ref == d.summary.ref && !run.done) run.copy(items = run.items + sorted.filter { n -> run.items.none { it.number == n } }.map { BulkItem(it) })
            else AutoRun(d.summary.ref, sorted.map { BulkItem(it) })
        }
        if (job?.isActive == true) return
        job = app.appScope.launch { runAuto(d, quality) }
    }

    private suspend fun runAuto(d: TitleDetails, quality: BulkQuality) {
        val used = HashSet<String>()
        val onUsb = withContext(Dispatchers.IO) { app.downloadPlacer.usbInPlay() }
        while (true) {
            val run = _auto.value ?: return
            val next = run.items.firstOrNull { it.step == BulkStep.WAITING }?.number ?: break
            set(next, BulkStep.SEARCHING)
            val label = d.summary.title + " · " + next.label
            val origin = DownloadOrigin(d.summary.ref.type.path, d.summary.ref.id, next.season, next.episode, label)
            val known = app.knownDownloads()
            if (MyListDownload.alreadyDownloading(origin, known)) { set(next, BulkStep.STARTED); continue }
            used += known.map { it.infoHash.lowercase() }
            val search = runCatching { app.myListDownloader.searchForDownload(d, next.season, next.episode) }.getOrNull()
            val source = search?.let { BulkDownload.pick(it.sources, quality, used, underFatLimit = onUsb) }
            if (source == null) { set(next, BulkStep.NO_SOURCE); continue }
            source.infoHash?.lowercase()?.let(used::add)
            Log.i(TAG, "bulk ${next.label} → ${source.provider} ${source.quality.resolution}")
            withContext(Dispatchers.Main) { app.myListDownloader.start(source, origin, placeSrc = "bulk") }
            set(next, BulkStep.STARTED)
        }
        val run = _auto.value ?: return
        val started = run.items.count { it.step == BulkStep.STARTED }
        val missing = run.items.filter { it.step == BulkStep.NO_SOURCE }.map { it.number.label }
        val text = buildString {
            append(if (started == 1) "Downloading 1 episode" else "Downloading $started episodes")
            append(" of ${d.summary.title}")
            if (missing.isNotEmpty()) append(". No source yet for " + missing.take(3).joinToString(", ") + if (missing.size > 3) " and ${missing.size - 3} more" else "")
        }
        withContext(Dispatchers.Main) { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }
    }

    private fun set(n: EpisodeNumber, step: BulkStep) = _auto.update { run ->
        run?.copy(items = run.items.map { if (it.number == n) it.copy(step = step) else it })
    }

    /** Clears a finished run's card (Done on the picker). */
    fun dismissAuto() = _auto.update { if (it?.done == true) null else it }

    /** "I'll choose each": opens the Sources page for the first episode. */
    fun each(ref: TitleRef, episodes: List<EpisodeNumber>) {
        if (episodes.isEmpty()) return
        val sorted = episodes.sortedWith(compareBy({ it.season }, { it.episode }))
        _each.value = EachRun(ref, sorted, sorted.size)
        ask()
    }

    /** The current episode is downloading (or skipped): on to the next one. */
    fun advance(picked: Boolean) {
        val run = _each.value ?: return
        val rest = run.queue.drop(1)
        if (rest.isEmpty()) {
            _each.value = null
            val n = run.picked + if (picked) 1 else 0
            if (n > 0) Toast.makeText(app, if (n == 1) "Downloading 1 episode" else "Downloading $n episodes", Toast.LENGTH_SHORT).show()
            return
        }
        _each.value = run.copy(queue = rest, picked = run.picked + if (picked) 1 else 0)
        ask()
    }

    /** "Pick the rest automatically" on the Sources page: the current episode and the rest go to Auto. */
    fun autoRest(d: TitleDetails, quality: BulkQuality) {
        val run = _each.value ?: return
        _each.value = null
        auto(d, run.queue, quality)
    }

    /** Back on the Sources page during a run: the rest is dropped. */
    fun cancelEach() { _each.value = null }

    private fun ask() {
        val run = _each.value ?: return
        val n = run.current ?: return
        _asks.tryEmit(Dest.Sources(run.ref, n.season, n.episode, download = true))
    }

    private companion object {
        const val TAG = "ReelBulk"
    }
}
