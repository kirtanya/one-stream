package com.kirtanya.reel.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.core.library.DownloadColumns
import com.kirtanya.reel.core.library.DownloadGroups
import com.kirtanya.reel.core.library.DownloadOrigin
import com.kirtanya.reel.core.library.LibraryList
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleRef
import com.kirtanya.reel.engine.TorrentMode
import com.kirtanya.reel.engine.TorrentPhase
import com.kirtanya.reel.engine.TorrentSnapshot
import com.kirtanya.reel.player.PlayerActivity
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.GlassIconButton
import com.kirtanya.reel.ui.common.GradientProgress
import com.kirtanya.reel.ui.common.LocalRenderData
import com.kirtanya.reel.ui.common.OptionAction
import com.kirtanya.reel.ui.common.OptionsHeader
import com.kirtanya.reel.ui.common.OptionsSheet
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.ui.common.RemoteImage
import com.kirtanya.reel.ui.common.RequestFocusOnce
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.ui.tv.revealWholeOnFocus
import com.kirtanya.reel.ui.theme.Tokens
import kotlinx.coroutines.delay

/*
 * TV Downloads (docs/DECISIONS.md, 2026-11-29): downloads and the streaming cache are ONE thing. Two columns instead of
 * tabs: left, what is still in progress (with the storage block and Pause / Resume all on top); right, everything that
 * plays from this TV (finished downloads and what was streamed). No Keep / Don't keep: the engine still clears the stream
 * cache when space is needed, invisibly (core rules unchanged). Design source: one-stream-tv-design flows/downloads.
 */

/**
 * The TV page: the live (or fixed, for renders) downloads, the storage numbers and the Delete dialogs around [TvDownloads].
 * Phone Downloads is DownloadsScreen's own list and does not pass through here.
 */
@Composable
internal fun TvDownloadsScreen(onOpenDest: (Dest) -> Unit, onFindSomething: () -> Unit) {
    val context = LocalContext.current
    val app = ReelApp.get(context)
    val engine = app.engine
    val fixed = LocalRenderData.current
    val live by engine.torrents.collectAsState()
    // Direct (debrid / HTTP) downloads sit in the same list as torrents, as rows with the same look (docs/HOME_DISK.md §25.6).
    val liveDirect by app.httpDownloads.snapshots.collectAsState()
    val torrents = fixed?.torrents ?: (live + liveDirect)
    val liveOrigins by app.downloadOrigins.all.collectAsState()
    val origins = fixed?.origins ?: liveOrigins
    var cacheBytes by remember { androidx.compose.runtime.mutableLongStateOf(fixed?.storage?.first ?: 0L) }
    var freeBytes by remember { androidx.compose.runtime.mutableLongStateOf(fixed?.storage?.second ?: 0L) }
    // The USB disk's free space, only when it is in play (docs/HOME_DISK.md §24.7).
    var usbFree by remember { mutableStateOf<Long?>(fixed?.usbFree) }
    LaunchedEffect(Unit) {
        while (fixed?.storage == null) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                cacheBytes = engine.cacheBytes()
                freeBytes = runCatching { android.os.StatFs(engine.downloadsDir().path).availableBytes }.getOrDefault(0L)
                usbFree = app.downloadPlacer.usbFreeBytes()
            }
            delay(3000)
        }
    }
    // Which shows are open (shared by both columns) survives leaving the page.
    var openShows by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val open = openShows.split(',').mapNotNull { it.toIntOrNull() }.toSet()
    val focus = remember { TvListFocus() }
    var confirmDelete by remember { mutableStateOf<TorrentSnapshot?>(null) }
    var confirmDeleteShow by remember { mutableStateOf<DownloadGroups.Show<TorrentSnapshot>?>(null) }

    fun remove(t: TorrentSnapshot) {
        if (t.http) app.httpDownloads.remove(t.infoHash)
        else {
            engine.remove(t.infoHash, deleteFiles = true)
            app.downloadOrigins.remove(t.infoHash)
        }
    }

    Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
        TvDownloads(
            torrents, origins, cacheBytes, freeBytes, usbFree, open,
            onToggleShow = { id -> openShows = (if (id in open) open - id else open + id).joinToString(",") },
            focus = focus, onFindSomething = onFindSomething, onOpenDest = onOpenDest,
            onDelete = { confirmDelete = it }, onDeleteShow = { confirmDeleteShow = it },
        )
    }

    confirmDelete?.let { t ->
        val label = DownloadColumns.rowLabel(origins[t.infoHash.lowercase()]) ?: com.kirtanya.reel.ui.sources.releaseName(t.name)
        TvConfirmDialog(
            "Delete “$label”?",
            (if (t.rowState().let { it == RowState.DOWNLOADING || it == RowState.WAITING }) "Downloading stops. " else "") + "This removes it and its files from this device.",
            keep = "Keep it", delete = "Delete",
            onKeep = { confirmDelete = null },
            onDelete = { remove(t); focus.acted(); confirmDelete = null },
        )
    }
    confirmDeleteShow?.let { show ->
        TvConfirmDialog(
            "Delete all ${show.items.size} episodes of “${show.name}”?",
            (if (show.items.any { it.rowState() == RowState.DOWNLOADING }) "Downloading stops. " else "") + "This removes these downloads and their files from this device.",
            keep = "Keep them", delete = "Delete all",
            onKeep = { confirmDeleteShow = null },
            onDelete = { show.items.forEach(::remove); focus.acted(); confirmDeleteShow = null },
        )
    }
}

