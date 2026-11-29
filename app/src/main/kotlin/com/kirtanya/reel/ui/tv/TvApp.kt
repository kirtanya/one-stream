package com.kirtanya.reel.ui.tv

import com.kirtanya.reel.ui.common.focusRingHost
import com.kirtanya.reel.ui.common.rowStart
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.ui.DownloadsScreen
import com.kirtanya.reel.ui.common.AddLinkSheet
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.CollectionScreen
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.ui.nav.Navigator
import com.kirtanya.reel.ui.nav.Tab
import com.kirtanya.reel.ui.nav.rememberNavigator
import com.kirtanya.reel.ui.sources.SourcesScreen
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.height
import com.kirtanya.reel.ui.common.focusCard
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import com.kirtanya.reel.ui.theme.Tokens

/** The left rail's width: an icon button with room for the selected marker on its left and breathing space on its right. */
val TvRailWidth = 88.dp

/**
 * Left inset for tab pages that pad their own content by [Tokens.Space.tvSafeH] (Search, Downloads): their first
 * item then lands at the same x as Home's first card (the rail's width + [TvHomeSide]).
 */
internal val TvPageInset = TvRailWidth + TvHomeSide - Tokens.Space.tvSafeH

/** TV root: remote-first. A slim icon rail on the left; title, sources and collections full screen; Settings as a side panel. */
@Composable
fun TvApp(
    incomingMagnet: String?,
    onIncomingHandled: () -> Unit,
    openDest: Dest? = null,
    onOpenHandled: () -> Unit = {},
    openTab: Tab? = null,
    onTabHandled: () -> Unit = {},
    openSearch: String? = null,
    onSearchHandled: () -> Unit = {},
    nav: Navigator = rememberNavigator(),
) {
    // Each screen keeps its state (search text, season, scroll) while you're on a page above it.
    val saveable = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    LaunchedEffect(openDest) {
        openDest?.let { nav.openOrReturn(it); onOpenHandled() }
    }
    LaunchedEffect(openTab) {
        openTab?.let { nav.select(it); onTabHandled() }
    }
    // Settings is a full page (a rail tab like Downloads): a side panel kept losing the remote's focus.
    val settingsFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    LaunchedEffect(openSearch) {
        openSearch?.let { nav.openSearch(it); onSearchHandled() }
    }
    // Settings → Home screen → Open on: once per launch, unless something asked for a screen.
    var started by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (started) return@LaunchedEffect
        started = true
        if (openDest == null && openTab == null && openSearch == null && nav.stack.isEmpty() && nav.tab == Tab.Home) {
            when (com.kirtanya.reel.ui.home.HomeLayout.tvStart) {
                com.kirtanya.reel.ui.home.TvStart.Search -> nav.select(Tab.Search)
                com.kirtanya.reel.ui.home.TvStart.Downloads -> nav.select(Tab.Downloads)
                com.kirtanya.reel.ui.home.TvStart.Home -> Unit
            }
        }
    }
    val idle = remember { IdleWatch() }
    // False until the first frame is composed: the screen the app opens on appears at once, later screens fade in.
    val appeared = remember { booleanArrayOf(false) }
    val activity = LocalContext.current as? Activity
    // Settings sub-pages own Back first (their own handler). Otherwise Back on Home goes to Search, and on Search Back asks "Exit One Stream?" (Exit has focus). Back on that dialog closes it; the next Back
    // asks again. Pages and the other tabs go back as before.
    var exitAsk by remember { mutableStateOf(false) }
    LaunchedEffect(nav.tab, nav.top) { exitAsk = false }
    var focusContent by remember { mutableStateOf(0) }
    LaunchedEffect(focusContent) {
        if (focusContent == 0) return@LaunchedEffect
        repeat(10) {
            withFrameNanos { }
            if (runCatching { contentFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    // A tab opened from the page (Home's "Downloads", Open on: Downloads) and not from the rail: the remote goes into the
    // new page instead of staying nowhere (the card it was on is gone, so the next press would land wherever Android
    // puts it).
    var railFocused by remember { mutableStateOf(false) }
    // One lambda for the whole session (a new one each recomposition would recompose every screen under the local).
    val railHolds: () -> Boolean = remember { { railFocused } }
    var lastTab by remember { mutableStateOf(nav.tab) }
    LaunchedEffect(nav.tab) {
        if (nav.tab != lastTab && nav.top == null && !railFocused) focusContent++
        lastTab = nav.tab
    }
    BackHandler {
        when {
            nav.top != null -> nav.back()
            nav.tab == Tab.Home -> { nav.select(Tab.Search); focusContent++ }
            nav.tab != Tab.Search -> { nav.back(); focusContent++ }
            else -> exitAsk = true
        }
    }
    val openTitle: (com.kirtanya.reel.core.tmdb.TitleSummary) -> Unit = { nav.open(Dest.Title(it.ref)) }

    // Remote only: no 48 dp touch padding around controls (it would only push layouts apart).
    // An outer host wins (screen renders put one in to show the Undo state).
    val undo = com.kirtanya.reel.ui.common.LocalUndo.current ?: com.kirtanya.reel.ui.common.rememberUndoHost()
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.material3.LocalMinimumInteractiveComponentSize provides androidx.compose.ui.unit.Dp.Unspecified,
        com.kirtanya.reel.ui.common.LocalIsTv provides true,
        com.kirtanya.reel.ui.common.LocalUndo provides undo,
        com.kirtanya.reel.ui.common.LocalRailHolds provides railHolds,
    ) {
    val back: () -> Unit = { nav.back() }
    val open: (Dest) -> Unit = { nav.open(it) }
    // "When I add to My list → Ask which source": the Sources page in download mode.
    val myListAsks = com.kirtanya.reel.ReelApp.get(LocalContext.current).myListDownloader.asks
    LaunchedEffect(Unit) { myListAsks.collect { nav.open(it) } }
    val bulkAsks = com.kirtanya.reel.ReelApp.get(LocalContext.current).bulkDownloader.asks
    LaunchedEffect(Unit) { bulkAsks.collect { nav.open(it) } }
    Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas).idleWatch(idle).focusRingHost()) {
        // Screen to screen: the old one goes at once, the new one fades in over [TvMotion.pageEnterMs]. A plain `when`
        // keyed on the screen (not AnimatedContent): no second screen composed during the fade, no transition scope; each
        // screen still saves its state (SaveableStateProvider) when it leaves, and gets it back on Back.
        val screen = nav.top ?: nav.tab
        androidx.compose.runtime.key(screen) {
        PageEnter(animate = appeared[0]) {
            when (screen) {
                is Dest.Title -> saveable.SaveableStateProvider("title:${screen.ref}") {
                    TvTitle(screen.ref, screen.season, onPlay = { s, e -> nav.open(Dest.Sources(screen.ref, s, e)) }, onOpen = openTitle, onOpenDest = open)
                }
                is Dest.Sources -> SourcesScreen(screen.ref, screen.season, screen.episode, isTv = true, onBack = back, download = screen.download, replacing = screen.replacing, resumeAtMs = screen.resumeAtMs, addedToList = screen.addedToList, onPlayed = { nav.leaveForTitle(screen) })
                is Dest.Collection -> saveable.SaveableStateProvider(com.kirtanya.reel.ui.phone.collectionKey(screen)) { CollectionScreen(screen, isTv = true, onBack = back, onOpen = openTitle) }
                is Dest.Category -> saveable.SaveableStateProvider("category:${screen.category.key}") { TvCategoryPage(screen, onOpen = openTitle) }
                is Dest.Chart -> saveable.SaveableStateProvider(screen.chart.key) { TvChartPage(screen, onOpen = openTitle) }
                is Dest.DownloadEpisodes -> com.kirtanya.reel.ui.title.DownloadEpisodesScreen(screen, isTv = true, onBack = back, onOpenDest = open)
                is Dest.Person -> saveable.SaveableStateProvider("person:${screen.id}") { com.kirtanya.reel.ui.common.PersonScreen(screen, isTv = true, onBack = back, onOpen = openTitle) }
                is Dest.ImdbTitle -> com.kirtanya.reel.ui.title.ImdbTitleLookup(screen, isTv = true, onBack = back, onResolved = { nav.replace(screen, Dest.Title(it)) })
                is Dest.Cast -> com.kirtanya.reel.ui.sources.CastScreen(
                    screen.request, isTv = true, onBack = back,
                    onStarted = { nav.replace(screen, Dest.Title(screen.request.ref)) },
                    onOpenSources = { nav.replace(screen, Dest.Sources(screen.request.ref, screen.request.season, screen.request.episode)) },
                )
                is Tab -> saveable.SaveableStateProvider(if (screen == Tab.Search) nav.searchStateKey else screen.name) {
                    // ► from the rail comes back to the card you left (focusRestorer).
                    Box(Modifier.fillMaxSize().focusRequester(contentFocus).focusRestorer()) {
                        when (screen) {
                            Tab.Home -> TvHome(onOpen = openTitle, onOpenDest = open, onShowDownloads = { nav.select(Tab.Downloads) })
                            Tab.Search -> Box(Modifier.padding(start = TvPageInset)) { TvSearch(onOpen = openTitle, onOpenDest = open, initialQuery = nav.searchQuery) }
                            Tab.Movies -> TvTypeHome(MediaType.MOVIE, onOpen = openTitle, onOpenDest = open, onShowDownloads = { nav.select(Tab.Downloads) })
                            Tab.Shows -> TvTypeHome(MediaType.TV, onOpen = openTitle, onOpenDest = open, onShowDownloads = { nav.select(Tab.Downloads) })
                            Tab.Categories -> Box(Modifier.padding(start = TvPageInset)) { TvCategories(onOpenDest = open) }
                            Tab.Downloads -> Box(Modifier.padding(start = TvPageInset, top = Tokens.Space.tvSafeV)) { DownloadsScreen(isTv = true, onAdd = {}, onOpenDest = open, onFindSomething = { nav.select(Tab.Search) }) }
                            Tab.Settings -> Box(Modifier.padding(start = TvPageInset)) { com.kirtanya.reel.ui.settings.SettingsScreen(isTv = true) }
                        }
                    }
                }
            }
        }
        }
        SideEffect { appeared[0] = true }
        // The rail stays put while tabs change under it.
        if (nav.top == null) {
            TvRail(
                selected = nav.tab,
                onSelect = { tab -> nav.select(tab) },
                settingsFocus = settingsFocus, contentFocus = contentFocus,
                modifier = Modifier.align(Alignment.CenterStart).onFocusChanged { railFocused = it.hasFocus },
            )
        }
        com.kirtanya.reel.ui.common.UndoSnackbarHost(
            undo, isTv = true,
            Modifier.align(Alignment.BottomStart).padding(horizontal = Tokens.Space.tvSafeH, vertical = Tokens.Space.tvSafeV),
        )
        // Browse screens only (the player is its own activity; Sources may be mid-search).
        TvScreensaver(idle, enabled = nav.top == null || nav.top is Dest.Title || nav.top is Dest.Collection)
    }
    }

    if (exitAsk) TvExitDialog(onExit = { exitAsk = false; activity?.finish() }, onDismiss = { exitAsk = false })

    // A magnet sent to the TV (e.g. opened from another app): Stream / Download sheet.
    if (incomingMagnet != null) AddLinkSheet(initialLink = incomingMagnet, onDismiss = onIncomingHandled, onDownloadStarted = { nav.select(Tab.Downloads) })
}

