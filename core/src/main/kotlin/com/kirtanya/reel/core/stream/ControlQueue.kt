package com.kirtanya.reel.core.stream

import java.util.concurrent.Executor

/**
 * The engine's control calls (pause, resume, start now, remove) run here: one at a time, in the order they were asked
 * for, never on the caller's thread. Each one talks to libtorrent's network thread synchronously, and on the TV
 * (32-bit, posix disk I/O on that same thread) a call can wait seconds behind disk writes. "Resume all" made those
 * waits on the main thread and the TV killed the app as not responding (R4 report 20261129-192318).
 * One failing call never stops the ones after it.
 */
class ControlQueue(private val executor: Executor, private val onError: (name: String, error: Throwable) -> Unit) {
    fun post(name: String, block: () -> Unit) {
        try {
            executor.execute {
                try {
                    block()
                } catch (t: Throwable) {
                    onError(name, t)
                }
            }
        } catch (t: Throwable) {
            // The executor is shut down (the engine stopped): the call is dropped, not thrown at the caller.
            onError(name, t)
        }
    }
}
