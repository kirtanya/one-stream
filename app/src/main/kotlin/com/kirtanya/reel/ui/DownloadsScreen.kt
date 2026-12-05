package com.kirtanya.reel.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset


import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Theaters
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.engine.TorrentMode
import com.kirtanya.reel.engine.TorrentPhase
import com.kirtanya.reel.engine.TorrentSnapshot
import com.kirtanya.reel.player.PlayerActivity
import com.kirtanya.reel.ui.common.AmbientGlow
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.EmptyState
import com.kirtanya.reel.ui.common.GlassIconButton
import com.kirtanya.reel.ui.common.GradientProgress
import com.kirtanya.reel.ui.common.Pill
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.ui.common.ReelCard
import com.kirtanya.reel.ui.theme.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private typealias DownloadFilter = com.kirtanya.reel.core.library.LibraryFilter

internal fun TorrentSnapshot.facts() = com.kirtanya.reel.core.library.LibraryFacts(
    kept = mode == TorrentMode.DOWNLOAD, finished = phase == TorrentPhase.FINISHED || phase == TorrentPhase.SEEDING, streaming = streaming,
    addedAt = addedAt,
)

/**
 * Everything played or downloaded. TV shows downloads and the stream cache as one thing in two columns
 * ([TvDownloadsScreen], docs/DECISIONS.md 2026-11-29); [onFindSomething] is the empty state's way to the Search tab.
 * The phone keeps its one list (below).
 */
@Composable
fun DownloadsScreen(isTv: Boolean, onAdd: () -> Unit, onOpenDest: (com.kirtanya.reel.ui.nav.Dest) -> Unit = {}, onFindSomething: () -> Unit = {}) {
    if (isTv) TvDownloadsScreen(onOpenDest, onFindSomething) else PhoneDownloads(onAdd, onOpenDest)
}

/**
 * Phone: everything played or downloaded, in one list (core/library/LibraryList): storage at a glance, then the titles,
 * downloading first. Kept titles stay; the rest is what you played and clears itself when space is needed.
 * Every row plays; Keep / Don't keep move a title between the two (docs/STREAMING_V2.md §7.3a).
 */
