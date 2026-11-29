package com.kirtanya.reel.ui.title

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.ReelApp
import com.kirtanya.reel.core.library.BulkDownload
import com.kirtanya.reel.core.library.BulkQuality
import com.kirtanya.reel.core.library.BulkSourceMode
import com.kirtanya.reel.core.library.EpisodeOffer
import com.kirtanya.reel.core.library.OfferedEpisode
import com.kirtanya.reel.core.library.Watched
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.tmdb.Episode
import com.kirtanya.reel.core.tmdb.TitleDetails
import com.kirtanya.reel.data.AutoRun
import com.kirtanya.reel.data.BulkStep
import com.kirtanya.reel.data.knownDownloads
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.ErrorBox
import com.kirtanya.reel.ui.common.GlassIconButton
import com.kirtanya.reel.ui.common.Load
import com.kirtanya.reel.ui.common.LoadingBox
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.ui.common.RequestFocusOnce
import com.kirtanya.reel.ui.common.rowStart
import com.kirtanya.reel.ui.common.focusCard
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.ui.theme.Tokens
import com.kirtanya.reel.ui.tv.TvTab
import kotlinx.coroutines.delay

/**
 * "Download episodes": tick any episodes of any season, then download them all at once, with the source picked
 * automatically (in the quality you choose) or by you, one Sources page per episode. Opened from a show's page and from
 * a show's group on Downloads ("Download more"), where it starts on the season after what you have.
 */
@Composable
fun DownloadEpisodesScreen(dest: Dest.DownloadEpisodes, isTv: Boolean, onBack: () -> Unit, onOpenDest: (Dest) -> Unit) {
    val (load, retry) = rememberTitle(dest.ref)
    when (load) {
        Load.Loading -> LoadingBox()
        // TV: the prototype's failed state (an icon, what happened, what to do); focus starts on Try again.
        is Load.Failed -> if (isTv) {
            val again = remember { FocusRequester() }
            Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas), contentAlignment = Alignment.Center) {
                com.kirtanya.reel.ui.common.EmptyState(Icons.Rounded.Refresh, "Couldn't load this title", "Check your connection and try again.", Modifier.fillMaxWidth(0.6f)) {
                    ReelButton("Try again", { retry() }, Modifier.focusRequester(again), kind = ButtonKind.Secondary, icon = Icons.Rounded.Refresh)
                }
            }
            RequestFocusOnce(again)
        } else ErrorBox(load.message, { retry() })
        is Load.Ready -> Picker(load.value, dest.season, isTv, onBack, onOpenDest)
    }
}

