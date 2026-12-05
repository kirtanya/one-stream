package com.kirtanya.reel.player

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/**
 * The player controls set up as on a device, over a stand-in picture, mid-film. Shared by the
 * renders (PhoneControlsRender, TvControlsRender) and the design rules (design/PlayerDesignRules).
 */
internal object PlayerScenes {
    const val TITLE = "Spider-Man: Into the Spider-Verse"

    class Phone(val root: FrameLayout, val controls: PhoneControls, val player: ExoPlayer?, val overlays: PlayerOverlays) {
        /** Renders only: no real playback, so put the mid-film numbers back after the controls refreshed. */
        fun midFilm() = controls.preview(2_712_000, 7_020_000, 3_300_000, playing = true)
        fun release() = player?.release()
    }

    class Tv(val root: FrameLayout, val controls: TvControls, val player: ExoPlayer, val overlays: PlayerOverlays) {
        fun midFilm() = controls.preview(2_712_000, 7_020_000, 3_300_000, playing = true)
        fun release() = player.release()
    }

    /**
     * The extra rows PlayerActivity adds (buildLayout): Change source (off with its note for a file
     * without TMDB info), Open in another player, Report a problem.
     */
    fun extras(file: Boolean): List<PanelExtra> = listOf(
        if (file) PanelExtra(CHANGE_SOURCE_ROW, note = com.kirtanya.reel.core.playback.PlayerSourceChange.NO_SOURCES_NOTE, action = null)
        else PanelExtra(CHANGE_SOURCE_ROW) {},
        PanelExtra("Open in another player") {},
        PanelExtra(REPORT_ROW) {},
    )

    /** The Change source page's states (the real page's data comes from PlayerActivity's source search). */
    enum class Sources { LIST, SEARCHING, EMPTY }

    private fun source(n: Int, res: Int?, size: Long?, seeders: Int?, provider: String, title: String, kind: com.kirtanya.reel.core.sources.SourceKind = com.kirtanya.reel.core.sources.SourceKind.TORRENT) =
        com.kirtanya.reel.core.sources.Source(
            kind = kind, title = title, provider = provider, quality = com.kirtanya.reel.core.sources.Quality(resolution = res, hdr = title.contains("HDR")),
            infoHash = if (kind == com.kirtanya.reel.core.sources.SourceKind.TORRENT) "%040x".format(n) else null,
            url = if (kind == com.kirtanya.reel.core.sources.SourceKind.DIRECT) "https://example.org/$n.mp4" else null,
            seeders = seeders, sizeBytes = size,
        )

    /** A realistic ranked list; the third one is playing. */
    private val FAKE_SOURCES = listOf(
        source(1, 2160, 18_400_000_000L, 412, "Torrentio | Real-Debrid", "Spider-Man.Into.the.Spider-Verse.2018.2160p.UHD.BluRay.HDR.x265"),
        source(2, 1080, 4_600_000_000L, 230, "Comet | Real-Debrid", "Spider-Man.Into.the.Spider-Verse.2018.1080p.BluRay.x264"),
        source(3, 1080, 2_900_000_000L, 38, "MediaFusion", "Spider-Man.Into.the.Spider-Verse.2018.1080p.WEB-DL.Hindi"),
        source(4, 720, 1_400_000_000L, 6, "Torrentio | Real-Debrid", "Spider-Man.Into.the.Spider-Verse.2018.720p.WEBRip"),
        source(5, 720, 1_100_000_000L, null, "Built-in: Internet Archive", "Spider-Man Into the Spider-Verse", com.kirtanya.reel.core.sources.SourceKind.DIRECT),
        source(6, null, 900_000_000L, 0, "Torrentio | Real-Debrid", "Spider-Man.Into.the.Spider-Verse.2018.WEBRip"),
    )

