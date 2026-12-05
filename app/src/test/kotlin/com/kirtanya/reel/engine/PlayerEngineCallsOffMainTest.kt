package com.kirtanya.reel.engine

import java.io.File
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

/**
 * The player calls these engine functions from the main thread (onDestroy, onStop, onStart, prepare). Any direct
 * libtorrent call in them waits on the network thread, which on the TV sits seconds behind USB disk writes: every
 * player close showed "not responding" (R4 reports 20261202-231005, 20261203-021255, 20261205-020455).
 * libtorrent can't run on the JVM, so this pins the shape of the code instead: the libtorrent half runs on the
 * control queue (or IO for the suspend start), never in the function body the main thread runs.
 */
class PlayerEngineCallsOffMainTest {
    private val src = File("src/main/kotlin/com/kirtanya/reel/engine/TorrentEngine.kt").readText()

    /** The body of `fun name(` up to the next function at the same indent. */
    private fun body(name: String): String {
        val start = Regex("""\n    (suspend )?fun $name\(""").find(src)?.range?.first ?: error("no fun $name")
        val next = Regex("""\n    (private |internal )?(suspend )?fun """).find(src, start + 1)?.range?.first ?: src.length
        return src.substring(start, next)
    }

    /** What the calling thread runs: the body minus everything inside `controls.post(...) { ... }`. */
    private fun callerPart(name: String): String {
        val b = body(name)
        val i = b.indexOf("controls.post(")
        return if (i < 0) b else b.substring(0, i)
    }

    private val libtorrent = Regex("""\bfind\(|streamHandleIfOwned\(|\.pause\(\)|\.resume\(\)|saveResumeData\(""")

    @Test fun stopSuspendAndResumeLeaveLibtorrentToTheControlQueue() {
        for (f in listOf("stopStream", "suspendStream", "resumeStream")) {
            assertTrue("$f must post its libtorrent work", body(f).contains("controls.post("))
            assertFalse("$f calls libtorrent on the caller's (main) thread", libtorrent.containsMatchIn(callerPart(f)))
        }
    }

    @Test fun startStreamSwitchesToIoBeforeTouchingTheTorrent() {
        val b = body("startStream")
        assertTrue("startStream must leave the main thread first", b.contains("withContext(Dispatchers.IO)"))
        assertFalse("startStream itself must not call libtorrent", libtorrent.containsMatchIn(b))
    }
}
