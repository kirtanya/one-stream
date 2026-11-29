package com.kirtanya.reel.ui.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import com.kirtanya.reel.core.playback.ContinueItem
import com.kirtanya.reel.core.tmdb.CalendarEntry
import com.kirtanya.reel.core.tmdb.MediaType
import com.kirtanya.reel.core.tmdb.TitleRef
import com.kirtanya.reel.core.tmdb.TitleSummary
import com.kirtanya.reel.core.tmdb.TmdbImages
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.ContinueOptions
import com.kirtanya.reel.ui.common.HeroScrims
import com.kirtanya.reel.ui.common.ImdbPill
import com.kirtanya.reel.ui.common.Load
import com.kirtanya.reel.ui.common.MetaLine
import com.kirtanya.reel.ui.common.Pill
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.ui.common.RemoteImage
import com.kirtanya.reel.ui.common.RequestFocusOnce
import com.kirtanya.reel.ui.common.TitleLogo
import com.kirtanya.reel.ui.common.TvKeyRepeat
import com.kirtanya.reel.ui.common.continueDetail
import com.kirtanya.reel.ui.common.focusCard
import com.kirtanya.reel.ui.common.openContinue
import com.kirtanya.reel.ui.common.openContinueTitle
import com.kirtanya.reel.ui.common.openVideo
import com.kirtanya.reel.ui.common.rememberCatalog
import com.kirtanya.reel.ui.common.rememberLoad
import com.kirtanya.reel.ui.common.rememberWatchlistToggle
import com.kirtanya.reel.ui.common.summaryParts
import com.kirtanya.reel.ui.common.watchlistIcon
import com.kirtanya.reel.ui.home.HomeLayout
import com.kirtanya.reel.ui.home.RowIds
import com.kirtanya.reel.ui.nav.Dest
import com.kirtanya.reel.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * TV Home, card-stack layout (Settings → Home screen → Layout → Card stack; prototype: one-stream-tv-design
 * flows/home/StackHome.tsx). One big card per title fills the room: picture, logo, meta and story all live on the
 * card, and it has no buttons. ◄ ► switch titles inside a shelf (one press per title, ◄ on the first goes to the
 * rail); the neighbours peek from behind on both sides. ▲ ▼ slide every shelf one slot in a single motion; the next
 * shelf's card peeks at the bottom. OK opens the title page, hold OK shows a few options as pills inside the card.
 * Past the last title or shelf the card bumps and a note says it's the end.
 *
 * TV rules (docs/SMOOTH_UI_PLAN.md §2): nothing scales (neighbours keep the front card's size and only shift and
 * dim), every animating value is read in offset / graphicsLayer / draw lambdas, nothing animates while idle, and
 * the remote's focus never moves: one fixed focus target sits over the front card and the cards slide under it.
 */

/** One card: a title or a Continue watching entry, with what the card shows. */
internal data class StackItem(
    val key: String,
    val ref: TitleRef?,
    val title: String,
    val parts: List<String>,
    val overview: String,
    val backdropPath: String?,
    /** Bottom-right pill: "8 min left", "Up next · S2 E6", "S3 E2 · Fri". */
    val badge: String? = null,
    val progress: Float? = null,
    val summary: TitleSummary? = null,
    val continueItem: ContinueItem? = null,
)

internal data class StackShelf(val id: String, val label: String, val items: List<StackItem>)

private fun TitleSummary.stackItem(badge: String? = null) =
    StackItem("t:$ref", ref, title, summaryParts(this), overview, backdropPath, badge = badge, summary = this)