/** Row states the TV list draws. Left column = the first five, right column = [DONE] and [STREAM]. */
private enum class RowState { DOWNLOADING, PAUSED, WAITING, ERROR, NOT_READY, DONE, STREAM }

private fun TorrentSnapshot.rowState(): RowState = when {
    notReady -> RowState.NOT_READY
    mode == TorrentMode.STREAM -> RowState.STREAM
    phase == TorrentPhase.FINISHED || phase == TorrentPhase.SEEDING -> RowState.DONE
    error != null || phase == TorrentPhase.ERROR -> RowState.ERROR
    waitingForNight || waitingForDisk -> RowState.WAITING
    phase == TorrentPhase.PAUSED -> RowState.PAUSED
    else -> RowState.DOWNLOADING
}

/** Left column: a download that is not finished. Everything else (finished, played) is on the right, via the same rule as the old Downloading filter. */
private fun TorrentSnapshot.inProgress(): Boolean = facts().let { it.kept && !it.finished }

private fun TorrentSnapshot.percent() = (progress * 100).toInt()

/**
 * TV: where the remote is in the downloads page, so a press that changes or removes its row can put it back. Rows are
 * keyed by info hash (a show's row by its group key), so a row that moves to the other column is found again there.
 */
internal class TvListFocus {
    private val rows = mutableMapOf<String, FocusRequester>()
    var current by mutableStateOf<String?>(null)
    var listFocused by mutableStateOf(false)
    var pending by mutableIntStateOf(0)
    var keys = 0
    fun requester(key: String) = rows.getOrPut(key) { FocusRequester() }
    fun acted() { pending++ }
}

private const val ALL_KEY = "all"
private const val FIND_KEY = "find"

private val THUMB = 112.dp
private val THUMB_INDENTED = 88.dp
private val STORAGE_MIN_HEIGHT = 72.dp

private sealed interface Menu {
    data class OfRow(val t: TorrentSnapshot) : Menu
    data class OfGroup(val show: DownloadGroups.Show<TorrentSnapshot>) : Menu
}