@Composable
private fun PhoneDownloads(onAdd: () -> Unit, onOpenDest: (com.kirtanya.reel.ui.nav.Dest) -> Unit) {
    val context = LocalContext.current
    val engine = ReelApp.get(context).engine
    val fixed = com.kirtanya.reel.ui.common.LocalRenderData.current
    val live by engine.torrents.collectAsState()
    // Direct (debrid / HTTP) downloads sit in the same list as torrents, as rows with the same look (docs/HOME_DISK.md §25.6).
    val liveDirect by ReelApp.get(context).httpDownloads.snapshots.collectAsState()
    val torrents = fixed?.torrents ?: (live + liveDirect)
    var filter by remember { mutableStateOf(DownloadFilter.ALL) }
    var confirmDelete by remember { mutableStateOf<TorrentSnapshot?>(null) }
    var more by remember { mutableStateOf<TorrentSnapshot?>(null) }
    var confirmCache by remember { mutableStateOf<TorrentSnapshot?>(null) }
    // Home disk (docs/HOME_DISK.md §17.4): badges, held downloads, at-home requests, delete-where. Phone only.
    val home = com.kirtanya.reel.ui.homedisk.rememberHomeView()
    val showHome = home.setUp || home.jobs.isNotEmpty()
    if (fixed == null) LaunchedEffect(Unit) {
        // Opening Downloads is one of the moments the outbox is sent and at-home progress fetched (§9.3).
        val client = ReelApp.get(context).home.client
        client.flush(force = true)
        while (true) {
            if (client.jobs.value.any { it.state != null && it.state !in com.kirtanya.reel.homedisk.HomeClient.DONE_STATES }) client.poll()
            delay(10_000)
        }
    }
    val liveOrigins by ReelApp.get(context).downloadOrigins.all.collectAsState()
    val origins = fixed?.origins ?: liveOrigins
    var cacheBytes by remember { mutableLongStateOf(fixed?.storage?.first ?: 0L) }
    var freeBytes by remember { mutableLongStateOf(fixed?.storage?.second ?: 0L) }
    LaunchedEffect(Unit) {
        while (fixed?.storage == null) {
            withContext(Dispatchers.IO) {
                cacheBytes = engine.cacheBytes()
                freeBytes = runCatching { StatFs(engine.downloadsDir().path).availableBytes }.getOrDefault(0L)
            }
            delay(3000)
        }
    }
    val shown = com.kirtanya.reel.core.library.LibraryList.order(torrents.filter { it.matches(filter) }) { it.facts() }
    // A show's episodes sit under one row (docs/WATCH_AND_DOWNLOAD_PLAN.md): which shows are open survives leaving the page.
    var openShows by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val open = openShows.split(',').mapNotNull { it.toIntOrNull() }.toSet()
    fun toggleShow(id: Int) { openShows = (if (id in open) open - id else open + id).joinToString(",") }
    val groups = com.kirtanya.reel.core.library.DownloadGroups.group(shown, { it.infoHash }, { origins[it.infoHash.lowercase()] })
    var confirmDeleteShow by remember { mutableStateOf<com.kirtanya.reel.core.library.DownloadGroups.Show<TorrentSnapshot>?>(null) }
    val shownJobs = if (filter == DownloadFilter.ALL || filter == DownloadFilter.HOME) home.jobs.sortedByDescending { it.createdAt } else emptyList()
    val heldShown = torrents.filter { it.infoHash.lowercase() in home.held }
    // Disk checks once, not on every recomposition (and some devices can't answer at all).
    val saveDir = remember { runCatching { engine.downloadsDir().path.substringAfter("/0/") }.getOrNull() }
    val needsFileAccess = remember { Build.VERSION.SDK_INT >= 30 && runCatching { !Environment.isExternalStorageManager() }.getOrDefault(false) }
    val side = Tokens.Space.phoneGutter

    Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
        AmbientGlow(Tokens.Colors.accent, strength = 0.28f)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = side, end = side, top = 0.dp, bottom = Tokens.Space.bottomBarClearance + Tokens.Space.xl),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        ) {
            item(key = "title", contentType = "title") {
                Row(Modifier.statusBarsPadding().padding(top = Tokens.Space.l), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Downloads", style = Tokens.Type.display, color = Tokens.Colors.text)
                        if (saveDir != null) Text("Saving to $saveDir", style = Tokens.Type.caption, color = Tokens.Colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        SpeedLine()
                    }
                    GlassIconButton(Icons.Rounded.Add, "Add a link", onAdd)
                }
            }
            item(key = "storage", contentType = "storage") { StorageCard(torrents, cacheBytes, freeBytes) { engine.clearCache() } }
            if (needsFileAccess) {
                item(key = "access") {
                    ReelCard {
                        Text("Save to your Downloads folder", style = Tokens.Type.heading, color = Tokens.Colors.text)
                        Text("Allow file access so downloads land in Download/Reel, where other apps can open them.", style = Tokens.Type.body, color = Tokens.Colors.textSecondary)
                        ReelButton("Allow", {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                        }, icon = Icons.Rounded.Folder)
                    }
                }
            }
            if (home.waiting != null && heldShown.isNotEmpty()) item(key = "held") { WaitingCard(home, heldShown.size) }
            item(key = "filters", contentType = "filters") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                    // Phone: Resume all / Pause all leads the filter row (its own line made the page taller; beside the
                    // title it pushed "Downloads" onto two lines).
                    if (resumable(torrents).isNotEmpty() || pausable(torrents).isNotEmpty()) item(key = "all") { AllButton(torrents) }
                    items(DownloadFilter.entries.filter { it != DownloadFilter.HOME || showHome }) { f ->
                        val count = if (f == DownloadFilter.HOME) home.jobs.size else torrents.count { it.matches(f) }
                        ReelButton("${f.label} · $count", { filter = f }, kind = if (filter == f) ButtonKind.Selected else ButtonKind.Ghost)
                    }
                }
            }
            if (shownJobs.isNotEmpty()) {
                item(key = "home-header") { Text("At home · ${shownJobs.size}", style = Tokens.Type.heading, color = Tokens.Colors.text) }
                items(shownJobs, key = { "job:" + it.requestId }) { j -> AtHomeCard(j, home) }
            }
            if (shown.isEmpty() && shownJobs.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        Icons.Rounded.Download,
                        if (filter == DownloadFilter.KEPT) "Nothing kept yet" else "Nothing here yet",
                        "Tap + to add a magnet link or a .torrent file, or download from a title's sources.",
                        action = { ReelButton("Add a link", onAdd, kind = ButtonKind.Primary, icon = Icons.Rounded.Add) },
                    )
                }
            }
            if (shown.any { it.mode == TorrentMode.STREAM }) item(key = "explainer", contentType = "explainer") {
                Text(
                    com.kirtanya.reel.core.library.LibraryList.EXPLAINER, Modifier.widthIn(max = 980.dp),
                    style = Tokens.Type.caption, color = Tokens.Colors.textSecondary,
                )
            }
            val card: @Composable (TorrentSnapshot, Modifier) -> Unit = { t, m ->
                val origin = origins[t.infoHash.lowercase()]
                DownloadCard(
                    t, onDelete = { confirmDelete = t }, onMore = { more = t }, home = home.takeIf { t.mode == TorrentMode.DOWNLOAD },
                    onChangeSource = origin?.let { o -> { onOpenDest(sourcesDest(o, t.infoHash)) } },
                    modifier = m,
                )
            }
            for (entry in groups) when (entry) {
                is com.kirtanya.reel.core.library.DownloadGroups.Single -> item(key = entry.key, contentType = "title") { card(entry.item, Modifier.animateItem()) }
                is com.kirtanya.reel.core.library.DownloadGroups.Show -> {
                    val isOpen = entry.tmdbId in open
                    item(key = entry.key, contentType = "show") {
                        ShowRow(
                            entry, isOpen,
                            onToggle = { toggleShow(entry.tmdbId) }, onDeleteAll = { confirmDeleteShow = entry }, modifier = Modifier.animateItem(),
                            onMore = { onOpenDest(com.kirtanya.reel.ui.nav.Dest.DownloadEpisodes(com.kirtanya.reel.core.tmdb.TitleRef(com.kirtanya.reel.core.tmdb.MediaType.TV, entry.tmdbId))) },
                        )
                    }
                    if (isOpen) for (season in entry.seasons) {
                        item(key = "${entry.key}:s${season.number}", contentType = "season") {
                            Text(
                                com.kirtanya.reel.core.library.DownloadGroups.seasonTitle(season.number, season.items.size),
                                Modifier.animateItem().padding(start = SHOW_INDENT, top = Tokens.Space.s),
                                style = Tokens.Type.label, color = Tokens.Colors.textSecondary,
                            )
                        }
                        items(season.items, key = { it.infoHash }, contentType = { "title" }) { t -> card(t, Modifier.animateItem().padding(start = SHOW_INDENT)) }
                    }
                }
            }
        }
    }

    more?.let { t ->
        val origin = origins[t.infoHash.lowercase()]
        MoreDialog(
            t, canChangeSource = origin != null,
            onChangeSource = {
                more = null
                origin?.let { o -> onOpenDest(sourcesDest(o, t.infoHash)) }
            },
            onKeepAsCache = { more = null; confirmCache = t },
            onDismiss = { more = null },
            onGoToTitle = origin?.let { o ->
                {
                    more = null
                    val type = if (o.type == com.kirtanya.reel.core.tmdb.MediaType.TV.path) com.kirtanya.reel.core.tmdb.MediaType.TV else com.kirtanya.reel.core.tmdb.MediaType.MOVIE
                    onOpenDest(com.kirtanya.reel.ui.nav.Dest.Title(com.kirtanya.reel.core.tmdb.TitleRef(type, o.tmdbId)))
                }
            },
            onMoreEpisodes = origin?.takeIf { it.type == com.kirtanya.reel.core.tmdb.MediaType.TV.path && it.episode != null }?.let { o ->
                {
                    more = null
                    onOpenDest(com.kirtanya.reel.ui.nav.Dest.DownloadEpisodes(com.kirtanya.reel.core.tmdb.TitleRef(com.kirtanya.reel.core.tmdb.MediaType.TV, o.tmdbId)))
                }
            },
        )
    }

    confirmCache?.let { t ->
        val finished = t.phase == TorrentPhase.FINISHED || t.phase == TorrentPhase.SEEDING
        AlertDialog(
            onDismissRequest = { confirmCache = null },
            containerColor = Tokens.Colors.surface1,
            title = { Text("Don't keep it?", style = Tokens.Type.heading, color = Tokens.Colors.text) },
            text = { Text(com.kirtanya.reel.core.library.LibraryList.unkeepConfirm(finished), style = Tokens.Type.body, color = Tokens.Colors.textSecondary) },
            confirmButton = { ReelButton("Don't keep", { engine.keepAsCache(t.infoHash); confirmCache = null }, kind = ButtonKind.Primary, icon = Icons.Rounded.Theaters) },
            dismissButton = { ReelButton("Keep it", { confirmCache = null }, kind = ButtonKind.Ghost) },
        )
    }

    confirmDeleteShow?.let { show ->
        val n = show.items.size
        AlertDialog(
            onDismissRequest = { confirmDeleteShow = null },
            containerColor = Tokens.Colors.surface1,
            title = { Text("Delete all $n episodes of “${show.name}”?", style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            text = { Text("This removes these downloads and their files from this device.", style = Tokens.Type.body, color = Tokens.Colors.textSecondary) },
            confirmButton = {
                ReelButton("Delete all", {
                    show.items.forEach { t ->
                        if (t.http) ReelApp.get(context).httpDownloads.remove(t.infoHash)
                        else {
                            engine.remove(t.infoHash, deleteFiles = true)
                            ReelApp.get(context).downloadOrigins.remove(t.infoHash)
                        }
                    }
                    confirmDeleteShow = null
                }, kind = ButtonKind.Primary, icon = Icons.Rounded.Delete)
            },
            dismissButton = { ReelButton("Keep them", { confirmDeleteShow = null }, kind = ButtonKind.Ghost) },
        )
    }
    confirmDelete?.takeIf { it.mode == TorrentMode.DOWNLOAD && !it.http }?.let { t ->
        // Delete-where (§14): until a disk is there, its choices show "Home disk not connected".
        com.kirtanya.reel.ui.homedisk.DeleteWhereDialog(
            com.kirtanya.reel.ui.sources.releaseName(t.name),
            com.kirtanya.reel.core.homedisk.DeleteWhere.choice(onPhone = true, disk = com.kirtanya.reel.core.homedisk.DiskPresence.UNKNOWN),
            onPick = { action ->
                if (action == com.kirtanya.reel.core.homedisk.DeleteAction.PHONE) {
                    engine.remove(t.infoHash, deleteFiles = true)
                    ReelApp.get(context).downloadOrigins.remove(t.infoHash)
                }
                confirmDelete = null
            },
            onDismiss = { confirmDelete = null },
        )
    }
    confirmDelete?.takeIf { it.mode != TorrentMode.DOWNLOAD || it.http }?.let { t ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Tokens.Colors.surface1,
            title = { Text("Delete “${com.kirtanya.reel.ui.sources.releaseName(t.name)}”?", style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 4, overflow = TextOverflow.Ellipsis) },
            text = { Text(if (t.http) "This removes the download and its file from this device." else "This removes the torrent and its downloaded files from this device.", style = Tokens.Type.body, color = Tokens.Colors.textSecondary) },
            confirmButton = {
                ReelButton("Delete", {
                    if (t.http) {
                        ReelApp.get(context).httpDownloads.remove(t.infoHash)
                    } else {
                        engine.remove(t.infoHash, deleteFiles = true)
                        ReelApp.get(context).downloadOrigins.remove(t.infoHash)
                    }
                    confirmDelete = null
                }, kind = ButtonKind.Primary, icon = Icons.Rounded.Delete)
            },
            dismissButton = { ReelButton("Keep it", { confirmDelete = null }, kind = ButtonKind.Ghost) },
        )
    }
}

