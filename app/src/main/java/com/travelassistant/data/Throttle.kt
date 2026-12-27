package com.travelassistant.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keeps requests to a free public server at least [minGapMs] apart. */
internal class Throttle(
    private val minGapMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutex = Mutex()
    private var last: Long? = null

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock {
        last?.let { delay((it + minGapMs - now()).coerceAtLeast(0)) }
        try {
            block()
        } finally {
            last = now()
        }
    }
}