@Composable
private fun Picker(d: TitleDetails, startSeason: Int?, isTv: Boolean, onBack: () -> Unit, onOpenDest: (Dest) -> Unit) {
    val app = ReelApp.get(LocalContext.current)
    val tvId = d.summary.ref.id
    val seasons = remember(d) { d.seasons.filter { it.number > 0 && it.episodeCount > 0 } }
    val aired = remember(d) { Watched.allEpisodes(d.seasons, d.lastAired).toHashSet() }

    // What this show already has: downloaded, or on its way (torrents and direct downloads; refreshed as they start).
    var downloaded by remember { mutableStateOf<Set<String>?>(null) }
    var downloading by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(tvId) {
        while (true) {
            val mine = app.knownDownloads().filter { it.origin.type == d.summary.ref.type.path && it.origin.tmdbId == tvId && it.origin.season != null && it.origin.episode != null }
            fun key(k: com.kirtanya.reel.core.library.KnownDownload) = BulkDownload.key(EpisodeNumber(k.origin.season!!, k.origin.episode!!))
            downloaded = mine.filter { it.finished }.map(::key).toSet()
            downloading = mine.filterNot { it.finished }.map(::key).toSet()
            delay(1000)
        }
    }
    val ready = downloaded != null
    fun offered(season: Int): List<OfferedEpisode> {
        val count = seasons.firstOrNull { it.number == season }?.episodeCount ?: 0
        return BulkDownload.offer((1..count).map { EpisodeNumber(season, it) }, { it in aired }, downloaded.orEmpty(), downloading)
    }

    var season by rememberSaveable { mutableStateOf<Int?>(null) }
    var selected by remember { mutableStateOf(emptySet<EpisodeNumber>()) }
    var mode by rememberSaveable { mutableStateOf(BulkSourceMode.AUTO) }
    var quality by rememberSaveable { mutableStateOf(BulkQuality.FHD) }
    // Opens on the season you came from; from Downloads (no season), on the one after what's downloaded. Its new episodes start ticked.
    LaunchedEffect(ready) {
        if (!ready || season != null) return@LaunchedEffect
        val have = (downloaded.orEmpty() + downloading).mapNotNull { k -> Regex("s(\\d+)e(\\d+)").matchEntire(k)?.destructured?.let { (s, e) -> EpisodeNumber(s.toInt(), e.toInt()) } }
        val first = startSeason?.takeIf { s -> seasons.any { it.number == s } }
            ?: BulkDownload.startSeason(seasons.map { it.number }, have) { s -> seasons.firstOrNull { it.number == s }?.episodeCount }
            ?: return@LaunchedEffect
        season = first
        selected = BulkDownload.defaultSelection(offered(first))
    }
    // An episode that started downloading (from another screen, or this picker's own run) can't stay ticked.
    LaunchedEffect(downloaded, downloading) {
        selected = selected.filterTo(HashSet()) { n -> BulkDownload.key(n) !in downloading && BulkDownload.key(n) !in downloaded.orEmpty() }
    }

    val current = season
    val rows = if (current != null && ready) offered(current) else emptyList()
    val (episodesLoad, retryEpisodes) = rememberSeason(tvId, current)
    val names = (episodesLoad as? Load.Ready)?.value.orEmpty().associateBy { it.number }
    val selectable = rows.filter { it.selectable }.map { it.number }
    val allTicked = selectable.isNotEmpty() && selected.containsAll(selectable)
    val bulk = app.bulkDownloader
    val run by bulk.auto.collectAsState()
    val myRun = run?.takeIf { it.ref == d.summary.ref }

    fun toggle(n: EpisodeNumber) { selected = if (n in selected) selected - n else selected + n }
    fun tickSeason() { selected = if (allTicked) selected - selectable.toSet() else selected + selectable }
    fun download() {
        val picked = selected.toList()
        if (picked.isEmpty()) return
        when (mode) {
            BulkSourceMode.AUTO -> bulk.auto(d, picked, quality)
            BulkSourceMode.EACH -> bulk.each(d.summary.ref, picked)
        }
        selected = emptySet()
    }

    val buttonFocus = remember { FocusRequester() }
    val tabFocus = remember { FocusRequester() }
    val seasonTabs = @Composable {
        if (seasons.size > 1) {
            val tabs = @Composable {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs), contentPadding = PaddingValues(horizontal = if (isTv) 0.dp else Tokens.Space.phoneGutter)) {
                    items(seasons, key = { it.number }) { s ->
                        val n = selected.count { it.season == s.number }
                        val label = if (n > 0) "${s.name} · $n" else s.name
                        val chosen = s.number == current
                        if (isTv) TvTab(label, null, selected = chosen, modifier = if (chosen) Modifier.focusRequester(tabFocus).rowStart() else Modifier) { season = s.number }
                        else ReelButton(label, { season = s.number }, kind = if (chosen) ButtonKind.Selected else ButtonKind.Ghost)
                    }
                }
            }
            // TV: coming into the tabs lands on the chosen season, not the nearest one.
            if (isTv) com.kirtanya.reel.ui.common.EnterRowAtStart(always = true) { tabs() } else tabs()
        }
    }
    val tickRow = @Composable { modifier: Modifier ->
        Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            Text(
                when {
                    rows.isEmpty() -> ""
                    selectable.isEmpty() -> "Nothing left to download in this season"
                    else -> "${selected.count { it.season == current }} of ${selectable.size} ticked"
                },
                Modifier.weight(1f), style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (selectable.isNotEmpty()) ReelButton(if (allTicked) "Untick all" else "Tick all", ::tickSeason, kind = ButtonKind.Ghost)
        }
    }
    val options = @Composable { focus: FocusRequester? ->
        Options(mode, { mode = it }, quality, { quality = it }, selected, myRun, ::download, focus,
            onChoose = { n -> onOpenDest(Dest.Sources(d.summary.ref, n.season, n.episode, download = true)) },
            onDismiss = bulk::dismissAuto)
    }

    if (isTv) {
        // Opens on Download when episodes start ticked; with nothing ticked that button is disabled and can't take focus,
        // so it opens on the chosen season tab instead. Placed once: unticking later doesn't move focus.
        var placed by remember { mutableStateOf(false) }
        val railHolds = com.kirtanya.reel.ui.common.LocalRailHolds.current
        LaunchedEffect(ready, current) {
            if (!ready || current == null || placed) return@LaunchedEffect
            repeat(10) {
                androidx.compose.runtime.withFrameNanos { }
                if (railHolds()) return@LaunchedEffect
                val target = if (selected.isNotEmpty()) buttonFocus else tabFocus
                if (runCatching { target.requestFocus(androidx.compose.ui.focus.FocusDirection.Enter) }.getOrDefault(false)) { placed = true; return@LaunchedEffect }
            }
        }
        Row(Modifier.fillMaxSize().background(Tokens.Colors.canvas).padding(horizontal = Tokens.Space.tvSafeH, vertical = Tokens.Space.tvSafeV)) {
            Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                Heading(d, isTv)
                seasonTabs()
                tickRow(Modifier.fillMaxWidth())
                EpisodeList(rows, names, selected, episodesLoad, { retryEpisodes() }, ::toggle, ready, Modifier.weight(1f).fillMaxWidth(), PaddingValues(bottom = Tokens.Space.l))
            }
            Spacer(Modifier.width(Tokens.Space.xl))
            Column(
                Modifier.width(TvOptionsWidth).clip(RoundedCornerShape(Tokens.Radius.l)).background(Tokens.Colors.surface1).padding(Tokens.Space.l),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            ) { options(buttonFocus) }
        }
    } else {
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = bottom + Tokens.Space.xxl)) {
                item(key = "head") {
                    Column(Modifier.statusBarsPadding().padding(top = 56.dp), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                        Heading(d, isTv, Modifier.padding(horizontal = Tokens.Space.phoneGutter))
                        Column(
                            Modifier.padding(horizontal = Tokens.Space.phoneGutter).fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.l)).background(Tokens.Colors.surface1).padding(Tokens.Space.l),
                            verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        ) { options(null) }
                        seasonTabs()
                        tickRow(Modifier.padding(horizontal = Tokens.Space.phoneGutter).fillMaxWidth())
                    }
                }
                episodeItems(rows, names, selected, episodesLoad, { retryEpisodes() }, ::toggle, ready, Modifier.padding(horizontal = Tokens.Space.phoneGutter))
            }
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.statusBarsPadding().padding(Tokens.Space.s))
        }
    }
}

