package com.kirtanya.reel

import android.app.Application
import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.kirtanya.reel.core.sources.OkHttpFetcher
import com.kirtanya.reel.core.sources.PluginRuntime
import com.kirtanya.reel.core.sources.SourceAggregator
import com.kirtanya.reel.data.AppFetcher
import com.kirtanya.reel.data.PlaybackSettings
import com.kirtanya.reel.data.ProviderApps
import com.kirtanya.reel.data.WatchHistoryStore
import com.kirtanya.reel.data.SourcesStore
import com.kirtanya.reel.data.TmdbRepository
import com.kirtanya.reel.engine.TorrentEngine
import com.kirtanya.reel.server.LocalStreamServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/** Holds the app-wide singletons. No DI framework: the graph is small. */
class ReelApp : Application(), SingletonImageLoader.Factory {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val http by lazy { TmdbRepository.createHttp() }
    private val engineLazy = lazy { TorrentEngine(this).also { engineCreated.value = true } }
    /** True once something created the engine (the home disk's P2P gate waits for it, never creates it). */
    val engineCreated = kotlinx.coroutines.flow.MutableStateFlow(false)
    val engine: TorrentEngine by engineLazy
    /** The engine if something already created it (problem reports read it but must not start it). */
    val engineIfCreated: TorrentEngine? get() = if (engineLazy.isInitialized()) engine else null
    val streamServer: LocalStreamServer by lazy { LocalStreamServer(engine) }
    val tmdb by lazy { TmdbRepository(http) }
    /** IMDb pills on posters, IMDb / Rotten Tomatoes / Metascore on title pages. */
    val ratings by lazy { com.kirtanya.reel.data.RatingsRepository(this, http, tmdb, isTv) }
    val providerApps by lazy { ProviderApps(this) }
    val fetcher by lazy { AppFetcher(this, OkHttpFetcher(http, BuildConfig.TMDB_TOKEN)) }
    val pluginRuntime by lazy { PluginRuntime(fetcher) }
    val sources by lazy { SourcesStore(this, fetcher, pluginRuntime) }
    val aggregator by lazy { SourceAggregator() }
    val addonStore by lazy { com.kirtanya.reel.data.AddonStore(this, fetcher) }
    val history by lazy { WatchHistoryStore(this) }
    /** TMDB title + artwork for Continue watching entries played from a raw torrent / file / link. */
    val artMatcher by lazy { com.kirtanya.reel.artmatch.ArtMatcher(this, com.kirtanya.reel.artmatch.TmdbArtLookup(tmdb), history, appScope) }
    val watchlist by lazy { com.kirtanya.reel.data.WatchlistStore(this) }
    val sourceMarks by lazy { com.kirtanya.reel.data.SourceMarksStore(this) }
    val watched by lazy { com.kirtanya.reel.data.WatchedStore(this, history) }
    val hidden by lazy { com.kirtanya.reel.data.HiddenStore(this) }
    val sourcePrefs by lazy { com.kirtanya.reel.data.SourcePrefsStore(this) }
    val titlePrefs by lazy { com.kirtanya.reel.data.TitlePrefsStore(this) }
    val autoDownloader by lazy { com.kirtanya.reel.data.AutoDownloader(this) }
    /** "Download the next episode while watching" (docs/STREAMING_V2.md §7.7); the player feeds it. */
    val nextPrefetch by lazy { com.kirtanya.reel.data.NextEpisodePrefetcher(this) }
    /** "When I add to My list": ask which source / download the best / nothing. */
    val myListDownloader by lazy { com.kirtanya.reel.data.MyListDownloader(this) }
    val bulkDownloader by lazy { com.kirtanya.reel.data.BulkDownloader(this) }
    /** Films and episodes that are completely downloaded (the "Downloaded" badge). */
    val downloaded by lazy { com.kirtanya.reel.data.DownloadedStore(this) }
    /** The phone as the TV's remote (wake + "Send to TV"). */
    val tvRemote by lazy { com.kirtanya.reel.tvremote.TvRemote(this) }
    val playbackSettings by lazy { PlaybackSettings(this) }
    /** Which title / episode each download is for (Downloads → Change source). */
    /** Direct (debrid / HTTP) downloads, our own downloader (docs/HOME_DISK.md §25). */
    val httpDownloads by lazy { com.kirtanya.reel.download.HttpDownloader(this) }
    /** The internet speed check (docs/WATCH_AND_DOWNLOAD_PLAN.md B1–B3). */
    val lineSpeed by lazy { com.kirtanya.reel.net.LineSpeedMeter(this) }
    /** Player screens open now: the automatic speed test never runs under one. */
    val startedPlayers = java.util.concurrent.atomic.AtomicInteger()

    /** The open player is waiting for data (set by PlayerActivity): background downloads drop to a trickle. */
    val playerBuffering = java.util.concurrent.atomic.AtomicBoolean()

