package com.kirtanya.reel.core.net

import kotlin.math.roundToInt

/** One speed test: the line's download capacity and its round trip, measured on one network. */
data class SpeedResult(val mbps: Double, val pingMs: Int?, val at: Long, val network: String)

/**
 * The internet speed check (docs/WATCH_AND_DOWNLOAD_PLAN.md B1–B3): the line's capacity, not a torrent's speed.
 * The app times one big HTTPS download from a speed-test CDN; this turns those bytes into Mbps and Mbps into how many
 * downloads run at once.
 */
object LineSpeed {
    /** Width of one throughput window. */
    const val WINDOW_MS = 250L
    /** TCP's ramp-up: the first second says little about the line. */
    const val WARMUP_MS = 1_000L
    const val FULL_TEST_MS = 10_000L
    const val QUICK_TEST_MS = 3_000L
    /**
     * The player uses a result this old (same network) instead of testing: a test while buffering shares the line with
     * the stream. Downloads re-measure daily or after the network changes.
     */
    const val PLAYER_FRESH_MS = 6 * 60 * 60_000L
    const val DAILY_MS = 24 * 60 * 60_000L

    /**
     * [bytesAt]: (ms since the test began, total bytes read by then), in order. The line's speed is the 75th percentile
     * of the per-window speeds after warm-up: a few slow windows (a hiccup, the TLS start) don't drag it down, and one
     * burst out of a buffer doesn't inflate it. Null when too little was measured.
     */
    fun mbps(bytesAt: List<Pair<Long, Long>>): Double? {
        if (bytesAt.size < 2) return null
        val end = bytesAt.last().first
        val from = if (end > WARMUP_MS + 2 * WINDOW_MS) WARMUP_MS else 0L
        val windows = ArrayList<Double>()
        var t = from
        while (t + WINDOW_MS <= end) {
            val a = bytesAtTime(bytesAt, t)
            val b = bytesAtTime(bytesAt, t + WINDOW_MS)
            windows += (b - a) * 8.0 / (WINDOW_MS / 1000.0) / 1_000_000.0
            t += WINDOW_MS
        }
        if (windows.isEmpty()) {
            val (t0, b0) = bytesAt.first()
            val (t1, b1) = bytesAt.last()
            return if (t1 > t0) (b1 - b0) * 8.0 / ((t1 - t0) / 1000.0) / 1_000_000.0 else null
        }
        windows.sort()
        return windows[((windows.size - 1) * 0.75).roundToInt()]
    }

    /** Bytes read by [t], straight-line between the samples either side. */
    private fun bytesAtTime(s: List<Pair<Long, Long>>, t: Long): Double {
        if (t <= s.first().first) return s.first().second.toDouble()
        for (i in 1 until s.size) {
            val (t1, b1) = s[i]
            if (t1 >= t) {
                val (t0, b0) = s[i - 1]
                return if (t1 == t0) b1.toDouble() else b0 + (b1 - b0) * (t - t0).toDouble() / (t1 - t0)
            }
        }
        return s.last().second.toDouble()
    }

    fun median(values: List<Int>): Int? = values.sorted().takeIf { it.isNotEmpty() }?.let { it[it.size / 2] }

    /**
     * Downloads at once for a line this fast: < 10 Mbps → 1, 10–40 → 2, 40–100 → 3, > 100 → 4. The TV stops at 3 (its
     * CPU and one disk). Unknown speed keeps the old fixed values (TV 2, phone 3).
     */
    fun parallelDownloads(mbps: Double?, tv: Boolean): Int {
        if (mbps == null) return if (tv) 2 else 3
        val n = when {
            mbps < 10 -> 1
            mbps < 40 -> 2
            mbps < 100 -> 3
            else -> 4
        }
        return if (tv) n.coerceAtMost(3) else n
    }

    /** A network change counts after this long (a Wi-Fi that drops and comes back doesn't re-test every time). */
    const val NETWORK_CHANGE_MS = 10 * 60_000L

    /** Time to measure again: none yet, older than a day, or measured on another network. */
    fun due(last: SpeedResult?, now: Long, network: String): Boolean =
        last == null || now - last.at >= DAILY_MS || (last.network != network && now - last.at >= NETWORK_CHANGE_MS)

    /** The player's buffering card shows a result this recent and from this network; otherwise it runs a quick test. */
    fun freshForPlayer(last: SpeedResult?, now: Long, network: String): Boolean =
        last != null && now - last.at < PLAYER_FRESH_MS && last.network == network

    fun label(mbps: Double): String = when {
        mbps < 10 -> String.format(java.util.Locale.ROOT, "%.1f Mbps", mbps)
        else -> "${mbps.roundToInt()} Mbps"
    }

    /** "38 Mbps · ping 12 ms". */
    fun summary(r: SpeedResult): String = label(r.mbps) + (r.pingMs?.let { " · ping $it ms" } ?: "")

    /**
     * The line under the buffering card: what the internet can do against what this source needs, and which one is
     * the slow part. [needBps]: the video's bytes per second; [gettingBps]: the download rate right now.
     */
    fun bufferingLine(lineMbps: Double?, needBps: Long?, gettingBps: Long?): String? {
        if (lineMbps == null) return null
        val need = needBps?.takeIf { it > 0 }?.let { it * 8.0 / 1_000_000.0 }
        val getting = gettingBps?.takeIf { it > 0 }?.let { it * 8.0 / 1_000_000.0 }
        val head = "Your internet: ${label(lineMbps)}" + (need?.let { " · this video needs ~${label(it)}" } ?: "")
        val why = when {
            need != null && lineMbps < need -> "Your internet is slower than this video. It will pause to buffer; a smaller version plays smoothly."
            getting != null && getting < lineMbps * 0.3 -> "The source is the slow part (getting ${label(getting)}), not your internet."
            else -> null
        }
        return listOfNotNull(head, why).joinToString("\n")
    }
}