private val TvOptionsWidth = 320.dp

@Composable
private fun Heading(d: TitleDetails, isTv: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
        Text("Download episodes", style = if (isTv) Tokens.Type.title else Tokens.Type.display, color = Tokens.Colors.text, maxLines = 1)
        Text(d.summary.title, style = Tokens.Type.body, color = Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The right column (TV) / top card (phone): how sources are picked, the quality, and the one Download button. */
@Composable
private fun Options(
    mode: BulkSourceMode,
    onMode: (BulkSourceMode) -> Unit,
    quality: BulkQuality,
    onQuality: (BulkQuality) -> Unit,
    selected: Set<EpisodeNumber>,
    run: AutoRun?,
    onDownload: () -> Unit,
    focus: FocusRequester?,
    onChoose: (EpisodeNumber) -> Unit,
    onDismiss: () -> Unit,
) {
    Text("Sources", style = Tokens.Type.heading, color = Tokens.Colors.text)
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
        BulkSourceMode.entries.forEach { m -> ChoiceRow(m.label, m.note, m == mode) { onMode(m) } }
    }
    if (mode == BulkSourceMode.AUTO) {
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            Text("Quality", style = Tokens.Type.label, color = Tokens.Colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                BulkQuality.entries.forEach { q -> ReelButton(q.label, { onQuality(q) }, kind = if (q == quality) ButtonKind.Selected else ButtonKind.Ghost) }
            }
            Text(quality.note, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 2)
        }
    }
    Spacer(Modifier.height(Tokens.Space.xs))
    val n = selected.size
    ReelButton(
        when (n) { 0 -> "Tick episodes to download"; 1 -> "Download 1 episode"; else -> "Download $n episodes" },
        onDownload,
        (if (focus != null) Modifier.focusRequester(focus) else Modifier).fillMaxWidth(),
        kind = ButtonKind.Primary, icon = Icons.Rounded.Download, enabled = n > 0,
    )
    if (n > 0) Text(BulkDownload.summary(selected), style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1)
    run?.let { RunCard(it, onChoose, onDismiss) }
}

