package com.kirtanya.reel.player

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withStarted
import androidx.lifecycle.lifecycleScope
import coil3.asDrawable
import coil3.request.allowHardware
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.kirtanya.reel.MainActivity
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.core.magnet.Magnet
import com.kirtanya.reel.core.playback.ContinueWatching
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.playback.Playback
import com.kirtanya.reel.core.playback.PlayerSourceChange
import com.kirtanya.reel.core.playback.hasAired
import com.kirtanya.reel.core.playback.nextEpisode
import com.kirtanya.reel.core.playback.pickNextSource
import com.kirtanya.reel.core.sources.QualityParser
import com.kirtanya.reel.core.sources.Source
import com.kirtanya.reel.core.sources.SourceKind
import com.kirtanya.reel.core.sources.SourceRequest
import com.kirtanya.reel.core.sources.SubtitleSearch
import com.kirtanya.reel.core.sources.SubtitleTrack
import com.kirtanya.reel.core.sources.Subtitles
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleRef
import com.kirtanya.reel.engine.EngineException
import com.kirtanya.reel.engine.TorrentPhase
import com.kirtanya.reel.ui.formatBytes
import com.kirtanya.reel.ui.theme.Tokens
import com.kirtanya.reel.ui.sources.rankPrefs
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/**
 * Plays one [Playback] (a torrent through the local stream server, or a direct URL) and
 * remembers where you got to. Resumes, loads subtitles, and rolls on to the next episode.
 * See PLAN.md §1.5.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity(), com.kirtanya.reel.report.ReportCenter.Screen {
    private val app get() = ReelApp.get(this)
    private val prefs get() = app.playbackSettings.state.value
    private lateinit var playback: Playback

    private var player: ExoPlayer? = null
    private var hash: String? = null
    /** When the user asked to play (ReelStats measures time to first frame from here). */
    private val tapMs = android.os.SystemClock.elapsedRealtime()
    /** The stream this player prepared; only this one is stopped when we leave. */
    private var preparedStream: com.kirtanya.reel.engine.StreamInfo? = null
    private var streamUrl: String? = null
    private var statsJob: Job? = null
    private var progressJob: Job? = null
    private var nextJob: Job? = null
    private var countdownJob: Job? = null
    private var flashJob: Job? = null
    /** Next episode + the source chosen for it (null source = none found), once looked up. */
    private var nextReady: Pair<Playback, Source?>? = null
    private var nextCancelled = false
    /** The Up next card was up when we went to the background; show it again on return. */
    private var nextCardPending = false
    /** Leaving for the next episode or for Change source: don't hold the stream in the background. */
    private var leavingForNext = false
    private var firstFrameShown = false
    /** Where this player started (resume / handed over); the position before the player exists. */
    private var startAtMs = 0L
    /** Started by Change source (the new source is remembered at the first frame). */
    private var sourceChanged = false
    private var reconnectJob: kotlinx.coroutines.Job? = null
    private var externalHandoff = false
    /** We were stopped after handing off: an external player really took over (not a cancelled chooser). */
    private var stoppedSinceHandoff = false

    // ---- roadmap A: skip intro / credits, auto-play next, sleep timer, per-title memory, audio
    /** Volume / dialogue boost, countdown, seek step, delays and learned skips (player/PlayerStore). */
    private val store get() = PlayerStore.get(this)
    private val options get() = store.options.value
    /** This title's remembered tracks / picture / speed (the shared per-title store), read once at the start. */
    private val saved by lazy { app.titlePrefs.get(playback.titleKey) }
    private val delays = PlaybackDelays()
    /** Volume / dialogue boost, read by the audio sink ([BoostAudioProcessor]). */
    private val boost = BoostSettings()
    /** A key press or touch during this episode (Still watching? counts untouched episodes). */
    private var interacted = false
    /** Episodes before this one that played to the end untouched (carried from player to player). */
    private var untouchedBefore = 0
    /** Seeks the user made in a burst (remote presses), for learning the intro. */
    private val seekBurst = com.kirtanya.reel.core.player.SeekBurst()
    /** The next seek is ours (the Skip chip), not the user's: don't learn from it. */
    private var ownSeek = false
    /** Skippable chapters of this file (MKV chapter titles). */
    private var chapterSkips: List<Pair<com.kirtanya.reel.core.player.SkipKind, com.kirtanya.reel.core.player.SkipWindow>> = emptyList()
    private var chapterMarks: List<com.kirtanya.reel.core.player.ChapterMark> = emptyList()
    /** The Skip chip showing now (kind + where it skips to). */
    private var chipShown: Pair<com.kirtanya.reel.core.player.SkipKind, com.kirtanya.reel.core.player.SkipWindow>? = null
    private var tickJob: Job? = null
    private var sleepChoice = com.kirtanya.reel.core.player.SleepChoice.OFF
    /** elapsedRealtime when the sleep timer was set (survives into the next episode's player). */
    private var sleepSetAt = 0L
    private var sleepFading = false
    private var stillJob: Job? = null
    /** The Up next card appeared at the learned / chapter credits, before the last 30 s. */
    private var nextAtCredits = false

    // ---- debrid placeholder clips (core/player/PlaceholderCheck)
    /** A direct debrid / http link of a film or episode: the only kind an addon swaps for a "downloading" clip. */
    /** A finished direct download played from the disk / the TV (`reel-file://`, docs/HOME_DISK.md §25.7): no link to share or retry. */
    private val localFile by lazy { playback.source.url?.startsWith(com.kirtanya.reel.core.httpdl.HomeFileRef.SCHEME + "://") == true }
    private val placeholderCandidate by lazy { com.kirtanya.reel.core.player.PlaceholderCheck.applies(playback.source, playback.tmdbId != null) }
    /** How long this film / episode should run (TMDB, history), looked up while the link resolves. */
    private var expectedRuntime: kotlinx.coroutines.Deferred<Long?>? = null
    /** The media is short and we're checking the expected runtime: nothing plays or is saved meanwhile. */
    private var placeholderPending = false
    private var placeholderChecked = false
    /** This link played a placeholder: stopped, never saved, never re-prepared. */
    private var placeholderHit = false
    /** Placeholders already switched away from before this player (PlaceholderCheck.MAX_SWITCHES). */
    private val placeholderHops by lazy { intent.getIntExtra(EXTRA_HOPS, 0) }

    // ---- the start / buffering block and the patient source switch (core/player/BufferInfo, SourcePatience)
    /** A torrent is starting (or ran dry mid-film): the info card is wanted until ExoPlayer is ready. */
    private var bufferWanted = false
    /** Seconds in a row ExoPlayer has been buffering after the first frame (the card waits for 2: a seek isn't a stall). */
    private var rebufferTicks = 0
    private var lastSample = com.kirtanya.reel.core.player.BufferSample(false, 0, 0, 0, 0)
    /** The file's bytes on disk when its info arrived, and what the first frame needs on top (an estimate). */
    private var bufferBaseline: Long? = null
    private var bufferTarget: Long? = null
    private val patience = com.kirtanya.reel.core.player.SourcePatience()
    /** Time spent waiting in the foreground, ms: the patience clock (a backgrounded player doesn't run out of patience). */
    private var waitedMs = 0L
    /** This film's other torrents, searched for when the source is close to being given up on. */
    private var alternates: List<Source>? = null
    private var alternatesJob: Job? = null
    /** Automatic switches before this player, and every source already tried (this one included). */
    private val autoSwitches by lazy { intent.getIntExtra(EXTRA_AUTO_SWITCHES, 0) }
    private val triedSources by lazy { intent.getStringArrayExtra(EXTRA_TRIED).orEmpty().toSet() + playback.source.key }

    private lateinit var playerView: PlayerView
    /** Cinema mode: the glow in the bars around the video. */
    private lateinit var ambient: AmbientGlow
    /** TV only: the bottom-strip controls (PlayerView's own controller is off there). */
    private var tvControls: TvControls? = null
    /** Phone only: our controls and gestures (PlayerView's controller is off everywhere). */
    private var phoneControls: PhoneControls? = null
    /** Chips and small cards at the top right (and the phone's Skip chip): PlayerOverlays. */
    private lateinit var overlays: PlayerOverlays
    private val status get() = overlays.status
    private val resumeChip get() = overlays.resumeChip
    private val nextCard get() = overlays.nextCard
    private val nextTitle get() = overlays.nextTitle
    private val nextCountdown get() = overlays.nextCountdown
    private val nextPlay get() = overlays.nextPlay
    private val skipChip get() = overlays.skipChip
    private lateinit var errorPanel: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var errorExternal: Button
    private lateinit var errorSources: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val decoded = intent.getStringExtra(EXTRA_PLAYBACK)?.let { runCatching { json.decodeFromString(Playback.serializer(), it) }.getOrNull() }
        if (decoded == null) {
            finish()
            return
        }
        playback = decoded
        untouchedBefore = intent.getIntExtra(EXTRA_UNTOUCHED, 0)
        intent.getStringExtra(EXTRA_SLEEP)?.let { name ->
            com.kirtanya.reel.core.player.SleepChoice.entries.firstOrNull { it.name == name }?.let {
                sleepChoice = it
                sleepSetAt = intent.getLongExtra(EXTRA_SLEEP_AT, now())
            }
        }
        store.delays(playback.titleKey).let {
            delays.audioUs = it.audioDelayMs * 1_000L
            delays.subtitlesUs = it.subtitleDelayMs * 1_000L
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // Phones: draw into the camera cutout (Edge puts the skip buttons beside the hole). Targeting
        // Android 15+ already does this edge-to-edge, so Classic, which pads by the cutout inset, is unchanged.
        if (!isTelevision()) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        // Phones: landscape from the first frame (most video is wide; a portrait video turns back below).
        if (!isTelevision()) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        setContentView(buildLayout())
        // A caption style changed in Settings (e.g. from the TV's panel or another screen) shows at once.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { app.playbackSettings.state.collect { applyCaptionLook() } }
        }
        // Phone: Back closes the settings panel before it leaves the player.
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (phoneControls?.handleBack() == true) return
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
        start()
    }

    // ---------------------------------------------------------------- start

    private fun start() {
        val source = playback.source
        // Change source hands the old player's position over: carry on exactly there.
        val handedOver = intent.getLongExtra(EXTRA_START_MS, -1L).takeIf { it >= 0 }
        sourceChanged = handedOver != null
        val resumeAt = ContinueWatching.startPositionMs(handedOver, app.history.get(playback.key))
        startAtMs = resumeAt
        if (placeholderCandidate) expectedRuntime = lifecycleScope.async { expectedRuntimeMs() }
        intent.getStringExtra(EXTRA_NOTE)?.let(::showNotice)
        if (playback.source.kind == SourceKind.TORRENT) loadBufferBackdrop()
        lifecycleScope.launch {
            try {
                // A raw torrent / file / link: look its name up on TMDB while peers are found, so subtitles
                // (they need the IMDb id) and Up next work; never more than ART_MATCH_WAIT_MS.
                val matched = if (com.kirtanya.reel.core.artmatch.ArtMatch.needsMatch(playback)) async { matchTitle() } else null
                val subtitles = async { matched?.await(); findSubtitles() }
                val url = when (source.kind) {
                    SourceKind.DIRECT -> {
                        showStatus("Loading…")
                        source.url ?: error("No link to play")
                    }
                    SourceKind.TORRENT -> prepareTorrent(source)
                    SourceKind.EXTERNAL -> error("This source opens in another app")
                }
                // Torrents spend seconds finding peers, so subtitles are usually ready by now; a direct
                // link waits briefly, and only when a language should show (Off never holds the start up).
                val wantSubs = wantedSubtitleLanguage() != null ||
                    (getSystemService(CAPTIONING_SERVICE) as? android.view.accessibility.CaptioningManager)?.isEnabled == true
                val wait = Subtitles.startWaitMs(wantSubs)
                val found = when {
                    subtitles.isCompleted -> subtitles.await()
                    wait > 0 -> withTimeoutOrNull(wait) { subtitles.await() }
                    else -> null
                }
                // Started in the background (the user left while peers were found): don't play
                // there; hold the torrent until we're visible again.
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    preparedStream?.let { app.engine.suspendStream(it.infoHash, it) }
                    lifecycle.withStarted { }
                }
                // Every English track is attached (the Subtitles menu lists them all); the setting only picks
                // which one shows by itself (applySubtitlePrefs). The source's own files: English only too.
                val tracks = Subtitles.merge(Subtitles.onlyWanted(source.subtitles), found?.tracks.orEmpty())
                play(url, tracks, resumeAt)
                subsStat("subsAttached", mapOf("attached" to tracks.size, "when" to "start", "addonsAnswered" to (found != null)))
                if (found == null) {
                    // Slow subtitle addons: their tracks join when they arrive (see addLateSubtitles).
                    val late = runCatching { subtitles.await() }.getOrNull()?.tracks.orEmpty()
                    if (late.isNotEmpty()) addLateSubtitles(late)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: EngineException) {
                errorCause = e
                showError(e.message ?: "Couldn't start this stream")
            } catch (t: Throwable) {
                errorCause = t
                showError("Couldn't start this: ${t.message}")
            }
        }
    }

    /**
     * The file's TMDB title and artwork (core/artmatch, run by ArtMatcher). Waits at most [ART_MATCH_WAIT_MS];
     * a later answer still fills in the history entry, and saving keeps it (WatchHistoryStore.save).
     */
    private suspend fun matchTitle() {
        val lookup = app.appScope.async { app.artMatcher.forPlay(playback) }
        // Artwork is decoration: nothing here may fail the start (a failing child would cancel it).
        val found = try {
            withTimeoutOrNull(ART_MATCH_WAIT_MS) { lookup.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return
        playback = found
    }

    private suspend fun prepareTorrent(source: Source): String {
        bufferWanted = true
        showBuffer()
        // Off the main thread: a cold start (straight from One Launcher) builds and starts the engine here.
        val engine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.engine.also { it.start() } }
        val magnet = source.magnetUri() ?: error("No magnet for this torrent")
        Magnet.parse(magnet)?.infoHash?.let {
            hash = it
            startStats(it)
        }
        val info = engine.startStream(magnet, source.fileIdx, source.filename, tapMs)
        hash = info.infoHash
        preparedStream = info
        // A duration we already know (Continue watching): size the read-ahead right from the start.
        app.history.get(playback.key)?.durationMs?.takeIf { it > 0 }?.let { engine.setStreamDuration(info, it) }
        // In-app reads go straight to the engine (no HTTP hop); the flag keeps the old path for diagnosis.
        return if (com.kirtanya.reel.engine.EngineFlags.inapp) info.uri else engine.httpUrlFor(info)
    }

    /**
     * Subtitles from subtitle addons. They need an IMDb id: a title that came without one (a link
     * from another app, an old Continue watching card) gets it from TMDB first. A raw magnet / file has
     * no TMDB id unless its name matched one (matchTitle runs first); otherwise there's nothing to ask. Logs what each addon answered (ReelPlayer) and a ReelStats line.
     */
    private suspend fun findSubtitles(): SubtitleSearch {
        val none = SubtitleSearch(emptyList(), emptyList())
        val addons = app.sources.subtitleAddons()
        val base = sourceRequest(playback.episode)
        if (addons.isEmpty() || base == null) {
            subsStat("subs", mapOf("asked" to 0, "found" to 0, "why" to if (addons.isEmpty()) "noSubtitleAddons" else "noTmdbId"))
            return none
        }
        val req = if (base.imdbId != null) base else {
            val ref = TitleRef(if (playback.tmdbType == "tv") MediaType.TV else MediaType.MOVIE, base.tmdbId)
            base.copy(imdbId = withTimeoutOrNull(4_000) { runCatching { app.tmdb.details(ref).imdbId }.getOrNull() })
        }
        val search = runCatching {
            withContext(Dispatchers.Default) { Subtitles.searchDetailed(req, addons, app.fetcher, filename = playback.source.filename) }
        }
            .onFailure { if (it is CancellationException) throw it else Log.w(TAG, "subtitles failed", it) }
            .getOrDefault(none)
        Subtitles.describe(search).forEach { Log.i(TAG, "subs $it") }
        subsStat("subs", mapOf(
            "asked" to search.answers.size,
            "answered" to search.answers.count { it.status in 200..299 },
            "found" to search.tracks.size,
            "langs" to search.tracks.map { it.language }.distinct().take(8).joinToString(","),
            "imdb" to (req.imdbId != null),
            "imdbFromTmdb" to (base.imdbId == null && req.imdbId != null),
            "want" to (prefs.subtitleLanguage ?: "off"),
        ))
        return search
    }

    /** Subtitle tracks that came too late for the start, waiting for a moment that won't be noticed. */
    private var pendingSubs: List<SubtitleTrack> = emptyList()

    /**
     * Adding side-loaded subtitles means preparing the media item again (ExoPlayer can't add them to a
     * prepared one). Before the first frame that costs nothing visible, so they join at once. After it,
     * a re-prepare would show as a restart, so they wait for the next natural break: a seek (the buffer
     * is thrown away anyway), a pause (the last frame stays up: keepContentOnPlayerReset), or the
     * return from the background (onStart prepares again anyway).
     */
    private fun addLateSubtitles(late: List<SubtitleTrack>) {
        val have = player?.currentMediaItem?.localConfiguration?.subtitleConfigurations.orEmpty().map { it.uri.toString() }.toSet()
        val extra = late.filter { it.url !in have }
        if (extra.isEmpty()) return
        if (!firstFrameShown) attachSubtitles(extra, "beforeFirstFrame")
        // The language the user reads arrived: show it now (one short re-buffer) rather than leave the
        // film without subtitles until a pause — on the phone OpenSubtitles took 5.6 s (device test).
        else if (wantedIn(extra)) attachSubtitles(extra, "lateWanted")
        else {
            pendingSubs = extra
            subsStat("subsLate", mapOf("pending" to extra.size))
        }
    }

    /** Does [tracks] contain the language the user wants to see by itself (not Off)? */
    private fun wantedIn(tracks: List<SubtitleTrack>): Boolean = Subtitles.containsLanguage(tracks, wantedSubtitleLanguage())

    /** The subtitle language that shows by itself: this title's choice first, then Settings (null = off). */
    private fun wantedSubtitleLanguage(): String? =
        com.kirtanya.reel.core.player.TitleStart.subtitles(saved)?.let { if (it.off) null else it.language } ?: prefs.subtitleLanguage

    /** Rebuilds the item with [extra] subtitle tracks at the current position; [prepare] = false when the caller prepares. */
    private fun attachSubtitles(extra: List<SubtitleTrack>, why: String, prepare: Boolean = true) {
        pendingSubs = emptyList()
        val exo = player ?: return
        val item = exo.currentMediaItem ?: return
        if (errorPanel.visibility == View.VISIBLE || exo.playbackState == Player.STATE_ENDED) return
        val have = item.localConfiguration?.subtitleConfigurations.orEmpty()
        val haveUris = have.map { it.uri.toString() }.toSet()
        val add = extra.filter { it.url !in haveUris }
        if (add.isEmpty()) return
        exo.setMediaItem(item.buildUpon().setSubtitleConfigurations(have + add.map(::subtitleConfig)).build(), exo.currentPosition.coerceAtLeast(0))
        if (prepare) exo.prepare()
        subsStat("subsAttached", mapOf("attached" to add.size, "total" to have.size + add.size, "when" to why))
    }

    private fun attachPendingSubtitles(why: String) {
        val pending = pendingSubs.takeIf { it.isNotEmpty() } ?: return
        playerView.post { if (pendingSubs === pending) attachSubtitles(pending, why) }
    }

    /** Which subtitle shows by itself, logged whenever it changes (ReelStats `subsSelected`). */
    private var loggedSubtitle: String? = null

    private fun logSelectedSubtitle(tracks: androidx.media3.common.Tracks) {
        val text = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
        if (text.isEmpty()) return
        val selected = text.firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language ?: C.LANGUAGE_UNDETERMINED } } ?: "none"
        val line = "$selected/${text.sumOf { it.length }}"
        if (line == loggedSubtitle) return
        loggedSubtitle = line
        subsStat("subsSelected", mapOf("selected" to selected, "tracks" to text.sumOf { it.length }, "want" to (prefs.subtitleLanguage ?: "off")))
    }

    private fun subsStat(event: String, fields: Map<String, Any?>) = stat(event, fields)

    /** Player telemetry: a ReelStats line (with the stream's key for torrents) and a ReelPlayer line. */
    private fun stat(event: String, fields: Map<String, Any?>) {
        val h = hash
        if (h != null) com.kirtanya.reel.engine.EngineStats.event(h, event, fields) else com.kirtanya.reel.engine.EngineStats.log(event, fields)
        Log.i(TAG, "$event ${fields.entries.joinToString(" ") { "${it.key}=${it.value}" }}")
    }

    private fun play(url: String, subtitles: List<SubtitleTrack>, resumeAtMs: Long) {
        streamUrl = url
        val torrent = playback.source.kind == SourceKind.TORRENT
        val tv = isTelevision()
        val loadControl = if (torrent) {
            // Reads can't time out any more, so pull continuously (min = max) and keep a back buffer
            // sized by bitrate so short rewinds never touch the disk (docs/STREAMING_V2.md §6.2).
            val rate = com.kirtanya.reel.core.stream.PlayerBuffers.rate(
                preparedStream?.file?.size ?: playback.source.sizeBytes,
                app.history.get(playback.key)?.durationMs?.takeIf { it > 0 },
                playback.source.quality.resolution?.let { "${it}p" },
            )
            val form = if (tv) com.kirtanya.reel.core.stream.FormFactor.TV else com.kirtanya.reel.core.stream.FormFactor.PHONE
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(if (tv) 30_000 else 50_000, if (tv) 30_000 else 50_000, 2_000, 5_000)
                .apply { if (tv) setTargetBufferBytes(64 * 1024 * 1024) }
                .setBackBuffer(com.kirtanya.reel.core.stream.PlayerBuffers.backBufferMs(form, rate), true)
                .build()
        } else {
            DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 60_000, 2_500, 5_000).build()
        }
        // Some direct sources need headers (Referer, User-Agent…) on every request.
        // Every request of the stream gets them (playlists, CDN segments, redirects), but they're
        // never sent to third-party subtitle hosts.
        val headers = playback.source.headers
        val subtitleUrls = subtitles.map { it.url }.toSet()
        // Direct links over the app's OkHttp (connection reuse, HTTP/2); never the torrent scheme.
        val okhttp = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
            app.http.newBuilder()
                .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .retryOnConnectionFailure(false)
                // Debrid addons redirect an uncached link to a "downloading" clip: the final URL's file name can
                // give it away before the clip even plays (PlaceholderCheck.matchUrl; only host + pattern logged).
                .apply {
                    if (placeholderCandidate) addInterceptor { chain ->
                        val response = chain.proceed(chain.request())
                        val final = response.request.url
                        if (chain.request().url.toString() !in subtitleUrls) {
                            com.kirtanya.reel.core.player.PlaceholderCheck.matchUrl(final.toString())?.let { pattern ->
                                playerView.post { onPlaceholder(com.kirtanya.reel.core.player.PlaceholderReason.PATTERN, null, null, pattern, final.host) }
                            }
                        }
                        response
                    }
                }
                .build(),
        ).setUserAgent(com.kirtanya.reel.core.sources.CHROME_UA)
        val http = ResolvingDataSource.Factory(okhttp) { spec ->
            if (headers.isNotEmpty() && spec.uri.toString() !in subtitleUrls) spec.withAdditionalHeaders(headers) else spec
        }
        val other = if (url.startsWith("http://127.0.0.1")) {
            // Diagnostic loopback mode (EngineFlags.inapp = 0): long read timeout.
            DefaultDataSource.Factory(this, DefaultHttpDataSource.Factory().setReadTimeoutMs(60_000))
        } else {
            DefaultDataSource.Factory(this, http)
        }
        val sources = ReelDataSourceFactory(TorrentDataSource.Factory(app.engine), other, HomeFileDataSource.Factory(app))
        // Our renderers: audio / subtitle delay, volume / dialogue boost; Dolby decoded here while a boost is on.
        val exo = ExoPlayer.Builder(this, DelayRenderersFactory(this, delays, pcmOnly = options.boosting, boost = boost))
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources).setLoadErrorHandlingPolicy(ReelLoadErrorPolicy()))
            .build()
        exo.setWakeMode(C.WAKE_MODE_NETWORK)
        // Land on a keyframe: no decoding up to an exact frame (slow on the TV's 4K HEVC).
        exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
        player = exo
        playerView.player = exo
        tvControls?.attach(exo)
        phoneControls?.attach(exo)
        ambient.attach(exo)
        applySubtitlePrefs(exo)
        applyTitlePrefs(exo)
        applyBoost()
        exo.addListener(listener)
        val item = MediaItem.Builder()
            .setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(playback.displayTitle).build())
            .setSubtitleConfigurations(subtitles.map(::subtitleConfig))
            .build()
        exo.setMediaItem(item, resumeAtMs)
        exo.prepare()
        exo.playWhenReady = true
        playerView.requestFocus()
        startSignals()
        if (resumeAtMs > 0) showResumeChip(resumeAtMs)
        startProgressSaving()
        startTicker()
        Log.i(TAG, "playing ${playback.key} from ${formatTime(resumeAtMs)} with ${subtitles.size} subtitle tracks")
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            when (state) {
                Player.STATE_READY -> {
                    app.playerBuffering.set(false)
                    status.visibility = View.GONE
                    hideBuffer()
                    directRetries = 0
                    stats { s ->
                        s.ready(now())
                        s.bufferingEnd(now())
                        s.readyAfterSeek(now())?.let { ms -> logStat("seek", mapOf("ms" to ms)) }
                    }
                }
                Player.STATE_BUFFERING -> {
                    // What you watch comes first: background downloads drop to a trickle until it plays again.
                    app.playerBuffering.set(true)
                    if (hash != null) {
                        // A torrent: the info card before the first frame; after it, the chip for a blink (a seek) and the card for a stall.
                        bufferWanted = true
                        checkLine()
                        if (!firstFrameShown) showBuffer() else status.apply {
                            text = "Buffering…" + (lineMbps?.let { " · internet ${com.kirtanya.reel.core.net.LineSpeed.label(it)}" } ?: "")
                            visibility = View.VISIBLE
                        }
                    }
                    stats { it.bufferingStart(now()) }
                }
                Player.STATE_ENDED -> {
                    // A placeholder clip (or one being checked) ending is not the film ending.
                    if (placeholderPending || placeholderHit) return
                    saveProgress(ended = true)
                    if (nextReady?.second != null && !nextCancelled && prefs.autoplayNext && !sleepAtEnd()) autoPlayNext()
                    else if (nextCard.visibility == View.VISIBLE) nextPlay.requestFocus()
                }
            }
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val d = player?.duration ?: return
            if (d != C.TIME_UNSET && d > 0) {
                preparedStream?.let { app.engine.setStreamDuration(it, d) }
                checkPlaceholderDuration(d)
            }
        }

        override fun onRenderedFirstFrame() {
            firstFrameShown = true
            // Changed source: remember the new one for this film / episode straight away.
            if (sourceChanged) playerView.post { saveProgress() }
            preparedStream?.let { app.engine.onPlayerEvent(it, "firstFrame") }
            stats { s ->
                if (s.firstFrameAt == null) {
                    s.firstFrame(now())
                    logStat("ttff", emptyMap())
                }
            }
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                if (ownSeek) ownSeek = false
                else if (playback.episode != null) seekBurst.seek(oldPosition.positionMs, newPosition.positionMs, now())?.let(::learnIntro)
                stats { it.seek(now()) }
                preparedStream?.let { app.engine.onPlayerEvent(it, "seek") }
                attachPendingSubtitles("seek")
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveProgress()
            // Paused by the user (not buffering): late subtitles can join behind the still frame.
            if (!isPlaying && player?.playWhenReady == false) attachPendingSubtitles("pause")
        }

        override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
            logSelectedSubtitle(tracks)
            readChapters(tracks)
            applySavedSubtitleLabel(tracks)
            applyLanguagePicks(tracks)
            // The panel's ticks and "Subtitle track" value follow what's really playing.
            tvControls?.refreshPanel()
            phoneControls?.refreshPanel()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            // After PlayerView sets the video's own shape: put a forced one (16:9, 4:3…) back.
            playerView.post { applyPicture() }
            // Phones turn sideways for wide video; TVs are always landscape.
            if (!isTelevision() && videoSize.width > 0 && videoSize.height > 0) {
                requestedOrientation = if (videoSize.width >= videoSize.height) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    // ---------------------------------------------------------------- subtitles

    private fun subtitleConfig(t: SubtitleTrack): MediaItem.SubtitleConfiguration {
        val mime = when (t.format) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml", "dfxp" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val language = Locale.forLanguageTag(t.language).getDisplayLanguage(Locale.ENGLISH).ifBlank { t.language }
        return MediaItem.SubtitleConfiguration.Builder(Uri.parse(t.url))
            .setMimeType(mime)
            .setLanguage(t.language)
            .setLabel(listOfNotNull(language, t.name).joinToString(" · "))
            .build()
    }

    /** Subtitles show in the chosen language, or stay off (still pickable from the CC button). */
    private fun applySubtitlePrefs(exo: ExoPlayer) {
        val lang = prefs.subtitleLanguage
        val captions = getSystemService(android.view.accessibility.CaptioningManager::class.java)
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
            .apply {
                when {
                    lang != null -> setPreferredTextLanguage(lang)
                    // "Off" still honours Android's accessibility captions: their language, or the
                    // device language when captions are on with "Default" language.
                    captions.isEnabled && captions.locale == null -> setPreferredTextLanguage(Locale.getDefault().language)
                    captions.isEnabled -> setPreferredTextLanguageAndRoleFlagsToCaptioningManagerSettings(this@PlayerActivity)
                    else -> setPreferredTextLanguage(null)
                }
            }
            .setSelectUndeterminedTextLanguage(false)
            // A file's "default" flag shouldn't pick subtitles for you; language does.
            .setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
            .build()
        applyCaptionLook()
    }

    /**
     * The user's caption style (Settings → Subtitles → Style). On the phone, while the bottom band shows,
     * captions sit just above it instead of under the buttons.
     */
    private fun applyCaptionLook() {
        val view = playerView.subtitleView ?: return
        val style = prefs.caption
        com.kirtanya.reel.captions.CaptionLook.apply(view, style)
        // The SubtitleView fills the video's frame, which can run past the screen (Fill, a crop) or sit
        // under the band: keep captions where they show (CaptionSpace).
        if (view.height > 0 && playerView.height > 0) {
            val a = IntArray(2).also { view.getLocationInWindow(it) }
            val b = IntArray(2).also { playerView.getLocationInWindow(it) }
            val top = a[1] - b[1]
            view.setBottomPaddingFraction(com.kirtanya.reel.core.player.CaptionSpace.bottomFraction(
                style.readable.position.bottomFraction, top, top + view.height, 0, playerView.height,
                phoneControls?.coveredBottomPx() ?: 0, dp(8),
            ))
        }
        if (!captionWatch) {
            // The frame changes shape (picture mode, crop, the video's size): place captions again.
            captionWatch = true
            view.addOnLayoutChangeListener { _, l, t, r, bt, ol, ot, or, ob -> if (l != ol || t != ot || r != or || bt != ob) view.post { applyCaptionLook() } }
        }
    }
    private var captionWatch = false

    // ---------------------------------------------------------------- progress + resume

    private fun startProgressSaving() {
        progressJob?.cancel()
        progressJob = lifecycleScope.launch {
            while (isActive) {
                delay(10_000)
                val exo = player ?: continue
                if (exo.isPlaying) saveProgress()
                maybePrepareNext(exo)
                maybePrefetchNext(exo)
            }
        }
    }

    /** Is the stream healthy enough to share the link with the next episode's download (NextPrefetch / BufferWatch)? */
    private val bufferWatch = com.kirtanya.reel.core.library.BufferWatch()

    /**
     * Docs/STREAMING_V2.md §7.7: feeds the buffer watch and lets the prefetcher decide. Only while the player is on
     * screen (a backgrounded stream is suspended, and its buffer says nothing about the link).
     */
    private fun maybePrefetchNext(exo: ExoPlayer) {
        if (playback.next == null || !prefs.prefetchNext) return
        val now = now()
        val visible = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        bufferWatch.sample(now, visible && exo.playbackState == Player.STATE_READY, exo.totalBufferedDuration)
        app.nextPrefetch.consider(playback, bufferWatch.healthy(now))
    }

    private fun saveProgress(ended: Boolean = false) {
        // A placeholder's 30 s must never become this title's duration or position.
        if (placeholderHit || placeholderPending) return
        val exo = player ?: return
        val duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val position = if (ended) duration else exo.currentPosition
        app.history.save(playback, position, duration)
    }

    private fun showResumeChip(atMs: Long) {
        resumeChip.text = "Resumed at ${formatTime(atMs)} · Start over"
        resumeChip.visibility = View.VISIBLE
        if (isTelevision()) resumeChip.requestFocus()
        lifecycleScope.launch {
            delay(7_000)
            hideResumeChip()
        }
    }

    private fun hideResumeChip() {
        if (resumeChip.visibility != View.VISIBLE) return
        val hadFocus = resumeChip.hasFocus()
        resumeChip.visibility = View.GONE
        if (hadFocus) playerView.requestFocus()
    }

    // ---------------------------------------------------------------- next episode

    /**
     * From 80 % in (or 5 min left, or a minute before the learned credits), finds the next episode's
     * best matching source in the background.
     */
    private fun maybePrepareNext(exo: ExoPlayer) {
        val next = playback.next ?: return
        if (nextJob != null || !prefs.autoplayNext) return
        val duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val position = exo.currentPosition
        val credits = creditsStartMs(duration)
        if (position < duration * 0.8 && duration - position > 5 * 60_000 && (credits == null || position < credits - 60_000)) return
        prepareNext(next)
    }

    /** Play the next episode as soon as its lookup is done (the Next chip was tapped before that). */
    private var playNextWhenReady = false

    /**
     * The Next chip (shown for any episode with a next one): plays it now like Up next's Play now when the
     * lookup is done; else starts the lookup and plays the moment it is.
     */
    private fun onNextChip() {
        if (nextReady != null) { playNext(); return }
        val next = playback.next ?: return
        playNextWhenReady = true
        flashStatus("Finding ${next.label}…")
        if (nextJob?.isActive != true) { nextJob = null; prepareNext(next) }
    }

    private fun prepareNext(next: EpisodeNumber) {
        nextJob = lifecycleScope.launch {
            val nextPlayback = buildNextPlayback(next)
            if (nextPlayback == null) {
                if (playNextWhenReady) { playNextWhenReady = false; flashStatus("${next.label} isn't available yet") }
                return@launch
            }
            val req = sourceRequest(next) ?: return@launch
            app.sources.ensureReady()
            val search = withTimeoutOrNull(45_000) {
                app.aggregator.search(req, app.sources.providers(), rankPrefs(this@PlayerActivity, isTelevision(), wantedSourceLanguages(nextPlayback))).first { it.done }
            }
            // The prefetch (if one started) already fetches a specific source: play that one so the file is used.
            val source = app.nextPrefetch.chosenFor(nextPlayback.key) ?: pickNextSource(playback.source, search?.sources.orEmpty())
            nextReady = (if (source != null) nextPlayback.copy(source = source) else nextPlayback) to source
            Log.i(TAG, "next ${next.label}: ${source?.provider ?: "no source"}")
            watchForCredits()
            if (playNextWhenReady) { playNextWhenReady = false; playNext() }
        }
    }

    /** Fills in the next episode's name, still and the one after it (from TMDB, cached). */
    private suspend fun buildNextPlayback(next: EpisodeNumber): Playback? {
        val id = playback.tmdbId ?: return null
        val details = runCatching { app.tmdb.details(TitleRef(MediaType.TV, id)) }.getOrNull()
        val ep = runCatching { app.tmdb.season(id, next.season) }.getOrNull()?.firstOrNull { it.number == next.episode }
        // Announced but not out yet → no Up next. Without an air date (or if TMDB is unreachable)
        // fall back to the show's latest aired episode; [playback.next] was already checked against it.
        val airDate = ep?.airDate?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val aired = if (airDate != null) !airDate.isAfter(java.time.LocalDate.now()) else hasAired(next, details?.lastAired)
        if (!aired) return null
        return playback.copy(
            key = Playback.keyFor("tv", id, next),
            subtitle = listOfNotNull(next.label, ep?.name).joinToString(" · "),
            episode = next,
            stillPath = ep?.stillPath,
            next = details?.let { nextEpisode(it.seasons, next, it.lastAired) },
        )
    }

    /** Where this episode's credits start: a "Credits" chapter, else what the user taught us (SkipPlan). */
    private fun creditsStartMs(durationMs: Long): Long? {
        if (playback.episode == null) return null
        val learned = com.kirtanya.reel.core.player.SkipLearning.creditsRemainingMs(store.show(playback.titleKey))
        return com.kirtanya.reel.core.player.SkipPlan.creditsStartMs(durationMs, chapterSkips, learned)
    }

    /**
     * Shows the "Up next" card at the credits (learned or a chapter) or for the last 30 s; counts down
     * (Settings → Playback, 5 / 10 / 20 s), then plays the next episode.
     */
    private fun watchForCredits() {
        lifecycleScope.launch {
            while (isActive) {
                val exo = player ?: return@launch
                val duration = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                if (nextCancelled) return@launch
                if (duration != null) {
                    val credits = creditsStartMs(duration)
                    val at = com.kirtanya.reel.core.player.SkipPlan.upNextAtMs(duration, credits)
                    if (exo.currentPosition >= at) {
                        nextAtCredits = duration - exo.currentPosition > com.kirtanya.reel.core.player.SkipPlan.UP_NEXT_DEFAULT_MS + 2_000
                        if (nextAtCredits) stat("upNextAtCredits", mapOf("remainingS" to (duration - exo.currentPosition) / 1000, "chapter" to chapterSkips.any { it.first == com.kirtanya.reel.core.player.SkipKind.CREDITS }))
                        showNextCard()
                        return@launch
                    }
                }
                delay(1_000)
            }
        }
    }

    private fun showNextCard() {
        val (next, source) = nextReady ?: return
        if (nextCancelled || errorPanel.visibility == View.VISIBLE) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            nextCardPending = true
            return
        }
        // Keep the controls from popping up over the card (they'd take the remote's focus at the end).
        playerView.controllerAutoShow = false
        playerView.hideController()
        tvControls?.hide()
        phoneControls?.hideNow()
        hideSkipChip()
        nextTitle.text = "Up next · ${next.subtitle ?: next.episode?.label.orEmpty()}"
        // At the credits it says what it does there: skips them.
        nextPlay.text = if (source == null) "Choose a source" else if (nextAtCredits) "Skip credits" else "Play now"
        nextCard.visibility = View.VISIBLE
        if (isTelevision()) nextPlay.requestFocus()
        if (source == null) {
            nextCountdown.text = "No matching source found automatically"
            return
        }
        if (sleepAtEnd()) {
            nextCountdown.text = "Sleep timer: stopping after this one"
            return
        }
        countdownJob?.cancel()
        countdownJob = lifecycleScope.launch {
            var left = options.countdownS
            while (left > 0) {
                nextCountdown.text = "Playing in $left…"
                delay(1_000)
                val exo = player ?: return@launch
                // Paused by the user → the countdown waits too.
                if (exo.isPlaying || exo.playbackState == Player.STATE_ENDED) left--
            }
            autoPlayNext()
        }
    }

    private fun hideNextCard() {
        countdownJob?.cancel()
        nextCard.visibility = View.GONE
        playerView.controllerAutoShow = true
    }

    private fun cancelNext() {
        nextCancelled = true
        hideNextCard()
        playerView.requestFocus()
    }

    /** The countdown ran out (or the episode ended): play on, unless enough untouched episodes went by to ask first. */
    private fun autoPlayNext() {
        val untouched = com.kirtanya.reel.core.player.AutoNext.untouchedAfter(untouchedBefore, interacted)
        if (com.kirtanya.reel.core.player.AutoNext.askStillWatching(untouched)) showStillWatching()
        else playNext(auto = true)
    }

    /**
     * "Still watching?" with Continue / Stop instead of the next episode; nobody answers in 60 s → the
     * player stops and closes (the TV can go to its screensaver).
     */
    private fun showStillWatching() {
        if (overlays.stillCard.visibility == View.VISIBLE) return
        hideNextCard()
        overlays.stillCard.visibility = View.VISIBLE
        if (isTelevision()) overlays.stillContinue.requestFocus()
        stat("stillWatching", mapOf("asked" to true, "untouched" to untouchedBefore + 1))
        stillJob?.cancel()
        stillJob = lifecycleScope.launch {
            delay(com.kirtanya.reel.core.player.AutoNext.ASK_TIMEOUT_MS)
            stat("stillWatching", mapOf("answer" to "timeout"))
            player?.pause()
            saveProgress()
            finish()
        }
    }

    private fun answerStillWatching(keepGoing: Boolean) {
        stillJob?.cancel()
        overlays.stillCard.visibility = View.GONE
        stat("stillWatching", mapOf("answer" to if (keepGoing) "continue" else "stop"))
        if (keepGoing) playNext() else {
            player?.pause()
            saveProgress()
            finish()
        }
    }

    /**
     * Plays the next episode. [auto] = the countdown did it (the untouched-episodes count carries on);
     * by hand (Play now, Skip credits, Next) the remaining time teaches where this show's credits start.
     */
    private fun playNext(auto: Boolean = false) {
        val (next, source) = nextReady ?: return
        // Never jump to the next episode from the background.
        if (leavingForNext || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        leavingForNext = true
        saveProgress()
        if (!auto) learnCredits()
        flushIntroLearning()
        val untouched = if (auto) com.kirtanya.reel.core.player.AutoNext.untouchedAfter(untouchedBefore, interacted) else 0
        if (source != null) {
            startActivity(forPlayback(this, next).putExtra(EXTRA_UNTOUCHED, untouched).apply {
                // A sleep timer in minutes keeps running into the next episode.
                if (sleepChoice.minutes != null) putExtra(EXTRA_SLEEP, sleepChoice.name).putExtra(EXTRA_SLEEP_AT, sleepSetAt)
            })
        } else openSources(next.episode)
        finish()
    }

    // ---------------------------------------------------------------- remote control

    /** Key whose press we used for seeking: its release is ours too, or PlayerView would open the controls. */
    private var seekKey: Int? = null
    private var lastSeekAt = 0L

    /** Any touch counts as watching (Still watching? asks only after untouched episodes). */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) interacted = true
        return super.dispatchTouchEvent(ev)
    }

    /**
     * TV remote: ←/→ skip one step (Settings → Playback, 10 s by default) while the controls are hidden
     * (with them shown, the controls take the keys). Holding the key keeps skipping, about three times a
     * second, 30 s at a time after 2 s. OK presses the Skip chip while it shows and the strip is hidden.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) interacted = true
        if (exitGuard(event)) return true
        val exo = player
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (ok && skipChip.visibility == View.VISIBLE && tvControls?.visible == false && nextCard.visibility != View.VISIBLE &&
            overlays.stillCard.visibility != View.VISIBLE && resumeChip.visibility != View.VISIBLE
        ) {
            if (event.action == KeyEvent.ACTION_UP) skipNow()
            return true
        }
        val isSeekKey = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
        if (isSeekKey && event.action == KeyEvent.ACTION_UP && seekKey == event.keyCode) {
            seekKey = null
            return true
        }
        val overlayUp = nextCard.visibility == View.VISIBLE || resumeChip.visibility == View.VISIBLE || errorPanel.visibility == View.VISIBLE ||
            overlays.stillCard.visibility == View.VISIBLE || overlays.notReady.visibility == View.VISIBLE || overlays.bufferActionsShown
        val controls = tvControls
        // TV: the strip takes OK/↑/↓/Back/media keys first (unless a chip or card holds the remote).
        if (controls != null && exo != null && errorPanel.visibility != View.VISIBLE && overlays.notReady.visibility != View.VISIBLE &&
            (controls.visible || !overlayUp) && controls.handleKey(event)
        ) return true
        val controlsUp = controls?.visible ?: playerView.isControllerFullyVisible
        if (exo != null && isSeekKey && event.action == KeyEvent.ACTION_DOWN && !overlayUp &&
            (seekKey == event.keyCode || !controlsUp)
        ) {
            seekKey = event.keyCode
            val now = android.os.SystemClock.uptimeMillis()
            if (event.repeatCount > 0 && now - lastSeekAt < 300) return true
            lastSeekAt = now
            val held = event.eventTime - event.downTime
            val step = com.kirtanya.reel.core.player.SeekStep.remoteStepMs(options.seekStepS, held) * (if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1)
            val end = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: Long.MAX_VALUE
            val target = (exo.currentPosition + step).coerceIn(0, end)
            if (step < 0) {
                // Backward: the keyframe before the target (CLOSEST_SYNC could land after it), then back.
                exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.PREVIOUS_SYNC)
                exo.seekTo(target)
                exo.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            } else {
                exo.seekTo(target)
            }
            flashStatus((if (step > 0) "+" else "−") + "${kotlin.math.abs(step) / 1000} s · " + formatTime(target))
            return true
        }
        if (resumeChip.visibility == View.VISIBLE && resumeChip.hasFocus() && event.action == KeyEvent.ACTION_DOWN &&
            event.keyCode != KeyEvent.KEYCODE_DPAD_CENTER && event.keyCode != KeyEvent.KEYCODE_ENTER
        ) {
            hideResumeChip()
        }
        return super.dispatchKeyEvent(event)
    }

    private val tvDevice by lazy { isTelevision() }
    private val exitChip get() = overlays.exitChip
    private var exitChipJob: Job? = null
    private val exitGuard = com.kirtanya.reel.core.input.PlayerExitGuard()

    /** TV: the first Back shows "Press Back again to exit" instead of leaving; a second one leaves ([PlayerExitGuard]). */
    private fun exitGuard(event: KeyEvent): Boolean {
        if (!tvDevice || event.keyCode != KeyEvent.KEYCODE_BACK) return false
        val verdict = when (event.action) {
            KeyEvent.ACTION_DOWN -> exitGuard.onBackDown(
                event.repeatCount, controlsOpen = tvControls?.visible == true,
                errorShown = errorPanel.visibility == View.VISIBLE, chipShown = exitChip.visibility == View.VISIBLE,
            )
            KeyEvent.ACTION_UP -> exitGuard.onBackUp()
            else -> return false
        }
        return when (verdict) {
            com.kirtanya.reel.core.input.PlayerExitGuard.Verdict.Pass -> false
            com.kirtanya.reel.core.input.PlayerExitGuard.Verdict.Swallow -> true
            com.kirtanya.reel.core.input.PlayerExitGuard.Verdict.ShowChip -> {
                exitChip.visibility = View.VISIBLE
                exitChipJob?.cancel()
                exitChipJob = lifecycleScope.launch {
                    delay(3_000)
                    exitChip.visibility = View.GONE
                }
                true
            }
            // The same way out as Back used to take (the back callback, then the activity's own).
            com.kirtanya.reel.core.input.PlayerExitGuard.Verdict.Exit -> {
                onBackPressedDispatcher.onBackPressed()
                true
            }
        }
    }

    // ---------------------------------------------------------------- status + errors

    private fun startStats(h: String) {
        statsJob?.cancel()
        statsJob = lifecycleScope.launch {
            while (isActive) {
                onStartStats(app.engine.snapshot(h))
                delay(1000)
            }
        }
    }

    /** One tick a second while the film isn't playing: refresh the info card and let [patience] decide about leaving. */
    private fun onStartStats(s: com.kirtanya.reel.engine.TorrentSnapshot?) {
        val exo = player
        if (!bufferWanted || exo?.playbackState == Player.STATE_READY || leavingForNext || isFinishing ||
            errorPanel.visibility == View.VISIBLE || overlays.notReady.visibility == View.VISIBLE
        ) return
        val sample = s?.let { com.kirtanya.reel.core.player.BufferSample(it.hasMetadata, it.peers, it.seeds, it.downBps.toLong(), it.doneBytes) } ?: lastSample
        lastSample = sample
        if (sample.hasMetadata && bufferBaseline == null) {
            bufferBaseline = sample.doneBytes
            val file = preparedStream?.file
            bufferTarget = com.kirtanya.reel.core.player.BufferInfoBuilder.startTargetBytes(
                file?.size ?: playback.source.sizeBytes, app.history.get(playback.key)?.durationMs, playback.source.quality.label, file?.extension ?: "mkv",
            )
        }
        // Mid-film: the card only for a real stall (two ticks), and never a switch.
        if (firstFrameShown) {
            if (++rebufferTicks >= 2) showBuffer(overVideo = true)
            return
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val searchable = autoSwitches < com.kirtanya.reel.core.player.TorrentFallback.MAX_AUTO_SWITCHES && playback.tmdbId != null
        val next = nextTorrent()
        val verdict = patience.update(
            com.kirtanya.reel.core.player.StartSample(waitedMs, sample.hasMetadata, sample.peers, sample.downBps, sample.doneBytes),
            canSwitch = searchable && next != null, searchable = searchable,
        )
        waitedMs += 1000
        if (verdict.findAlternates) searchAlternates()
        when (verdict.action) {
            com.kirtanya.reel.core.player.PatienceAction.SWITCH -> if (next != null) return switchToTorrent(next, verdict.reason)
            com.kirtanya.reel.core.player.PatienceAction.COUNTDOWN -> {
                val was = overlays.bufferActionsShown
                showBuffer(com.kirtanya.reel.core.player.BufferInfoBuilder.facts(next!!).let {
                    BufferCountdown(verdict.secondsLeft, verdict.reason?.text.orEmpty(), it.takeIf { f -> f.isNotBlank() })
                })
                // TV: the remote lands on "Keep waiting" the moment the question appears.
                if (!was && isTelevision()) overlays.bufferKeep.requestFocus()
                return
            }
            com.kirtanya.reel.core.player.PatienceAction.WAIT -> Unit
        }
        showBuffer()
    }

    /** The torrent that would take over now: the best other one of this film / episode not tried yet. */
    private fun nextTorrent(): Source? {
        val ranked = alternates ?: return null
        val avoidAv1 = rankPrefs(this, isTelevision()).avoidAv1
        return com.kirtanya.reel.core.player.TorrentFallback.pick(playback.source, ranked, triedSources, skip = { avoidAv1 && it.quality.av1 })
    }

    /** Looks for other sources of this film / episode (once); the list is what [nextTorrent] picks from. */
    private fun searchAlternates() {
        if (alternates != null || alternatesJob?.isActive == true) return
        alternatesJob = lifecycleScope.launch { alternates = rankedAlternatives() ?: emptyList() }
    }

    /** Draws the card from the latest sample ([countdown]: the switch question instead of the stage). */
    private fun showBuffer(countdown: BufferCountdown? = null, overVideo: Boolean = false) {
        val ahead = if (overVideo) player?.let { (it.bufferedPosition - it.currentPosition).coerceAtLeast(0) } else null
        val fileSize = preparedStream?.file?.size
        val need = com.kirtanya.reel.core.stream.PlayerBuffers.rate(
            fileSize ?: playback.source.sizeBytes, player?.duration?.takeIf { it > 0 }, playback.source.quality.label,
        )
        val info = com.kirtanya.reel.core.player.BufferInfoBuilder.build(
            playback.source, fileSize, lastSample, bufferBaseline, bufferTarget, rebufferAheadMs = ahead,
        ).copy(lineNote = com.kirtanya.reel.core.net.LineSpeed.bufferingLine(lineMbps, need, lastSample.downBps))
        status.visibility = View.GONE
        overlays.bindBuffer(info, countdown, overVideo)
    }

    /** The line's speed for the buffering card and chip (docs/WATCH_AND_DOWNLOAD_PLAN.md B2). */
    private var lineMbps: Double? = null
    private var lineChecked = false

    /**
     * Once per player: the last speed test when it is recent and from this network; otherwise a 3 s test (it shares
     * the line with the stream for those seconds, which is why a recent result is used whenever there is one).
     */
    private fun checkLine() {
        if (lineChecked || localFile) return
        lineChecked = true
        val meter = ReelApp.get(this).lineSpeed
        val network = meter.networkKey()
        val last = meter.last.value
        lineMbps = last?.takeIf { it.network == network }?.mbps
        if (com.kirtanya.reel.core.net.LineSpeed.freshForPlayer(last, System.currentTimeMillis(), network)) return
        lifecycleScope.launch { meter.measure(quick = true)?.let { lineMbps = it.mbps } }
    }

    private fun hideBuffer() {
        bufferWanted = false
        rebufferTicks = 0
        val hadFocus = overlays.bufferActionsShown
        overlays.hideBuffer()
        if (hadFocus && isTelevision()) playerView.requestFocus()
    }

    /** "Keep waiting": the question goes away and the source gets another 30 s. */
    private fun keepWaiting() {
        patience.keepWaiting(waitedMs)
        stat("keepWaiting", mapOf("waitedS" to waitedMs / 1000, "peers" to lastSample.peers, "meta" to lastSample.hasMetadata))
        showBuffer()
        if (isTelevision()) playerView.requestFocus()
    }

    /** The next player starts this film at the same place with [alt]; this one's stream stops in onDestroy. */
    private fun switchToTorrent(alt: Source, reason: com.kirtanya.reel.core.player.GiveUpReason?) {
        if (leavingForNext || isFinishing) return
        leavingForNext = true
        stat("sourceSwitch", mapOf(
            "reason" to reason?.name, "waitedS" to waitedMs / 1000, "meta" to lastSample.hasMetadata, "peers" to lastSample.peers,
            "doneKB" to ((lastSample.doneBytes - (bufferBaseline ?: 0)) / 1024), "from" to playback.source.key, "to" to alt.key, "hops" to autoSwitches + 1,
        ))
        startActivity(forPlayback(this, playback.copy(source = alt), startAtMs)
            .putExtra(EXTRA_NOTE, com.kirtanya.reel.core.player.TorrentFallback.switchNote(alt))
            .putExtra(EXTRA_AUTO_SWITCHES, autoSwitches + 1)
            .putExtra(EXTRA_TRIED, (triedSources + alt.key).toTypedArray())
            .putExtra(EXTRA_UNTOUCHED, untouchedBefore)
            .apply { if (sleepChoice.minutes != null) putExtra(EXTRA_SLEEP, sleepChoice.name).putExtra(EXTRA_SLEEP_AT, sleepSetAt) })
        finish()
    }

    /** The title's backdrop behind the start card (decoration: no backdrop, no problem). */
    private fun loadBufferBackdrop() {
        val url = com.kirtanya.reel.core.tmdb.TmdbImages.backdrop(playback.backdropPath ?: playback.stillPath) ?: return
        val request = coil3.request.ImageRequest.Builder(this).data(url)
            .target(onSuccess = { overlays.bufferBackdrop.setImageDrawable(it.asDrawable(resources)) })
            .build()
        coil3.SingletonImageLoader.get(this).enqueue(request)
    }

    private fun showStatus(text: String) {
        status.text = text
        status.visibility = View.VISIBLE
    }

    private fun flashStatus(text: String) {
        showStatus(text)
        flashJob?.cancel()
        flashJob = lifecycleScope.launch {
            delay(1_200)
            if (player?.playbackState == Player.STATE_READY) status.visibility = View.GONE
        }
    }

    private fun showError(text: String, allowExternal: Boolean = true) {
        reportError(text)
        status.visibility = View.GONE
        hideBuffer()
        nextCancelled = true
        hideNextCard()
        errorText.text = text
        errorPanel.visibility = View.VISIBLE
        errorExternal.visibility = if (allowExternal && !localFile && (preparedStream != null || (playback.source.kind == SourceKind.DIRECT && streamUrl != null))) View.VISIBLE else View.GONE
        errorSources.visibility = if (playback.tmdbId != null) View.VISIBLE else View.GONE
        (if (errorSources.visibility == View.VISIBLE) errorSources else errorPanel.getChildAt(errorPanel.childCount - 1)).requestFocus()
    }

    /**
     * Hands the stream to VLC / MX / Just Player. Torrents get the engine's HTTP URL (the in-app
     * player reads directly, which other apps can't); direct links keep their own URL.
     */
    private fun openExternal() {
        val torrentInfo = preparedStream
        val url = when {
            torrentInfo != null -> app.engine.httpUrlFor(torrentInfo)
            playback.source.kind == SourceKind.DIRECT -> streamUrl
            else -> null
        } ?: return
        val mime = torrentInfo?.mimeType ?: "video/*"
        externalHandoff = true
        stoppedSinceHandoff = false
        startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mime), "Open with"))
    }

    /** Back to Reel's Sources screen for this title / episode; [resumeAtMs] = the next source starts there. */
    private fun openSources(episode: EpisodeNumber?, resumeAtMs: Long? = null) {
        val type = playback.tmdbType ?: return
        val id = playback.tmdbId ?: return
        startActivity(MainActivity.openSources(this, type, id, episode?.season, episode?.episode, resumeAtMs))
    }

    /** Where this film / episode is now (or where it was about to start, while still finding peers). */
    private fun currentPositionMs(): Long =
        player?.takeIf { it.playbackState != Player.STATE_IDLE || firstFrameShown }?.currentPosition ?: startAtMs

    /**
     * Settings → Change source: the Sources page for this film / episode; the source picked there
     * plays from here. This player saves its position and closes, which stops its stream (onDestroy,
     * owner-checked), so the new one never competes with it. History keeps one entry (same key) and
     * the new player's first save makes the new source the remembered one.
     */
    private fun changeSource() {
        if (!PlayerSourceChange.available(playback) || leavingForNext) return
        val at = currentPositionMs()
        saveProgress()
        leavingForNext = true
        Log.i(TAG, "change source for ${playback.key} at ${formatTime(at)}")
        openSources(playback.episode, at)
        finish()
    }

    // ---------------------------------------------------------------- Change source page (inside the panel)

    /** The search behind the Change source page; the Sources page's cache answers a repeat at once. */
    private var sourceSearch: com.kirtanya.reel.core.sources.SourceSearch? = null
    private var sourceSearchJob: Job? = null

    /** The page opened: search this film / episode with the app's own source search (same ranking as the Sources page). */
    private fun searchSources() {
        val req = sourceRequest(playback.episode) ?: return
        com.kirtanya.reel.ui.sources.cachedSearch(req.key)?.let { sourceSearch = it; return }
        if (sourceSearchJob?.isActive == true) return
        sourceSearchJob = lifecycleScope.launch {
            app.sources.ensureReady()
            app.aggregator.search(req, app.sources.providers(), rankPrefs(this@PlayerActivity, isTelevision(), wantedSourceLanguages())).collect {
                sourceSearch = it
                if (it.done) com.kirtanya.reel.ui.sources.cacheSearch(req.key, it)
                tvControls?.refreshPanel()
                phoneControls?.refreshPanel()
            }
        }
    }

    /**
     * A source picked on the Change source page plays from here, same hand-over as the Sources page's: save the
     * position, start the new player at it, close this one (its stream stops in onDestroy, owner-checked).
     * A torrent picked on the phone while a direct link plays needs the phone's network rule asked first: that
     * question lives on the Sources page, so it opens there.
     */
    private fun pickSource(alt: Source) {
        if (leavingForNext) return
        if (alt.kind == SourceKind.TORRENT && !app.isTv && playback.source.kind != SourceKind.TORRENT) { changeSource(); return }
        val at = currentPositionMs()
        saveProgress()
        leavingForNext = true
        Log.i(TAG, "switch source for ${playback.key} at ${formatTime(at)} to ${alt.key}")
        startActivity(forPlayback(this, playback.copy(source = alt), at)
            .apply { if (sleepChoice.minutes != null) putExtra(EXTRA_SLEEP, sleepChoice.name).putExtra(EXTRA_SLEEP_AT, sleepSetAt) })
        finish()
    }

    // ---------------------------------------------------------------- debrid placeholder clips

    /**
     * How long this film / episode should run: the test hook, else TMDB (the episode's own runtime, else the
     * show's / film's), else a remembered duration that looks like a real title (PlaceholderCheck.expectedMs).
     */
    private suspend fun expectedRuntimeMs(): Long? {
        intent.getLongExtra(EXTRA_EXPECTED_MS, -1L).takeIf { it > 0 }?.let { return it }
        val id = playback.tmdbId ?: return null
        val runtime = withTimeoutOrNull(4_000) {
            runCatching {
                val ep = playback.episode
                if (playback.tmdbType == "tv") {
                    val own = ep?.let { e -> app.tmdb.season(id, e.season).firstOrNull { it.number == e.episode }?.runtimeMin }
                    own ?: app.tmdb.details(TitleRef(MediaType.TV, id)).runtimeMin
                } else app.tmdb.details(TitleRef(MediaType.MOVIE, id)).runtimeMin
            }.getOrNull()
        }
        return com.kirtanya.reel.core.player.PlaceholderCheck.expectedMs(runtime, app.history.get(playback.key)?.durationMs)
    }

    /**
     * The media's length is known. Under 3 minutes for a debrid link of a film / episode: hold playback (nothing
     * saved meanwhile) while the expected runtime arrives, then either flag a placeholder or play on.
     */
    private fun checkPlaceholderDuration(durationMs: Long) {
        if (!placeholderCandidate || placeholderChecked || placeholderHit) return
        placeholderChecked = true
        if (durationMs >= com.kirtanya.reel.core.player.PlaceholderCheck.MAX_PLACEHOLDER_MS) return
        val exo = player ?: return
        placeholderPending = true
        exo.playWhenReady = false
        lifecycleScope.launch {
            val expected = withTimeoutOrNull(2_500) { expectedRuntime?.await() }
            placeholderPending = false
            if (com.kirtanya.reel.core.player.PlaceholderCheck.byDuration(durationMs, expected)) {
                onPlaceholder(com.kirtanya.reel.core.player.PlaceholderReason.DURATION, durationMs, expected, null, null)
            } else if (!placeholderHit) {
                player?.playWhenReady = true
            }
        }
    }

    /**
     * This link played the addon's "downloading" clip: stop it at once, save nothing, remember the source as not
     * ready (30 min), then hand over to another source that looks cached, or show the Not ready card.
     */
    private fun onPlaceholder(reason: com.kirtanya.reel.core.player.PlaceholderReason, actualMs: Long?, expectedMs: Long?, pattern: String?, host: String?) {
        if (placeholderHit || isFinishing || leavingForNext) return
        placeholderHit = true
        placeholderPending = false
        player?.let {
            it.playWhenReady = false
            it.stop()
        }
        progressJob?.cancel()
        nextJob?.cancel()
        nextCancelled = true
        hideNextCard()
        hideResumeChip()
        hideSkipChip()
        tvControls?.hide()
        phoneControls?.hideNow()
        val src = playback.source
        NotReadyMemory.mark(src.key)
        stat("placeholder", mapOf(
            // Host only: the addon's link carries the user's debrid key in its path.
            "host" to (host ?: src.url?.let { runCatching { Uri.parse(it).host }.getOrNull() }),
            "reason" to reason.stat,
            "pattern" to pattern,
            "expectedMin" to expectedMs?.div(60_000),
            "actualS" to actualMs?.div(1_000),
            "marked" to com.kirtanya.reel.core.sources.DebridCache.of(src).name,
            "addon" to addonName(),
            "hops" to placeholderHops,
        ))
        showNotReady(searching = true)
        lifecycleScope.launch {
            // Which clip it was (the file name only: the rest of the link carries the debrid key).
            val clip = pattern?.takeIf { com.kirtanya.reel.core.player.StatusClip.kindOf(it) != null }
                ?: src.url?.let { url -> withContext(Dispatchers.IO) { com.kirtanya.reel.core.player.ReadyCheck.probe(checkClient(), url, src.headers, com.kirtanya.reel.core.sources.CHROME_UA) }.clip }
            val kind = clip?.let { com.kirtanya.reel.core.player.StatusClip.kindOf(it) }
            stat("placeholderClip", mapOf("clip" to clip, "kind" to kind?.name, "addon" to addonName()))
            if (kind == com.kirtanya.reel.core.player.ClipKind.ACCOUNT) {
                // Every link through this account will say the same: switching only plays more of these clips.
                showAccountRefused(debridService())
                return@launch
            }
            val started = now()
            val alt = if (placeholderHops >= com.kirtanya.reel.core.player.PlaceholderCheck.MAX_SWITCHES) null else findAlternative()
            stat("placeholderFallback", mapOf("found" to (alt != null), "ms" to now() - started,
                "to" to alt?.let { com.kirtanya.reel.core.player.PlaceholderCheck.label(it) },
                "cache" to alt?.let { com.kirtanya.reel.core.sources.DebridCache.of(it).name }))
            when {
                alt != null && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isFinishing -> switchTo(alt)
                kind == com.kirtanya.reel.core.player.ClipKind.FAILED ->
                    showSourceFailed()
                else -> waitForDebrid(src)
            }
        }
    }

    /** "AllDebrid", from the addon's name ("Torrentio AD"); a general name when it doesn't say. */
    private fun debridService() =
        com.kirtanya.reel.core.player.DebridWait.serviceName(playback.source.provider) ?: "Your debrid service"

    /** Short timeouts: these checks only read where a link ends up. */
    private fun checkClient() = app.http.newBuilder()
        .connectTimeout(6, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    /**
     * No other source is ready and the service is still fetching this one (opening the link started it): check
     * the same link now and then (DebridWait) and play it the moment it's there, instead of leaving the user on
     * a dead end. Stops after 10 minutes, on a failure clip, or when the player is left.
     */
    private fun waitForDebrid(src: Source) {
        val url = src.url ?: return showNotReady(searching = false)
        val service = debridService()
        val started = now()
        showNotReady(text = com.kirtanya.reel.core.player.DebridWait.waitingText(service, 0), retry = false)
        lifecycleScope.launch {
            val clock = launch {
                while (true) {
                    delay(1_000)
                    overlays.notReadyText.text = com.kirtanya.reel.core.player.DebridWait.waitingText(service, now() - started)
                }
            }
            val client = checkClient()
            var attempt = 0
            var outcome = "gaveUp"
            while (com.kirtanya.reel.core.player.DebridWait.keepWaiting(now() - started)) {
                delay(com.kirtanya.reel.core.player.DebridWait.delayMs(attempt++))
                // Left the player (Home on TV): stop asking; Try again picks it up later.
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { outcome = "left"; break }
                val answer = withContext(Dispatchers.IO) {
                    com.kirtanya.reel.core.player.ReadyCheck.probe(client, url, src.headers, com.kirtanya.reel.core.sources.CHROME_UA)
                }
                if (answer.readiness == com.kirtanya.reel.core.player.Readiness.READY) { outcome = "ready"; break }
                val kind = answer.clip?.let { com.kirtanya.reel.core.player.StatusClip.kindOf(it) }
                if (kind == com.kirtanya.reel.core.player.ClipKind.ACCOUNT || kind == com.kirtanya.reel.core.player.ClipKind.FAILED) {
                    outcome = kind.name.lowercase(); break
                }
            }
            clock.cancel()
            stat("debridWait", mapOf("outcome" to outcome, "waitedS" to (now() - started) / 1000, "checks" to attempt, "addon" to addonName()))
            when (outcome) {
                "ready" -> retryPlaceholderSource()
                "account" -> showAccountRefused(service)
                "failed" -> showSourceFailed()
                "left" -> Unit
                else -> showNotReady(text = com.kirtanya.reel.core.player.DebridWait.gaveUpText(service))
            }
        }
    }

    /** The addon's short name for the card and chip ("Debridio | RD" → "Debridio"). */
    private fun addonName() = com.kirtanya.reel.core.sources.SourceFacts.providerLabel(playback.source.provider)

    /**
     * Another source for this film / episode that is ready now. Candidates (PlaceholderFallback: the test hook's
     * list, else a fresh search, up to 15 s, taking whatever has answered by then; no AV1 where the device can't
     * decode it) are checked before switching (ReadyCheck: where each link ends up, 3 at a time, ≤ 12 s): debrid
     * addons list hundreds of links and most aren't cached, so trying them blindly meant player after player
     * playing "downloading" clips. Not-ready ones are marked so the Sources page lists them last.
     */
    private suspend fun findAlternative(): Source? {
        val notReady = { key: String -> NotReadyMemory.isNotReady(key) }
        val ranked = rankedAlternatives() ?: return null
        val avoidAv1 = rankPrefs(this, isTelevision()).avoidAv1
        val candidates = com.kirtanya.reel.core.player.PlaceholderFallback
            .candidates(playback.source, ranked, notReady, skip = { avoidAv1 && it.quality.av1 })
            .take(com.kirtanya.reel.core.player.ReadyCheck.MAX_CHECKS)
        if (candidates.isEmpty()) return null
        val client = checkClient()
        val started = now()
        val (pick, answers) = com.kirtanya.reel.core.player.ReadyCheck.firstReady(candidates) { s ->
            withContext(Dispatchers.IO) {
                com.kirtanya.reel.core.player.ReadyCheck.check(client, s.url!!, s.headers, com.kirtanya.reel.core.sources.CHROME_UA)
            }
        }
        answers.forEach { (s, r) -> if (r == com.kirtanya.reel.core.player.Readiness.NOT_READY) NotReadyMemory.mark(s.key) }
        stat("placeholderCheck", mapOf(
            "candidates" to candidates.size,
            "checked" to answers.size,
            "notReady" to answers.count { it.value == com.kirtanya.reel.core.player.Readiness.NOT_READY },
            "failed" to answers.count { it.value == com.kirtanya.reel.core.player.Readiness.FAILED },
            "found" to (pick != null),
            "ms" to now() - started,
        ))
        return pick
    }

    /**
     * The ranked sources of this film / episode: the test hook's list, else a fresh search (up to 15 s, whatever has
     * answered by then). Null when there is nothing to search for.
     */
    private suspend fun rankedAlternatives(): List<Source>? =
        intent.getStringExtra(EXTRA_ALTERNATIVES)?.let { list ->
            runCatching { json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Source.serializer()), list) }.getOrDefault(emptyList())
        } ?: run {
            val req = sourceRequest(playback.episode) ?: return null
            // The Sources page's finished search for this title answers at once.
            com.kirtanya.reel.ui.sources.cachedSearch(req.key)?.let { return it.sources }
            var latest: List<Source> = emptyList()
            app.sources.ensureReady()
            withTimeoutOrNull(15_000) {
                app.aggregator.search(req, app.sources.providers(), rankPrefs(this@PlayerActivity, isTelevision(), wantedSourceLanguages()))
                    .transformWhile { emit(it); !it.done }
                    .collect { latest = it.sources }
            }
            latest
        }

    /** Plays [alt] from where this one was to start, with a chip saying why (Change source's hand-over). */
    private fun switchTo(alt: Source) {
        leavingForNext = true
        val note = com.kirtanya.reel.core.player.PlaceholderCheck.switchNote(addonName(), alt)
        startActivity(forPlayback(this, playback.copy(source = alt), startAtMs)
            .putExtra(EXTRA_NOTE, note)
            .putExtra(EXTRA_HOPS, placeholderHops + 1)
            .putExtra(EXTRA_UNTOUCHED, untouchedBefore)
            .apply { if (sleepChoice.minutes != null) putExtra(EXTRA_SLEEP, sleepChoice.name).putExtra(EXTRA_SLEEP_AT, sleepSetAt) })
        finish()
    }

    /** "Try again": the same source resolved afresh (the addon may have it by now). */
    private fun retryPlaceholderSource() {
        NotReadyMemory.clear(playback.source.key)
        stat("placeholderRetry", mapOf("addon" to addonName()))
        leavingForNext = true
        // The same intent (test hooks included), starting where this one was to start.
        val again = Intent(intent).setClass(this, PlayerActivity::class.java).putExtra(EXTRA_START_MS, startAtMs)
        again.removeExtra(EXTRA_NOTE)
        startActivity(again)
        finish()
    }

    /** The Not ready card; [searching] = still looking for another source (no buttons yet). */
    private fun showNotReady(searching: Boolean) = showNotReady(
        com.kirtanya.reel.core.player.PlaceholderCheck.notReadyText(addonName()) + if (searching) "\n\nLooking for another source…" else "",
        buttons = !searching,
    )

    /**
     * The Not ready card with [title] and [text]. [retry] = show Try again (not while the player is already waiting, nor
     * when trying again can't help); [dead] = this source won't work, so the next button becomes the main action.
     */
    private fun showNotReady(
        text: String, buttons: Boolean = true, retry: Boolean = true,
        title: String = "Not ready yet", dead: Boolean = false,
    ) {
        status.visibility = View.GONE
        hideBuffer()
        overlays.notReadyTitle.text = title
        overlays.notReadyText.text = text
        overlays.notReadyButtons.visibility = if (buttons) View.VISIBLE else View.GONE
        val retryShown = retry && !dead
        val sources = playback.tmdbId != null
        overlays.notReadyRetry.visibility = if (retryShown) View.VISIBLE else View.GONE
        overlays.notReadySources.visibility = if (sources) View.VISIBLE else View.GONE
        overlays.setPrimary(overlays.notReadySources, dead && sources)
        overlays.setPrimary(overlays.notReadyBack, dead && !sources)
        overlays.notReady.visibility = View.VISIBLE
        if (buttons) (if (retryShown) overlays.notReadyRetry else if (sources) overlays.notReadySources else overlays.notReadyBack).requestFocus()
    }

    private fun showAccountRefused(service: String) = showNotReady(
        text = com.kirtanya.reel.core.player.DebridWait.accountText(service),
        title = com.kirtanya.reel.core.player.DebridWait.accountTitle(service), dead = true,
    )

    private fun showSourceFailed() = showNotReady(
        text = com.kirtanya.reel.core.player.DebridWait.failedText(addonName()),
        title = com.kirtanya.reel.core.player.DebridWait.FAILED_TITLE, dead = true,
    )

    /** The chip a player that took over from a placeholder shows for its first seconds. */
    private fun showNotice(text: String) {
        overlays.noticeChip.text = text
        overlays.noticeChip.visibility = View.VISIBLE
        lifecycleScope.launch {
            delay(10_000)
            overlays.noticeChip.visibility = View.GONE
        }
    }

    /** TV strip: the title's logo artwork instead of its name (the name stays when there's none). */
    private fun loadTitleLogo(c: TvControls) {
        val id = playback.tmdbId ?: return
        val ref = com.kirtanya.reel.core.tmdb.TitleRef(
            if (playback.tmdbType == com.kirtanya.reel.core.tmdb.MediaType.TV.path) com.kirtanya.reel.core.tmdb.MediaType.TV else com.kirtanya.reel.core.tmdb.MediaType.MOVIE, id,
        )
        lifecycleScope.launch {
            val path = runCatching { ReelApp.get(this@PlayerActivity).tmdb.logo(ref) }.getOrNull()
            c.setLogo(com.kirtanya.reel.core.tmdb.TmdbImages.titleLogo(path, "w500")) { url, done ->
                // Software bitmap: TvControls reads its pixels to decide whether a black wordmark needs whitening.
                val request = coil3.request.ImageRequest.Builder(this@PlayerActivity).data(url)
                    .allowHardware(false)
                    .target(onSuccess = { done(it.asDrawable(resources)) }, onError = { done(null) })
                    .build()
                coil3.SingletonImageLoader.get(this@PlayerActivity).enqueue(request)
            }
        }
    }

    /** The Change source row for the settings panel: off (with a note) for a file without TMDB info. */
    private fun changeSourceRow() =
        if (PlayerSourceChange.available(playback)) PanelExtra(CHANGE_SOURCE_ROW) { changeSource() }
        else PanelExtra(CHANGE_SOURCE_ROW, note = PlayerSourceChange.NO_SOURCES_NOTE, action = null)

    // ---------------------------------------------------------------- picture in picture

    private fun pipParams(): android.app.PictureInPictureParams {
        val v = player?.videoSize
        val ratio = if (v != null && v.width > 0 && v.height > 0) {
            // Android allows 1:2.39 … 2.39:1.
            val r = com.kirtanya.reel.core.player.CropBars.aspect(v.width * v.pixelWidthHeightRatio / v.height, cropPercent).coerceIn(1 / 2.39f, 2.39f)
            android.util.Rational((r * 1000).toInt(), 1000)
        } else android.util.Rational(16, 9)
        return android.app.PictureInPictureParams.Builder().setAspectRatio(ratio).build()
    }

    private fun enterPip() {
        if (isTelevision() || player == null) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    /** Home while a film plays: keep watching in a small window. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.isPlaying == true && !externalHandoff && !leavingForNext) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            phoneControls?.hideNow()
            status.visibility = View.GONE
            hideResumeChip()
            hideSkipChip()
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        preparedStream?.let { app.engine.resumeStream(it.infoHash, it) }
        // We stopped the player in onStop: reload from the same position (from disk, quickly).
        // After a real hand-off to another player, stay idle; its play button prepares again.
        val exo = player
        if (exo != null && exo.playbackState == Player.STATE_IDLE && streamUrl != null && errorPanel.visibility != View.VISIBLE &&
            !placeholderHit && !(externalHandoff && stoppedSinceHandoff)
        ) {
            // Preparing again anyway: late subtitles join here for free.
            if (pendingSubs.isNotEmpty()) attachSubtitles(pendingSubs, "return", prepare = false)
            exo.prepare()
        }
    }

    override fun onResume() {
        super.onResume()
        // The chooser is translucent: if it was dismissed without opening anything, we never
        // stopped, and the stream is ours again.
        if (externalHandoff && !stoppedSinceHandoff) externalHandoff = false
        // Lifecycle is STARTED here (not yet in onStart), so the card can come back.
        if (nextCardPending) {
            nextCardPending = false
            showNextCard()
        }
    }

    override fun onStop() {
        super.onStop()
        app.playerBuffering.set(false)
        saveProgress()
        flushIntroLearning()
        // A crop changed just before leaving: save it now, not after the pause that waits for the slider to rest.
        if (cropUnsaved) { playerView.removeCallbacks(saveCrop); saveCrop.run() }
        // Stop (not just pause): ends the loader and closes our reader, keeping the item and position.
        player?.stop()
        reconnectJob?.cancel()
        if (externalHandoff) stoppedSinceHandoff = true
        // In the background: stop fetching the torrent (an external player keeps it running).
        else if (!isFinishing && !leavingForNext) preparedStream?.let { app.engine.suspendStream(it.infoHash, it) }
        if (nextCard.visibility == View.VISIBLE) {
            nextCardPending = true
            hideNextCard()
        }
    }

    override fun onDestroy() {
        if (::ambient.isInitialized) ambient.release()
        stillJob?.cancel()
        tickJob?.cancel()
        statsJob?.cancel()
        progressJob?.cancel()
        player?.removeListener(listener)
        player?.release()
        player = null
        preparedStream?.let { info ->
            val h = info.infoHash
            // Handed to VLC/MX: keep serving while it reads (or read in the last 30 s, between
            // its requests); the engine stops it once it goes quiet. Otherwise stop now.
            when {
                externalHandoff && app.engine.hasReaders(h, info) -> app.engine.stopWhenIdle(h, info)
                externalHandoff && app.engine.hasRecentActivity(h, info) -> app.engine.stopWhenIdle(h, info, idleMs = 2 * 60_000L)
                else -> app.engine.stopStream(h, info)
            }
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- problem reports (docs/MACHINE_FIRST_PLAN.md step 1)

    /** Why the error panel is up (the exception behind [showError]), for its report. */
    private var errorCause: Throwable? = null

    /** Every error the user sees saves a report (rate-limited per title), once the panel is drawn. */
    private fun reportError(text: String) {
        val cause = errorCause
        val code = (cause as? PlaybackException)?.errorCodeName
        playerView.postDelayed({
            if (isDestroyed) return@postDelayed
            app.reports.auto(
                "error", text, key = playback.key,
                extra = mapOf("exception" to cause?.javaClass?.name, "message" to cause?.message, "errorCode" to code,
                    "causes" to cause?.let { c -> generateSequence(c) { it.cause }.drop(1).joinToString(" ← ") { it.toString() }.ifEmpty { null } }),
                stack = cause?.stackTraceToString(),
            ) { app.reports.capture(this) }
        }, 300)
    }

    /**
     * "Report a problem" in the settings panel. Waits for the closing panel to leave the screen, so
     * the screenshot shows the film. TV: saved at once (no typing on a remote); phone: optional note.
     */
    private fun reportFromSettings() {
        playerView.postDelayed({
            if (isDestroyed) return@postDelayed
            if (isTelevision()) app.reports.saveManual(this, "player-settings") { dir -> flashStatus(if (dir != null) "Report saved" else "Couldn't save the report") }
            else app.reports.ask(this, "player-settings")
        }, 400)
    }

    override fun reportState(): Map<String, Any?> {
        if (!::playback.isInitialized) return emptyMap()
        val exo = player
        val src = playback.source
        return linkedMapOf(
            "title" to playback.displayTitle,
            "titleKey" to playback.titleKey,
            "key" to playback.key,
            "sourceKind" to src.kind.name,
            "provider" to src.provider,
            "quality" to src.quality.label,
            "sourceSize" to src.sizeBytes,
            // The host only: direct links often carry a signed token in the path or query.
            "sourceHost" to src.url?.let { runCatching { Uri.parse(it).host }.getOrNull() },
            "state" to exo?.playbackState?.let { listOf("?", "idle", "buffering", "ready", "ended").getOrNull(it) },
            "playWhenReady" to exo?.playWhenReady,
            "playing" to exo?.isPlaying,
            "positionMs" to exo?.currentPosition,
            "durationMs" to exo?.duration?.takeIf { it != C.TIME_UNSET },
            "bufferedMs" to exo?.bufferedPosition,
            "notReadyForMs" to notReadySince.takeIf { it > 0 }?.let { now() - it },
            "openForMs" to now() - tapMs,
            "firstFrame" to firstFrameShown,
            "video" to exo?.videoFormat?.let { "${it.sampleMimeType} ${it.codecs ?: ""} ${it.width}x${it.height} ${it.bitrate}bps".trim() },
            "audio" to exo?.audioFormat?.let { "${it.sampleMimeType} ${it.codecs ?: ""} ${it.channelCount}ch ${it.language ?: ""}".trim() },
            "status" to status.text?.toString()?.takeIf { status.visibility == View.VISIBLE },
            "error" to errorText.text?.toString()?.takeIf { errorPanel.visibility == View.VISIBLE },
            "nextCard" to (nextCard.visibility == View.VISIBLE),
            "externalHandoff" to externalHandoff,
            "placeholder" to placeholderHit.takeIf { it },
            "tv" to isTelevision(),
        )
    }

    override fun reportStreamKey(): String? = hash

    override fun reportVideo(): android.view.SurfaceView? =
        if (::playerView.isInitialized) playerView.videoSurfaceView as? android.view.SurfaceView else null

    // ---------------------------------------------------------------- per-title memory (tracks, speed, delays)

    /**
     * This title's remembered choices beat the app-wide ones: subtitles off / language, audio language,
     * speed (TitleStart). The subtitle track's label, when saved, is matched once the tracks are known.
     */
    private fun applyTitlePrefs(exo: ExoPlayer) {
        val subs = com.kirtanya.reel.core.player.TitleStart.subtitles(saved)
        val audio = saved?.audioLanguage
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().apply {
            if (subs?.off == true) setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            else if (subs?.language != null) setPreferredTextLanguage(subs.language)
            // This title's remembered language, else the Settings audio language order (AudioLanguage). This already
            // beats the file's "default" flag at the start; applyLanguagePicks refines it once the tracks are known
            // (no commentary).
            setPreferredAudioLanguages(*(listOfNotNull(audio) + wantedAudioCodes()).distinct().toTypedArray())
        }.build()
        val speed = com.kirtanya.reel.core.player.TitleStart.speed(saved)
        if (speed != 1f) exo.setPlaybackSpeed(speed)
        if (saved != null) stat("titlePrefs", mapOf("subs" to (saved?.subtitleLanguage ?: "-"), "audio" to (audio ?: "-"), "speed" to speed, "picture" to (saved?.picture ?: "-")))
    }

    private var savedLabelApplied = false

    /** The user picked a track in the panel or with the Audio button: the automatic pick keeps out of it. */
    private var audioUserPicked = false
    private var subtitleUserPicked = false

    private class Pickable(val group: androidx.media3.common.Tracks.Group, val index: Int, val track: com.kirtanya.reel.core.player.TrackCandidate)

    private fun pickables(tracks: androidx.media3.common.Tracks, type: Int): List<Pickable> = tracks.groups.filter { it.type == type }.flatMap { g ->
        (0 until g.length).filter { g.isTrackSupported(it) }.map { i ->
            val f = g.getTrackFormat(i)
            Pickable(g, i, com.kirtanya.reel.core.player.TrackCandidate(
                language = f.language, label = f.label,
                isDefault = f.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
                isForced = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
                isCommentary = f.roleFlags and C.ROLE_FLAG_COMMENTARY != 0,
                isDescriptive = f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0,
            ))
        }
    }

    /**
     * The audio languages to look for, best first: Settings → Audio language, with "Original language" resolved from
     * [p]'s TMDB original language (Playback carries it from the title page; old history entries have none = English first).
     */
    private fun wantedAudioCodes(p: Playback = playback) = prefs.audioLanguage.codes(p.originalLanguage)

    /** The same order as source-language names, for ranking (Change source, Up next). */
    private fun wantedSourceLanguages(p: Playback = playback) = prefs.audioLanguage.names(p.originalLanguage)

    /**
     * TrackPick: the audio track that starts is the main one in the Settings audio language (Hindi / English), the
     * subtitle track the Settings subtitle language's, unless this title remembers a language (TitlePrefs); Off stays off.
     * Runs on every track change until the user picks something themselves (subtitles join late).
     */
    private fun applyLanguagePicks(tracks: androidx.media3.common.Tracks) {
        val exo = player ?: return
        fun choose(list: List<Pickable>, at: Int?, kind: String) {
            val want = at?.let { list[it] } ?: return
            if (want.group.isTrackSelected(want.index)) return
            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                .setOverrideForType(androidx.media3.common.TrackSelectionOverride(want.group.mediaTrackGroup, want.index)).build()
            stat("languagePick", mapOf("kind" to kind, "lang" to (want.track.language ?: "-"), "label" to (want.track.label ?: "-")))
        }
        if (!audioUserPicked) {
            val audio = pickables(tracks, C.TRACK_TYPE_AUDIO)
            choose(audio, com.kirtanya.reel.core.player.TrackPick.audio(audio.map { it.track }, saved?.audioLanguage, wantedAudioCodes()), "audio")
        }
        if (!subtitleUserPicked && !exo.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            val text = pickables(tracks, C.TRACK_TYPE_TEXT)
            choose(text, com.kirtanya.reel.core.player.TrackPick.subtitle(text.map { it.track }, saved?.subtitleLanguage, saved?.subtitleLabel, prefs.subtitleLanguage), "subtitle")
        }
    }

    /** Two tracks in the remembered language (e.g. "SDH" and "Forced"): pick the one with the saved label. */
    private fun applySavedSubtitleLabel(tracks: androidx.media3.common.Tracks) {
        if (savedLabelApplied) return
        val label = saved?.subtitleLabel ?: return
        val lang = com.kirtanya.reel.core.player.TitleStart.subtitles(saved)?.takeIf { !it.off }?.language ?: return
        val exo = player ?: return
        for (g in tracks.groups) {
            if (g.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until g.length) {
                val f = g.getTrackFormat(i)
                if (f.label == label && f.language?.startsWith(lang) == true) {
                    savedLabelApplied = true
                    if (!g.isTrackSelected(i)) exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                    return
                }
            }
        }
    }

    /** The user picked a track or a speed in the panel: remember it for this title (and its next episodes). */
    private fun onPanelChoice(kind: String) {
        val exo = player ?: return
        if (kind == "audio") audioUserPicked = true
        if (kind == "sub") subtitleUserPicked = true
        val params = exo.trackSelectionParameters
        fun chosen(type: Int): androidx.media3.common.Format? =
            params.overrides.values.firstOrNull { it.type == type && it.trackIndices.isNotEmpty() }?.let { it.mediaTrackGroup.getFormat(it.trackIndices[0]) }
        when (kind) {
            "sub" -> {
                val off = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                val f = chosen(C.TRACK_TYPE_TEXT)
                app.titlePrefs.update(playback.titleKey) {
                    if (off) it.copy(subtitleLanguage = com.kirtanya.reel.core.playback.TitlePrefs.SUBTITLES_OFF, subtitleLabel = null)
                    else it.copy(subtitleLanguage = f?.language?.takeIf { l -> l != C.LANGUAGE_UNDETERMINED } ?: it.subtitleLanguage, subtitleLabel = f?.label)
                }
            }
            "audio" -> chosen(C.TRACK_TYPE_AUDIO)?.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }?.let { lang ->
                app.titlePrefs.update(playback.titleKey) { it.copy(audioLanguage = lang) }
            }
            "speed" -> {
                val speed = exo.playbackParameters.speed
                app.titlePrefs.update(playback.titleKey) { it.copy(speed = if (speed == 1f) null else speed) }
            }
        }
        stat("titlePrefSaved", mapOf("what" to kind))
    }

    // ---------------------------------------------------------------- settings panel rows (audio, subtitles, sleep)

    private val onOff = listOf("Off", "On")

    /** The panel's group rows (after each group's track / speed row); set again when something they show changes. */
    private fun setPanelRows() {
        val captionPresets = com.kirtanya.reel.core.playback.CaptionStyle.Preset.entries
        val subtitle = listOf<PanelRow>(
            // A shortcut to the look presets (Settings → Subtitles → Style has every detail); size and position stay the user's.
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_subtitles, "Subtitle style", captionPresets.map { it.label }, { com.kirtanya.reel.core.playback.CaptionStyle.Preset.of(prefs.caption)?.ordinal ?: -1 }, asList = true,
                display = { if (prefs.caption.system) "Android style" else com.kirtanya.reel.core.playback.CaptionStyle.Preset.of(prefs.caption)?.label ?: "Custom" }) { i ->
                app.playbackSettings.update { it.copy(caption = captionPresets[i].style.copy(size = it.caption.size, position = it.caption.position)) }
                applyCaptionLook()
            },
            PanelSlider(com.kirtanya.reel.R.drawable.ic_pl_sync, "Subtitle delay", com.kirtanya.reel.core.player.Delay.SUBTITLES, { (delays.subtitlesUs / 1000).toInt() }) { ms ->
                delays.subtitlesUs = ms * 1_000L
                store.updateDelays(playback.titleKey) { it.copy(subtitleDelayMs = ms) }
            },
            if (playback.tmdbId != null) PanelExtra(SEARCH_SUBS_ROW, icon = com.kirtanya.reel.R.drawable.ic_pl_search) { searchSubtitlesAgain() }
            else PanelExtra(SEARCH_SUBS_ROW, note = "Needs a film or show from search", icon = com.kirtanya.reel.R.drawable.ic_pl_search, action = null),
        )
        val volumes = com.kirtanya.reel.core.player.VolumeBoost.entries
        val boostRows = listOf<PanelRow>(
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_volume, "Volume boost", volumes.map { it.label }, { options.volumeBoost }, asList = true) { i ->
                store.updateOptions { it.copy(volumeBoost = i) }
                applyBoost()
            },
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_voice, "Dialogue boost", onOff, { if (options.dialogueBoost) 1 else 0 }) { i ->
                store.updateOptions { it.copy(dialogueBoost = i == 1) }
                applyBoost()
            },
        )
        val audio = listOf<PanelRow>(
            PanelSlider(com.kirtanya.reel.R.drawable.ic_pl_sync, "Audio delay", com.kirtanya.reel.core.player.Delay.AUDIO, { (delays.audioUs / 1000).toInt() }) { ms ->
                delays.audioUs = ms * 1_000L
                store.updateDelays(playback.titleKey) { it.copy(audioDelayMs = ms) }
            },
        ) + boostRows
        val sleeps = com.kirtanya.reel.core.player.SleepChoice.entries
        val playbackRows = listOfNotNull<PanelRow>(
            // The same switch as Settings → Playback; only for episodes (a film has no next).
            if (playback.episode != null) PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_next, "Auto-play next", onOff, { if (prefs.autoplayNext) 1 else 0 }) { i ->
                app.playbackSettings.update { it.copy(autoplayNext = i == 1) }
            } else null,
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_timer, "Sleep timer", sleeps.map { it.label }, { sleepChoice.ordinal }, asList = true) { i -> setSleep(sleeps[i]) },
        )
        tvControls?.setRows(subtitle, audio, playbackRows, ::onPanelChoice)
        phoneControls?.setRows(subtitle, audio, playbackRows, ::onPanelChoice)
        if (PlayerSourceChange.available(playback)) {
            val sources = SourcePanelHost(
                page = { com.kirtanya.reel.core.player.PlayerSources.page(sourceSearch, playback.source) },
                open = ::searchSources,
                pick = ::pickSource,
                all = ::changeSource,
            )
            tvControls?.setSources(sources)
            phoneControls?.setSources(sources)
        }
        if (playback.episode != null && playback.tmdbId != null) {
            val episodes = EpisodePanelHost(
                page = ::episodePage,
                open = { loadEpisodes(playback.episode?.season ?: 1) },
                pickSeason = ::loadEpisodes,
                pick = ::playEpisode,
            )
            tvControls?.setEpisodes(episodes)
            phoneControls?.setEpisodes(episodes)
        }
    }

    // ---------------------------------------------------------------- Episodes page (inside the panel)

    /** The show's seasons (TMDB details, cached) and each season's episodes once loaded; [episodeSeason] is the one shown. */
    private var showSeasons: List<com.kirtanya.reel.core.tmdb.SeasonSummary> = emptyList()
    private var showLastAired: Pair<Int, Int>? = null
    private val seasonEpisodes = HashMap<Int, List<com.kirtanya.reel.core.tmdb.Episode>>()
    private var episodeSeason = 0
    private var episodesJob: Job? = null

    private fun episodePage(): com.kirtanya.reel.core.player.PlayerEpisodePage {
        val current = playback.episode ?: EpisodeNumber(1, 1)
        val id = playback.tmdbId ?: 0
        val history = app.history.entries.value.associateBy { it.playback.key }
        return com.kirtanya.reel.core.player.PlayerEpisodes.page(
            seasons = showSeasons,
            season = episodeSeason.takeIf { it > 0 } ?: current.season,
            episodes = seasonEpisodes[episodeSeason.takeIf { it > 0 } ?: current.season],
            current = current,
            today = java.time.LocalDate.now(),
            watched = { app.watched.isWatched(Playback.keyFor("tv", id, it)) },
            // Started (over a minute in) and not finished: how much is left, so a half-watched one stands out.
            leftMin = { ep -> history[Playback.keyFor("tv", id, ep)]?.takeIf { it.positionMs > 60_000 && !it.finished }?.let { (it.remainingMs / 60_000).toInt() } },
            lastAired = showLastAired,
        )
    }

    /** Shows [season] at once (Loading… until TMDB answers; both calls are cached), then refreshes the open page. */
    private fun loadEpisodes(season: Int) {
        val id = playback.tmdbId ?: return
        episodeSeason = season
        refreshPanels()
        episodesJob?.cancel()
        episodesJob = lifecycleScope.launch {
            if (showSeasons.isEmpty()) {
                runCatching { app.tmdb.details(TitleRef(MediaType.TV, id)) }.getOrNull()?.let {
                    showSeasons = it.seasons
                    showLastAired = it.lastAired
                }
            }
            if (seasonEpisodes[season] == null) {
                val started = android.os.SystemClock.elapsedRealtime()
                // A failed load shows "No episode list" (an empty list) rather than Loading… forever.
                seasonEpisodes[season] = runCatching { app.tmdb.season(id, season) }.getOrNull().orEmpty()
                stat("episodesLoad", mapOf("season" to season, "ms" to android.os.SystemClock.elapsedRealtime() - started, "count" to seasonEpisodes[season]!!.size))
            }
            refreshPanels()
        }
    }

    private fun refreshPanels() {
        tvControls?.refreshPanel()
        phoneControls?.refreshPanel()
    }

    /**
     * An episode picked on the Episodes page: the next one goes the Next chip's way (its source may be prefetched);
     * any other is looked up like the next one (same provider and quality when it can), then plays here. No
     * matching source → the Sources page for that episode.
     */
    private fun playEpisode(target: EpisodeNumber) {
        if (target == playback.episode || leavingForNext) return
        if (target == playback.next) { onNextChip(); return }
        flashStatus("Finding ${target.label}…")
        stat("episodePick", mapOf("from" to playback.episode?.label, "to" to target.label))
        episodesJob?.cancel()
        episodesJob = lifecycleScope.launch {
            val picked = buildNextPlayback(target)
            if (picked == null) { flashStatus("${target.label} isn't available yet"); return@launch }
            val req = sourceRequest(target)
            val source = if (req == null) null else {
                app.sources.ensureReady()
                val search = withTimeoutOrNull(45_000) {
                    app.aggregator.search(req, app.sources.providers(), rankPrefs(this@PlayerActivity, isTelevision(), wantedSourceLanguages(picked))).first { it.done }
                }
                pickNextSource(playback.source, search?.sources.orEmpty())
            }
            Log.i(TAG, "episode ${target.label}: ${source?.provider ?: "no source"}")
            if (leavingForNext || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@launch
            leavingForNext = true
            saveProgress()
            flushIntroLearning()
            if (source != null) startActivity(forPlayback(this@PlayerActivity, picked.copy(source = source)))
            else openSources(target)
            finish()
        }
    }

    /**
     * What is changed from how the file plays by default (picture, crop, boosts, a non-default audio track,
     * delays, speed): shown with the controls so changes carried over from an earlier session are seen.
     */
    private fun currentTweaks() = com.kirtanya.reel.core.player.PlayerTweaks(
        picture = currentPicture,
        cropPercent = cropPercent,
        volumeBoost = options.volumeBoost,
        dialogueBoost = options.dialogueBoost,
        audioTrack = player?.let(::nonDefaultAudioTrack),
        audioDelayMs = (delays.audioUs / 1000).toInt(),
        subtitleDelayMs = (delays.subtitlesUs / 1000).toInt(),
        speed = player?.playbackParameters?.speed ?: 1f,
        quality = videoQuality(),
    )

    /** The decoded video's size (and HDR) as "1080p" / "4K HDR": what is really playing, not what the source's name claims. */
    private fun videoQuality(): String? {
        val f = player?.videoFormat ?: return null
        return com.kirtanya.reel.core.player.VideoQuality.label(
            f.width, f.height,
            colorTransfer = f.colorInfo?.colorTransfer,
            dolbyVision = f.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION,
        )
    }

    /** The playing audio track's name when the file has several and it isn't the one the file marks as default (else the first). */
    private fun nonDefaultAudioTrack(p: Player): String? {
        val tracks = p.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        if (tracks.size < 2) return null
        val default = tracks.firstOrNull { (g, i) -> g.getTrackFormat(i).selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 } ?: tracks.first()
        val playing = tracks.firstOrNull { (g, i) -> g.isTrackSelected(i) } ?: return null
        if (playing == default) return null
        val f = playing.first.getTrackFormat(playing.second)
        val lang = f.language?.takeIf { it.isNotBlank() && it != C.LANGUAGE_UNDETERMINED }
            ?.let { java.util.Locale.forLanguageTag(it).getDisplayLanguage(java.util.Locale.getDefault()).ifBlank { it } }
        return lang ?: f.label?.takeIf { it.isNotBlank() } ?: "Track ${tracks.indexOf(playing) + 1}"
    }

    /** Volume / dialogue boost from the options: the audio sink picks them up on its next buffer. */
    private fun applyBoost() {
        boost.volume = com.kirtanya.reel.core.player.VolumeBoost.of(options.volumeBoost)
        boost.dialogue = options.dialogueBoost
    }

    /** "Search subtitles again": asks every subtitle addon afresh and adds what's new (one short re-buffer). */
    private fun searchSubtitlesAgain() {
        flashStatus("Searching for subtitles…")
        lifecycleScope.launch {
            val started = now()
            val found = findSubtitles().tracks
            val have = player?.currentMediaItem?.localConfiguration?.subtitleConfigurations.orEmpty().map { it.uri.toString() }.toSet()
            val extra = found.filter { it.url !in have }
            stat("subsResearch", mapOf("found" to found.size, "new" to extra.size, "ms" to now() - started))
            if (extra.isEmpty()) {
                flashStatus(if (found.isEmpty()) "No subtitles found" else "No new subtitles")
            } else {
                attachSubtitles(extra, "research")
                flashStatus("Added ${extra.size} subtitle ${if (extra.size == 1) "track" else "tracks"}")
            }
        }
    }

    // ---------------------------------------------------------------- skip intro / recap / credits

    /**
     * Twice a second while playing: the Skip chip (chapters, then the learned intro), the sleep timer,
     * and closing a quiet burst of seeks (learning the intro).
     */
    private fun startTicker() {
        tickJob?.cancel()
        tickJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    player?.let { exo ->
                        seekBurst.flush(now())?.let(::learnIntro)
                        updateSkipChip(exo)
                        tickSleep(exo)
                    }
                    delay(500)
                }
            }
        }
    }

    private fun updateSkipChip(exo: ExoPlayer) {
        if (!firstFrameShown || exo.playbackState == Player.STATE_ENDED) return hideSkipChip()
        // With a next episode the credits belong to Up next; a credits chapter only skips (to the end) otherwise.
        val chapters = if (playback.next != null) chapterSkips.filter { it.first != com.kirtanya.reel.core.player.SkipKind.CREDITS } else chapterSkips
        val learned = if (playback.episode != null) com.kirtanya.reel.core.player.SkipLearning.introWindow(store.show(playback.titleKey)) else null
        val chip = com.kirtanya.reel.core.player.SkipPlan.chipAt(exo.currentPosition, chapters, learned)
        val busy = nextCard.visibility == View.VISIBLE || overlays.stillCard.visibility == View.VISIBLE || errorPanel.visibility == View.VISIBLE || isInPictureInPictureMode ||
            placeholderHit ||
            phoneControls?.panelOpen == true || tvControls?.panelOpen == true
        if (chip == null || busy) return hideSkipChip()
        if (chip == chipShown) return
        chipShown = chip
        skipChip.text = chip.first.label
        skipChip.visibility = View.VISIBLE
        overlays.placeSkipChip(phoneControls?.coveredBottomPx() ?: 0)
        // TV: focused (its ring shows OK will press it) unless the strip or another chip has the remote.
        if (isTelevision() && tvControls?.visible != true && resumeChip.visibility != View.VISIBLE) skipChip.requestFocus()
        stat("skipChip", mapOf("kind" to chip.first.name, "from" to if (chapters.any { it == chip }) "chapter" else "learned",
            "startS" to chip.second.startMs / 1000, "endS" to chip.second.endMs / 1000))
    }

    private fun hideSkipChip() {
        if (chipShown == null && skipChip.visibility != View.VISIBLE) return
        chipShown = null
        val hadFocus = skipChip.hasFocus()
        skipChip.visibility = View.GONE
        if (hadFocus) playerView.requestFocus()
    }

    /** The Skip chip: to the end of the intro / recap / credits (credits of a last episode or film: the end). */
    private fun skipNow() {
        val (kind, window) = chipShown ?: return
        val exo = player ?: return
        ownSeek = true
        val end = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        stat("skipUsed", mapOf("kind" to kind.name, "skippedS" to (window.endMs - exo.currentPosition) / 1000))
        exo.seekTo(if (end != null) window.endMs.coerceAtMost(end) else window.endMs)
        hideSkipChip()
    }

    /** A burst of the user's seeks ended: a 30–150 s jump in the first 6 minutes is this show's intro. */
    private fun learnIntro(jump: Pair<Long, Long>) {
        val (from, to) = jump
        if (playback.episode == null || !com.kirtanya.reel.core.player.SkipLearning.isIntroSkip(from, to)) return
        store.updateShow(playback.titleKey) { com.kirtanya.reel.core.player.SkipLearning.addIntro(it, com.kirtanya.reel.core.player.IntroSkip(playback.key, from, to)) }
        stat("introLearned", mapOf("fromS" to from / 1000, "toS" to to / 1000,
            "episodes" to store.show(playback.titleKey)?.intros?.size))
    }

    private fun flushIntroLearning() {
        seekBurst.flush(now(), force = true)?.let(::learnIntro)
    }

    /** The user started the next episode by hand: how much was left says where this show's credits begin. */
    private fun learnCredits() {
        val exo = player ?: return
        if (playback.episode == null) return
        val d = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return
        val left = d - exo.currentPosition
        val before = store.show(playback.titleKey)
        store.updateShow(playback.titleKey) { com.kirtanya.reel.core.player.SkipLearning.addCredits(it, playback.key, left) }
        if (store.show(playback.titleKey) != before) stat("creditsLearned", mapOf("remainingS" to left / 1000,
            "medianS" to com.kirtanya.reel.core.player.SkipLearning.creditsRemainingMs(store.show(playback.titleKey))?.div(1000)))
    }

    /** MKV chapters arrive as track metadata (media3 1.11): their titles say where intros / recaps / credits are. */
    private fun readChapters(tracks: androidx.media3.common.Tracks) {
        val marks = mutableListOf<com.kirtanya.reel.core.player.ChapterMark>()
        for (g in tracks.groups) for (i in 0 until g.length) {
            val meta = g.getTrackFormat(i).metadata ?: continue
            for (e in 0 until meta.length()) {
                val c = meta.get(e) as? androidx.media3.extractor.metadata.Chapter ?: continue
                if (c.isHidden) continue
                val end = c.endTimeMs.takeIf { it != C.TIME_UNSET && it > 0 }
                marks += com.kirtanya.reel.core.player.ChapterMark(c.startTimeMs, end, c.title?.value)
            }
        }
        val distinct = marks.distinct()
        if (distinct == chapterMarks) return
        chapterMarks = distinct
        val d = player?.duration?.takeIf { it != C.TIME_UNSET && it > 0 }
        chapterSkips = com.kirtanya.reel.core.player.ChapterSkips.windows(distinct, d)
        stat("chapters", mapOf("count" to distinct.size, "skippable" to chapterSkips.joinToString(",") { it.first.name }))
    }

    // ---------------------------------------------------------------- sleep timer

    private fun setSleep(choice: com.kirtanya.reel.core.player.SleepChoice) {
        sleepChoice = choice
        sleepSetAt = now()
        if (sleepFading) { player?.volume = 1f; sleepFading = false }
        if (choice == com.kirtanya.reel.core.player.SleepChoice.OFF) overlays.sleepChip.visibility = View.GONE
        stat("sleepTimer", mapOf("set" to choice.name))
    }

    /** "End of episode": the countdown and auto-play stand aside; the episode fades out and stops. */
    private fun sleepAtEnd() = sleepChoice == com.kirtanya.reel.core.player.SleepChoice.END_OF_EPISODE

    /** The last 10 s fade the sound out, then playback pauses; under a minute a chip shows what's left. */
    private fun tickSleep(exo: ExoPlayer) {
        if (sleepChoice == com.kirtanya.reel.core.player.SleepChoice.OFF) return
        val d = exo.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val left = com.kirtanya.reel.core.player.SleepTimer.remainingMs(sleepChoice, sleepSetAt, now(), exo.currentPosition, d, exo.playbackParameters.speed) ?: return
        val state = com.kirtanya.reel.core.player.SleepTimer.state(left)
        overlays.sleepChip.text = "Sleep in " + formatTime(state.remainingMs + 999)
        overlays.sleepChip.visibility = if (state.showChip && !state.done) View.VISIBLE else View.GONE
        if (state.volume < 1f || sleepFading) {
            sleepFading = true
            exo.volume = state.volume
        }
        if (state.done) {
            exo.pause()
            exo.volume = 1f
            sleepFading = false
            sleepChoice = com.kirtanya.reel.core.player.SleepChoice.OFF
            overlays.sleepChip.visibility = View.GONE
            cancelNext()
            saveProgress()
            stat("sleepTimer", mapOf("done" to true))
            flashStatus("Sleep timer · paused")
        }
    }

    // ---------------------------------------------------------------- picture (Fit / Fill / Stretch / shapes)

    /** How the picture fills the screen now: this title's choice, else the last one picked anywhere. */
    private var pictureOverride: com.kirtanya.reel.core.playback.PictureMode? = null
    private val currentPicture: com.kirtanya.reel.core.playback.PictureMode
        get() = pictureOverride ?: com.kirtanya.reel.core.player.TitleStart.picture(saved, prefs.picture)

    /** Picks and remembers how the picture fills the screen: for this title, and as the default for new ones. */
    private fun setPicture(mode: com.kirtanya.reel.core.playback.PictureMode) {
        pictureOverride = mode
        app.playbackSettings.update { it.copy(picture = mode) }
        app.titlePrefs.update(playback.titleKey) { it.copy(picture = mode.name) }
        phoneControls?.syncZoom(mode == com.kirtanya.reel.core.playback.PictureMode.FILL)
        applyPicture(mode)
    }

    /**
     * Fit = whole picture with bars; Fill = crop to the screen; Stretch = squeeze to the screen; a
     * forced shape (16:9, 4:3, 21:9) fits that shape instead of the file's (for files that say the
     * wrong one). Cinema mode looks for bars again afterwards (Fill / Stretch leave none).
     */
    private fun applyPicture(mode: com.kirtanya.reel.core.playback.PictureMode = currentPicture) {
        if (!::playerView.isInitialized) return
        val own = player?.videoSize?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width * it.pixelWidthHeightRatio / it.height }
        // Crop bars first, then the mode works on what's left (PictureLayout).
        PictureLayout.apply(playerView, mode, own, cropPercent)
        if (::ambient.isInitialized) {
            ambient.crop = cropPercent / 100f
            playerView.post { ambient.refresh() }
        }
    }

    // ---------------------------------------------------------------- crop bars (black bars baked into the picture)

    /** Share of the video's height cut off the top and the bottom (each), 0–20 %; this title's, remembered. */
    private var cropPercent = 0f
    private var cropUnsaved = false
    private val saveCrop = Runnable {
        cropUnsaved = false
        app.titlePrefs.update(playback.titleKey) { it.copy(cropPercent = com.kirtanya.reel.core.player.CropBars.saved(cropPercent)) }
        stat("crop", mapOf("pct" to cropPercent, "how" to cropHow))
    }
    private var cropHow = "slider"

    /**
     * A new crop ([how]: slider / auto / reset): the picture follows at once (live while the slider
     * moves); saving for the title and the telemetry line wait until it rests for a moment.
     */
    private fun setCrop(percent: Float, how: String) {
        val p = com.kirtanya.reel.core.player.CropBars.clamp(percent)
        cropHow = if (p == 0f && how == "slider") "reset" else how
        if (p == cropPercent) return
        cropPercent = p
        cropUnsaved = true
        applyPicture()
        playerView.removeCallbacks(saveCrop)
        playerView.postDelayed(saveCrop, 800)
    }

    /**
     * Auto: three copies of the frame 0.3 s apart (CropBars.detect: bars on both sides, flat black,
     * the smallest across frames), then crop to them. [report] gets what to show under the slider.
     */
    private fun autoCrop(report: (String) -> Unit) {
        val sv = playerView.videoSurfaceView as? android.view.SurfaceView
        if (sv == null || sv.holder.surface?.isValid != true || (player?.videoSize?.width ?: 0) == 0) {
            report("No picture to look at yet")
            return
        }
        report("Looking for bars…")
        val started = now()
        FrameGrab.luma(sv, count = 3, gapMs = 300) { frames ->
            val d = com.kirtanya.reel.core.player.CropBars.detect(frames)
            stat("crop", mapOf("auto" to d.outcome.name.lowercase(), "pct" to d.percent, "frames" to frames.size,
                "perFrame" to d.perFrame.joinToString("/") { it?.let { v -> "%.1f".format(Locale.ROOT, v) } ?: "dark" }, "ms" to now() - started))
            when {
                frames.isEmpty() -> report("Couldn't read the picture")
                d.outcome == com.kirtanya.reel.core.player.CropBars.Outcome.FOUND -> {
                    setCrop(d.percent, "auto")
                    report("Bars found · " + com.kirtanya.reel.core.player.CropBars.label(d.percent))
                }
                d.outcome == com.kirtanya.reel.core.player.CropBars.Outcome.NONE -> report("No bars found")
                else -> report("Too dark to tell. Try on a brighter scene")
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun sourceRequest(episode: EpisodeNumber?): SourceRequest? {
        val id = playback.tmdbId ?: return null
        val type = if (playback.tmdbType == "tv") MediaType.TV else MediaType.MOVIE
        return SourceRequest(id, playback.imdbId, type, playback.title, playback.year, episode?.season, episode?.episode, originalLanguage = playback.originalLanguage)
    }

    // ---------------------------------------------------------------- Afterglow overlays (docs/DESIGN_STYLE.md)

    private var directRetries = 0

    /** What a playback error means for the user (docs/STREAMING_V2.md §6.3). */
    private fun handlePlayerError(error: PlaybackException) {
        errorCause = error
        val exo = player
        var cause: Throwable? = error.cause
        var gone: com.kirtanya.reel.core.stream.StreamGoneException? = null
        var engineError: com.kirtanya.reel.core.stream.StreamErrorException? = null
        var httpCode: Int? = null
        var failedUri: String? = null
        while (cause != null) {
            when (cause) {
                is com.kirtanya.reel.core.stream.StreamGoneException -> gone = cause
                is com.kirtanya.reel.core.stream.StreamErrorException -> engineError = cause
                is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException -> { httpCode = cause.responseCode; failedUri = cause.dataSpec.uri.toString() }
                is androidx.media3.datasource.HttpDataSource.HttpDataSourceException -> failedUri = failedUri ?: cause.dataSpec.uri.toString()
            }
            cause = cause.cause
        }
        // A dead subtitle link must never stop the film: drop it and carry on.
        val subtitleUris = exo?.currentMediaItem?.localConfiguration?.subtitleConfigurations?.map { it.uri.toString() }.orEmpty()
        if (exo != null && failedUri != null && failedUri in subtitleUris) {
            val item = exo.currentMediaItem!!
            val kept = item.localConfiguration!!.subtitleConfigurations.filter { it.uri.toString() != failedUri }
            val pos = exo.currentPosition
            exo.setMediaItem(item.buildUpon().setSubtitleConfigurations(kept).build(), pos)
            exo.prepare()
            Log.i(TAG, "dropped a broken subtitle track")
            return
        }
        when {
            engineError != null -> showError(engineError.message ?: "This stream stopped", allowExternal = false)
            gone != null -> if (!isFinishing && !leavingForNext) showError("This stream stopped.", allowExternal = false)
            playback.source.kind == SourceKind.TORRENT && error.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> {
                stats { it.fatalSlowError() }
                showError("Waiting for peers that have this part of the video. Try again in a moment, or pick another source.")
            }
            localFile && error.errorCode in 2000..2999 ->
                showError(com.kirtanya.reel.core.httpdl.LocalPlayError.message(error.errorCode), allowExternal = false)
            playback.source.kind == SourceKind.DIRECT && error.errorCode in 2000..2999 -> {
                if (httpCode == 403 || httpCode == 410) {
                    showError("This link has expired. Try another source.")
                } else if (exo != null && directRetries < 4) {
                    // A network blip: reconnect from the same position with a growing backoff.
                    val wait = 1_000L shl directRetries++
                    showStatus("Reconnecting…")
                    reconnectJob?.cancel()
                    reconnectJob = lifecycleScope.launch {
                        delay(wait)
                        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) player?.prepare()
                    }
                } else {
                    showError("Couldn't reach this link. Check your connection or try another source.")
                }
            }
            error.errorCode in 2000..2999 -> {
                stats { it.fatalSlowError() }
                showError("This stream stopped (${error.errorCodeName}).")
            }
            else -> showError("This device can't play this file (${error.errorCodeName}).")
        }
    }

    /**
     * Twice a second while visible: tell the engine where the playhead and buffer are, so urgent
     * pieces are timed against real playback (docs/STREAMING_V2.md §3.5). Stops in the background,
     * so the signals go stale there.
     */
    private fun startSignals() {
        val info = preparedStream ?: return
        val signals = app.engine.playerSignals(info) ?: return
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    player?.let { exo ->
                        signals.positionMs = exo.currentPosition
                        signals.bufferedPositionMs = exo.bufferedPosition
                        signals.durationMs = exo.duration.takeIf { it != C.TIME_UNSET } ?: 0
                        signals.playWhenReady = exo.playWhenReady
                        signals.playing = exo.isPlaying
                        signals.updatedAtMs = now()
                        stallWatch(exo)
                    }
                    delay(500)
                }
            }
        }
    }

    private var notReadySince = 0L
    private var lastStallDump = 0L
    private var stallReported = false

    /** Not ready for 5 s while wanting to play: log what ExoPlayer's threads are doing (every 5 s). */
    private fun stallWatch(exo: ExoPlayer) {
        val t = now()
        if (exo.playbackState == Player.STATE_READY || !exo.playWhenReady || exo.playbackState == Player.STATE_IDLE) { notReadySince = 0; return }
        if (notReadySince == 0L) notReadySince = t
        if (!stallReported && t - notReadySince >= STALL_REPORT_MS) {
            // Once per stream (and at most once per 10 min per title, ReportPolicy): a report with the screen and logs.
            stallReported = true
            app.reports.auto("stall", "Buffering for ${(t - notReadySince) / 1000} s", key = playback.key,
                extra = mapOf("bufferingMs" to t - notReadySince, "loading" to exo.isLoading)) { app.reports.capture(this) }
        }
        if (t - notReadySince < 5_000 || t - lastStallDump < 5_000) return
        lastStallDump = t
        logStat("stall", mapOf("ms" to t - notReadySince, "state" to exo.playbackState, "loading" to exo.isLoading,
            "pos" to exo.currentPosition, "buf" to exo.bufferedPosition))
        Thread.getAllStackTraces().filterKeys { it.name.contains("ExoPlayer") || it.name.contains("Loader") }.forEach { (th, st) ->
            Log.i("ReelStats", "ev=stack th=${th.name} state=${th.state} at=" + st.take(8).joinToString(" | ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" })
        }
    }

    // ReelStats (docs/STREAMING_V2.md §11): the engine's per-stream counters, fed from player events.
    private fun now() = android.os.SystemClock.elapsedRealtime()
    private inline fun stats(block: (com.kirtanya.reel.core.stream.StreamStats) -> Unit) {
        hash?.let { com.kirtanya.reel.engine.EngineStats.of(it) }?.let(block)
    }
    private fun logStat(event: String, fields: Map<String, Any?>) {
        hash?.let { com.kirtanya.reel.engine.EngineStats.event(it, event, fields) }
    }

    private fun buildLayout(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(PlayerColors.VIDEO_BACKGROUND) }
        val tv = isTelevision()
        overlays = PlayerOverlays(this, ::font, tv)
        val levels = com.kirtanya.reel.core.playback.Ambient.Level.entries
        val cinema = PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_fit, "Cinema mode", levels.map { it.label }, { prefs.cinemaGlow.ordinal }) { i ->
            app.playbackSettings.update { it.copy(cinemaGlow = levels[i]) }
            ambient.level = levels[i]
        }
        val modes = com.kirtanya.reel.core.playback.PictureMode.entries
        val picture = PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_fit, "Picture", modes.map { it.label }, { currentPicture.ordinal }, asList = true) { i ->
            setPicture(modes[i])
        }
        cropPercent = com.kirtanya.reel.core.player.CropBars.clamp(saved?.cropPercent ?: 0f)
        if (cropPercent > 0f) stat("crop", mapOf("pct" to cropPercent, "how" to "start"))
        val crop = PanelCrop(com.kirtanya.reel.R.drawable.ic_pl_crop, CROP_ROW, { cropPercent }, { setCrop(it, "slider") }) { report -> autoCrop(report) }
        playerView = PlayerView(this).apply {
            keepScreenOn = true
            // No centre spinner: a small chip at the top right says it (TV and phone).
            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
            setShowSubtitleButton(true)
            if (tv) {
                useController = false
                isFocusable = true
                isFocusableInTouchMode = true
            }
        }
        // Cinema mode: the glow sits under the video; the player view itself stays see-through so
        // the bars show it (the video surface still covers the middle).
        playerView.setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
        // Re-preparing (late subtitles at a pause, back from the background) keeps the last frame up.
        playerView.setKeepContentOnPlayerReset(true)
        playerView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        ambient = AmbientGlow(playerView).apply { level = prefs.cinemaGlow }
        applyPicture()
        root.addView(ambient, FrameLayout.LayoutParams(-1, -1))
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        if (tv) {
            tvControls = TvControls(
                playerView,
                playback.displayTitle,
                ::font,
                extraSettings = {
                    listOf(changeSourceRow()) +
                        (if (!localFile && (preparedStream != null || playback.source.kind == SourceKind.DIRECT)) listOf(PanelExtra("Open in another player") { openExternal() })
                        else emptyList()) + PanelExtra(REPORT_ROW) { reportFromSettings() }
                },
                nextLabel = { playback.next?.let { "Next · ${it.label}" } },
                onNext = { onNextChip() },
                onChangeSource = { changeSource() },
                canChangeSource = { PlayerSourceChange.available(playback) },
                tweaks = { currentTweaks().labels() },
            ).also {
                // Title: the logo artwork or plain text (the user's choice; a logo can distract).
                val titleStyle = PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_title, "Title", listOf("Logo", "Text"), { if (prefs.titleLogo) 0 else 1 }) { i ->
                    app.playbackSettings.update { p -> p.copy(titleLogo = i == 0) }
                    it.logoShown = i == 0
                }
                it.logoShown = prefs.titleLogo
                it.setToggles(listOf(picture, crop, cinema, titleStyle))
                it.seekStepMs = options.seekStepS * 1_000L
                root.addView(it.view, FrameLayout.LayoutParams(-1, -1))
                loadTitleLogo(it)
            }
            setPanelRows()
            overlays.addTo(root, backIndex = root.indexOfChild(playerView) + 1)
            wireOverlays()
            buildErrorPanel(root)
            return root
        }
        playerView.useController = false
        playerView.findViewById<android.widget.ProgressBar>(androidx.media3.ui.R.id.exo_buffering)?.indeterminateTintList =
            android.content.res.ColorStateList.valueOf(PlayerColors.FOREGROUND)
        phoneControls = PhoneControls(
            activity = this,
            playerView = playerView,
            title = playback.displayTitle,
            font = ::font,
            extraSettings = {
                listOf(changeSourceRow()) +
                    (if (!localFile && (preparedStream != null || playback.source.kind == SourceKind.DIRECT)) listOf(PanelExtra("Open in another player") { openExternal() })
                    else emptyList()) + PanelExtra(REPORT_ROW) { reportFromSettings() }
            },
            onBack = { finish() },
            onPip = if (packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) ({ enterPip() }) else null,
            nextLabel = { playback.next?.let { "Next · ${it.label}" } },
            onNext = { onNextChip() },
            onChangeSource = { changeSource() },
            canChangeSource = { PlayerSourceChange.available(playback) },
            // Continue on the paired TV (wakes it from standby); the phone pauses, so it can come back.
            onSendToTv = {
                com.kirtanya.reel.tvremote.SendToTv.sendAndTell(app, playback, player?.currentPosition ?: 0L) { player?.pause() }
            },
            // Shown for TMDB titles; without a paired TV the tap explains how to set it up.
            canSendToTv = { com.kirtanya.reel.tvremote.SendToTv.canSend(playback) },
            tweaks = { currentTweaks().changes() },
            quality = { videoQuality() },
            onZoom = { fill ->
                setPicture(if (fill) com.kirtanya.reel.core.playback.PictureMode.FILL else com.kirtanya.reel.core.playback.PictureMode.FIT)
            },
        )
        // Layout: Classic (bottom band) or Edge (around the camera hole); remembered, applies at once.
        val layouts = com.kirtanya.reel.core.player.PhoneLayout.entries
        val layout = PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_tune, "Layout", layouts.map { it.label }, { prefs.phoneLayout.ordinal }) { i ->
            app.playbackSettings.update { it.copy(phoneLayout = layouts[i]) }
            phoneControls?.layoutMode = layouts[i]
        }
        phoneControls?.layoutMode = prefs.phoneLayout
        phoneControls?.setToggles(listOf(picture, crop, cinema, layout))
        phoneControls?.seekStepMs = options.seekStepS * 1_000L
        phoneControls?.syncZoom(currentPicture == com.kirtanya.reel.core.playback.PictureMode.FILL)
        root.addView(phoneControls, FrameLayout.LayoutParams(-1, -1))
        setPanelRows()
        phoneControls?.onShown = {
            applyCaptionLook()
            overlays.placeSkipChip(phoneControls?.coveredBottomPx() ?: 0)
        }
        // The same small chips as the TV, top right (the phone controls keep the top clear); Skip above the band.
        overlays.addTo(root, backIndex = root.indexOfChild(playerView) + 1)
        wireOverlays()
        buildErrorPanel(root)
        return root
    }

    /** What the overlays' buttons do (PlayerOverlays builds them). */
    private fun wireOverlays() {
        nextPlay.setOnClickListener { playNext() }
        overlays.nextCancel.setOnClickListener { cancelNext() }
        resumeChip.setOnClickListener {
            player?.seekTo(0)
            hideResumeChip()
        }
        skipChip.setOnClickListener { skipNow() }
        overlays.stillContinue.setOnClickListener { answerStillWatching(true) }
        overlays.stillStop.setOnClickListener { answerStillWatching(false) }
        overlays.notReadyRetry.setOnClickListener { retryPlaceholderSource() }
        overlays.notReadySources.setOnClickListener {
            leavingForNext = true
            openSources(playback.episode, startAtMs)
            finish()
        }
        overlays.notReadyBack.setOnClickListener { finish() }
        overlays.bufferKeep.setOnClickListener { keepWaiting() }
        overlays.bufferSwitch.setOnClickListener { nextTorrent()?.let { switchToTorrent(it, null) } }
    }

    private fun buildErrorPanel(root: FrameLayout) {
        errorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setBackgroundColor(Tokens.Night.canvas.copy(alpha = 0.94f).toArgb())
            errorText = text(20f, PlayerColors.FOREGROUND, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(48), 0, dp(48), dp(28))
            }
            addView(errorText)
            val gap = LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) }
            errorSources = button("Other sources", primary = true) {
                openSources(playback.episode, currentPositionMs())
                finish()
            }
            addView(errorSources, LinearLayout.LayoutParams(-2, -2))
            errorExternal = button("Open in another player") { openExternal() }
            addView(errorExternal, gap)
            addView(button("Back") { finish() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
        }
        root.addView(errorPanel, FrameLayout.LayoutParams(-1, -1))
    }

    private fun font(medium: Boolean) =
        androidx.core.content.res.ResourcesCompat.getFont(this, if (medium) com.kirtanya.reel.R.font.instrument_sans_semibold else com.kirtanya.reel.R.font.instrument_sans_regular)

    private fun text(sizeSp: Float, color: Int, medium: Boolean = false) = overlays.text(sizeSp, color, medium)

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = overlays.button(label, primary, onClick)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun isTelevision() = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    companion object {
        private const val TAG = "ReelPlayer"
        private const val SEARCH_SUBS_ROW = "Search subtitles again"
        /** Buffering this long while wanting to play saves a "stall" report. */
        private const val STALL_REPORT_MS = 15_000L
        private const val EXTRA_PLAYBACK = "playback"
        private const val EXTRA_START_MS = "startAtMs"
        /** Untouched episodes so far (Still watching?), carried to the next episode's player. */
        private const val EXTRA_UNTOUCHED = "untouched"
        /** A sleep timer in minutes carried to the next episode: its choice and when it was set (elapsedRealtime). */
        private const val EXTRA_SLEEP = "sleep"
        private const val EXTRA_SLEEP_AT = "sleepAt"
        /** Chip text for a player that took over from a placeholder ("Debridio is still fetching that one — …"). */
        private const val EXTRA_NOTE = "placeholderNote"
        /** Placeholders switched away from so far (PlaceholderCheck.MAX_SWITCHES). */
        private const val EXTRA_HOPS = "placeholderHops"
        /** Torrent switches made on the way to this player (TorrentFallback.MAX_AUTO_SWITCHES) and the source keys already tried. */
        private const val EXTRA_AUTO_SWITCHES = "autoSwitches"
        private const val EXTRA_TRIED = "triedSources"
        /** How long the start waits for a raw file's TMDB match (it runs alongside finding peers). */
        private const val ART_MATCH_WAIT_MS = 1_500L
        /** Test hook (SourcesProbe placeholderTest): the expected runtime instead of TMDB's. */
        private const val EXTRA_EXPECTED_MS = "expectedMs"
        /** Test hook: the sources a placeholder may switch to (JSON list) instead of a search; empty = none. */
        private const val EXTRA_ALTERNATIVES = "alternatives"
        private val json = Json { ignoreUnknownKeys = true }

        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        /** [startAtMs]: start exactly there (Change source hands the old player's position over). */
        fun forPlayback(context: Context, playback: Playback, startAtMs: Long? = null): Intent =
            Intent(context, PlayerActivity::class.java).putExtra(EXTRA_PLAYBACK, json.encodeToString(Playback.serializer(), playback))
                .apply { if (startAtMs != null && startAtMs >= 0) putExtra(EXTRA_START_MS, startAtMs) }

        /** A magnet from Downloads or a browser: no TMDB info, history keyed by the file. */
        fun forMagnet(context: Context, magnet: String, title: String? = null, fileIndex: Int? = null, filename: String? = null): Intent {
            val parsed = Magnet.parse(magnet)
            val name = title ?: parsed?.name ?: "Torrent"
            return forPlayback(context, Playback.forTorrentFile(parsed?.infoHash.orEmpty(), fileIndex, name, magnet = magnet, filename = filename))
        }

        /**
         * SourcesProbe `placeholderTest`: plays [playback] as if its source were a debrid link, expecting [expectedMs]
         * of film, with only [alternatives] to fall back to (empty = the Not ready card).
         */
        fun forPlaceholderTest(context: Context, playback: Playback, expectedMs: Long, alternatives: List<Source>): Intent =
            forPlayback(context, playback).putExtra(EXTRA_EXPECTED_MS, expectedMs)
                .putExtra(EXTRA_ALTERNATIVES, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(Source.serializer()), alternatives))

        fun forTorrent(context: Context, infoHash: String, title: String? = null, fileIndex: Int? = null, startAtMs: Long? = null): Intent =
            forPlayback(context, Playback.forTorrentFile(infoHash, fileIndex, title ?: infoHash.take(8)), startAtMs)

        /**
         * A finished direct download: plays its file from the USB disk or the TV (split pieces read as one stream). No TMDB
         * info is stored with the file, so it is matched by name like a torrent opened from Downloads (core/artmatch).
         */
        fun forHttpDownload(context: Context, d: com.kirtanya.reel.core.httpdl.HttpDownload, startAtMs: Long? = null): Intent {
            val url = com.kirtanya.reel.core.httpdl.HomeFileRef.format(d.id, d.fileName)
            val source = Source(SourceKind.DIRECT, d.name, "Downloaded", QualityParser.parse(d.name), url = url, filename = d.fileName, sizeBytes = d.totalBytes.takeIf { it > 0 })
            val key = "file:${d.key}:-"
            return forPlayback(context, Playback(key = key, titleKey = key, title = d.name, source = source), startAtMs)
        }

        fun forUrl(context: Context, url: String, title: String? = null, headers: Map<String, String> = emptyMap()): Intent {
            val name = title ?: url.substringAfterLast('/')
            val source = Source(SourceKind.DIRECT, name, "Link", QualityParser.parse(name), url = url, headers = headers)
            return forPlayback(context, Playback(key = "url:$url", titleKey = "url:$url", title = name, source = source))
        }
    }
}