@Composable
private fun StorageCard(torrents: List<TorrentSnapshot>, cacheBytes: Long, freeBytes: Long, onClearCache: () -> Unit) {
    // The bar is the TV's own storage: downloads on the USB disk are counted on their own line.
    val downloaded = torrents.filter { it.mode == TorrentMode.DOWNLOAD && !it.onUsb }.sumOf { it.doneBytes }
    val used = downloaded + cacheBytes
    val total = (used + freeBytes).coerceAtLeast(1)
    ReelCard {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            Text(formatBytes(freeBytes), style = Tokens.Type.title, color = Tokens.Colors.text)
            Text("free on this device", style = Tokens.Type.label, color = Tokens.Colors.textSecondary, modifier = Modifier.padding(bottom = 3.dp))
        }
        GradientProgress(used.toFloat() / total, height = 6.dp)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            Pill("${formatBytes(downloaded)} kept")
            Pill("${formatBytes(cacheBytes)} not kept")
        }
        if (cacheBytes > 0) ReelButton("Clear what isn't kept", onClearCache, kind = ButtonKind.Secondary, icon = Icons.Rounded.Delete)
    }
}

@Composable
private fun DownloadCard(t: TorrentSnapshot, onDelete: () -> Unit, onMore: (() -> Unit)?, home: com.kirtanya.reel.ui.homedisk.HomeView? = null, onChangeSource: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val engine = ReelApp.get(context).engine
    val done = t.phase == TorrentPhase.FINISHED || t.phase == TorrentPhase.SEEDING
    ReelCard(modifier.widthIn(max = 980.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
            // Tile: initial on the accent gradient (torrents have no artwork).
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(Tokens.Radius.m))
                    .background(Brush.linearGradient(listOf(Tokens.Colors.accentDeep, Tokens.Colors.surface3)))
                    .border(Tokens.Size.hairline, Tokens.Colors.hairlineStrong, RoundedCornerShape(Tokens.Radius.m)),
                contentAlignment = Alignment.Center,
            ) {
                if (t.mode == TorrentMode.STREAM) androidx.compose.material3.Icon(Icons.Rounded.Theaters, null, tint = Tokens.Colors.text)
                else Text(t.name.trim().take(1).uppercase(), style = Tokens.Type.title, color = Tokens.Colors.text)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
                Text(com.kirtanya.reel.ui.sources.releaseName(t.name), style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(statusLine(t), style = Tokens.Type.caption, color = if (t.error != null && !t.notReady) Tokens.Colors.danger else Tokens.Colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!done && !t.notReady && t.mode == TorrentMode.DOWNLOAD) GradientProgress(t.progress)
        val held = home?.let { h -> h.waiting.takeIf { t.infoHash.lowercase() in h.held } }
        home?.let { h ->
            com.kirtanya.reel.core.homedisk.HomeBadges.badge(com.kirtanya.reel.core.homedisk.TitleWhere(phoneDone = done && held == null, held = held), h.setUp)
                ?.let { com.kirtanya.reel.ui.homedisk.HomeBadge(it) }
        }
        if (held != null) HeldActions(t, held, home)
        DownloadNotice(t)
        when {
            t.notReady -> NotReadyNotice(t, onChangeSource)
            t.error != null -> Text(t.error, style = Tokens.Type.caption, color = Tokens.Colors.danger, maxLines = 3, overflow = TextOverflow.Ellipsis)
            t.stalledForSec >= 120 -> Text("No one is sharing this right now. It'll continue when someone does.", style = Tokens.Type.caption, color = Tokens.Colors.warn)
        }
        // Space.m between the 40 dp icons: Compose grows each touch area to 48 dp only while the neighbours leave room.
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
            // A direct download can only be played once it is whole; before that the row has Pause / Resume instead.
            if (!t.http || done || httpReady(t)) PlayButton(t, done)
            Spacer(Modifier.weight(1f))
            // Icons, not labels, so Play + up to three actions fit a 360 dp phone; the rest are under More.
            if (t.mode == TorrentMode.STREAM) {
                // Keeps the pieces already fetched and downloads the rest (Keep, §7.3).
                ReelButton("Keep", {
                    engine.keep(t.infoHash)
                    android.widget.Toast.makeText(context, com.kirtanya.reel.core.library.LibraryList.KEEP_TOAST, android.widget.Toast.LENGTH_SHORT).show()
                }, kind = ButtonKind.Ghost, icon = Icons.Rounded.SaveAlt)
            } else if (!done && held != null) {
                // Held by the network rule: its own buttons above say how to start it.
            } else if (!done && !t.notReady) {
                if (t.phase == TorrentPhase.PAUSED || (t.http && t.phase == TorrentPhase.ERROR)) GlassIconButton(Icons.Rounded.Download, "Resume", { resumeDownload(context, t) })
                else GlassIconButton(Icons.Rounded.Pause, "Pause", { pauseDownload(context, t) })
            }
            GlassIconButton(Icons.Rounded.Delete, "Delete", onDelete)
            if (onMore != null && t.mode == TorrentMode.DOWNLOAD) GlassIconButton(Icons.Rounded.MoreVert, "More", onMore)
        }
    }
}

