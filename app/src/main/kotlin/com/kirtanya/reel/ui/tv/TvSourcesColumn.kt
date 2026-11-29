package com.kirtanya.reel.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kirtanya.reel.core.player.SourceFilter
import com.kirtanya.reel.core.playback.EpisodeNumber
import com.kirtanya.reel.core.tmdb.Episode
import com.kirtanya.reel.core.tmdb.TitleDetails
import com.kirtanya.reel.ui.common.ButtonKind
import com.kirtanya.reel.ui.common.ReelButton
import com.kirtanya.reel.ui.common.focusCard
import com.kirtanya.reel.ui.theme.Tokens

/**
 * The title page's right column (docs/DECISIONS.md 2026-11-29): the sources of the film, or of one episode, with their
 * two filters on top: an audio language drop-down and one tab per addon. Tabs select as focus reaches them; ◄ / ► on a
 * source switch the tab too (◄ on All leaves for the page's actions). OK plays (or, with [download], downloads); hold OK
 * opens the source options. [onBack] (an episode's sources): "Episodes" and Back go back to the episode list.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun TvSourcesColumn(d: TitleDetails, episode: Episode?, download: Boolean, onBack: (() -> Unit)?, modifier: Modifier = Modifier) {
    if (onBack != null) BackHandler(onBack = onBack)
    val pick = rememberTvSourcePick(d, episode?.season, episode?.number, episode?.name, episode?.stillPath, episode?.runtimeMin)
    val first = remember { FocusRequester() }
    // Whether the rows take focus when they (re)appear: yes on opening, after ◄ / ► and after a language pick; no when
    // a tab was selected by moving onto it (focus stays on the tabs).
    var grab by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val ready = pick.total > 0

    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Row(Modifier.padding(horizontal = Tokens.Space.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
            if (onBack != null) ReelButton("Episodes", onBack, kind = ButtonKind.Glass, icon = Icons.AutoMirrored.Rounded.ArrowBack)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
                if (episode != null || download) {
                    Text(
                        (if (download) "Choose a source to download" else "Choose a source to play") + if (episode != null) " · ${d.summary.title}" else "",
                        style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    episode?.let { e -> listOfNotNull(EpisodeNumber(e.season, e.number).label, e.name.ifBlank { null }).joinToString(" · ") } ?: "Sources",
                    style = Tokens.Type.heading, color = Tokens.Colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (ready) Text("${pick.shown} of ${pick.total}", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1)
        }

        if (ready) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                // The menu drops down from the button (the prototype's popover), not a dialog in the middle of the screen.
                Box(Modifier.padding(start = Tokens.Space.xs)) {
                    ReelButton(pick.language, { menu = true }, kind = ButtonKind.Glass, icon = Icons.Rounded.Translate)
                    if (menu) LanguageMenu(pick, onPick = { grab = true; pick.setLanguage(it); menu = false }, onDismiss = { menu = false })
                }
                Box(Modifier.width(Tokens.Size.hairline).height(24.dp).background(Tokens.Colors.hairlineStrong))
                val tabs = rememberLazyListState()
                // Focus coming into the tabs (↑ from a source, ► from the language) lands on the selected tab, not the
                // nearest one: the nearest would select itself on focus and change the list under the user.
                val selectedTab = remember { FocusRequester() }
                LazyRow(
                    Modifier.focusProperties {
                        @Suppress("DEPRECATION")
                        enter = { selectedTab }
                    }.focusGroup(),
                    state = tabs, contentPadding = PaddingValues(end = Tokens.Space.m), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
                    itemsIndexed(pick.tabs, key = { _, t -> t.provider }, contentType = { _, _ -> "tab" }) { _, t ->
                        TvTab(
                            "${t.provider} ${t.count}", null, selected = t.provider == pick.provider,
                            modifier = if (t.provider == pick.provider) Modifier.focusRequester(selectedTab) else Modifier,
                            onFocus = { if (t.provider != pick.provider) { grab = false; pick.setProvider(t.provider) } },
                        ) { grab = true; pick.setProvider(t.provider) }
                    }
                }
                // ◄ / ► from the rows can pick a tab that is off screen: keep the selected one in view.
                LaunchedEffect(pick.provider) {
                    val i = pick.tabs.indexOfFirst { it.provider == pick.provider }
                    if (i >= 0 && tabs.layoutInfo.visibleItemsInfo.none { it.index == i && it.offset >= 0 && it.offset + it.size <= tabs.layoutInfo.viewportEndOffset }) tabs.animateScrollToItem(i)
                }
            }
        }

        if (ready && pick.shown == 0) {
            FilterEmpty(pick) { grab = true; pick.setLanguage(SourceFilter.ANY); pick.setProvider(SourceFilter.ALL) }
        } else {
            // A fresh list per filter: it starts at the top, and the first row takes focus when [grab] says so.
            key(pick.language, pick.provider) {
                TvSourceRows(
                    pick, Modifier.weight(1f).fillMaxWidth(), first,
                    onPick = { s -> if (download) { pick.download(s); onBack?.invoke() } else pick.play(s) },
                    onClose = onBack,
                    holdHint = if (download) "OK downloads the source you pick" else HOLD_HINT,
                    onStep = { delta ->
                        val to = SourceFilter.step(pick.tabs, pick.provider, delta)
                        when {
                            to != null -> { grab = true; pick.setProvider(to); true }
                            // ◄ on All goes on to the actions; ► on the last tab stays put.
                            else -> delta > 0
                        }
                    },
                    autoFocus = grab,
                )
            }
        }
    }
}

/** Nothing left after the filters: say which, and one button back to everything. */
@Composable
private fun FilterEmpty(pick: TvSourcePick, onShowAll: () -> Unit) {
    val focus = remember { FocusRequester() }
    Column(Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s), verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        val language = if (pick.language == SourceFilter.ANY) "" else "${pick.language} "
        val from = if (pick.provider == SourceFilter.ALL) "" else " from ${pick.provider}"
        Text("No ${language}sources$from", style = Tokens.Type.heading, color = Tokens.Colors.text)
        Text("Try another language or source.", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary)
        ReelButton("Show all sources", onShowAll, Modifier.focusRequester(focus), kind = ButtonKind.Secondary, icon = Icons.Rounded.Refresh)
    }
}

