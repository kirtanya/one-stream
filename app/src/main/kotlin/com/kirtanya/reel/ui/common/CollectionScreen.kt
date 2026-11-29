package com.kirtanya.reel.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleSummary
import com.kirtanya.reel.core.tmdb.TmdbImages
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.core.browse.Era
import com.kirtanya.reel.core.browse.MinRating
import com.kirtanya.reel.core.browse.TitleFilter
import com.kirtanya.reel.core.browse.TitleSort
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import com.kirtanya.reel.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A grid of titles: "See all" for a Home row, everything on one streaming service, or a genre
 * (most popular first; more load as you scroll).
 */
@Composable
fun CollectionScreen(dest: Dest.Collection, isTv: Boolean, onBack: () -> Unit, onOpen: (TitleSummary) -> Unit) {
    val catalog = rememberCatalog()
    if (dest.genre != null) {
        val filterState = rememberTitleFilter()
        val paging = rememberGenrePaging(dest, catalog, filterState.value)
        val subtitle = (if (dest.genreType == MediaType.TV) "Shows" else "Films") + " · " + when (filterState.value.sort) {
            TitleSort.Popular -> "most popular first"
            TitleSort.TopRated -> "top rated first"
            TitleSort.Newest -> "newest first"
            TitleSort.Az -> "A to Z"
        }
        TitleGrid(
            isTv = isTv, onBack = onBack, onOpen = onOpen, items = paging.items,
            backdrop = paging.items.firstOrNull { it.backdropPath != null }?.backdropPath,
            header = { GridHeading(dest.title, subtitle, isTv) },
            onNearEnd = paging::loadMore,
            filterState = filterState,
            footer = {
                when {
                    paging.failed != null && paging.items.isEmpty() -> ErrorBox(paging.failed!!, paging::retry, Modifier.height(240.dp))
                    paging.failed != null -> ReelButton("Couldn't load more · Try again", paging::retry, kind = ButtonKind.Ghost, icon = Icons.Rounded.Refresh)
                    paging.loading || !paging.started -> LoadingBox(Modifier.height(if (paging.items.isEmpty()) 240.dp else 96.dp))
                    paging.items.isEmpty() -> EmptyState(Icons.Rounded.Movie, "Nothing here yet", "TMDB has no popular titles in this genre right now.")
                }
            },
        )
        return
    }
    val (load, retry) = rememberLoad(dest) { dest.items ?: dest.provider?.let { catalog.onService(it.id) }.orEmpty() }
    val items = (load as? Load.Ready)?.value.orEmpty()
    TitleGrid(
        isTv = isTv, onBack = onBack, onOpen = onOpen, items = items,
        backdrop = items.firstOrNull { it.backdropPath != null }?.backdropPath,
        header = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                dest.provider?.let { RingAvatar(TmdbImages.logo(it.logoPath, "w154"), null, if (isTv) 56.dp else 48.dp) }
                GridHeading(
                    dest.title,
                    when {
                        load !is Load.Ready -> null
                        dest.provider != null -> "Streaming in India · ${com.kirtanya.reel.ui.plural(items.size, "title")}"
                        else -> com.kirtanya.reel.ui.plural(items.size, "title")
                    },
                    isTv,
                    Modifier.weight(1f, fill = false),
                )
            }
        },
        footer = {
            when (load) {
                Load.Loading -> LoadingBox(Modifier.height(240.dp))
                is Load.Failed -> ErrorBox(load.message, { retry() }, Modifier.height(240.dp))
                is Load.Ready -> if (items.isEmpty()) EmptyState(Icons.Rounded.Movie, "Nothing here yet", "Titles you add will show up here.")
            }
        },
    )
}