internal fun sourcesDest(o: com.kirtanya.reel.core.library.DownloadOrigin, replacing: String): com.kirtanya.reel.ui.nav.Dest.Sources {
    val type = if (o.type == com.kirtanya.reel.core.tmdb.MediaType.TV.path) com.kirtanya.reel.core.tmdb.MediaType.TV else com.kirtanya.reel.core.tmdb.MediaType.MOVIE
    return com.kirtanya.reel.ui.nav.Dest.Sources(com.kirtanya.reel.core.tmdb.TitleRef(type, o.tmdbId), o.season, o.episode, download = true, replacing = replacing)
}

internal fun pauseDownload(context: android.content.Context, t: TorrentSnapshot) {
    val app = ReelApp.get(context)
    if (t.http) app.httpDownloads.pause(t.infoHash) else app.engine.pause(t.infoHash)
}

internal fun resumeDownload(context: android.content.Context, t: TorrentSnapshot) {
    val app = ReelApp.get(context)
    if (t.http) app.httpDownloads.resume(t.infoHash) else app.engine.resume(t.infoHash)
}

/** Play (finished) / Play now (still downloading, streamed from its torrent). A direct download plays its local file, on the disk or the TV. */
@Composable
internal fun PlayButton(t: TorrentSnapshot, done: Boolean) {
    val context = LocalContext.current
    ReelButton(if (done || t.mode == TorrentMode.STREAM) "Play" else "Play now", {
        if (t.http) {
            val app = ReelApp.get(context)
            val d = app.httpDownloads.get(t.infoHash)
            // Still downloading: play the source itself while the download carries on (no play from a growing file yet).
            if (d != null) context.startActivity(if (done) PlayerActivity.forHttpDownload(context, d) else PlayerActivity.forUrl(context, d.url, d.name, d.headers))
        } else {
            com.kirtanya.reel.ui.homedisk.gatedPlay(context, null, t.name) { context.startActivity(PlayerActivity.forTorrent(context, t.infoHash, t.name)) }
        }
    }, kind = ButtonKind.Secondary, icon = Icons.Rounded.PlayArrow)
}

