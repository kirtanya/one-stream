package com.kirtanya.reel.core

import com.kirtanya.reel.core.net.LineSpeed
import com.kirtanya.reel.core.net.SpeedResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LineSpeedTest {
    /** A steady [mbps] line sampled every 50 ms for [ms]. */
    private fun steady(mbps: Double, ms: Long) = (0..ms step 50).map { it to (mbps * 1_000_000 / 8 * it / 1000).toLong() }

    @Test fun steadyLineReadsItsSpeed() {
        assertEquals(40.0, LineSpeed.mbps(steady(40.0, 10_000))!!, 0.5)
    }

    @Test fun slowStartAndOneStallDontDragItDown() {
        // First second at 2 Mbps (TCP ramp), then 50 Mbps with a 250 ms stall in the middle.
        var bytes = 0L
        val samples = (0..10_000L step 50).map { t ->
            val rate = when { t <= 1_000 -> 2.0; t in 5_000..5_250 -> 0.0; else -> 50.0 }
            if (t > 0) bytes += (rate * 1_000_000 / 8 * 0.05).toLong()
            t to bytes
        }
        assertEquals(50.0, LineSpeed.mbps(samples)!!, 1.0)
    }

    @Test fun tooLittleIsUnknown() {
        assertNull(LineSpeed.mbps(listOf(0L to 0L)))
        assertEquals(8.0, LineSpeed.mbps(listOf(0L to 0L, 100L to 100_000L))!!, 0.01)
    }

    @Test fun parallelDownloadsFollowTheLine() {
        assertEquals(listOf(1, 2, 3, 4), listOf(5.0, 25.0, 60.0, 300.0).map { LineSpeed.parallelDownloads(it, tv = false) })
        assertEquals(3, LineSpeed.parallelDownloads(300.0, tv = true))
        assertEquals(2, LineSpeed.parallelDownloads(null, tv = true))
        assertEquals(3, LineSpeed.parallelDownloads(null, tv = false))
    }

    @Test fun whenToMeasureAgain() {
        val r = SpeedResult(40.0, 12, at = 0, network = "wifi:1")
        assertTrue(LineSpeed.due(null, 0, "wifi:1"))
        assertFalse(LineSpeed.due(r, LineSpeed.DAILY_MS - 1, "wifi:1"))
        assertTrue(LineSpeed.due(r, LineSpeed.DAILY_MS, "wifi:1"))
        assertFalse(LineSpeed.due(r, 1, "wifi:2"))
        assertTrue(LineSpeed.due(r, LineSpeed.NETWORK_CHANGE_MS, "wifi:2"))
        assertTrue(LineSpeed.freshForPlayer(r, LineSpeed.PLAYER_FRESH_MS - 1, "wifi:1"))
        assertFalse(LineSpeed.freshForPlayer(r, LineSpeed.PLAYER_FRESH_MS, "wifi:1"))
    }

    @Test fun wording() {
        assertEquals("38 Mbps · ping 12 ms", LineSpeed.summary(SpeedResult(38.4, 12, 0, "")))
        assertEquals("4.5 Mbps", LineSpeed.label(4.5))
        assertEquals("Your internet: 38 Mbps · this video needs ~8.0 Mbps", LineSpeed.bufferingLine(38.0, 1_000_000, 4_000_000))
        assertEquals(
            "Your internet: 38 Mbps · this video needs ~8.0 Mbps\nThe source is the slow part (getting 1.6 Mbps), not your internet.",
            LineSpeed.bufferingLine(38.0, 1_000_000, 200_000),
        )
        assertTrue(LineSpeed.bufferingLine(5.0, 1_000_000, 500_000)!!.contains("slower than this video"))
        assertNull(LineSpeed.bufferingLine(null, 1, 1))
    }
}