    /** The page's host for a render: no search, the data of [which]. */
    internal fun sourceHost(which: Sources): SourcePanelHost {
        val playing = FAKE_SOURCES[2]
        val search = when (which) {
            Sources.LIST -> com.kirtanya.reel.core.sources.SourceSearch(FAKE_SOURCES, emptyList(), emptyMap(), 6)
            Sources.SEARCHING -> com.kirtanya.reel.core.sources.SourceSearch(FAKE_SOURCES.take(4), listOf("Comet", "MediaFusion", "Orion"), emptyMap(), 6)
            Sources.EMPTY -> com.kirtanya.reel.core.sources.SourceSearch(emptyList(), emptyList(), emptyMap(), 6)
        }
        return SourcePanelHost(page = { com.kirtanya.reel.core.player.PlayerSources.page(search, playing) }, open = {}, pick = {}, all = {})
    }

    /**
     * The Episodes page's host for a render: a three-season show playing S1 E3, two watched before it, E4 half
     * watched, the season's last one not out yet (no TMDB calls).
     */
    internal fun episodeHost(loading: Boolean = false): EpisodePanelHost {
        val seasons = listOf(
            com.kirtanya.reel.core.tmdb.SeasonSummary(1, "Season 1", 8, null, 2024),
            com.kirtanya.reel.core.tmdb.SeasonSummary(2, "Season 2", 8, null, 2025),
            com.kirtanya.reel.core.tmdb.SeasonSummary(3, "Season 3", 6, null, 2026),
        )
        val names = listOf("Pilot", "The long way home", "Cold open", "What the river knows", "Half light", "Strangers on a platform", "The night shift", "Everything after")
        val eps = names.mapIndexed { i, n ->
            com.kirtanya.reel.core.tmdb.Episode(1, i + 1, n, "", null, if (i == 7) "2026-12-19" else "2026-0${1 + i}-10", 44 + i % 5)
        }
        val current = com.kirtanya.reel.core.playback.EpisodeNumber(1, 3)
        return EpisodePanelHost(
            page = {
                com.kirtanya.reel.core.player.PlayerEpisodes.page(
                    seasons, 1, if (loading) null else eps, current, java.time.LocalDate.of(2026, 12, 5),
                    watched = { it.episode < 3 }, leftMin = { if (it.episode == 4) 12 else null },
                )
            },
            open = {}, pickSeason = {}, pick = {},
        )
    }

    /** A film with two audio tracks and subtitles in two forms, as the panel lists them (renders only). */
    val AUDIO_TRACKS = listOf("English 5.1" to true, "Hindi 5.1" to false, "Japanese" to false)
    val SUBTITLE_TRACKS = listOf("English" to true, "English · SDH" to false, "Hindi" to false)
    fun tracks(): Map<Int, List<Pair<String, Boolean>>> =
        mapOf(androidx.media3.common.C.TRACK_TYPE_AUDIO to AUDIO_TRACKS, androidx.media3.common.C.TRACK_TYPE_TEXT to SUBTITLE_TRACKS)