/** The automatic run's progress: which episode is being searched, and the ones with no source (each with Choose). */
@Composable
private fun RunCard(run: AutoRun, onChoose: (EpisodeNumber) -> Unit, onDismiss: () -> Unit) {
    val started = run.items.count { it.step == BulkStep.STARTED }
    val missing = run.items.filter { it.step == BulkStep.NO_SOURCE }.map { it.number }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Tokens.Radius.m)).background(Tokens.Colors.surface2).padding(Tokens.Space.m), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(
            if (run.done) "Started ${com.kirtanya.reel.ui.plural(started, "download")}" else "Finding sources · ${run.finished + 1} of ${run.items.size}",
            style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 1,
        )
        run.searching?.let { Text("Looking for ${it.label}", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1) }
        com.kirtanya.reel.ui.common.GradientProgress(if (run.items.isEmpty()) 0f else run.finished / run.items.size.toFloat())
        missing.forEach { e ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                Text("No source for ${e.label}", Modifier.weight(1f), style = Tokens.Type.caption, color = Tokens.Colors.warn, maxLines = 1)
                ReelButton("Choose", { onChoose(e) }, kind = ButtonKind.Ghost)
            }
        }
        if (run.done) ReelButton("Done", onDismiss, kind = ButtonKind.Ghost)
    }
}

@Composable
private fun ChoiceRow(title: String, note: String, checked: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Tokens.Size.touchTarget).focusCard(shape = RoundedCornerShape(Tokens.Radius.m), onClick = onClick)
            .padding(horizontal = Tokens.Space.xs, vertical = Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Icon(
            if (checked) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (checked) Tokens.Colors.accent else Tokens.Colors.textSecondary, modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 1)
            Text(note, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 2)
        }
    }
}

@Composable
private fun EpisodeList(
    rows: List<OfferedEpisode>,
    names: Map<Int, Episode>,
    selected: Set<EpisodeNumber>,
    load: Load<List<Episode>>,
    retry: () -> Unit,
    onToggle: (EpisodeNumber) -> Unit,
    ready: Boolean,
    modifier: Modifier,
    padding: PaddingValues,
) {
    LazyColumn(modifier, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
        episodeItems(rows, names, selected, load, retry, onToggle, ready, Modifier)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.episodeItems(
    rows: List<OfferedEpisode>,
    names: Map<Int, Episode>,
    selected: Set<EpisodeNumber>,
    load: Load<List<Episode>>,
    retry: () -> Unit,
    onToggle: (EpisodeNumber) -> Unit,
    ready: Boolean,
    modifier: Modifier,
) {
    if (!ready) { item(key = "loading") { LoadingBox(modifier.height(160.dp)) }; return }
    // The numbers come from the show's season list, so the rows show even when the episode names can't load.
    if (load is Load.Failed) item(key = "names-failed") { ReelButton("Couldn't load episode names · Try again", retry, modifier, kind = ButtonKind.Ghost, icon = Icons.Rounded.Refresh) }
    items(rows, key = { BulkDownload.key(it.number) }) { r ->
        EpisodePickRow(r, names[r.number.episode], r.number in selected, modifier) { onToggle(r.number) }
    }
}

@Composable
private fun EpisodePickRow(row: OfferedEpisode, episode: Episode?, checked: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.m)
    val (icon, tint, note) = when (row.offer) {
        EpisodeOffer.NEW -> Triple(if (checked) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, if (checked) Tokens.Colors.accent else Tokens.Colors.textSecondary, episode?.runtimeMin?.let { "$it min" })
        EpisodeOffer.DOWNLOADED -> Triple(Icons.Rounded.DownloadDone, Tokens.Colors.good, "Downloaded")
        EpisodeOffer.DOWNLOADING -> Triple(Icons.Rounded.Downloading, Tokens.Colors.textSecondary, "Downloading")
        EpisodeOffer.NOT_AIRED -> Triple(Icons.Rounded.Schedule, Tokens.Colors.textTertiary, episode?.airDate?.let { "Out $it" } ?: "Not out yet")
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = Tokens.Size.touchTarget)
            .then(if (row.selectable) Modifier.focusCard(shape = shape, onClick = onToggle) else Modifier)
            .padding(horizontal = Tokens.Space.s, vertical = Tokens.Space.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
        Text(
            listOfNotNull("${row.number.episode}", episode?.name?.takeIf { it.isNotBlank() }).joinToString(" · "),
            Modifier.weight(1f), style = Tokens.Type.label,
            color = if (row.selectable) Tokens.Colors.text else Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        note?.let { Text(it, style = Tokens.Type.caption, color = if (row.offer == EpisodeOffer.DOWNLOADED) Tokens.Colors.good else Tokens.Colors.textSecondary, maxLines = 1) }
    }
}
