package com.kirtanya.reel

import android.Manifest
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kirtanya.reel.core.launcher.LauncherApi
import com.kirtanya.reel.core.launcher.LauncherLink
import com.kirtanya.reel.core.magnet.Magnet
import com.kirtanya.reel.engine.EngineService
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleRef
import com.kirtanya.reel.core.sync.SourceLinks
import com.kirtanya.reel.ui.common.AddSourceLinkDialog
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.ui.phone.PhoneApp
import com.kirtanya.reel.ui.tv.TvApp
import com.kirtanya.reel.ui.theme.ReelTheme
import com.kirtanya.reel.ui.theme.Tokens

class MainActivity : ComponentActivity() {
    private var incomingMagnet by mutableStateOf<String?>(null)
    private var openDest by mutableStateOf<Dest?>(null)
    /** A tab to switch to (the downloads notification opens Downloads). */
    private var openTab by mutableStateOf<com.kirtanya.reel.ui.nav.Tab?>(null)
    /** An addon / plugin-repo link opened from a website or shared in: asks before adding. */
    private var incomingSourceLink by mutableStateOf<String?>(null)
    /** A search handed in by One Launcher (onestream://search?q=…). */
    private var openSearch by mutableStateOf<String?>(null)

    override fun onResume() {
        super.onResume()
        // Compose re-reads the service list when accessibility state changes (e.g. while we were in the player).
        if (ReelApp.get(this).isTv) window.decorView.post { com.kirtanya.reel.ui.common.ComposeA11y.stopSemanticsWork(window.decorView) }
        if (ReelApp.get(this).isTv) ReelApp.get(this).engineIfCreated?.setBrowseInFront(true)
    }

    override fun onPause() {
        ReelApp.get(this).engineIfCreated?.setBrowseInFront(false)
        super.onPause()
    }