/** "Exit One Stream?" with Exit focused, so OK leaves. Back (the dialog's dismiss) closes it and stays. */
@Composable
internal fun TvExitDialog(onExit: () -> Unit, onDismiss: () -> Unit) {
    val exitFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The dialog's window takes a frame or two to be ready for focus.
        repeat(10) {
            withFrameNanos { }
            if (runCatching { exitFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    com.kirtanya.reel.ui.common.ConfirmDialog(
        "Exit One Stream?", null, onDismiss,
        confirm = { ReelButton("Exit", onExit, Modifier.focusRequester(exitFocus), kind = ButtonKind.Primary) },
        dismiss = { ReelButton("Cancel", onDismiss, kind = ButtonKind.Ghost) },
    )
}

/**
 * The TV's left rail: four icons (Home, Search, Downloads, Settings), each named underneath. Selected = white
 * icon + a small marker on its left, the rest grey; focus = a ring and a white icon. It's one focus group: ◄ from a
 * screen's first item enters on the selected icon, ► leaves to the screen ([contentFocus], which remembers where you
 * were), ▲ / ▼ past the ends stay put. Nothing animates (the ring fade is the shared focus fade).
 *
 * Each icon has its name in small text under it, always shown: the rail never expands or moves on focus.
 */
@Composable
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
internal fun TvRail(
    selected: Tab,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
    settingsFocus: FocusRequester = remember { FocusRequester() },
    contentFocus: FocusRequester? = null,
) {
    val items = remember {
        listOf(
            // Only the four places people go; Movies, Shows and Categories are rows on Home.
            Tab.Home to Icons.Rounded.Home, Tab.Search to Icons.Rounded.Search, Tab.Downloads to Icons.Rounded.Download, Tab.Settings to Icons.Rounded.Settings,
        )
    }
    val requesters = remember { items.associate { (tab, _) -> tab to (if (tab == Tab.Settings) settingsFocus else FocusRequester()) } }
    Column(
        modifier
            .width(TvRailWidth)
            .focusProperties {
                enter = { requesters[selected] ?: requesters.getValue(Tab.Home) }
                // Only the four arrows are held in or sent on; a programmatic focus change (Exit) must pass, or a page that
                // lost focus could never hand it back.
                exit = { dir ->
                    when (dir) {
                        FocusDirection.Right -> contentFocus ?: FocusRequester.Cancel
                        FocusDirection.Left, FocusDirection.Up, FocusDirection.Down -> FocusRequester.Cancel
                        else -> FocusRequester.Default
                    }
                }
            }
            .focusGroup()
            .padding(start = 12.dp),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        // Landing on an icon switches to its page (after a short rest, so ▲ / ▼ across the rail doesn't build every page
        // on the way on the 32-bit TV); focus stays on the rail. OK on the page already shown goes into it.
        var landed by remember { mutableStateOf<Tab?>(null) }
        androidx.compose.runtime.LaunchedEffect(landed) {
            val tab = landed ?: return@LaunchedEffect
            kotlinx.coroutines.delay(RAIL_SETTLE_MS)
            if (tab != selected) onSelect(tab)
        }
        items.forEach { (tab, icon) ->
            RailItem(
                icon, tab.label, selected = tab == selected, Modifier.focusRequester(requesters.getValue(tab)),
                onFocus = { landed = tab },
            ) {
                if (tab == selected) contentFocus?.let { c -> runCatching { c.requestFocus() } } else { landed = null; onSelect(tab) }
            }
        }
    }
}

/** How long focus rests on a rail icon before its page opens (the same settle as Settings' list). */
private const val RAIL_SETTLE_MS = 220L

/** One rail entry: the selected marker on the left, the icon (it takes focus and the ring) and its name under it. */
@Composable
private fun RailItem(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, modifier: Modifier, onFocus: () -> Unit, onClick: () -> Unit) {
    // Read here only: four small composables redraw on a focus move, nothing else.
    var focused by remember { mutableStateOf(false) }
    val tint = if (selected || focused) Tokens.Colors.text else Tokens.Colors.textSecondary
    Row(verticalAlignment = Alignment.Top) {
        // The selected marker: 3 × 16 dp, beside the icon, drawn only for the selected tab.
        Box(
            Modifier.padding(top = (Tokens.Size.iconButton - 16.dp) / 2).width(3.dp).height(16.dp)
                .then(if (selected) Modifier.clip(CircleShape).background(Tokens.Colors.text) else Modifier),
        )
        // 64 dp column: wide enough for "Download" in rail-label type, inside the 88 dp rail.
        Column(Modifier.padding(start = 5.dp).width(64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier
                    .size(Tokens.Size.iconButton)
                    .onFocusChanged { focused = it.isFocused }
                    .focusCard(shape = CircleShape, onFocus = onFocus, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                // The label below names it; the icon itself stays silent so a reader doesn't say it twice.
                Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Text(label, modifier = Modifier.padding(top = 2.dp), style = Tokens.Type.railLabel, color = tint, maxLines = 1)
        }
    }
}

/**
 * A text tab (a title's seasons, Search's All / Films / Shows, "See all"): text only, an optional icon; selected =
 * white with a short underline, the rest grey; focus = the ring, and focus selects it (◄ / ► alone switches what is shown).
 */
@Composable
internal fun TvTab(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, selected: Boolean, modifier: Modifier = Modifier, onFocus: (() -> Unit)? = null, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Tokens.Radius.pill)
    val fg = if (selected) Tokens.Colors.text else Tokens.Colors.textSecondary
    // Every tab selects as focus reaches it (the user, 2026-11-29: no focus-then-OK anywhere); [onFocus] replaces that
    // for a tab that needs to know how it was selected. Read through state: the focus callback outlives a recomposition.
    val select = androidx.compose.runtime.rememberUpdatedState(if (selected) null else onClick)
    Box(
        modifier.focusCard(shape = shape, onFocus = onFocus ?: { select.value?.invoke(); Unit }, onClick = onClick).height(36.dp).padding(horizontal = Tokens.Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
            if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp))
            Text(label, style = if (selected) TabSelected else TabIdle, color = fg, maxLines = 1)
        }
        // The underline sits inside the pill, above the ring, so focus + selected both read.
        if (selected) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp).width(24.dp).height(3.dp).clip(shape).background(Tokens.Colors.text))
    }
}

// Built once: a `.copy()` per tab per recomposition is garbage on a 32-bit box.
private val TabSelected = Tokens.Type.heading
private val TabIdle = Tokens.Type.heading.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)

/**
 * The screen's fade-in: opacity only, on the content's own layer (no overlay, no zoom). `ModulateAlpha` scales each draw op's
 * alpha instead of rendering the screen into an offscreen buffer first, which is what a plain `alpha` would cost on the TV's GPU.
 */
@Composable
private fun PageEnter(animate: Boolean, content: @Composable () -> Unit) {
    val alpha = remember { Animatable(if (animate) 0f else 1f) }
    if (animate) LaunchedEffect(Unit) { alpha.animateTo(1f, tween(TvMotion.pageEnterMs, easing = TvMotion.easing)) }
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) { content() }
}