    /**
     * The group rows PlayerActivity adds (setPanelRows): Subtitles (style shortcut, delay, search again), Audio
     * (delay, night mode, voice boost), Playback (auto-play next, sleep timer).
     */
    fun rows(): Triple<List<PanelRow>, List<PanelRow>, List<PanelRow>> {
        val onOff = listOf("Off", "On")
        val presets = com.kirtanya.reel.core.playback.CaptionStyle.Preset.entries
        val subtitle = listOf<PanelRow>(
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_subtitles, "Subtitle style", presets.map { it.label }, { 0 }, asList = true) {},
            PanelSlider(com.kirtanya.reel.R.drawable.ic_pl_sync, "Subtitle delay", com.kirtanya.reel.core.player.Delay.SUBTITLES, { 0 }) {},
            PanelExtra("Search subtitles again", icon = com.kirtanya.reel.R.drawable.ic_pl_search) {},
        )
        val audio = listOf<PanelRow>(
            PanelSlider(com.kirtanya.reel.R.drawable.ic_pl_sync, "Audio delay", com.kirtanya.reel.core.player.Delay.AUDIO, { 150 }) {},
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_volume, "Volume boost", com.kirtanya.reel.core.player.VolumeBoost.entries.map { it.label }, { 2 }, asList = true) {},
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_voice, "Dialogue boost", onOff, { 1 }) {},
        )
        val sleeps = com.kirtanya.reel.core.player.SleepChoice.entries
        val playback = listOf<PanelRow>(
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_next, "Auto-play next", onOff, { 1 }) {},
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_timer, "Sleep timer", sleeps.map { it.label }, { 0 }, asList = true) {},
        )
        return Triple(subtitle, audio, playback)
    }

    /**
     * The overlay states the renders show: Skip chip, Still watching?, the sleep chip, Up next at the credits, the
     * debrid Not ready card and the chip after switching away from a placeholder.
     */
    enum class Overlay {
        SKIP, SKIP_OVER_BAND, STILL_WATCHING, SLEEP, UP_NEXT_CREDITS, NOT_READY, PLACEHOLDER_SWITCH,
        /** The start block: no peers yet; peers but no file info; bytes arriving (12 MB of ~40 MB); a stall mid-film; the switch question. */
        BUFFER_FINDING, BUFFER_INFO, BUFFER_STATS, BUFFER_REBUFFER, SWITCH_COUNTDOWN,
    }

    /** Overlays that hold the screen with the controls hidden (as in the player). */
    private val CONTROLS_HIDDEN = setOf(
        Overlay.SKIP, Overlay.STILL_WATCHING, Overlay.UP_NEXT_CREDITS, Overlay.NOT_READY, Overlay.PLACEHOLDER_SWITCH,
        Overlay.BUFFER_FINDING, Overlay.BUFFER_INFO, Overlay.BUFFER_STATS, Overlay.BUFFER_REBUFFER, Overlay.SWITCH_COUNTDOWN,
    )

    /** The real example: Torrentio, 1080p, 1.9 GB, 729 KB/s and 16 peers. */
    private val TORRENTIO = com.kirtanya.reel.core.sources.Source(
        com.kirtanya.reel.core.sources.SourceKind.TORRENT, "Spider-Man.Into.the.Spider-Verse.2018.1080p.BluRay.x264", "Torrentio",
        com.kirtanya.reel.core.sources.Quality(resolution = 1080), infoHash = "a".repeat(40), seeders = 38, sizeBytes = 1_954_210_119L,
    )
    private const val MIB = 1024L * 1024

    /** A stand-in backdrop: a wide still, lighter at the top (the title's real one is a film frame). */
    private fun fakeBackdrop(context: android.content.Context) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(0xFFD98C5F.toInt(), 0xFF5B3A6B.toInt(), 0xFF1E3A5F.toInt()),
    )

    private fun bufferScene(o: PlayerOverlays, which: Overlay, tv: Boolean) {
        val b = com.kirtanya.reel.core.player.BufferInfoBuilder
        val sample = com.kirtanya.reel.core.player.BufferSample(
            hasMetadata = which in setOf(Overlay.BUFFER_STATS, Overlay.BUFFER_REBUFFER),
            peers = when (which) { Overlay.BUFFER_FINDING, Overlay.SWITCH_COUNTDOWN -> 0; Overlay.BUFFER_INFO -> 4; else -> 16 },
            liveSeeds = 3,
            downBps = if (which == Overlay.BUFFER_STATS) 729 * 1024L else 0,
            doneBytes = 12 * MIB,
        )
        val target = b.startTargetBytes(TORRENTIO.sizeBytes, 6_420_000, "1080p").let { 40 * MIB.coerceAtMost(it * 8) }
        val info = b.build(TORRENTIO, null, sample, baselineBytes = 0, targetBytes = target, rebufferAheadMs = if (which == Overlay.BUFFER_REBUFFER) 2_300 else null)
        o.bufferBackdrop.setImageDrawable(fakeBackdrop(o.buffer.context))
        val countdown = if (which == Overlay.SWITCH_COUNTDOWN) {
            val next = TORRENTIO.copy(quality = com.kirtanya.reel.core.sources.Quality(resolution = 720), provider = "Comet | RD", sizeBytes = 1_400_000_000L)
            BufferCountdown(5, com.kirtanya.reel.core.player.GiveUpReason.NO_INFO.text, b.facts(next))
        } else null
        o.bindBuffer(info, countdown, overVideo = which == Overlay.BUFFER_REBUFFER)
        if (tv && countdown != null) o.bufferKeep.requestFocus()
    }

    private fun showOverlay(o: PlayerOverlays, which: Overlay?, tv: Boolean) {
        when (which) {
            null -> Unit
            Overlay.SKIP, Overlay.SKIP_OVER_BAND -> {
                o.skipChip.text = "Skip intro"
                o.skipChip.visibility = android.view.View.VISIBLE
                if (tv) o.skipChip.requestFocus()
            }
            Overlay.STILL_WATCHING -> {
                o.stillCard.visibility = android.view.View.VISIBLE
                if (tv) o.stillContinue.requestFocus()
            }
            Overlay.SLEEP -> {
                o.sleepChip.text = "Sleep in 0:42"
                o.sleepChip.visibility = android.view.View.VISIBLE
            }
            Overlay.UP_NEXT_CREDITS -> {
                o.nextTitle.text = "Up next · S1 E4 · The Kingsroad"
                o.nextCountdown.text = "Playing in 10…"
                o.nextPlay.text = "Skip credits"
                o.nextCard.visibility = android.view.View.VISIBLE
                if (tv) o.nextPlay.requestFocus()
            }
            Overlay.NOT_READY -> {
                o.notReadyText.text = com.kirtanya.reel.core.player.PlaceholderCheck.notReadyText("Debridio")
                o.notReady.visibility = android.view.View.VISIBLE
                if (tv) o.notReadyRetry.requestFocus()
            }
            Overlay.BUFFER_FINDING, Overlay.BUFFER_INFO, Overlay.BUFFER_STATS, Overlay.BUFFER_REBUFFER, Overlay.SWITCH_COUNTDOWN -> bufferScene(o, which, tv)
            Overlay.PLACEHOLDER_SWITCH -> {
                val instead = com.kirtanya.reel.core.sources.Source(
                    com.kirtanya.reel.core.sources.SourceKind.DIRECT, "x", "Comet | RD", com.kirtanya.reel.core.sources.Quality(resolution = 1080),
                )
                o.noticeChip.text = com.kirtanya.reel.core.player.PlaceholderCheck.switchNote("Debridio", instead)
                o.noticeChip.visibility = android.view.View.VISIBLE
                o.status.text = "Loading…"
                o.status.visibility = android.view.View.VISIBLE
            }
        }
    }

    /** Focuses the settings tab [name], as ←/→ does: its rows show. */
    fun selectTab(root: android.view.View, name: String) {
        root.findViewWithTag<android.view.View>("tab:$name")?.requestFocusFromTouch()
        ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    }

    /** The panel row tagged [tag], going through the settings tabs until the one that holds it shows. */
    fun row(root: android.view.View, tag: String): android.view.View? {
        root.findViewWithTag<android.view.View>(tag)?.let { return it }
        for (name in listOf("Playback", "Audio", "Subtitles", "Picture", "More")) {
            selectTab(root, name)
            root.findViewWithTag<android.view.View>(tag)?.let { return it }
        }
        return null
    }

    /** Opens the slider of the panel row tagged [label] ("Audio delay", "Subtitle delay"). */
    fun openSlider(root: android.view.View, label: String) {
        row(root, label)?.performClick()
        ShadowLooper.idleMainLooper()
    }

    /** Scrolls the open settings panel to its end, where the extra rows are. */
    fun scrollPanelToEnd(root: android.view.View) {
        val row = row(root, CHANGE_SOURCE_ROW) ?: row(root, "$CHANGE_SOURCE_ROW (off)") ?: return
        var p = row.parent
        while (p != null && p !is android.widget.ScrollView) p = p.parent
        val sv = p as? android.widget.ScrollView ?: return
        sv.scrollTo(0, sv.getChildAt(0).height)
        ShadowLooper.idleMainLooper()
    }

    /** The picture rows PlayerActivity adds (buildLayout): Picture, Crop bars (at [cropPercent]), Cinema mode. */
    fun pictureRows(cropPercent: Float = 0f): List<PanelRow> {
        val modes = com.kirtanya.reel.core.playback.PictureMode.entries
        val levels = com.kirtanya.reel.core.playback.Ambient.Level.entries
        var crop = cropPercent
        return listOf(
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_fit, "Picture", modes.map { it.label }, { 0 }, asList = true) {},
            PanelCrop(com.kirtanya.reel.R.drawable.ic_pl_crop, CROP_ROW, { crop }, { crop = it }) { report -> report("Bars found · " + com.kirtanya.reel.core.player.CropBars.label(crop)) },
            PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_fit, "Cinema mode", levels.map { it.label }, { 0 }) {},
        )
    }

    /** Opens Crop bars from the panel (phone: the adjust bar; TV: its page); [auto] presses Auto (phone). */
    fun openCrop(root: android.view.View, auto: Boolean) {
        openSlider(root, CROP_ROW)
        if (auto) {
            root.findViewWithTag<android.view.View>("crop:Auto")?.performClick()
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        }
    }

    private fun playerView(activity: ComponentActivity) =
        PlayerView(activity).apply { useController = false; setShutterBackgroundColor(Color.TRANSPARENT); setBackgroundColor(Color.TRANSPARENT) }

    /**
     * The phone controls in whatever screen the test's qualifiers give (landscape or portrait, font
     * scale). [withPlayer] attaches a (silent) ExoPlayer so the settings panel has its rows; [next]
     * makes a next episode ready; [scrubAtMs] puts a finger on the seek bar there.
     */
    fun phone(
        panel: Boolean, withPlayer: Boolean = false, next: Boolean = true, scrubAtMs: Long? = null, file: Boolean = false, panelEnd: Boolean = false,
        overlay: Overlay? = null, slider: String? = null,
        cropPercent: Float = 0f, crop: Boolean = false, cropAuto: Boolean = false, video: ((FrameLayout, PlayerView) -> Unit)? = null,
        layout: com.kirtanya.reel.core.player.PhoneLayout = com.kirtanya.reel.core.player.PhoneLayout.CLASSIC,
        cutout: com.kirtanya.reel.core.player.PhoneLayout.Side? = null,
        audio: Boolean = true, audioPanel: Boolean = false, tracks: Boolean = false,
        /** The settings tab to show ("Audio", "Picture"…): its tab is focused, as ←/→ does. */
        tab: String? = null,
        /** The Change source page: [sources] data, opened by its button (default) or through the Settings row ([sourcesViaRow]). */
        sources: Sources? = null, sourcesViaRow: Boolean = false,
        /** The Episodes page open (a series: [next]); [episodesLoading] = the season still loading. */
        episodes: Boolean = false, episodesLoading: Boolean = false,
        /** The decoded video's quality, first on the meta line. */
        quality: String? = "1080p",
    ): Phone {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF6E8FB5.toInt(), 0xFF2B3A55.toInt(), 0xFFC98B5E.toInt()))
        val playerView = playerView(activity)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        video?.invoke(root, playerView)
        val c = PhoneControls(activity, playerView, TITLE, { null }, { extras(file) },
            onBack = {}, onPip = {}, nextLabel = { if (next) "Next · S1 E4" else null }, onNext = {},
            onSendToTv = {}, canSendToTv = { true }, onChangeSource = {}, canChangeSource = { !file }, quality = { quality })
        c.previewAudioChoice = audio
        c.previewTracks(tracks())
        // The rows the activity adds (PlayerActivity.buildLayout), so the panel shows its real length.
        c.setToggles(pictureRows(cropPercent) + layoutRow(layout))
        val (subRows, audioRows, playRows) = rows()
        c.setRows(subRows, audioRows, playRows) {}
        if (cutout != null && activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            // Robolectric has no display cutout: say where the Pixel's camera hole is, and draw it (landscape: on a short side).
            val px = (CUTOUT_DP * activity.resources.displayMetrics.density).toInt()
            val dm = activity.resources.displayMetrics
            val d = (px * 0.55f).toInt()
            val left = if (cutout == com.kirtanya.reel.core.player.PhoneLayout.Side.LEFT) (px - d) / 2 else dm.widthPixels - px + (px - d) / 2
            val top = (dm.heightPixels - d) / 2
            val hole = android.graphics.Rect(left, top, left + d, top + d)
            c.previewCutout(cutout, px, hole)
            root.addView(cameraHole(activity, hole))
        }
        if (sources != null) c.setSources(sourceHost(sources))
        // A series (it has a next episode) has the Episodes button, as in the player.
        if (next || episodes) c.setEpisodes(episodeHost(episodesLoading))
        c.layoutMode = layout
        root.addView(c, FrameLayout.LayoutParams(-1, -1))
        val o = PlayerOverlays(activity, { null }, tv = false)
        o.addTo(root)
        activity.setContentView(root)
        val exo = if (withPlayer) ExoPlayer.Builder(activity).build().also { c.attach(it) } else null
        val scene = Phone(root, c, exo, o)
        if (overlay !in CONTROLS_HIDDEN) c.show()
        showOverlay(o, overlay, tv = false)
        ShadowLooper.idleMainLooper()
        scene.midFilm()
        if (panel) c.openPanelForPreview(if (episodes) "episodes" else if (sources != null && !sourcesViaRow) "source" else null)
        if (panel && sources != null && sourcesViaRow) openSlider(root, CHANGE_SOURCE_ROW)
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        if (panel && panelEnd) scrollPanelToEnd(root)
        if (panel && audioPanel) { row(root, "audio")?.performClick(); ShadowLooper.idleMainLooper() }
        if (panel && tab != null) selectTab(root, tab)
        if (panel && slider != null) openSlider(root, slider)
        if (panel && crop) openCrop(root, cropAuto)
        if (overlay == Overlay.SKIP_OVER_BAND) {
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
            o.placeSkipChip(c.coveredBottomPx())
            ShadowLooper.idleMainLooper()
        }
        scene.midFilm()
        if (scrubAtMs != null) {
            c.previewScrub(scrubAtMs)
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
            // The (empty) player's refresh may have cleared the length: put it back, then move the finger.
            scene.midFilm()
            c.previewScrub(scrubAtMs)
        }
        return scene
    }

    /** The phone's Layout row (PlayerActivity.buildLayout). */
    fun layoutRow(current: com.kirtanya.reel.core.player.PhoneLayout): PanelRow {
        val layouts = com.kirtanya.reel.core.player.PhoneLayout.entries
        return PanelToggle(com.kirtanya.reel.R.drawable.ic_pl_tune, "Layout", layouts.map { it.label }, { current.ordinal }) {}
    }

    /** The Pixel 8's camera-hole safe inset in landscape at the user's display size (≈ 40 dp). */
    const val CUTOUT_DP = 40

    /** A stand-in camera hole: a black dot at [hole] (window coordinates; the scene fills the window). */
    private fun cameraHole(activity: ComponentActivity, hole: android.graphics.Rect): android.view.View =
        android.view.View(activity).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLACK) }
            layoutParams = FrameLayout.LayoutParams(hole.width(), hole.height()).apply { leftMargin = hole.left; topMargin = hole.top }
        }

    /** Where a scrub render puts the finger: an hour in. */
    const val SCRUB_MS = 3_600_000L

    /** TV strip over a picture [picture] (top → bottom); always white with its small shadow. */
    fun tv(
        picture: IntArray, panel: Boolean = false, file: Boolean = false, panelEnd: Boolean = false, overlay: Overlay? = null, slider: String? = null, strip: Boolean = false,
        cropPercent: Float = 0f, crop: Boolean = false, video: ((FrameLayout, PlayerView) -> Unit)? = null,
        audio: Boolean = true, next: Boolean = true, audioPanel: Boolean = false,
        /** Which page the panel opens on ("sub" = the Subtitles button). */
        section: String? = null,
        /** "Press Back again to exit" showing (after the first Back). */
        exitChip: Boolean = false,
        /** A wide title logo instead of the text title. */
        logo: Boolean = false,
        /** The logo's colour (default white, like most TMDB wordmarks); a red one must stay red, a black one is drawn white. */
        logoColor: Int = 0xFFFFFFFF.toInt(),
        /** The chips above the title (PlayerTweaks.labels): the quality always leads. */
        tweaks: List<String> = listOf("1080p"),
        /** The settings tab to show ("Audio", "Picture"…): its tab is focused, as the remote's ←/→ does. */
        tab: String? = null,
        /** The Change source page: [sources] data, opened by its button (default) or through the Settings row ([sourcesViaRow]). */
        sources: Sources? = null, sourcesViaRow: Boolean = false,
        /** The Episodes page open (a series: [next]); [episodesLoading] = the season still loading. */
        episodes: Boolean = false, episodesLoading: Boolean = false,
    ): Tv {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val root = FrameLayout(activity)
        root.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, picture)
        val playerView = playerView(activity)
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))
        video?.invoke(root, playerView)
        val c = TvControls(playerView, TITLE, { null }, extraSettings = { extras(file) },
            nextLabel = { if (next) "Next · S1 E4" else null }, onChangeSource = {}, canChangeSource = { !file }, tweaks = { tweaks })
        c.previewAudioChoice = audio
        if (logo) c.previewLogo(fakeLogo(activity, logoColor))
        c.previewTracks(tracks())
        c.setToggles(pictureRows(cropPercent))
        val (subRows, audioRows, playRows) = rows()
        c.setRows(subRows, audioRows, playRows) {}
        if (sources != null) c.setSources(sourceHost(sources))
        if (next || episodes) c.setEpisodes(episodeHost(episodesLoading))
        root.addView(c.view, FrameLayout.LayoutParams(-1, -1))
        val o = PlayerOverlays(activity, { null }, tv = true)
        o.addTo(root)
        activity.setContentView(root)
        val exo = ExoPlayer.Builder(activity).build()
        c.attach(exo)
        // An overlay holds the remote with the strip hidden (as in the player); the sleep chip shows over the strip.
        // [strip]: the design rules need other controls on screen to move the focus to.
        if (overlay == null || overlay == Overlay.SLEEP) c.show() else if (strip) c.show(focus = null)
        showOverlay(o, overlay, tv = true)
        if (panel) c.openPanel(if (episodes) "episodes" else if (sources != null && !sourcesViaRow) "source" else section)
        if (panel && sources != null && sourcesViaRow) openSlider(root, CHANGE_SOURCE_ROW)
        if (panel && tab != null) selectTab(root, tab)
        if (exitChip) { c.hide(); o.exitChip.visibility = android.view.View.VISIBLE }
        ShadowLooper.idleMainLooper()
        if (panel && panelEnd) scrollPanelToEnd(root)
        if (panel && audioPanel) { row(root, "audio")?.performClick(); ShadowLooper.idleMainLooper() }
        if (panel && slider != null) openSlider(root, slider)
        if (panel && crop) openCrop(root, auto = false)
        val scene = Tv(root, c, exo, o)
        scene.midFilm()
        return scene
    }

    /** A wide wordmark in [color], like TMDB's logos (5:1). */
    internal fun fakeLogo(context: android.content.Context, color: Int = 0xFFFFFFFF.toInt()): android.graphics.drawable.Drawable {
        val bmp = android.graphics.Bitmap.createBitmap(1000, 200, android.graphics.Bitmap.Config.ARGB_8888)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; textSize = 170f; typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD)
        }
        android.graphics.Canvas(bmp).drawText("THE NIGHT", 10f, 170f, paint)
        return android.graphics.drawable.BitmapDrawable(context.resources, bmp)
    }

    val BRIGHT = intArrayOf(0xFFBFD9F2.toInt(), 0xFFF4EBD9.toInt())
    val DARK = intArrayOf(0xFF1B2433.toInt(), 0xFF0B0B10.toInt())
    val MID = intArrayOf(0xFF3C5A7A.toInt(), 0xFF11161F.toInt())
}