private fun ContinueItem.stackItem(): StackItem {
    val p = entry.playback
    val ref = p.tmdbId?.let { id -> TitleRef(if (p.tmdbType == MediaType.TV.path) MediaType.TV else MediaType.MOVIE, id) }
    return StackItem(
        "c:${p.titleKey}", ref, p.title,
        listOfNotNull(if (p.tmdbType == MediaType.TV.path) "Series" else if (ref != null) "Film" else null, p.year?.toString()),
        p.subtitle.orEmpty(), p.backdropPath ?: p.stillPath, badge = continueDetail(this),
        progress = (this as? ContinueItem.Resume)?.entry?.progress, continueItem = this,
    )
}

private fun CalendarEntry.stackItem() = show.stackItem(badge = episode.label)

/** Home's rows as shelves, in the order chosen in Settings → Home screen (hidden ones left out). */
internal fun stackShelves(
    rows: List<Pair<String, List<TitleSummary>>>,
    continueItems: List<ContinueItem>,
    myList: List<TitleSummary>,
    because: Pair<String, List<TitleSummary>>?,
    newEpisodes: List<CalendarEntry>,
): List<StackShelf> {
    val available = buildList {
        if (continueItems.isNotEmpty()) add(RowIds.CONTINUE)
        if (newEpisodes.isNotEmpty()) add(RowIds.NEW_EPISODES)
        if (myList.isNotEmpty()) add(RowIds.MY_LIST)
        if (because != null) add(RowIds.BECAUSE)
        rows.forEach { add(RowIds.tmdb(it.first)) }
    }
    return HomeLayout.arrange(available).mapNotNull { id ->
        when (id) {
            RowIds.CONTINUE -> StackShelf(id, "Continue watching", continueItems.map { it.stackItem() })
            RowIds.NEW_EPISODES -> StackShelf(id, "New episodes", newEpisodes.map { it.stackItem() })
            RowIds.MY_LIST -> StackShelf(id, "My list", myList.map { it.stackItem() })
            RowIds.BECAUSE -> because?.let { (t, items) -> StackShelf(id, t, items.map { it.stackItem() }) }
            else -> rows.firstOrNull { RowIds.tmdb(it.first) == id }?.let { (t, items) -> StackShelf(id, t, items.map { it.stackItem() }) }
        }?.takeIf { it.items.isNotEmpty() }
    }
}

/** The card box, right of the rail with room for the side peeks; the next shelf peeks [PeekBottom] at the foot. */
private val CardStart = TvRailWidth + 40.dp
private val CardEnd = 80.dp
private val CardTop = 24.dp
private val PeekBottom = 52.dp
private val CardBottom = PeekBottom + 12.dp
/** How far the neighbours stick out, by distance 1, 2 (3 is gone). */
private val Peek = 30.dp
/** Extra width drawn under the front card's edge: covers its rounded corners and a bump. */
private val PeekMargin = 32.dp
private val CardShape = RoundedCornerShape(Tokens.Radius.xl)

private const val SlideMs = 420
private const val EndNoteMs = 2400L

private data class EndNote(val id: Int, val title: String, val next: String?)