@Composable
internal fun TvDownloads(
    torrents: List<TorrentSnapshot>,
    origins: Map<String, DownloadOrigin>,
    cacheBytes: Long,
    freeBytes: Long,
    usbFree: Long?,
    open: Set<Int>,
    onToggleShow: (Int) -> Unit,
    focus: TvListFocus,
    onFindSomething: () -> Unit,
    onOpenDest: (Dest) -> Unit,
    onDelete: (TorrentSnapshot) -> Unit,
    onDeleteShow: (DownloadGroups.Show<TorrentSnapshot>) -> Unit,
) {
    val context = LocalContext.current
    val ordered = LibraryList.order(torrents) { it.facts() }
    val cols = DownloadColumns.split(ordered, { it.inProgress() }, { it.infoHash }) { origins[it.infoHash.lowercase()] }
    val leftCount = ordered.count { it.inProgress() }
    val rightCount = ordered.size - leftCount
    val paused = resumable(torrents)
    val moving = pausable(torrents)
    val allLabel = when { paused.isNotEmpty() -> "Resume all"; moving.isNotEmpty() -> "Pause all"; else -> null }
    var more by remember { mutableStateOf<Menu?>(null) }
    // The right column's label must line up with the left one's, whatever height the storage block ends up at.
    var storageHeight by remember { mutableIntStateOf(0) }

    // The remote's places per column, in page order: for the focus rules below.
    val leftKeys = (if (allLabel != null) listOf(ALL_KEY) else emptyList()) +
        if (leftCount == 0) listOf(FIND_KEY) else DownloadGroups.focusOrder(cols.downloading, open) { it.infoHash }
    val rightKeys = DownloadGroups.focusOrder(cols.downloaded, open) { it.infoHash }
    val keysNow by rememberUpdatedState(listOf(leftKeys, rightKeys))

    // First focus: Pause / Resume all if shown, else the first row; the empty left column's button takes it so focus
    // never falls to the rail (which would open Home). RequestFocusOnce skips it while the rail has the remote.
    RequestFocusOnce(focus.requester(leftKeys.first()))

    // A press that changes or removes the row the remote is on (Pause, Retry, Delete…) puts the remote back on the page
    // instead of letting it fall to the rail: on the same row (also after it moved to the other column), else on the row
    // that took its place.
    LaunchedEffect(focus.pending) {
        if (focus.pending == 0) return@LaunchedEffect
        val was = keysNow
        val key = focus.current
        val column = was.indexOfFirst { key in it }.coerceAtLeast(0)
        val index = was[column].indexOf(key).coerceAtLeast(0)
        val pressed = focus.keys
        // Up to ~2 s: the engine can take a moment to report the change. Any key the person presses ends it.
        repeat(120) {
            androidx.compose.runtime.withFrameNanos { }
            if (focus.keys != pressed) return@LaunchedEffect
            if (!focus.listFocused) {
                DownloadColumns.focusTarget(keysNow, key, column, index)?.let { runCatching { focus.requester(it).requestFocus() } }
            }
        }
    }

    val side = Tokens.Space.tvSafeH
    com.kirtanya.reel.ui.tv.TvColumnGlide(reveal = Tokens.Space.l) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = side)
                .onFocusChanged { focus.listFocused = it.hasFocus }
                .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown) focus.keys++; false },
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
        ) {
            // Left: storage and Pause / Resume all, then what is still downloading.
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Spacer(Modifier.height(Tokens.Space.l))
                Row(
                    Modifier.fillMaxWidth().onSizeChanged { storageHeight = it.height }
                        .heightIn(min = STORAGE_MIN_HEIGHT).padding(start = Tokens.Space.m, end = Tokens.Space.m, bottom = Tokens.Space.l),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                ) {
                    Storage(torrents, cacheBytes, freeBytes, usbFree, Modifier.weight(1f))
                    if (allLabel != null) {
                        val resume = paused.isNotEmpty()
                        // One button whose label and icon change, so the remote stays on it when Pause all becomes Resume all.
                        ReelButton(
                            allLabel, { (if (resume) paused else moving).forEach { if (resume) resumeDownload(context, it) else pauseDownload(context, it) }; focus.acted() },
                            Modifier.focusRequester(focus.requester(ALL_KEY)), kind = ButtonKind.Secondary,
                            icon = if (resume) Icons.Rounded.Download else Icons.Rounded.Pause,
                        )
                    }
                }
                ColumnHead("Downloading", leftCount)
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = Tokens.Space.tvSafeV), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                ) {
                    if (leftCount == 0) item(key = "empty") {
                        Empty(Icons.Rounded.Download, "Nothing downloading", "Start a download from a title's sources.") {
                            ReelButton("Find something to watch", onFindSomething, Modifier.focusRequester(focus.requester(FIND_KEY)), kind = ButtonKind.Secondary, icon = Icons.Rounded.Search)
                        }
                    }
                    entries(cols.downloading, open, origins, focus, onToggleShow, onDelete, onDeleteShow, { t, o -> onOpenDest(sourcesDest(o, t.infoHash)) }, { more = it })
                }
            }
            // Right: everything that plays from this TV.
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Spacer(Modifier.height(Tokens.Space.l + maxOf(STORAGE_MIN_HEIGHT, with(LocalDensity.current) { storageHeight.toDp() })))
                ColumnHead("Downloaded", rightCount)
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(bottom = Tokens.Space.tvSafeV), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
                ) {
                    if (rightCount == 0) item(key = "empty") { Empty(Icons.Rounded.PlayArrow, "Nothing downloaded yet", "What you play or download shows up here.") }
                    entries(cols.downloaded, open, origins, focus, onToggleShow, onDelete, onDeleteShow, { t, o -> onOpenDest(sourcesDest(o, t.infoHash)) }, { more = it })
                }
            }
        }
    }

    more?.let { menu ->
        // The shared options panel picks its anchor from the focused element, so only what is in it is decided here.
        when (menu) {
            is Menu.OfRow -> {
                val t = menu.t
                val origin = origins[t.infoHash.lowercase()]
                val release = com.kirtanya.reel.ui.sources.releaseName(t.name)
                val state = t.rowState()
                val actions = buildList {
                    if (state == RowState.DOWNLOADING || state == RowState.PAUSED || state == RowState.WAITING) {
                        if (origin != null) add(OptionAction(Icons.Rounded.SwapHoriz, "Change source", { onOpenDest(sourcesDest(origin, t.infoHash)) }))
                    } else {
                        add(OptionAction(Icons.Rounded.PlayArrow, "Play from start", { playFromStart(context, t) }))
                    }
                    if (origin != null) add(OptionAction(Icons.Rounded.Info, "Go to title", { onOpenDest(titleDest(origin)) }))
                }
                OptionsSheet(OptionsHeader(DownloadColumns.rowLabel(origin) ?: release, release.takeIf { origin != null }, rememberDownloadArt(origin)), actions, onDismiss = { more = null })
            }
            is Menu.OfGroup -> {
                val show = menu.show
                val origin = origins[show.items.first().infoHash.lowercase()]
                val actions = buildList {
                    add(OptionAction(Icons.Rounded.Add, "Download more episodes", { onOpenDest(Dest.DownloadEpisodes(TitleRef(MediaType.TV, show.tmdbId))) }))
                    add(OptionAction(Icons.Rounded.Info, "Go to title", { onOpenDest(Dest.Title(TitleRef(MediaType.TV, show.tmdbId))) }))
                }
                val summary = DownloadColumns.groupSummary(show.seasons.map { it.number }, show.items.size)
                OptionsSheet(OptionsHeader(show.name, summary, rememberDownloadArt(origin?.copy(season = null, episode = null))), actions, onDismiss = { more = null })
            }
        }
    }
}