/** A cast member: photo, name, what they're known for, their story, and a grid of their films and shows. */
@Composable
fun PersonScreen(dest: Dest.Person, isTv: Boolean, onBack: () -> Unit, onOpen: (TitleSummary) -> Unit) {
    val catalog = rememberCatalog()
    val (load, retry) = rememberLoad(dest.id) { catalog.person(dest.id) }
    val person = (load as? Load.Ready)?.value
    val credits = person?.credits.orEmpty()
    var bioOpen by rememberSaveable { mutableStateOf(false) }
    TitleGrid(
        isTv = isTv, onBack = onBack, onOpen = onOpen, items = credits,
        backdrop = credits.firstOrNull { it.backdropPath != null }?.backdropPath,
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l)) {
                    RingAvatar(TmdbImages.profile(person?.profilePath, "w342"), null, if (isTv) 96.dp else 88.dp, placeholder = dest.name.take(1))
                    GridHeading(dest.name, person?.knownFor?.let(::knownForLabel), isTv, Modifier.weight(1f, fill = false))
                }
                person?.biography?.takeIf { it.isNotBlank() }?.let { bio ->
                    Text(
                        bio,
                        style = Tokens.Type.body,
                        color = Tokens.Colors.textSecondary,
                        maxLines = if (bioOpen) Int.MAX_VALUE else if (isTv) 3 else 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 720.dp).focusCard(shape = RoundedCornerShape(Tokens.Radius.s), onClick = { bioOpen = !bioOpen }),
                    )
                }
                if (credits.isNotEmpty()) SectionHeader("Films and shows")
            }
        },
        footer = {
            when (load) {
                Load.Loading -> LoadingBox(Modifier.height(240.dp))
                is Load.Failed -> ErrorBox(load.message, { retry() }, Modifier.height(240.dp))
                is Load.Ready -> if (credits.isEmpty()) EmptyState(Icons.Rounded.Movie, "No films or shows listed", "TMDB doesn't list any credits for ${dest.name} yet.")
            }
        },
    )
}

/** TMDB's department → what to call the person. */
private fun knownForLabel(department: String): String = when (department) {
    "Acting" -> "Actor"
    "Directing" -> "Director"
    "Writing" -> "Writer"
    "Production" -> "Producer"
    else -> "Known for $department"
}