@Composable
internal fun TvStackHome(shelves: List<StackShelf>, onOpen: (TitleSummary) -> Unit, onOpenDest: (Dest) -> Unit) {
    if (shelves.isEmpty()) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Where you were survives a trip to a title page and back: shelf by id, title by key.
    var shelfId by rememberSaveable { mutableStateOf(shelves.first().id) }
    var keys by rememberSaveable { mutableStateOf(mapOf<String, String>()) }
    val shelf = shelves.indexOfFirst { it.id == shelfId }.takeIf { it >= 0 } ?: 0
    fun posOf(s: Int): Int = shelves[s].items.indexOfFirst { it.key == keys[shelves[s].id] }.coerceAtLeast(0)
    val pos = posOf(shelf)

    // Animated positions: shelves (float index) and the live shelf's title (float index). Read only in lambdas.
    val shelfAnim = remember { Animatable(shelf.toFloat()) }
    val posAnim = remember { Animatable(pos.toFloat()) }
    LaunchedEffect(shelf) {
        posAnim.snapTo(posOf(shelf).toFloat())
        shelfAnim.animateTo(shelf.toFloat(), tween(slideMs(), easing = Tokens.Motion.easing))
    }
    LaunchedEffect(shelf, pos) { posAnim.animateTo(pos.toFloat(), tween(slideMs(), easing = Tokens.Motion.easing)) }

    val bump = remember { Animatable(0f) }
    var bumpX by remember { mutableStateOf(true) }
    var end by remember { mutableStateOf<EndNote?>(null) }
    LaunchedEffect(end?.id) {
        if (end == null) return@LaunchedEffect
        delay(EndNoteMs)
        end = null
    }
    fun hitEnd(x: Boolean) {
        bumpX = x
        scope.launch {
            bump.snapTo(0f)
            bump.animateTo(1f, tween(120, easing = Tokens.Motion.easing))
            bump.animateTo(0f, tween(240, easing = Tokens.Motion.easing))
        }
        end = EndNote(
            (end?.id ?: 0) + 1,
            if (x) "That's everything in ${shelves[shelf].label}" else "You've reached the end",
            if (x) shelves.getOrNull(shelf + 1)?.label else null,
        )
    }

    var options by remember { mutableStateOf<StackItem?>(null) }
    val current = shelves[shelf].items[pos.coerceIn(0, shelves[shelf].items.lastIndex)]
    val focus = remember { FocusRequester() }
    RequestFocusOnce(focus)

    BoxWithConstraints(Modifier.fillMaxSize().testTag("stackHome")) {
        val density = LocalDensity.current
        val screenH = with(density) { maxHeight.toPx() }
        val peekPx = with(density) { Peek.toPx() }
        val parkPx = with(density) { (CardTop + PeekBottom).toPx() }
        val bumpPx = with(density) { 14.dp.toPx() }

        shelves.forEachIndexed { s, sh ->
            // Two shelves each way stay mounted, parked off screen, so a shelf always slides in from where it was.
            if (abs(s - shelf) > 2) return@forEachIndexed
            Box(
                Modifier.fillMaxSize()
                    .offset { IntOffset(0, shelfOffset(s - shelfAnim.value, screenH, parkPx).roundToInt()) }
                    .graphicsLayer { alpha = shelfAlpha(s - shelfAnim.value) },
            ) {
                val live = s == shelf
                val at = if (live) pos else posOf(s)
                sh.items.forEachIndexed { i, item ->
                    val d = i - at
                    if (d < -2 || d > 3) return@forEachIndexed
                    // Settled stacking order: the front card on top, then by distance. Not animated (composition).
                    Box(Modifier.zIndex(5f - abs(d)).fillMaxSize()) {
                        StackCard(
                            item, sh, i,
                            front = live && d == 0,
                            below = s > shelf,
                            place = {
                                // Distance from the front in titles (fractional while sliding), and how far this shelf
                                // has fanned out (1 = the live shelf, 0 = tucked behind its front card).
                                val dd = i - (if (s == shelf) posAnim.value else at.toFloat())
                                val fan = (1f - abs(s - shelfAnim.value)).coerceIn(0f, 1f)
                                CardPlace(sideShift(dd, peekPx) * fan, if (abs(dd) >= 3f) 0f else if (abs(dd) > 2f) (3f - abs(dd)) * fan else if (abs(dd) < 0.5f) 1f else fan, (abs(dd).coerceAtMost(1f)) * 0.45f)
                            },
                            bumpOffset = { if (live && d == 0) IntOffset(if (bumpX) (-bump.value * bumpPx).roundToInt() else 0, if (bumpX) 0 else (-bump.value * bumpPx * 0.7f).roundToInt()) else IntOffset.Zero },
                            // Where the opaque front card's left edge sits from this card's, so only the strip that
                            // peeks out is drawn (null: draw it all). The neighbours are full-size cards; drawing
                            // each one whole under the front card cost the R4's one-core GPU ~4 extra 1080p layers.
                            frontAt = {
                                if (!live || d == 0 || abs(shelfAnim.value - shelf) > 0.001f || (!bumpX && bump.value > 0f)) null
                                else {
                                    val front = sideShift(pos - posAnim.value, peekPx) + if (bumpX) -bump.value * bumpPx else 0f
                                    front - sideShift(i - posAnim.value, peekPx)
                                }
                            },
                        )
                    }
                }
            }
        }

        // The one focus target, fixed over the front card: the cards slide under it, so focus never has to move.
        Box(
            Modifier.zIndex(20f)
                .padding(start = CardStart, end = CardEnd, top = CardTop, bottom = CardBottom)
                .fillMaxSize()
                // Rides with the live shelf while it slides in, so the ring stays on the card.
                .offset {
                    val y = shelfOffset(shelf - shelfAnim.value, screenH, parkPx)
                    IntOffset(if (bumpX) (-bump.value * bumpPx).roundToInt() else 0, y.roundToInt() + if (bumpX) 0 else (-bump.value * bumpPx * 0.7f).roundToInt())
                }
                .focusRequester(focus)
                .onPreviewKeyEvent { e ->
                    // This handler sits outside focusCard's, which would otherwise track held keys; do it here.
                    if (e.key in StackKeys) TvKeyRepeat.held = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount > 0
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val count = shelves[shelf].items.size
                    when (e.key) {
                        Key.DirectionRight -> {
                            if (pos < count - 1) keys = keys + (shelves[shelf].id to shelves[shelf].items[pos + 1].key)
                            else if (e.nativeKeyEvent.repeatCount == 0) hitEnd(true)
                            true
                        }
                        // On the first title the rail takes it.
                        Key.DirectionLeft -> if (pos > 0) { keys = keys + (shelves[shelf].id to shelves[shelf].items[pos - 1].key); true } else false
                        Key.DirectionDown -> {
                            if (shelf < shelves.lastIndex) { end = null; shelfId = shelves[shelf + 1].id }
                            else if (e.nativeKeyEvent.repeatCount == 0) hitEnd(false)
                            true
                        }
                        Key.DirectionUp -> { if (shelf > 0) { end = null; shelfId = shelves[shelf - 1].id }; true }
                        else -> false
                    }
                }
                .focusCard(shape = CardShape, outset = true, onLongClick = { options = current }) {
                    val c = current.continueItem
                    if (c != null) openContinueTitle(context, c, onOpenDest) else current.summary?.let(onOpen)
                },
        )

        end?.let { note ->
            Row(
                Modifier.zIndex(30f).align(Alignment.TopEnd)
                    .padding(top = CardTop + Tokens.Space.l, end = CardEnd + Tokens.Space.xl)
                    .clip(RoundedCornerShape(Tokens.Radius.pill))
                    .background(Tokens.Colors.surface2)
                    .border(Tokens.Size.hairline, Tokens.Colors.hairline, RoundedCornerShape(Tokens.Radius.pill))
                    .padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.s),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(note.title, style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 1)
                note.next?.let { Text("▼  $it", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1) }
            }
        }
    }

    options?.let { item -> StackOptions(item, onOpenDest, onDismiss = { options = null }) }
}