/** Play from the very start, not from where it was left (the same player call Continue watching's "Start over" uses). */
private fun playFromStart(context: android.content.Context, t: TorrentSnapshot) {
    if (t.http) {
        ReelApp.get(context).httpDownloads.get(t.infoHash)?.let { context.startActivity(PlayerActivity.forHttpDownload(context, it, startAtMs = 0)) }
    } else {
        com.kirtanya.reel.ui.homedisk.gatedPlay(context, null, t.name) { context.startActivity(PlayerActivity.forTorrent(context, t.infoHash, t.name, startAtMs = 0)) }
    }
}

private fun titleDest(o: DownloadOrigin): Dest.Title {
    val type = if (o.type == MediaType.TV.path) MediaType.TV else MediaType.MOVIE
    return Dest.Title(TitleRef(type, o.tmdbId))
}

/** One column's entries: a plain row per title, a show as one row that opens into season headers and indented episodes. */
private fun LazyListScope.entries(
    entries: List<DownloadGroups.Entry<TorrentSnapshot>>,
    open: Set<Int>,
    origins: Map<String, DownloadOrigin>,
    focus: TvListFocus,
    onToggleShow: (Int) -> Unit,
    onDelete: (TorrentSnapshot) -> Unit,
    onDeleteShow: (DownloadGroups.Show<TorrentSnapshot>) -> Unit,
    onChangeSource: (TorrentSnapshot, DownloadOrigin) -> Unit,
    onMore: (Menu) -> Unit,
) {
    fun originOf(t: TorrentSnapshot) = origins[t.infoHash.lowercase()]
    for (entry in entries) when (entry) {
        is DownloadGroups.Single -> item(key = entry.key, contentType = "title") {
            TvRow(entry.item, originOf(entry.item), indent = false, focus, { onDelete(entry.item) }, onChangeSource, { onMore(Menu.OfRow(entry.item)) }, Modifier.animateItem())
        }
        is DownloadGroups.Show -> {
            val isOpen = entry.tmdbId in open
            item(key = entry.key, contentType = "show") {
                TvGroupRow(entry, originOf(entry.items.first()), isOpen, focus, { onToggleShow(entry.tmdbId) }, { onDeleteShow(entry) }, { onMore(Menu.OfGroup(entry)) }, Modifier.animateItem())
            }
            if (isOpen) for (season in entry.seasons) {
                item(key = "${entry.key}:s${season.number}", contentType = "season") {
                    Text(
                        DownloadGroups.seasonTitle(season.number, season.items.size),
                        Modifier.animateItem().padding(start = Tokens.Space.xl + Tokens.Space.m, top = Tokens.Space.s),
                        style = Tokens.Type.caption, color = Tokens.Colors.textSecondary,
                    )
                }
                items(season.items, key = { it.infoHash }, contentType = { "title" }) { t ->
                    TvRow(t, originOf(t), indent = true, focus, { onDelete(t) }, onChangeSource, { onMore(Menu.OfRow(t)) }, Modifier.animateItem())
                }
            }
        }
    }
}