/** A direct download far enough along to play (the same rule as the title page, core/library/TitleDownload). */
internal fun httpReady(t: TorrentSnapshot): Boolean =
    t.http && t.phase == TorrentPhase.DOWNLOADING && !t.notReady &&
        t.doneBytes >= minOf(com.kirtanya.reel.core.library.TitleDownload.HTTP_READY_BYTES, (t.wantedBytes / 2).takeIf { it > 0 } ?: Long.MAX_VALUE)

/**
 * The debrid service had not cached the file yet: nothing was kept (docs/HOME_DISK.md §25.4). Retry asks again; Change source opens the
 * title's sources (only when the download knows its film / episode).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun NotReadyNotice(t: TorrentSnapshot, onChangeSource: (() -> Unit)?) {
    val context = LocalContext.current
    Text(t.error ?: "Not ready yet. Try again later or pick another source", style = Tokens.Type.caption, color = Tokens.Colors.warn, maxLines = 3, overflow = TextOverflow.Ellipsis)
    // A flow, not a row: at a large font size "Change source" wraps to its own line instead of being cut off.
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        ReelButton("Retry", { resumeDownload(context, t) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Download)
        if (onChangeSource != null) ReelButton("Change source", onChangeSource, kind = ButtonKind.Ghost, icon = Icons.Rounded.SwapHoriz)
    }
}

/** "Internet 38 Mbps · 2 downloads at once" once the line has been measured (Settings → Storage tests it). */
@Composable
private fun SpeedLine() {
    if (com.kirtanya.reel.ui.common.LocalRenderData.current != null) return
    val meter = ReelApp.get(LocalContext.current).lineSpeed
    val last by meter.last.collectAsState()
    val r = last ?: return
    val n = meter.parallelDownloads()
    Text(
        "Internet ${com.kirtanya.reel.core.net.LineSpeed.label(r.mbps)}  ·  $n ${if (n == 1) "download" else "downloads"} at once",
        style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1,
    )
}

