package com.travelassistant.core

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManagerTest {
    private val spec = WorkerSpec("w", timeoutMs = 1_000, retries = 1)

    private fun TestScope.manager() = Manager { currentTime }

    @Test
    fun successIsRecordedWithItsDuration() = runTest {
        val manager = manager()
        val result = manager.run(spec) { delay(300); "ok" }
        assertEquals("ok", result)
        assertEquals(listOf(WorkerRecord("w", true, false, 1, 300)), manager.log)
    }

    @Test
    fun temporaryErrorIsRetriedAfterADelay() = runTest {
        val manager = manager()
        val result = manager.run(spec) { attempt -> if (attempt == 0) throw IOException() else "second" }
        assertEquals("second", result)
        assertEquals(2_000, currentTime)
        assertEquals(2, manager.log.single().attempts)
    }

    @Test
    fun timeoutIsRetriedThenUsesFallback() = runTest {
        val manager = manager()
        val result = manager.run(spec, fallback = { "saved" }) { delay(60_000); "late" }
        assertEquals("saved", result)
        assertEquals(WorkerRecord("w", false, true, 2, 4_000), manager.log.single())
    }

    @Test
    fun permanentErrorIsNotRetried() = runTest {
        val manager = manager()
        var calls = 0
        val result = manager.run(spec, fallback = { "saved" }) { calls++; throw IllegalStateException() }
        assertEquals("saved", result)
        assertEquals(1, calls)
    }

    @Test
    fun rejectedResultUsesFallback() = runTest {
        val result = manager().run(spec, check = { it.isNotEmpty() }, fallback = { "saved" }) { "" }
        assertEquals("saved", result)
    }

    @Test
    fun givesUpWithoutFallback() = runTest {
        var calls = 0
        val error = runCatching {
            manager().run<String>(spec) { calls++; throw TemporaryException("busy") }
        }.exceptionOrNull()
        assertTrue(error is WorkerFailedException)
        assertEquals(2, calls)
    }
}