@Composable
private fun GridHeading(title: String, subtitle: String?, isTv: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
        Text(title, style = if (isTv) Tokens.Type.hero else Tokens.Type.display, color = Tokens.Colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle != null) Text(subtitle, style = Tokens.Type.body, color = Tokens.Colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The page every grid shares: a backdrop behind the top (scrolling content slides over it), a heading, posters (3 across on the phone, 7 on TV) and a footer
 * for loading / errors / "nothing here".
 */
@Composable
private fun TitleGrid(
    isTv: Boolean,
    onBack: () -> Unit,
    onOpen: (TitleSummary) -> Unit,
    items: List<TitleSummary>,
    backdrop: String?,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    onNearEnd: (() -> Unit)? = null,
    filterState: androidx.compose.runtime.MutableState<TitleFilter> = rememberTitleFilter(),
) {
    val filter = filterState.value
    fun set(f: TitleFilter) { filterState.value = f }
    val allItems = items
    val hidden = com.kirtanya.reel.ui.home.rememberHiddenKeys()
    // Not remembered: genre pages grow one list in place, so a cached result would go stale (cheap: ≤ 200 titles).
    @Suppress("NAME_SHADOWING") val items = filter.apply(allItems.filterNot { it.ref.toString() in hidden })
    val side = if (isTv) Tokens.Space.tvSafeH else Tokens.Space.phoneGutter
    val firstFocus = remember { FocusRequester() }
    val first = items.firstOrNull()
    if (isTv && first != null) RequestFocusOnce(firstFocus, key = first.ref)
    val grid = rememberLazyGridState()
    val topScope = androidx.compose.runtime.rememberCoroutineScope()
    if (onNearEnd != null) {
        val nearEnd by remember { derivedStateOf { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= grid.layoutInfo.totalItemsCount - 8 } }
        LaunchedEffect(nearEnd, items.size) { if (nearEnd) onNearEnd() }
    }
    val bottom: Dp = if (isTv) Tokens.Space.tvSafeV else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + Tokens.Space.xxl

    // TV: the focused title's name lives in a strip under the grid (posters carry no text), read only by that strip.
    val focused = remember { mutableStateOf<TitleSummary?>(null) }
    val gridBottom = if (isTv) bottom + com.kirtanya.reel.ui.tv.FocusedTitleLineHeight + Tokens.Space.s else bottom

    Box(Modifier.fillMaxSize().background(Tokens.Colors.canvas)) {
        Box(Modifier.fillMaxWidth().height(if (isTv) 360.dp else 280.dp)) {
            HeroImage(listOfNotNull(TmdbImages.backdrop(backdrop, "w1280")), Modifier.fillMaxSize())
            // The heading sits on the picture: a dim wash, then the usual fades. TV: a flat wash (a gradient brush over this
            // much of the screen costs the TV's GPU every frame; the baked scrims below do the fading).
            Box(Modifier.matchParentSize().then(if (isTv) Modifier.background(Tokens.Colors.canvas.copy(alpha = 0.6f)) else Modifier.background(Tokens.Gradients.backdropDim)))
            HeroScrims(top = !isTv, start = isTv)
        }
        val gridContent: @Composable () -> Unit = {
        LazyVerticalGrid(
            columns = if (isTv) GridCells.Fixed(7) else GridCells.Fixed(3),
            state = grid,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = side, end = side, top = if (isTv) Tokens.Space.tvSafeV else 0.dp, bottom = gridBottom),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "header", contentType = "header") {
                Column(
                    // TV: room under the heading for the first poster's focus ring.
                    Modifier.then(if (isTv) Modifier.padding(top = Tokens.Space.xxxl, bottom = Tokens.Space.m) else Modifier.statusBarsPadding().padding(top = 96.dp)),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                ) {
                    header()
                    // Only worth it with enough titles to narrow down.
                    if (allItems.size >= 8) {
                        FilterChips(
                            filter,
                            onSort = { set(filter.copy(sort = it)) }, onRating = { set(filter.copy(rating = it)) }, onEra = { set(filter.copy(era = it)) },
                            onClear = { set(TitleFilter()) },
                            shown = items.size, of = allItems.size,
                        )
                    }
                }
            }
            posterCells(
                items, firstFocus, onOpen, showText = !isTv, onFocusItem = if (isTv) { t -> focused.value = t } else null,
                onTopRow = { if (grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > 0) topScope.launch { grid.animateScrollToItem(0) } }, columns = 7,
            )
            item(span = { GridItemSpan(maxLineSpan) }, key = "footer", contentType = "footer") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (items.isEmpty() && allItems.isNotEmpty()) {
                        EmptyState(Icons.Rounded.Movie, "Nothing matches", "None of the ${allItems.size} titles loaded fit these choices.") {
                            ReelButton("Clear", { set(TitleFilter()) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Close)
                        }
                    }
                    footer()
                }
            }
        }
        }
        if (isTv) com.kirtanya.reel.ui.tv.TvColumnGlide(reveal = Tokens.Space.s, content = gridContent) else gridContent()
        if (isTv) {
            // A solid strip (no gradient, no layer): posters scroll under it, the name stays put.
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Tokens.Colors.canvas)
                    .padding(start = side, end = side, top = Tokens.Space.s, bottom = Tokens.Space.tvSafeV),
            ) { com.kirtanya.reel.ui.tv.FocusedTitleLine(focused) }
        }
        if (!isTv) {
            TopFade()
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.statusBarsPadding().padding(Tokens.Space.s))
        }
    }
}

/**
 * Sort, minimum rating and decade, as chips that step to the next choice when pressed (one press on
 * the remote, no menus). Chips scroll sideways rather than squeezing.
 */