    /** Every download the app knows: the engine's torrents (once it exists) and the direct ones, as the screens see them. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val allDownloads: kotlinx.coroutines.flow.Flow<List<com.kirtanya.reel.engine.TorrentSnapshot>> by lazy {
        kotlinx.coroutines.flow.combine(
            engineCreated.flatMapLatest { created -> if (created) engine.torrents else kotlinx.coroutines.flow.flowOf(emptyList()) },
            httpDownloads.snapshots,
        ) { torrents, direct -> torrents + direct }
    }

    /** [allDownloads] right now, without creating the engine. */
    fun downloadsNow(): List<com.kirtanya.reel.engine.TorrentSnapshot> = engineIfCreated?.torrents?.value.orEmpty() + httpDownloads.snapshots.value

    val downloadOrigins by lazy { com.kirtanya.reel.data.DownloadOriginStore(this) }
    /** Problem reports: crashes, freezes, stalls, errors and "Report a problem" (docs/MACHINE_FIRST_PLAN.md step 1). */
    val reports by lazy { com.kirtanya.reel.report.ReportCenter(this) }

    /** TVs receive sources from the phone; phones send them. */
    val isTv by lazy {
        getSystemService(android.app.UiModeManager::class.java).currentModeType == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
    }
    /** Home disk: settings, Keystore secrets, connection manager, phone requests / TV agent (docs/HOME_DISK.md). */
    val home by lazy { com.kirtanya.reel.homedisk.Home(this) }
    /** Where a new download is saved: the TV's USB disk when it is ready (docs/HOME_DISK.md §24). */
    val downloadPlacer by lazy { com.kirtanya.reel.homedisk.DownloadPlacer(this) }
    val tvSync by lazy { com.kirtanya.reel.data.sync.TvSync(this, sources, watchlist, watched, hidden) }
    val phoneSync by lazy {
        val syncHttp = http.newBuilder().readTimeout(2, java.util.concurrent.TimeUnit.MINUTES).build()
        com.kirtanya.reel.data.sync.PhoneSync(this, sources, watchlist, watched, hidden, OkHttpFetcher(syncHttp, null), appScope)
    }

    /** One Stream activities currently started (visible, PiP included): One Launcher's stop_engine never stops under them. */
    val startedActivities = java.util.concurrent.atomic.AtomicInteger()

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                startedActivities.incrementAndGet()
                if (activity is com.kirtanya.reel.player.PlayerActivity) startedPlayers.incrementAndGet()
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities.decrementAndGet()
                if (activity is com.kirtanya.reel.player.PlayerActivity) startedPlayers.decrementAndGet()
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {}
            override fun onActivityResumed(activity: android.app.Activity) {}
            override fun onActivityPaused(activity: android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(activity: android.app.Activity) {}
        })
        // First, so a crash anywhere below is reported too.
        reports.install()
        com.kirtanya.reel.ui.common.UiFlags.load(this)
        appScope.launch { sources.ensureReady() }
        // The ratings cache off the main thread, so Home's first posters show their IMDb pill at once.
        appScope.launch { ratings.warm() }
        // Finishing something in the player ticks it as watched (and so it syncs to the TV).
        appScope.launch { history.entries.collect { watched.recordHistory(it) } }
        // Artwork for raw-file entries in Continue watching, once startup has settled.
        appScope.launch { kotlinx.coroutines.delay(4_000); artMatcher.enrichHistory("start") }
        autoDownloader.start()
        // Direct downloads that were running when the app stopped carry on (no engine needed).
        appScope.launch { httpDownloads.start() }
        // Downloads at once follow the line's measured speed (B3), for torrents and direct downloads alike.
        appScope.launch {
            lineSpeed.last.collect {
                val n = lineSpeed.parallelDownloads()
                httpDownloads.setMaxParallel(n)
                engineIfCreated?.setActiveDownloads(n)
            }
        }
        lineSpeed.startAuto()
        // What you watch comes first: direct downloads slow down while a player is open (torrents: TorrentEngine.govern).
        appScope.launch {
            while (true) {
                val cap = com.kirtanya.reel.core.stream.StreamPriority.httpCap(
                    if (com.kirtanya.reel.engine.EngineFlags.govern) com.kirtanya.reel.engine.DownloadRulesStore.get(this@ReelApp).rules.value.watchCap else com.kirtanya.reel.core.stream.WatchCap.OFF,
                    startedPlayers.get() > 0, playerBuffering.get(), lineSpeed.last.value?.mbps,
                )
                httpDownloads.setStreamCap(cap)
                kotlinx.coroutines.delay(2_000)
            }
        }
        // Before anything can start the engine: the P2P network rule must hold downloads from the first moment.
        home.start()
        if (isTv) tvSync.start() else phoneSync.start()
        // The TV's engine stops itself when idle (One Launcher warms it again before Play).
        if (isTv) com.kirtanya.reel.engine.EngineIdle.watch(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
            // TV: a fade on every poster that loads while a row slides is one more alpha layer per card for the
            // GPU; the pictures simply appear (the hero cross-fades itself, see HeroPicture). Phone keeps the fade.
            .crossfade(!isTv)
            // A 20 % share (default 25 %): the TV has 2 GB and the rows only keep what's near the screen.
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizePercent(context, 0.2).build() }
            .build()

    companion object {
        fun get(context: Context): ReelApp = context.applicationContext as ReelApp
    }
}