private val SHOW_INDENT = Tokens.Space.xl

/**
 * A show with two or more downloads: one row with its backdrop, "2 seasons · 14 episodes · 9 ready" and the overall progress.
 * Show episodes opens it into season headers and the episode rows; Resume / Pause and Delete act on every episode in it.
 */
@Composable
private fun ShowRow(
    show: com.kirtanya.reel.core.library.DownloadGroups.Show<TorrentSnapshot>, isOpen: Boolean,
    onToggle: () -> Unit, onDeleteAll: () -> Unit, modifier: Modifier = Modifier, onMore: () -> Unit = {},
) {
    val context = LocalContext.current
    val items = show.items
    val ready = items.count { it.phase == TorrentPhase.FINISHED || it.phase == TorrentPhase.SEEDING }
    val summary = com.kirtanya.reel.core.library.DownloadGroups.summary(show.seasons.map { it.number }, items.size, ready)
    val wanted = items.sumOf { it.wantedBytes }
    val progress = if (wanted > 0) items.sumOf { it.doneBytes }.toFloat() / wanted else items.map { it.progress }.average().toFloat()
    val paused = resumable(items)
    val moving = pausable(items)
    @Composable fun PauseOrResume() {
        when {
            paused.isNotEmpty() -> GlassIconButton(Icons.Rounded.Download, "Resume all episodes", { paused.forEach { resumeDownload(context, it) } })
            moving.isNotEmpty() -> GlassIconButton(Icons.Rounded.Pause, "Pause all episodes", { moving.forEach { pauseDownload(context, it) } })
        }
    }
    val toggleLabel = if (isOpen) "Hide episodes" else "Show episodes"
    val toggleIcon = if (isOpen) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown
    ReelCard(modifier.widthIn(max = 980.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(show.name, style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(summary, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (ready < items.size) GradientProgress(progress)
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
            ReelButton(toggleLabel, onToggle, kind = ButtonKind.Ghost, icon = toggleIcon)
            Spacer(Modifier.weight(1f))
            GlassIconButton(Icons.Rounded.Add, "Download more episodes", onMore)
            PauseOrResume()
            GlassIconButton(Icons.Rounded.Delete, "Delete all episodes", onDeleteAll)
        }
    }
}

/** Downloads Resume all would start: paused and not finished (the overnight rule still holds its own). */
internal fun resumable(torrents: List<TorrentSnapshot>) =
    torrents.filter { it.mode == TorrentMode.DOWNLOAD && it.phase == TorrentPhase.PAUSED && it.progress < 1f && !it.waitingForDisk }

/** Downloads Pause all would stop: moving now. */
internal fun pausable(torrents: List<TorrentSnapshot>) =
    torrents.filter { it.mode == TorrentMode.DOWNLOAD && it.phase in setOf(TorrentPhase.DOWNLOADING, TorrentPhase.METADATA) && !it.streaming }

/** "Resume all" when anything is paused, else "Pause all" while something downloads; nothing when neither. */
@Composable
private fun AllButton(torrents: List<TorrentSnapshot>) {
    val context = LocalContext.current
    val paused = resumable(torrents)
    val moving = pausable(torrents)
    when {
        paused.isNotEmpty() -> ReelButton("Resume all", { paused.forEach { resumeDownload(context, it) } }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Download)
        moving.isNotEmpty() -> ReelButton("Pause all", { moving.forEach { pauseDownload(context, it) } }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Pause)
    }
}

/** One rule for both the filter's list and its count (errors show under Downloading). */
private fun TorrentSnapshot.matches(f: DownloadFilter): Boolean = com.kirtanya.reel.core.library.LibraryList.matches(facts(), f)

private fun statusLine(t: TorrentSnapshot, place: String? = null): String = buildString {
    if (t.http) {
        // A direct download: no peers, no metadata step. "42% · 1.2 GB · USB disk · ↓ 8 MB/s · 3 min left".
        append(
            when {
                t.notReady -> "Not ready yet"
                t.phase == TorrentPhase.ERROR -> "Stopped"
                t.phase == TorrentPhase.FINISHED -> "Downloaded"
                t.phase == TorrentPhase.PAUSED -> "Paused · ${(t.progress * 100).toInt()}%"
                else -> "${(t.progress * 100).toInt()}%"
            },
        )
        if (t.wantedBytes > 0 && !t.notReady) append(" · ").append(formatBytes(t.wantedBytes))
        if (place != null) append(" · ").append(place)
        if (t.phase == TorrentPhase.DOWNLOADING && t.downBps > 0) {
            append(" · ↓ ").append(formatBytes(t.downBps.toLong())).append("/s")
            t.etaSec?.let { append(" · ").append(formatEta(it)) }
        }
        return@buildString
    }
    if (t.mode == TorrentMode.STREAM && !t.streaming) {
        append(com.kirtanya.reel.core.library.LibraryList.notKeptLine(if (t.hasMetadata) formatBytes(t.doneBytes) else null))
        return@buildString
    }
    append(
        when (t.phase) {
            TorrentPhase.METADATA -> "Finding peers"
            TorrentPhase.CHECKING -> "Checking files"
            TorrentPhase.DOWNLOADING -> "${(t.progress * 100).toInt()}%"
            TorrentPhase.PAUSED -> "Paused · ${(t.progress * 100).toInt()}%"
            TorrentPhase.FINISHED -> "Downloaded"
            TorrentPhase.SEEDING -> "Downloaded · sharing"
            TorrentPhase.ERROR -> "Error"
        },
    )
    if (t.hasMetadata) append(" · ").append(formatBytes(t.wantedBytes))
    if (place != null) append(" · ").append(place)
    if (t.phase == TorrentPhase.DOWNLOADING || t.phase == TorrentPhase.METADATA) {
        append(" · ↓ ").append(formatBytes(t.downBps.toLong())).append("/s · ").append(com.kirtanya.reel.ui.plural(t.peers, "peer"))
        t.etaSec?.let { append(" · ").append(formatEta(it)) }
    }
}

/** A download's other actions, as a dialog of buttons (reachable with the remote too). */
@Composable
internal fun MoreDialog(
    t: TorrentSnapshot,
    canChangeSource: Boolean,
    onChangeSource: () -> Unit,
    onKeepAsCache: () -> Unit,
    onDismiss: () -> Unit,
    /** Downloads started from a title's sources know their film / show: open its page. */
    onGoToTitle: (() -> Unit)? = null,
    /** An episode's download: the picker for the show's other episodes. */
    onMoreEpisodes: (() -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Tokens.Colors.surface1,
        title = { Text(com.kirtanya.reel.ui.sources.releaseName(t.name), style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                if (canChangeSource) {
                    ReelButton("Change source", onChangeSource, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = Icons.Rounded.SwapHoriz)
                } else {
                    Text("Change source works for downloads started from a title's sources.", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary)
                }
                if (!t.http && t.mode == TorrentMode.DOWNLOAD) ReelButton("Don't keep", onKeepAsCache, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = Icons.Rounded.Theaters)
                onMoreEpisodes?.let { ReelButton("Download more episodes", it, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = Icons.Rounded.Add) }
                onGoToTitle?.let { ReelButton("Go to title", it, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, icon = Icons.Rounded.Info) }
            }
        },
        confirmButton = { ReelButton("Close", onDismiss, kind = ButtonKind.Ghost) },
    )
}

/** Downloads wait on this network: say why, and ask once for a new Wi-Fi (docs/HOME_DISK.md §5.3). */
@Composable
private fun WaitingCard(home: com.kirtanya.reel.ui.homedisk.HomeView, count: Int) {
    val context = LocalContext.current
    val gate = ReelApp.get(context).home.gate
    val reason = home.waiting ?: return
    ReelCard(Modifier.widthIn(max = 980.dp)) {
        Text(
            com.kirtanya.reel.ui.plural(count, "download") + " " + if (count == 1) "is waiting" else "are waiting",
            style = Tokens.Type.heading, color = Tokens.Colors.text,
        )
        Text(
            when (reason) {
                com.kirtanya.reel.core.homedisk.WaitReason.MOBILE_DATA -> "You're on mobile data: downloads wait for Wi-Fi. Start one anyway from its card."
                com.kirtanya.reel.core.homedisk.WaitReason.WORK_NETWORK -> "This Wi-Fi is a work network: no torrents here. They continue at home."
                com.kirtanya.reel.core.homedisk.WaitReason.UNKNOWN_WIFI -> "This Wi-Fi is new. Allow downloads here? Never allow this on a work network."
                com.kirtanya.reel.core.homedisk.WaitReason.NO_NETWORK -> "No connection: they continue when you're back online."
            },
            style = Tokens.Type.body, color = Tokens.Colors.textSecondary,
        )
        if (reason == com.kirtanya.reel.core.homedisk.WaitReason.UNKNOWN_WIFI) {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                ReelButton("Allow this Wi-Fi", { gate.answer(true) }, kind = ButtonKind.Primary)
                ReelButton("Never here (work)", { gate.answer(false) }, kind = ButtonKind.Ghost)
            }
        }
    }
}

/** A held download's ways forward: Start now anyway (mobile data only) or Download at home instead. */
@Composable
private fun HeldActions(t: TorrentSnapshot, reason: com.kirtanya.reel.core.homedisk.WaitReason, home: com.kirtanya.reel.ui.homedisk.HomeView) {
    val context = LocalContext.current
    val app = ReelApp.get(context)
    val origins by app.downloadOrigins.all.collectAsState()
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        if (reason == com.kirtanya.reel.core.homedisk.WaitReason.MOBILE_DATA) {
            ReelButton("Start now anyway", { app.home.gate.startAnyway(t.infoHash) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Download)
        }
        if (home.setUp && home.tvPaired) {
            ReelButton("Download at home instead", {
                val label = origins[t.infoHash.lowercase()]?.label ?: com.kirtanya.reel.ui.sources.releaseName(t.name)
                com.kirtanya.reel.ui.homedisk.downloadAtHome(context, "magnet:?xt=urn:btih:${t.infoHash}", t.fileIndex, null, label, origins[t.infoHash.lowercase()])
            }, kind = ButtonKind.Ghost, icon = Icons.Rounded.Home)
        }
    }
}

/** One "Download at home" request: where it stands, Cancel while it runs, Remove once it's over. */
@Composable
private fun AtHomeCard(j: com.kirtanya.reel.homedisk.PhoneJob, home: com.kirtanya.reel.ui.homedisk.HomeView) {
    val client = ReelApp.get(LocalContext.current).home.client
    val where = com.kirtanya.reel.core.homedisk.TitleWhere(waitingForTv = j.state == null, atHome = j.state, atHomePercent = j.percent, queuePos = j.queuePos)
    val badge = com.kirtanya.reel.core.homedisk.HomeBadges.badge(where, home.setUp)
    val over = j.state in com.kirtanya.reel.homedisk.HomeClient.DONE_STATES
    ReelCard(Modifier.widthIn(max = 980.dp)) {
        com.kirtanya.reel.ui.homedisk.AtHomeRow(j.label, badge, if (over) "Remove" else "Cancel", { if (over) client.forget(j) else client.cancel(j) })
        j.note?.takeIf { j.state != com.kirtanya.reel.core.sync.JobState.WAITING_DISK }?.let { Text(it, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary) }
    }
}