@Composable
private fun ColumnHead(label: String, count: Int) {
    Row(Modifier.padding(start = Tokens.Space.m, end = Tokens.Space.m, bottom = Tokens.Space.s), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(label, style = Tokens.Type.label, color = Tokens.Colors.text)
        Text("$count", style = Tokens.Type.caption, color = Tokens.Colors.textTertiary)
    }
}

/** The measured internet speed in Mbps, once Settings → Storage (or the downloads' own daily check) has tested the line. */
@Composable
private fun internetMbps(): Double? {
    val fixed = LocalRenderData.current
    if (fixed != null) return fixed.lineMbps
    val last by ReelApp.get(LocalContext.current).lineSpeed.last.collectAsState()
    return last?.mbps
}

/** Free space, a 3 dp bar and ONE line for what downloads use (+ the internet speed once measured); a USB disk adds its own line. */
@Composable
private fun Storage(torrents: List<TorrentSnapshot>, cacheBytes: Long, freeBytes: Long, usbFree: Long?, modifier: Modifier = Modifier) {
    // The bar is the TV's own storage: downloads on the USB disk are counted on their own line. The stream cache is part of
    // "downloads" now (one thing), so it counts here.
    val onTv = torrents.filter { it.mode == TorrentMode.DOWNLOAD && !it.onUsb }.sumOf { it.doneBytes }
    val onUsb = torrents.filter { it.mode == TorrentMode.DOWNLOAD && it.onUsb }.sumOf { it.doneBytes }
    val used = onTv + cacheBytes
    val usedAll = used + onUsb
    val total = (used + freeBytes).coerceAtLeast(1)
    val mbps = internetMbps()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
            Text(formatBytes(freeBytes), style = Tokens.Type.heading, color = Tokens.Colors.text)
            Text("free on this TV", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, modifier = Modifier.padding(bottom = 3.dp))
        }
        GradientProgress(used.toFloat() / total, height = 3.dp)
        Text(
            "Downloads use ${formatBytes(usedAll)}" + (mbps?.let { "  ·  Internet\u00A0${com.kirtanya.reel.core.net.LineSpeed.label(it).replace(' ', '\u00A0')}" } ?: ""),
            style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 2,
        )
        if (usbFree != null) Text("USB disk: ${formatBytes(usbFree)} free  ·  ${formatBytes(onUsb)} used", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Empty(icon: ImageVector, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Tokens.Colors.tonal), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Tokens.Colors.onTonal, modifier = Modifier.size(24.dp))
        }
        Text(title, style = Tokens.Type.heading, color = Tokens.Colors.text)
        Text(text, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/**
 * The title's picture (16:9): the episode's still for an episode, else the film / show backdrop, from TMDB (cached in memory by
 * the repository, on disk by the image loader). Null without a known title (a pasted link).
 */
@Composable
private fun rememberDownloadArt(origin: DownloadOrigin?): String? {
    val fixed = LocalRenderData.current
    val context = LocalContext.current
    val url by produceState<String?>(fixed?.downloadArt?.let { f -> origin?.let(f) }, origin) {
        if (fixed != null || origin == null) return@produceState
        val tmdb = ReelApp.get(context).tmdb
        val isShow = origin.type == MediaType.TV.path
        value = runCatching {
            val season = origin.season
            val still = if (isShow && season != null && origin.episode != null)
                tmdb.season(origin.tmdbId, season).firstOrNull { it.number == origin.episode }?.stillPath else null
            still?.let { com.kirtanya.reel.core.tmdb.TmdbImages.still(it, "w300") } ?: run {
                val type = if (isShow) MediaType.TV else MediaType.MOVIE
                com.kirtanya.reel.core.tmdb.TmdbImages.backdrop(tmdb.details(TitleRef(type, origin.tmdbId)).summary.backdropPath, "w300")
            }
        }.getOrNull()
    }
    return url
}

/** The picture, with a thin progress bar over its bottom edge while the title is still coming in. Without art: the initial on a tile. */
@Composable
private fun Thumb(t: TorrentSnapshot, origin: DownloadOrigin?, width: Dp, progress: Float?) {
    val url = rememberDownloadArt(origin)
    val shape = RoundedCornerShape(Tokens.Radius.m)
    Box(
        Modifier.width(width).aspectRatio(16f / 9f).clip(shape).background(Tokens.Colors.surface3)
            .border(Tokens.Size.hairline, Tokens.Colors.hairline, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) RemoteImage(url, Modifier.matchParentSize())
        else if (t.mode == TorrentMode.STREAM) Icon(Icons.Rounded.Theaters, null, tint = Tokens.Colors.textSecondary)
        else Text(t.name.trim().take(1).uppercase(), style = Tokens.Type.title, color = Tokens.Colors.textSecondary)
        if (progress != null) Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).drawBehind {
                // Always dark, like the art it sits on (the track must read on any picture, in light mode too).
                drawRect(Tokens.Night.canvas.copy(alpha = 0.55f))
                drawRect(Tokens.Colors.accent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
            },
        )
    }
}