    // Browsing cap (TorrentEngine.govern): downloads slow down while the user moves around the TV's screens.
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (event.action == android.view.KeyEvent.ACTION_DOWN && ReelApp.get(this).isTv) {
            ReelApp.get(this).engineIfCreated?.let { it.setBrowseInFront(true); it.noteBrowseKey() }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Launcher icon (or the notification) while the app is already open, e.g. with the player on
        // top: don't stack a second copy of the app over it; just go back to what was showing.
        if (!isTaskRoot && intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish()
            return
        }
        // Content drawn edge to edge; the bar icon colour follows light / dark (set in setContent).
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        EngineService.start(this)
        // `adb shell am start -n com.kirtanya.reel/.MainActivity --ez forceTv true` previews the TV UI on a phone.
        val forceTv = intent.getBooleanExtra(EXTRA_FORCE_TV, false)
        val isTv = forceTv || ReelApp.get(this).isTv
        if (forceTv) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        com.kirtanya.reel.ui.theme.AccentState.init(this, tv = isTv)
        com.kirtanya.reel.ui.home.HomeLayout.init(this)
        if (!isTv && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        // Only a fresh launch: not when Android recreates the activity or it's reopened from Recents
        // (the same link would ask again).
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handleIntent(intent)
        // TvApp paints its own black canvas: the window background under it is one more full-screen fill per
        // frame for the TV's GPU. Dropped after the first frame so the launch still opens on black.
        if (isTv) window.decorView.post {
            window.setBackgroundDrawable(null)
            com.kirtanya.reel.ui.common.ComposeA11y.stopSemanticsWork(window.decorView)
        }
        setContent {
            // Status / nav bar icons follow light or dark (the bars themselves stay transparent).
            val dark = com.kirtanya.reel.ui.theme.AccentState.isDark(androidx.compose.foundation.isSystemInDarkTheme())
            androidx.compose.runtime.LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                val style = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            ReelTheme {
                Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
                    if (isTv) {
                        TvApp(incomingMagnet = incomingMagnet, onIncomingHandled = { incomingMagnet = null }, openDest = openDest, onOpenHandled = { openDest = null }, openTab = openTab, onTabHandled = { openTab = null }, openSearch = openSearch, onSearchHandled = { openSearch = null })
                    } else {
                        PhoneApp(incomingMagnet = incomingMagnet, onIncomingHandled = { incomingMagnet = null }, openDest = openDest, onOpenHandled = { openDest = null }, openTab = openTab, onTabHandled = { openTab = null }, openSearch = openSearch, onSearchHandled = { openSearch = null })
                    }
                    // Home disk network rule: "Use this Wi-Fi?" / "Not on this network" wherever play or download was pressed.
                    com.kirtanya.reel.ui.homedisk.NetworkPromptHost()
                    incomingSourceLink?.let { link ->
                        androidx.compose.runtime.key(link) { AddSourceLinkDialog(link, isTv = isTv, onDone = { incomingSourceLink = null }) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** magnet: links from a browser, addon Install links (stremio://), or text shared from another app. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_DOWNLOADS) {
            openTab = com.kirtanya.reel.ui.nav.Tab.Downloads
            return
        }
        if (intent?.action == ACTION_OPEN_HOME_STORAGE) {
            openTab = com.kirtanya.reel.ui.nav.Tab.Settings
            com.kirtanya.reel.ui.settings.SettingsLink.pending = com.kirtanya.reel.ui.settings.SettingsPage.HomeStorage
            return
        }
        intent?.getIntExtra(EXTRA_OPEN_ID, -1)?.takeIf { it > 0 }?.let { id ->
            val type = if (intent.getStringExtra(EXTRA_OPEN_TYPE) == "tv") MediaType.TV else MediaType.MOVIE
            val season = intent.getIntExtra(EXTRA_OPEN_SEASON, -1).takeIf { it >= 0 }
            val episode = intent.getIntExtra(EXTRA_OPEN_EPISODE, -1).takeIf { it >= 0 }
            val resumeAt = intent.getLongExtra(EXTRA_OPEN_RESUME, -1L).takeIf { it >= 0 }
            openDest = Dest.Sources(TitleRef(type, id), season, episode, resumeAtMs = resumeAt)
            return
        }
        if (intent?.action == Intent.ACTION_VIEW && intent.data?.scheme.equals(LauncherLink.SCHEME, ignoreCase = true)) {
            handleLauncherLink(LauncherLink.parse(intent.dataString))
            return
        }
        val text = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        if (Magnet.parse(text.trim()) == null) {
            SourceLinks.extract(text)?.let {
                incomingSourceLink = it
                return
            }
            if (intent?.data?.scheme.equals("stremio", ignoreCase = true)) {
                android.widget.Toast.makeText(this, "That stremio:// link isn't an addon One Stream can add", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
        }
        val link = Regex("""magnet:\?[^\s"'<>]+""", RegexOption.IGNORE_CASE).find(text)?.value ?: return
        if (Magnet.parse(link) != null) incomingMagnet = link
    }

    /** One Launcher's deep links (docs/LAUNCHER_API.md); a malformed one just opens the app. */
    private fun handleLauncherLink(link: LauncherLink?) {
        when (link) {
            is LauncherLink.Title -> openDest = Dest.Title(link.ref)
            is LauncherLink.Imdb -> openDest = Dest.ImdbTitle(link.imdb, link.type)
            is LauncherLink.Search -> openSearch = link.query
            is LauncherLink.Resume -> {
                // Exactly what tapping the card in Continue watching does; gone from history → the title page.
                val item = LauncherApi.findContinue(ReelApp.get(this).history.continueWatching(), link.key)
                if (item != null) {
                    com.kirtanya.reel.ui.common.openContinue(this, item) { openDest = it }
                } else {
                    LauncherApi.titleOf(link.key)?.let { openDest = Dest.Title(it) }
                }
            }
            is LauncherLink.Play -> {
                // Only a download the engine already has: any app can send this link, and it must not start new P2P.
                val httpDownload = link.torrent?.takeIf(com.kirtanya.reel.core.httpdl.HttpDownloads::isKey)?.let { ReelApp.get(this).httpDownloads.get(it) }
                val download = link.torrent?.takeIf { httpDownload == null }?.let { ReelApp.get(this).engineIfCreated?.snapshot(it) }
                val playback = link.token?.let(com.kirtanya.reel.data.LauncherSources.tokens::get)
                when {
                    // Exactly what picking it on the Sources screen does.
                    playback != null -> com.kirtanya.reel.ui.sources.play(this, playback)
                    httpDownload != null -> if (httpDownload.finished) startActivity(com.kirtanya.reel.player.PlayerActivity.forHttpDownload(this, httpDownload)) else openTab = com.kirtanya.reel.ui.nav.Tab.Downloads
                    download != null -> com.kirtanya.reel.ui.homedisk.gatedPlay(this, null, download.name) { startActivity(com.kirtanya.reel.player.PlayerActivity.forTorrent(this, download.infoHash, download.name)) }
                    // A download the engine hasn't loaded yet (cold start): the Downloads tab.
                    link.torrent != null -> openTab = com.kirtanya.reel.ui.nav.Tab.Downloads
                    // The token died with an earlier process: the title page instead.
                    else -> com.kirtanya.reel.core.launcher.LauncherPage.playFallback(link, tokenKnown = false)?.let { openDest = Dest.Title(it) }
                }
            }
            is LauncherLink.Cast -> {
                val request = link.request
                // Downloads normally arrive at CastDownloadActivity (so the TV isn't interrupted); this is a fallback.
                if (request.download) com.kirtanya.reel.engine.EngineService.castDownload(this, request)
                else openDest = Dest.Cast(request)
            }
            null -> Unit
        }
    }

    companion object {
        private const val ACTION_OPEN_DOWNLOADS = "com.kirtanya.reel.OPEN_DOWNLOADS"
        private const val ACTION_OPEN_HOME_STORAGE = "com.kirtanya.reel.OPEN_HOME_STORAGE"

        /** Opens Settings → Home storage (the Download-where sheet, `--es home open` from adb). */
        fun openHomeStorage(context: android.content.Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_HOME_STORAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        private const val EXTRA_FORCE_TV = "forceTv"

        /** Opens the app on its Downloads tab (the downloads notification). */
        fun openDownloads(context: android.content.Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        /** Brings the app back as it was (e.g. to the player while streaming): the launcher's own intent. */
        fun resume(context: android.content.Context): Intent =
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        private const val EXTRA_OPEN_TYPE = "openType"
        private const val EXTRA_OPEN_ID = "openId"
        private const val EXTRA_OPEN_SEASON = "openSeason"
        private const val EXTRA_OPEN_EPISODE = "openEpisode"
        private const val EXTRA_OPEN_RESUME = "openResumeAt"

        /**
         * Opens the Sources screen for a film / episode (used by the player: "Change source", "Other sources",
         * "Choose a source"). [resumeAtMs]: the source picked there plays from that position.
         */
        fun openSources(context: android.content.Context, type: String, id: Int, season: Int?, episode: Int?, resumeAtMs: Long? = null): Intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_OPEN_TYPE, type)
                .putExtra(EXTRA_OPEN_ID, id)
                .putExtra(EXTRA_OPEN_SEASON, season ?: -1)
                .putExtra(EXTRA_OPEN_EPISODE, episode ?: -1)
                .putExtra(EXTRA_OPEN_RESUME, resumeAtMs ?: -1L)
    }

}
