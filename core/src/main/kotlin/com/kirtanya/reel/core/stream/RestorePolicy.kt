package com.kirtanya.reel.core.stream

/** The torrent flags restore cares about (mirrors libtorrent's torrent_flags). */
data class RestoreFlags(val autoManaged: Boolean, val paused: Boolean, val sequential: Boolean)

/** Our own remembered state for a torrent (from TorrentMeta). */
data class RestoreMeta(
    val download: Boolean,
    val userPaused: Boolean = false,
    val seedingDone: Boolean = false,
    val pausedForSpace: Boolean = false,
    val pausedForStream: Boolean = false,
    val wasAutoManaged: Boolean? = null,
    /** The overnight window held it when the app stopped (docs/STREAMING_V2.md §8.3 A). */
    val pausedForNight: Boolean = false,
    /** The overnight window holds it now (evaluated at restore). */
    val nightHold: Boolean = false,
    /** The home disk's P2P rule held it (a network where downloads wait): never the user's pause. */
    val pausedForNetwork: Boolean = false,
)

/**
 * The flags a torrent comes back with after a restart (docs/STREAMING_V2.md §9.2).
 *
 * Before this, every restart forced downloads back to auto-managed and unpaused, so a download
 * the user paused started again by itself. Streams always come back paused until played.
 */
object RestorePolicy {
    fun restore(saved: RestoreFlags, meta: RestoreMeta): RestoreFlags {
        if (!meta.download) return RestoreFlags(autoManaged = false, paused = true, sequential = false)
        val f = saved.copy(sequential = false)
        return when {
            meta.userPaused || meta.seedingDone || meta.pausedForSpace -> f.copy(autoManaged = false, paused = true)
            // Outside the overnight window: no traffic from the first moment, whatever it was doing before.
            meta.nightHold -> f.copy(autoManaged = false, paused = true)
            // The app died while a stream (or the night window, now open) had paused this download: back to the queue.
            // The network rule's hold comes back queued too; the engine re-holds it if this network still says wait.
            meta.pausedForStream || meta.pausedForNight || meta.pausedForNetwork -> f.copy(autoManaged = true, paused = false)
            meta.wasAutoManaged != null ->
                if (meta.wasAutoManaged) f.copy(autoManaged = true, paused = false) else f.copy(autoManaged = false)
            // Queue-paused (auto-managed + paused) comes back queued: the queue decides.
            saved.autoManaged -> f.copy(paused = false)
            else -> f
        }
    }
}