@Composable
private fun FilterChips(
    filter: TitleFilter,
    onSort: (TitleSort) -> Unit,
    onRating: (MinRating) -> Unit,
    onEra: (Era) -> Unit,
    onClear: () -> Unit,
    shown: Int,
    of: Int,
) {
    fun <T : Enum<T>> next(v: T, all: List<T>) = all[(all.indexOf(v) + 1) % all.size]
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            item { ReelButton(filter.sort.label, { onSort(next(filter.sort, TitleSort.entries)) }, kind = if (filter.sort != TitleSort.Popular) ButtonKind.Selected else ButtonKind.Ghost, icon = Icons.AutoMirrored.Rounded.Sort) }
            item { ReelButton(filter.rating.label, { onRating(next(filter.rating, MinRating.entries)) }, kind = if (filter.rating != MinRating.Any) ButtonKind.Selected else ButtonKind.Ghost) }
            item { ReelButton(filter.era.label, { onEra(next(filter.era, Era.entries)) }, kind = if (filter.era != Era.Any) ButtonKind.Selected else ButtonKind.Ghost) }
            if (!filter.isDefault) item { ReelButton("Clear", onClear, kind = ButtonKind.Ghost, icon = Icons.Rounded.Close) }
        }
        if (!filter.isDefault) Text("Showing $shown of $of loaded", style = Tokens.Type.caption, color = Tokens.Colors.textTertiary)
    }
}

private fun LazyGridScope.posterCells(
    items: List<TitleSummary>,
    firstFocus: FocusRequester,
    onOpen: (TitleSummary) -> Unit,
    showText: Boolean,
    onFocusItem: ((TitleSummary) -> Unit)?,
    /** TV: the top row took focus (scroll right up so the heading and chips show). */
    onTopRow: (() -> Unit)? = null,
    columns: Int = 0,
) {
    itemsIndexed(items, key = { _, it -> it.ref.toString() }, contentType = { _, _ -> "poster" }) { i, item ->
        PosterCard(
            item, width = null, onClick = { onOpen(item) }, modifier = if (i == 0) Modifier.focusRequester(firstFocus) else Modifier,
            showText = showText, onFocus = onFocusItem?.let { f -> { f(item); if (i < columns) onTopRow?.invoke() } },
        )
    }
}

/** Sort / rating / decade chips, kept while you open a title and come back. */
@Composable
private fun rememberTitleFilter(): androidx.compose.runtime.MutableState<TitleFilter> = rememberSaveable(
    saver = androidx.compose.runtime.saveable.Saver(
        save = { listOf(it.value.sort.name, it.value.rating.name, it.value.era.name) },
        restore = { mutableStateOf(TitleFilter(TitleSort.valueOf(it[0]), MinRating.valueOf(it[1]), Era.valueOf(it[2]))) },
    ),
) { mutableStateOf(TitleFilter()) }

/** Pages of a genre (20 a page, up to 10 pages), fetched as the grid nears its end. */
private class GenrePaging(private val load: suspend (page: Int) -> List<TitleSummary>) {
    val items = mutableStateListOf<TitleSummary>()
    var loading by mutableStateOf(false)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    /** False until the first page has been asked for (so the grid shows a spinner, not "nothing here"). */
    var started by mutableStateOf(false)
        private set
    private var page by mutableIntStateOf(0)
    private var end = false
    var request by mutableIntStateOf(0)
        private set

    fun loadMore() {
        if (!loading && !end && failed == null && page < MAX_PAGES) request++
    }

    fun retry() {
        failed = null
        request++
    }

    suspend fun next() {
        if (loading || end) return
        loading = true
        started = true
        try {
            val more = load(page + 1)
            page++
            val have = items.map { it.ref }.toSet()
            items.addAll(more.filter { it.ref !in have })
            if (more.isEmpty() || page >= MAX_PAGES) end = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = e.message ?: "Couldn't load this genre"
        } finally {
            loading = false
        }
    }

    companion object {
        const val MAX_PAGES = 10
    }
}

@Composable
private fun rememberGenrePaging(dest: Dest.Collection, catalog: Catalog, filter: TitleFilter): GenrePaging {
    // A new choice of chips starts the pages again, asked of TMDB with those filters.
    val paging = remember(dest, filter) {
        val type = dest.genreType ?: MediaType.MOVIE
        GenrePaging { page -> if (filter.isDefault) catalog.byGenre(type, dest.genre!!.id, page) else catalog.discover(filter.toDiscover(type, dest.genre!!.id), page) }
    }
    LaunchedEffect(paging, paging.request) { paging.next() }
    return paging
}