/** The row's own highlight while any of its buttons has focus, as before. */
@Composable
private fun rowBackground(focused: Boolean): Color {
    val bg by animateColorAsState(
        if (focused) Tokens.Colors.surface1 else Tokens.Colors.canvas,
        tween(Tokens.Motion.focusFadeMs, easing = Tokens.Motion.easing), label = "row",
    )
    return bg
}

/** The one fact that matters for this state, top right of the row: a label over a caption. */
@Composable
private fun Fact(t: TorrentSnapshot, state: RowState) {
    when (state) {
        RowState.DOWNLOADING -> {
            val label = t.etaSec?.let { "${formatEta(it)} left" } ?: when (t.phase) {
                TorrentPhase.METADATA -> "Finding peers"
                TorrentPhase.CHECKING -> "Checking files"
                else -> "Downloading"
            }
            FactLines(label, Tokens.Colors.text, "${t.percent()}%" + if (t.downBps > 0) " · ↓ ${formatBytes(t.downBps.toLong())}/s" else "")
        }
        RowState.PAUSED -> FactLines("Paused", Tokens.Colors.text, "${t.percent()}%")
        RowState.WAITING -> FactLines("Waiting", Tokens.Colors.text, "${t.percent()}%")
        RowState.ERROR -> FactLines("Stopped", Tokens.Colors.danger, "${t.percent()}%")
        RowState.NOT_READY -> FactLines("Not ready", Tokens.Colors.warn, null)
        // A streamed title has no wanted size until its file is chosen; what is on the disk is its size then.
        RowState.DONE -> FactLines(null, Tokens.Colors.text, formatBytes(t.wantedBytes))
        RowState.STREAM -> FactLines(null, Tokens.Colors.text, if (t.hasMetadata) formatBytes(t.doneBytes) else null)
    }
}

@Composable
private fun FactLines(label: String?, labelColor: Color, caption: String?) {
    if (label != null) Text(label, style = Tokens.Type.label, color = labelColor, maxLines = 1)
    if (caption != null) Text(caption, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1)
}

/** The facts' column: right-aligned, as wide as its text. */
@Composable
private fun FactColumn(content: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.End) { content() }
}