/** A card's slide: sideways shift (px), opacity and how much it is dimmed. */
private data class CardPlace(val shift: Float, val alpha: Float, val dim: Float)

private val StackKeys = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown)

private fun slideMs(): Int = if (TvKeyRepeat.held) Tokens.Motion.heldScrollMs else SlideMs

/** Neighbours' sideways shift for distance [d] (fractional while sliding): 0, 1, 1.45, 1.8 peeks at 0..3. */
private fun sideShift(d: Float, peek: Float): Float {
    val a = abs(d)
    val steps = floatArrayOf(0f, 1f, 1.45f, 1.8f)
    val i = a.toInt().coerceAtMost(2)
    val f = (a - i).coerceIn(0f, 1f)
    val v = steps[i] + (steps[i + 1] - steps[i]) * f
    return v * peek * if (d < 0) -1f else 1f
}

/** A shelf's vertical place for its distance [ds] from the current one: in place, peeking at the foot, parked below, or gone above. */
private fun shelfOffset(ds: Float, screenH: Float, park: Float): Float = when {
    ds <= 0f -> ds * screenH
    ds <= 1f -> ds * (screenH - park)
    else -> (screenH - park) + (ds - 1f) * (screenH + park)
}

private fun shelfAlpha(ds: Float): Float = when {
    ds <= -1f -> 0f
    ds < 0f -> 1f + ds
    ds <= 1f -> 1f
    ds < 2f -> 2f - ds
    else -> 0f
}