private val ROW_SHAPE = RoundedCornerShape(Tokens.Radius.media)

/** The audio language list: preferred languages (from Settings) with how many sources each has, then Any language. */
@Composable
private fun LanguageMenu(pick: TvSourcePick, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val current = remember { FocusRequester() }
    val below = with(androidx.compose.ui.platform.LocalDensity.current) { (MENU_TOP).roundToPx() }
    androidx.compose.ui.window.Popup(
        alignment = Alignment.TopStart,
        offset = androidx.compose.ui.unit.IntOffset(0, below),
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        Column(
            Modifier.width(MENU_WIDTH).clip(RoundedCornerShape(Tokens.Radius.l)).background(Tokens.Colors.surface2).padding(Tokens.Space.s),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs),
        ) {
            Text("Audio language", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.xs))
            pick.languages.forEach { o ->
                val selected = o.language == pick.language
                Row(
                    (if (selected) Modifier.focusRequester(current) else Modifier).fillMaxWidth().heightIn(min = 48.dp)
                        .focusCard(shape = ROW_SHAPE) { onPick(o.language) }
                        .padding(horizontal = Tokens.Space.m, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(o.language, style = Tokens.Type.label, color = Tokens.Colors.text, maxLines = 1)
                        o.note?.let { Text(it, style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1) }
                    }
                    Text("${o.count}", style = Tokens.Type.caption, color = Tokens.Colors.textSecondary, maxLines = 1)
                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                        if (selected) Icon(Icons.Rounded.Check, "Selected", tint = Tokens.Colors.text, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Text(
                "Preferred languages come from Settings", style = Tokens.Type.caption, color = Tokens.Colors.textTertiary,
                modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.xs),
            )
        }
    }
    // The popup's window gets focus a few frames after it opens: retry until the selected row takes it.
    com.kirtanya.reel.ui.common.RequestFocusOnce(current)
}

private val MENU_WIDTH = 280.dp
/** Just under the language button (a TV button is 40 dp tall), with a small gap. */
private val MENU_TOP = 44.dp