/** One info line under the row: 14 dp icon and one line of text in the tone's colour. */
@Composable
private fun Notice(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
        Icon(Icons.Rounded.Info, null, tint = color, modifier = Modifier.size(14.dp))
        Text(text, style = Tokens.Type.caption, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Shifts left by [by] AND gives that width back to the content, plus [slack] on the right (still inside the row's highlight):
 * four buttons (Play now, pause, Delete, More) just fit that way instead of leaving More alone on a second line.
 */
private fun Modifier.pullLeft(by: androidx.compose.ui.unit.Dp, slack: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val px = by.roundToPx()
    val placeable = measurable.measure(constraints.copy(maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth + px + slack.roundToPx() else constraints.maxWidth))
    layout(constraints.maxWidth.coerceAtMost(placeable.width), placeable.height) { placeable.place(-px, 0) }
}

/** The row's buttons sit UNDER its text: this is their group (the remote enters it as one place) and its start inset. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Buttons(focus: TvListFocus, key: String, content: @Composable () -> Unit) {
    // A flow row: Retry + Change source + Delete is wider than the text column, and a cut-off Delete is worse than a second line.
    androidx.compose.foundation.layout.FlowRow(
        // The focus ring of a button sits 5 dp outside its pill: pull the pills back to the text's left edge.
        Modifier.padding(top = Tokens.Space.s).pullLeft(Tokens.Size.focusBorder + Tokens.Size.focusGap, Tokens.Space.s)
            .focusRequester(focus.requester(key)).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
        // The pills carry a focus-ring gap the round buttons don't: centre them on one line instead of top-aligning.
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        // Compact on TV: 24 dp, no touch minimum (the remote needs none).
        androidx.compose.runtime.CompositionLocalProvider(
            com.kirtanya.reel.ui.common.LocalCompactButtons provides true,
            androidx.compose.material3.LocalMinimumInteractiveComponentSize provides Dp.Unspecified,
        ) { content() }
    }
}

/**
 * One title: picture (with progress while it comes in), name and source with the one fact on the right, an optional notice,
 * then its buttons up front under the text. More holds the rest.
 */
@Composable
private fun TvRow(
    t: TorrentSnapshot, origin: DownloadOrigin?, indent: Boolean, focus: TvListFocus,
    onDelete: () -> Unit, onChangeSource: (TorrentSnapshot, DownloadOrigin) -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = ReelApp.get(context)
    val state = t.rowState()
    val release = com.kirtanya.reel.ui.sources.releaseName(t.name)
    var focused by remember { mutableStateOf(false) }
    // A press that can change the row's buttons (or the row itself) asks the page to keep the remote here.
    fun act(f: () -> Unit): () -> Unit = { f(); focus.acted() }
    val title = if (indent) DownloadColumns.episodeLabel(origin, release) else DownloadColumns.rowLabel(origin) ?: release
    val meta = listOfNotNull(
        release.takeIf { origin != null },
        com.kirtanya.reel.ui.plural(t.peers, "peer").takeIf { state == RowState.DOWNLOADING && !t.http },
        "USB disk".takeIf { state == RowState.DONE && t.onUsb },
    ).joinToString(" · ")
    val notice: Pair<String, Color>? = when {
        state == RowState.NOT_READY -> (t.error ?: "Not ready yet. Try again later or pick another source") to Tokens.Colors.warn
        state == RowState.ERROR -> (t.error ?: "The download stopped with an error.") to Tokens.Colors.danger
        state == RowState.DOWNLOADING && t.stalledForSec >= 120 -> "No one is sharing this right now. It'll continue when someone does." to Tokens.Colors.warn
        state == RowState.DOWNLOADING || state == RowState.PAUSED || state == RowState.WAITING -> t.notice?.let { it to Tokens.Colors.textSecondary }
        // A finished download staged on the TV is being copied to the USB disk (docs/HOME_DISK.md §24.11).
        state == RowState.DONE -> t.notice?.takeIf { it == "Moving to USB disk" }?.let { it to Tokens.Colors.textSecondary }
        else -> null
    }
    val inFlow = state == RowState.DOWNLOADING || state == RowState.PAUSED || state == RowState.ERROR || state == RowState.WAITING
    Row(
        modifier.fillMaxWidth().then(if (indent) Modifier.padding(start = Tokens.Space.xl) else Modifier)
            .revealWholeOnFocus().onFocusChanged { focused = it.hasFocus; if (it.hasFocus) focus.current = t.infoHash }
            .clip(RoundedCornerShape(Tokens.Radius.l)).background(rowBackground(focused)).padding(Tokens.Space.m),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l), verticalAlignment = Alignment.Top,
    ) {
        Thumb(t, origin, if (indent) THUMB_INDENTED else THUMB, if (inFlow) t.progress else null)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.Top) {
                Text(title, Modifier.weight(1f), style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FactColumn { Fact(t, state) }
            }
            if (meta.isNotEmpty()) Text(meta, style = Tokens.Type.caption, color = Tokens.Colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            notice?.let { (text, color) -> Notice(text, color) }
            Buttons(focus, t.infoHash) {
                when (state) {
                    RowState.ERROR, RowState.NOT_READY -> {
                        ReelButton("Retry", act { resumeDownload(context, t) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Refresh)
                        // Only for a download that knows its film / episode.
                        origin?.let { o -> ReelButton("Change source", { onChangeSource(t, o) }, kind = ButtonKind.Ghost, icon = Icons.Rounded.SwapHoriz) }
                        GlassIconButton(Icons.Rounded.Delete, "Delete", onDelete)
                    }
                    else -> {
                        val done = state == RowState.DONE || state == RowState.STREAM
                        // Waiting for the night window: starting it is the point of the row (Play now would start it anyway).
                        if (state == RowState.WAITING && t.waitingForNight) ReelButton("Start now", act { app.engine.startNow(t.infoHash) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Download)
                        else if (state != RowState.WAITING && (!t.http || done || httpReady(t))) PlayButton(t, done)
                        if (state == RowState.DOWNLOADING || state == RowState.PAUSED) {
                            // One button that changes its icon, so the remote stays on it when Pause becomes Resume.
                            val isPaused = state == RowState.PAUSED
                            GlassIconButton(
                                if (isPaused) Icons.Rounded.Download else Icons.Rounded.Pause, if (isPaused) "Resume" else "Pause",
                                act { if (isPaused) resumeDownload(context, t) else pauseDownload(context, t) },
                            )
                        }
                        GlassIconButton(Icons.Rounded.Delete, "Delete", onDelete)
                        GlassIconButton(Icons.Rounded.MoreVert, "More", onMore)
                    }
                }
            }
        }
    }
}

/** A show's episodes in one column: one row with the totals; Show episodes opens them under it. */
@Composable
private fun TvGroupRow(
    show: DownloadGroups.Show<TorrentSnapshot>, origin: DownloadOrigin?, isOpen: Boolean, focus: TvListFocus,
    onToggle: () -> Unit, onDeleteAll: () -> Unit, onMore: () -> Unit, modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val items = show.items
    val finished = items.all { it.rowState() == RowState.DONE || it.rowState() == RowState.STREAM }
    var focused by remember { mutableStateOf(false) }
    fun act(f: () -> Unit): () -> Unit = { f(); focus.acted() }
    val running = items.firstOrNull { it.rowState() == RowState.DOWNLOADING }
    val paused = resumable(items)
    val moving = pausable(items)
    val wanted = items.sumOf { it.wantedBytes }
    val progress = if (wanted > 0) items.sumOf { it.doneBytes }.toFloat() / wanted else items.map { it.progress }.average().toFloat()
    val summary = DownloadColumns.groupSummary(show.seasons.map { it.number }, items.size)
    Row(
        modifier.fillMaxWidth().revealWholeOnFocus()
            .onFocusChanged { focused = it.hasFocus; if (it.hasFocus) focus.current = show.key }
            .clip(RoundedCornerShape(Tokens.Radius.l)).background(rowBackground(focused)).padding(Tokens.Space.m),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l), verticalAlignment = Alignment.Top,
    ) {
        Thumb(items.first(), origin?.copy(season = null, episode = null), THUMB, if (finished) null else progress)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.Top) {
                Text(show.name, Modifier.weight(1f), style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                FactColumn {
                    val count = "${items.size} episodes"
                    if (finished) FactLines(null, Tokens.Colors.text, count)
                    else FactLines(
                        running?.let { r -> r.etaSec?.let { "${formatEta(it)} left" } ?: "Downloading" } ?: if (items.any { it.rowState() == RowState.PAUSED }) "Paused" else "Waiting",
                        Tokens.Colors.text, count,
                    )
                }
            }
            Text(summary, style = Tokens.Type.caption, color = Tokens.Colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Buttons(focus, show.key) {
                // "Episodes" with no chevron, not the prototype's "Show episodes" + chevron: with pause, delete and more beside it,
                // either pushed More onto a second line in the 960 dp two-column screen. The list opening under it says open / closed.
                ReelButton("Episodes", onToggle, kind = ButtonKind.Secondary)
                // Left column only; one button whose icon changes, so the remote stays on it.
                if (!finished && (moving.isNotEmpty() || paused.isNotEmpty())) {
                    val pausing = moving.isNotEmpty()
                    GlassIconButton(
                        if (pausing) Icons.Rounded.Pause else Icons.Rounded.Download, if (pausing) "Pause all episodes" else "Resume all episodes",
                        act { (if (pausing) moving else paused).forEach { if (pausing) pauseDownload(context, it) else resumeDownload(context, it) } },
                    )
                }
                GlassIconButton(Icons.Rounded.Delete, "Delete all episodes", onDeleteAll)
                GlassIconButton(Icons.Rounded.MoreVert, "More", onMore)
            }
        }
    }
}

/**
 * TV's Delete / Delete all confirmation: Keep it (ghost) is focused first, so a stray OK press never deletes; Delete is the
 * tonal primary beside it.
 */
@Composable
internal fun TvConfirmDialog(title: String, body: String, keep: String, delete: String, onKeep: () -> Unit, onDelete: () -> Unit) {
    val first = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onKeep,
        containerColor = Tokens.Colors.surface1,
        title = { Text(title, style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
        text = { Text(body, style = Tokens.Type.body, color = Tokens.Colors.textSecondary) },
        confirmButton = { ReelButton(delete, onDelete, kind = ButtonKind.Primary, icon = Icons.Rounded.Delete) },
        dismissButton = {
            ReelButton(keep, onKeep, Modifier.focusRequester(first), kind = ButtonKind.Ghost)
            // Inside the dialog's window: the requester only exists once that window is composed.
            LaunchedEffect(Unit) {
                repeat(3) {
                    runCatching { first.requestFocus() }
                    delay(Tokens.Motion.focusMs.toLong())
                }
            }
        },
    )
}
