package com.kirtanya.reel.core

import com.kirtanya.reel.core.stream.ControlQueue
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Engine controls off the caller's thread: "Resume all" froze the TV while libtorrent was busy writing. */
class ControlQueueTest {
    private val exec = Executors.newSingleThreadExecutor()

    @Test fun aCallStuckInLibtorrentNeverHoldsTheCaller() {
        val release = CountDownLatch(1)
        val queue = ControlQueue(exec) { _, _ -> }
        val t0 = System.nanoTime()
        // Resume all on 20 downloads while the first call waits (as find_torrent did, for seconds).
        queue.post("resume") { release.await(5, TimeUnit.SECONDS) }
        repeat(19) { queue.post("resume") {} }
        val tookMs = (System.nanoTime() - t0) / 1_000_000
        release.countDown()
        assertTrue(tookMs < 200, "the caller waited $tookMs ms")
        exec.shutdown(); exec.awaitTermination(5, TimeUnit.SECONDS)
    }

    @Test fun callsRunInTheOrderAskedAndOneFailureDoesNotStopTheRest() {
        val ran = Collections.synchronizedList(mutableListOf<String>())
        val errors = Collections.synchronizedList(mutableListOf<String>())
        val queue = ControlQueue(exec) { name, _ -> errors += name }
        queue.post("pause") { ran += "pause" }
        queue.post("broken") { error("libtorrent said no") }
        queue.post("resume") { ran += "resume" }
        exec.shutdown(); exec.awaitTermination(5, TimeUnit.SECONDS)
        assertEquals(listOf("pause", "resume"), ran)
        assertEquals(listOf("broken"), errors)
    }

    @Test fun aCallAfterTheEngineStoppedIsDroppedNotThrown() {
        exec.shutdown()
        val errors = mutableListOf<String>()
        ControlQueue(exec) { name, _ -> errors += name }.post("resume") {}
        assertEquals(listOf("resume"), errors)
    }
}
