package com.kirtanya.reel.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.window.DialogWindowProvider
import com.kirtanya.reel.core.design.Box as PlaceBox
import com.kirtanya.reel.core.design.OptionsPlacement
import com.kirtanya.reel.core.design.PillSide
import kotlin.math.roundToInt
import com.kirtanya.reel.ui.theme.Tokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** True under the TV root (TvApp): sheets become a side panel driven by the remote. */
val LocalIsTv = staticCompositionLocalOf { false }

/**
 * TV list rows (Downloads) set this: [ReelButton] and [GlassIconButton] inside draw 24 dp with 14 dp icons and caption text and drop the
 * 48 dp touch minimum (a remote has no touch area to protect). The user asked for smaller row buttons, 2026-12-05.
 */
val LocalCompactButtons = staticCompositionLocalOf { false }

/** One row of an options sheet. */
data class OptionAction(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    /** Shown under the label ("S2 E7", "From 0:00"). */
    val detail: String? = null,
    /** Removes something (drawn in the error colour). */
    val danger: Boolean = false,
)

/** What sits on top of the sheet: the title's art, its name and a quiet line under it. */
data class OptionsHeader(
    val title: String,
    val subtitle: String? = null,
    val art: String? = null,
    /** Posters are 2:3; stills and backdrops 16:9. */
    val poster: Boolean = false,
)

/**
 * Long-press options for a card (hold OK on the remote). Phone: a bottom sheet with the title art on
 * top. TV: small pills beside the focused card (see [OptionsPanelTv]); focus stays inside and Back closes it. Picking a row closes the
 * sheet, then runs the action.
 */
@Composable
fun OptionsSheet(header: OptionsHeader, actions: List<OptionAction>, onDismiss: () -> Unit, isTv: Boolean = LocalIsTv.current) {
    if (isTv) OptionsPanelTv(actions, onDismiss) else OptionsSheetPhone(header, actions, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionsSheetPhone(header: OptionsHeader, actions: List<OptionAction>, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Tokens.Colors.surface1,
        shape = RoundedCornerShape(topStart = Tokens.Radius.xl, topEnd = Tokens.Radius.xl),
        dragHandle = { Box(Modifier.padding(top = Tokens.Space.m).size(width = 32.dp, height = Tokens.Size.progressBar).clip(RoundedCornerShape(Tokens.Radius.pill)).background(Tokens.Colors.hairlineStrong)) },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = Tokens.Space.s, end = Tokens.Space.s, top = Tokens.Space.l, bottom = Tokens.Space.l),
        ) {
            HeaderView(header, artWidth = if (header.poster) 64.dp else 128.dp, Modifier.padding(horizontal = Tokens.Space.s))
            Box(Modifier.padding(vertical = Tokens.Space.m, horizontal = Tokens.Space.s).fillMaxWidth().height(Tokens.Size.hairline).background(Tokens.Colors.hairline))
            actions.forEach { a -> OptionRow(a, rowHeight = Tokens.Size.touchTarget + Tokens.Space.s) { onDismiss(); a.onClick() } }
        }
    }
}

/**
 * TV long-press options (prototype `OptionsPanel` / `placeNear`, placement maths in core `OptionsPlacement`): the card
 * that was held stays lit in a cut-out of a flat scrim (2 dp ring round it) and the actions stack beside it as small
 * pills: above the card if there is room, else below, else to the side, inside the safe area, with a caret pointing at
 * the card. A card that fills the screen gets them inside its bottom-right corner. The first pill has focus; ▲▼ move
 * between pills, ◄► stay put; Back or a tap outside closes; picking one closes, then runs it. The card's rectangle comes
 * from [FocusAnchor] (whatever had TV focus when this opened), so callers don't pass one.
 */
@Composable
private fun OptionsPanelTv(actions: List<OptionAction>, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    val anchor = remember { FocusAnchor.bounds?.let { AnchorBox(it, FocusAnchor.cornerPx) } }
    // A window of its own: the remote can't leave it, and Back dismisses it.
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // Our own flat scrim below; the window's default dim would double it.
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize()
                    .drawBehind { drawScrimWithHole(anchor) }
                    .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            )
            PillStack(actions, anchor, first, onDismiss)
        }
        // Inside the dialog's window: the requester only exists once that window is composed.
        // The new window starts in touch mode, where a pill can't take focus; the remote is always keyboard input.
        @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
        val inputMode = LocalInputModeManager.current
        LaunchedEffect(Unit) {
            // Asked again before every try: the window flips back to touch mode when it gains window focus.
            takeFocus(first) {
                @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
                inputMode.requestInputMode(InputMode.Keyboard)
            }
        }
    }
}

private class AnchorBox(val rect: Rect, val cornerPx: Float)

