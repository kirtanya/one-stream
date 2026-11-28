package com.kirtanya.reel.core.stream

/**
 * What you are watching comes first (docs/WATCH_AND_DOWNLOAD_PLAN.md C2). While a player is open, background downloads
 * share the watch cap (Settings → Storage, "While watching"); while the stream is short of buffer, they drop to a
 * trickle so every byte goes to the picture.
 */
object StreamPriority {
    /** Under this much buffered video ahead of the playhead, the stream is starving. */
    const val LOW_BUFFER_MS = 15_000L

    /** A trickle that keeps connections alive (all background downloads together, bytes/s). */
    const val STARVING_TOTAL = WatchGovernor.MIN_AUTO_TOTAL

    /** Without a measured line: what AUTO leaves the other downloads (2 MiB/s, ~16 Mbps). */
    const val AUTO_FALLBACK = 2L * MiB

    fun starving(startupDone: Boolean, bufferedAheadMs: Long?): Boolean =
        !startupDone || (bufferedAheadMs != null && bufferedAheadMs < LOW_BUFFER_MS)

    /**
     * The total cap for direct (HTTP) downloads now, bytes/s; 0 = no cap. [lineMbps] = the measured internet speed.
     * The user's OFF choice is kept: they asked for downloads not to slow down.
     */
    fun httpCap(choice: WatchCap, playerOpen: Boolean, buffering: Boolean, lineMbps: Double?): Long {
        if (!playerOpen || choice == WatchCap.OFF) return 0
        if (buffering) return STARVING_TOTAL
        return choice.totalBytesPerSec
            ?: lineMbps?.let { maxOf(WatchGovernor.MIN_AUTO_TOTAL, (it * 1_000_000 / 8 * 0.25).toLong()) }
            ?: AUTO_FALLBACK
    }
}

/**
 * One speed limit shared by several readers (thread-safe): each reader reports the bytes it just read and sleeps for
 * what [delayFor] returns. [limit] 0 = no limit.
 */
class SharedRateLimit(private val now: () -> Long = System::currentTimeMillis) {
    @Volatile var limit: Long = 0
        set(v) { field = v.coerceAtLeast(0); synchronized(this) { nextFree = 0 } }
    private var nextFree = 0L

    /** How long (ms) the caller waits after reading [bytes]; never more than [maxWaitMs], so a reader stays responsive. */
    fun delayFor(bytes: Int, maxWaitMs: Long = 2_000): Long {
        val l = limit
        if (l <= 0 || bytes <= 0) return 0
        synchronized(this) {
            val t = now()
            val start = maxOf(t, nextFree)
            nextFree = start + bytes * 1000L / l
            return (nextFree - t).coerceIn(0, maxWaitMs)
        }
    }
}
