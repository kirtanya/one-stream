package com.kirtanya.reel.ui.common

import androidx.compose.runtime.staticCompositionLocalOf
import com.kirtanya.reel.core.sources.SourceSearch
import com.kirtanya.reel.data.SourcesState
import com.kirtanya.reel.data.SourcesStore
import com.kirtanya.reel.data.StoreState
import com.kirtanya.reel.engine.TorrentSnapshot

/**
 * Screen renders (tests) only: fixed data in place of the live stores, so every state can be drawn
 * on the Mac (see ScreenRenders). Null in the app. TMDB data goes through [LocalCatalog] instead.
 */
class RenderData(
    val torrents: List<TorrentSnapshot>? = null,
    /** Stream cache and free space, in bytes. */
    val storage: Pair<Long, Long>? = null,
    /** Free bytes on the USB disk when it is in play (Downloads screen, docs/HOME_DISK.md §24.7); null = no disk. */
    val usbFree: Long? = null,
    /** TV Downloads: the measured internet speed in Mbps (renders have no line meter); null = not measured. */
    val lineMbps: Double? = null,
    /** The Sources screen's search, whatever the title (null inside = still getting ready). */
    val sourceSearch: (() -> SourceSearch?)? = null,
    val installed: SourcesState? = null,
    val store: StoreState? = null,
    val linkPreview: Load<SourcesStore.LinkPreview>? = null,
    /** The several-links sheet, one entry per pasted link. */
    val linkPreviews: List<Load<SourcesStore.LinkPreview>>? = null,
    /** Which title / episode each download is for (info-hash → origin). */
    val origins: Map<String, com.kirtanya.reel.core.library.DownloadOrigin>? = null,
    /** TV Downloads: the picture for a download's title / episode (renders have no TMDB). */
    val downloadArt: ((com.kirtanya.reel.core.library.DownloadOrigin) -> String?)? = null,
    /** Sources page: chips already picked; [confirmReplace] opens the "Replace this download?" dialog for the pick. */
    val sourceFilters: com.kirtanya.reel.core.sources.SourceFilters? = null,
    val confirmReplace: Boolean = false,
    /** Addon store: search text and chips already picked. */
    val storeQuery: com.kirtanya.reel.core.store.StoreQuery? = null,
    /** Home disk: settings, disk state, at-home jobs, held downloads. */
    val home: com.kirtanya.reel.ui.homedisk.HomeView? = null,
    /** What is completely downloaded (the "Downloaded" badge on cards, title pages and episodes). */
    val downloaded: com.kirtanya.reel.core.library.DownloadedSet? = null,
    /** Title pages: Download presses with no download yet ("Starting…") or whose start failed, by item key. */
    val starts: Map<String, com.kirtanya.reel.ui.title.StartEntry>? = null,
)

val LocalRenderData = staticCompositionLocalOf<RenderData?> { null }
