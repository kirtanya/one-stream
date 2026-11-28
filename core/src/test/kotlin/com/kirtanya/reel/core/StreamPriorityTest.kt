package com.kirtanya.reel.core

import com.kirtanya.reel.core.stream.MiB
import com.kirtanya.reel.core.stream.SharedRateLimit
import com.kirtanya.reel.core.stream.StreamPriority
import com.kirtanya.reel.core.stream.WatchCap
import com.kirtanya.reel.core.stream.WatchGovernor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamPriorityTest {
    @Test fun starvingBeforeTheFirstFrameAndOnALowBuffer() {
        assertTrue(StreamPriority.starving(startupDone = false, bufferedAheadMs = 60_000))
        assertTrue(StreamPriority.starving(true, 5_000))
        assertFalse(StreamPriority.starving(true, 30_000))
        assertFalse(StreamPriority.starving(true, null))
    }

    @Test fun directDownloadsYieldToAnOpenPlayer() {
        assertEquals(0, StreamPriority.httpCap(WatchCap.AUTO, playerOpen = false, buffering = false, lineMbps = 40.0))
        assertEquals(0, StreamPriority.httpCap(WatchCap.OFF, true, true, 40.0), "the user's Off is kept")
        assertEquals(StreamPriority.STARVING_TOTAL, StreamPriority.httpCap(WatchCap.AUTO, true, buffering = true, lineMbps = 40.0))
        assertEquals(1_250_000, StreamPriority.httpCap(WatchCap.AUTO, true, false, 40.0), "AUTO: 25 % of a 40 Mbps line")
        assertEquals(StreamPriority.AUTO_FALLBACK, StreamPriority.httpCap(WatchCap.AUTO, true, false, null))
        assertEquals(1 * MiB, StreamPriority.httpCap(WatchCap.M1, true, false, 40.0))
    }

    @Test fun oneLimitIsSharedByEveryReader() {
        var t = 0L
        val l = SharedRateLimit { t }
        assertEquals(0, l.delayFor(1_000_000), "no limit")
        l.limit = 100_000
        assertEquals(1_000, l.delayFor(100_000))
        assertEquals(2_000, l.delayFor(100_000), "a second reader waits behind the first")
        t = 10_000
        assertEquals(500, l.delayFor(50_000), "idle time is not saved up")
        assertEquals(2_000, l.delayFor(10_000_000), "never more than the max wait")
    }

    @Test fun theGovernorDropsToATrickleWhileTheStreamStarves() {
        val g = WatchGovernor()
        val d = g.tick(0, watching = true, sessionDownBps = 8 * MiB, choice = WatchCap.AUTO, fetching = 2, targets = 2, starving = true)
        assertEquals(StreamPriority.STARVING_TOTAL, d.totalDown)
        val ok = g.tick(2_000, true, 8 * MiB, WatchCap.AUTO, 2, 2, starving = false)
        assertEquals(2 * MiB, ok.totalDown)
        assertFalse(g.tick(4_000, true, 8 * MiB, WatchCap.OFF, 2, 2, starving = true).capping, "Off stays off")
    }
}