@Composable
private fun StackCard(
    item: StackItem,
    shelf: StackShelf,
    index: Int,
    front: Boolean,
    below: Boolean,
    place: () -> CardPlace,
    bumpOffset: () -> IntOffset,
    frontAt: () -> Float? = { null },
) {
    val margin = with(LocalDensity.current) { PeekMargin.toPx() }
    Box(
        Modifier
            .padding(start = CardStart, end = CardEnd, top = CardTop, bottom = CardBottom)
            .fillMaxSize()
            .offset { val b = bumpOffset(); IntOffset(place().shift.roundToInt() + b.x, b.y) }
            .graphicsLayer { alpha = place().alpha }
            .clip(CardShape)
            .drawWithContent {
                val fx = frontAt()
                when {
                    place().alpha <= 0f -> Unit
                    fx == null -> drawContent()
                    // Covered except a strip on the far side; the margin keeps the front card's round corners filled.
                    fx < 0f -> clipRect(left = (fx + size.width - margin).coerceAtLeast(0f)) { this@drawWithContent.drawContent() }
                    fx > 0f -> clipRect(right = (fx + margin).coerceAtMost(size.width)) { this@drawWithContent.drawContent() }
                    else -> Unit
                }
            }
            // No card background: RemoteImage paints its own placeholder, a second full layer for nothing.
            .drawWithContent {
                drawContent()
                val dim = place().dim
                if (dim > 0f) drawRect(Tokens.Colors.canvas.copy(alpha = dim))
            }
            .border(Tokens.Size.hairline, Tokens.Colors.hairline, CardShape),
    ) {
        RemoteImage(TmdbImages.backdrop(item.backdropPath), Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
        if (!below) HeroScrims(top = false, start = true)
        Pill(
            "${shelf.label}   ${index + 1} of ${shelf.items.size}",
            Modifier.align(Alignment.TopStart).padding(start = Tokens.Space.xl, top = Tokens.Space.l),
            onGlass = true,
        )
        if (front) StackInfo(item, Modifier.align(Alignment.BottomStart))
        if (!below) item.badge?.let { Pill(it, Modifier.align(Alignment.BottomEnd).padding(Tokens.Space.xl), onGlass = true) }
        item.progress?.let { p ->
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).drawWithContent {
                    drawRect(Tokens.Colors.canvas.copy(alpha = 0.7f))
                    drawRect(Tokens.Colors.accent, size = size.copy(width = size.width * p.coerceIn(0f, 1f)))
                },
            )
        }
    }
}

/**
 * The front card's logo, meta line, IMDb score and two lines of story. Fades in and lifts 8 dp when the title
 * changes (one effect, on the front card only), and waits briefly for the logo so the name never flashes as text.
 */