/** The scrim over everything except the held card, which gets a [Tokens.Size.ring] ring just outside its edge. */
private fun DrawScope.drawScrimWithHole(anchor: AnchorBox?) {
    if (anchor == null) {
        drawRect(Tokens.Colors.scrim)
        return
    }
    val hole = RoundRect(anchor.rect, CornerRadius(anchor.cornerPx))
    val path = Path().apply {
        fillType = PathFillType.EvenOdd
        addRect(Rect(0f, 0f, size.width, size.height))
        addRoundRect(hole)
    }
    drawPath(path, Tokens.Colors.scrim)
    val w = Tokens.Size.ring.toPx()
    // Stroke centre half a stroke outside the card's edge, so the ring never covers the card.
    val r = anchor.rect.inflate(w / 2)
    drawRoundRect(Tokens.Colors.text, r.topLeft, r.size, CornerRadius(anchor.cornerPx + w / 2), style = Stroke(w))
}

/** The pills and the caret, placed by [OptionsPlacement] once the stack's size is known. */
@Composable
private fun PillStack(actions: List<OptionAction>, anchor: AnchorBox?, first: FocusRequester, onDismiss: () -> Unit) {
    Layout(
        content = {
            Column(
                Modifier.widthIn(min = PILL_MIN_WIDTH, max = PILL_MAX_WIDTH).width(IntrinsicSize.Max)
                    // ▲▼ between pills only; ◄► do nothing.
                    .focusProperties { left = FocusRequester.Cancel; right = FocusRequester.Cancel }
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                actions.forEachIndexed { i, a ->
                    OptionPill(a, if (i == 0) Modifier.focusRequester(first) else Modifier) { onDismiss(); a.onClick() }
                }
            }
            Box(Modifier.size(CARET).graphicsLayer { rotationZ = 45f }.background(Tokens.Colors.surface3, RoundedCornerShape(Tokens.Radius.xs / 2)))
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val stack = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val caretPx = CARET.roundToPx()
        val caret = measurables[1].measure(Constraints.fixed(caretPx, caretPx))
        val p = OptionsPlacement.placeNear(
            constraints.maxWidth.toDouble(), constraints.maxHeight.toDouble(),
            anchor?.rect?.let { PlaceBox(it.left.toDouble(), it.top.toDouble(), it.right.toDouble(), it.bottom.toDouble()) },
            stack.width.toDouble(), stack.height.toDouble(),
            safe = Tokens.Space.xl.toPx().toDouble(), gap = PILL_GAP.toPx().toDouble(), inset = Tokens.Space.xl.toPx().toDouble(),
            caretMargin = Tokens.Space.l.toPx().toDouble() + Tokens.Space.xs.toPx(),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            val left = p.left.roundToInt()
            val top = p.top.roundToInt()
            stack.place(left, top)
            p.caret?.let { c ->
                // The diamond's centre sits on the stack's edge facing the card, 1 dp outside it.
                val edge = Tokens.Size.hairline.roundToPx()
                val half = caretPx / 2
                val (cx, cy) = when (p.side) {
                    PillSide.Above -> (left + c).roundToInt() to top + stack.height + edge
                    PillSide.Below -> (left + c).roundToInt() to top - edge
                    PillSide.Right -> left - edge to (top + c).roundToInt()
                    PillSide.Left -> left + stack.width + edge to (top + c).roundToInt()
                    PillSide.Inside -> return@let
                }
                caret.place(cx - half, cy - half)
            }
        }
    }
}

/** One action: 44 dp pill on surface-3, a 36 dp icon disc, the label, an optional detail pushed to the right. Focused = white (accent). */
@Composable
private fun OptionPill(a: OptionAction, modifier: Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Tokens.Radius.pill)
    val fg = when {
        focused -> Tokens.Colors.onAccent
        a.danger -> Tokens.Colors.danger
        else -> Tokens.Colors.text
    }
    Row(
        modifier.fillMaxWidth().height(PILL_HEIGHT)
            .onFocusChanged { focused = it.isFocused }
            .clip(shape)
            .background(if (focused) Tokens.Colors.accent else Tokens.Colors.surface3, shape)
            // The remote's OK that opened this window is still down / coming up: it must not click the first pill.
            .okGuard()
            .combinedClickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(start = Tokens.Space.xs, end = Tokens.Space.l),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(PILL_DISC).clip(CircleShape)
                .background(if (focused) Tokens.Colors.onAccent.copy(alpha = 0.08f) else Tokens.Colors.surface1),
            contentAlignment = Alignment.Center,
        ) {
            Icon(a.icon, null, tint = if (focused || a.danger) fg else Tokens.Colors.textSecondary, modifier = Modifier.size(PILL_ICON))
        }
        Text(a.label, style = Tokens.Type.label, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        a.detail?.let {
            // textSecondary, not the prototype's tertiary: tertiary on surface-3 misses the 4.5:1 text rule.
            Text(it, Modifier.weight(1f).padding(start = Tokens.Space.s), textAlign = androidx.compose.ui.text.style.TextAlign.End, style = Tokens.Type.caption, color = if (focused) fg.copy(alpha = 0.7f) else Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val PILL_HEIGHT = 44.dp
private val PILL_DISC = 36.dp
private val PILL_ICON = 18.dp
private val PILL_GAP = 14.dp
private val PILL_MIN_WIDTH = 200.dp
private val PILL_MAX_WIDTH = 320.dp
private val CARET = 12.dp

/**
 * Focus [target] and keep it for a moment: a window closing (the options panel) or a screen's own first
 * focus can hand focus back to the card a frame later.
 */
private suspend fun takeFocus(target: FocusRequester, beforeEach: () -> Unit = {}) {
    repeat(3) {
        beforeEach()
        runCatching { target.requestFocus() }
        delay(Tokens.Motion.focusMs.toLong())
    }
}

/** The Undo snackbar's width on the TV. */
private val TV_PANEL_WIDTH = 360.dp

@Composable
private fun HeaderView(header: OptionsHeader, artWidth: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(Tokens.Radius.media)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.width(artWidth).aspectRatio(if (header.poster) 2f / 3f else 16f / 9f).clip(shape)
                .background(Tokens.Colors.tonal).border(Tokens.Size.hairline, Tokens.Colors.hairline, shape),
            contentAlignment = Alignment.Center,
        ) {
            if (header.art != null) {
                RemoteImage(header.art, Modifier.fillMaxSize())
            } else {
                Text(header.title.trim().take(1).uppercase(), style = Tokens.Type.title, color = Tokens.Colors.onTonal)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(header.title, style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            header.subtitle?.let { Text(it, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun OptionRow(a: OptionAction, rowHeight: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tint = if (a.danger) Tokens.Colors.danger else Tokens.Colors.text
    Row(
        modifier.fillMaxWidth().heightIn(min = rowHeight)
            .focusCard(shape = RoundedCornerShape(Tokens.Radius.m), onClick = onClick)
            .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(a.icon, null, tint = if (a.danger) Tokens.Colors.danger else Tokens.Colors.textSecondary, modifier = Modifier.size(Tokens.Size.barIcon))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(a.label, style = Tokens.Type.label, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            a.detail?.let { Text(it, style = Tokens.Type.caption, color = Tokens.Colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

// ─── Undo ──────────────────────────────────────────────────────────────────────────────────

/**
 * Removals the user can take back: the item is hidden at once, a snackbar offers Undo, and the real
 * removal runs when the snackbar goes away. Lives at the app root, so leaving the screen doesn't
 * lose it; if the app is torn down first, the removal still runs.
 */
class UndoHost(val snackbar: SnackbarHostState, private val scope: CoroutineScope) {
    /** Keys hidden while their snackbar is up (Continue watching filters on these). */
    val hidden = mutableStateListOf<String>()

    fun remove(key: String, message: String, commit: () -> Unit, refocus: (() -> Unit)? = null) {
        hidden += key
        scope.launch {
            var undone = false
            try {
                undone = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed
            } finally {
                if (!undone) commit()
                hidden -= key
                refocus?.let { runCatching { it() } }
            }
        }
    }
}

val LocalUndo = staticCompositionLocalOf<UndoHost?> { null }

@Composable
fun rememberUndoHost(): UndoHost {
    val scope = rememberCoroutineScope()
    return remember { UndoHost(SnackbarHostState(), scope) }
}

/**
 * The snackbar itself: surfaceHighest card, message and an Undo button. On TV the button takes focus
 * (it's the only way to reach it); the screen gets focus back when it goes.
 */
@Composable
fun UndoSnackbarHost(host: UndoHost, isTv: Boolean, modifier: Modifier = Modifier) {
    SnackbarHost(host.snackbar, modifier) { data ->
        val undo = remember(data) { FocusRequester() }
        val shape = RoundedCornerShape(Tokens.Radius.l)
        Row(
            Modifier.then(if (isTv) Modifier.width(TV_PANEL_WIDTH) else Modifier.fillMaxWidth())
                .clip(shape).background(Tokens.Colors.surface3).border(Tokens.Size.hairline, Tokens.Colors.hairline, shape)
                .padding(start = Tokens.Space.l, end = Tokens.Space.s, top = Tokens.Space.xs, bottom = Tokens.Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            Text(data.visuals.message, Modifier.weight(1f), style = Tokens.Type.body, color = Tokens.Colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            data.visuals.actionLabel?.let { label ->
                ReelButton(label, { data.performAction() }, Modifier.focusRequester(undo), kind = ButtonKind.Ghost)
            }
        }
        if (isTv) LaunchedEffect(data) { takeFocus(undo) }
    }
}