@Composable
private fun StackInfo(item: StackItem, modifier: Modifier) {
    val catalog = rememberCatalog()
    val (logo, _) = rememberLoad(item.ref) { item.ref?.let { catalog.logo(it) } }
    val (imdb, _) = rememberLoad(item.ref) { item.ref?.let { catalog.posterImdb(it) } }
    var timedOut by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(item.key) { delay(600); timedOut = true }
    val ready = item.ref == null || logo !is Load.Loading || timedOut
    val shown = remember(item.key) { Animatable(0f) }
    LaunchedEffect(shown, ready) { if (ready) shown.animateTo(1f, tween(Tokens.Motion.infoInMs, easing = Tokens.Motion.easing)) }
    val lift = with(LocalDensity.current) { 8.dp.toPx() }
    Column(
        modifier
            .padding(start = Tokens.Space.xxl, bottom = Tokens.Space.xl)
            .fillMaxWidth(0.52f)
            .graphicsLayer { alpha = shown.value; translationY = (1f - shown.value) * lift },
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
    ) {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.BottomStart) {
            // A raw file's name (no TMDB match) is long and dotted: one line is enough.
            TitleLogo((logo as? Load.Ready)?.value, item.title, Tokens.Type.hero, 320.dp, 84.dp, textMaxLines = if (item.ref == null) 1 else 2)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
            MetaLine(null, item.parts, Modifier.weight(1f, fill = false), maxLines = 1)
            (imdb as? Load.Ready)?.value?.let { ImdbPill(it) }
        }
        if (item.overview.isNotBlank()) {
            Text(
                item.overview, style = Tokens.Type.body, color = Tokens.Colors.textSecondary, maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 400.dp),
            )
        }
    }
}

/**
 * Hold OK: a few options as pills inside the card's bottom-right corner, in a window of their own (the remote can't
 * leave it, Back closes it). "More" opens the full options panel the rows use.
 */
@Composable
private fun StackOptions(item: StackItem, onOpenDest: (Dest) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var more by remember { mutableStateOf(false) }
    val c = item.continueItem
    if (more) {
        if (c != null) ContinueOptions(c, onOpenDest, onDismiss = onDismiss, refocus = {})
        else item.summary?.let { s -> com.kirtanya.reel.ui.common.PosterOptions(s, onOpen = { item.ref?.let { onOpenDest(Dest.Title(it)) } }, onDismiss = onDismiss) }
        return
    }
    val first = remember { FocusRequester() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // No dim: the card stays as it is behind the pills.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        Box(Modifier.fillMaxSize()) {
            Row(
                Modifier.align(Alignment.BottomEnd)
                    .padding(end = CardEnd + Tokens.Space.xl, bottom = CardBottom + Tokens.Space.xl + 28.dp),
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                val pill = Modifier.focusRequester(first)
                if (c != null) {
                    val label = if (c is ContinueItem.UpNext) "Play ${c.next.label}" else "Resume"
                    ReelButton(label, { onDismiss(); openContinue(context, c, onOpenDest) }, pill, kind = ButtonKind.Secondary, icon = Icons.Rounded.PlayArrow)
                } else item.summary?.let { s -> TitlePills(s, pill, onDismiss) }
                ReelButton("More", { more = true }, kind = ButtonKind.Secondary, icon = Icons.Rounded.MoreHoriz)
            }
        }
        RequestFocusOnce(first)
    }
}

@Composable
private fun TitlePills(s: TitleSummary, firstModifier: Modifier, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val (saved, toggle) = rememberWatchlistToggle(s)
    val catalog = rememberCatalog()
    val (details, _) = rememberLoad(s.ref) { catalog.details(s.ref) }
    val trailer = (details as? Load.Ready)?.value?.trailer
    ReelButton(if (saved) "In My list" else "My list", toggle, firstModifier, kind = ButtonKind.Secondary, icon = watchlistIcon(saved))
    trailer?.let { v -> ReelButton("Trailer", { onDismiss(); openVideo(context, v) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.OndemandVideo) }
    ReelButton("Share", { onDismiss(); com.kirtanya.reel.ui.title.shareTitle(context, s) }, kind = ButtonKind.Secondary, icon = Icons.Rounded.Share)
}
