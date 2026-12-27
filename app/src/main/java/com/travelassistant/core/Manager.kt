package com.travelassistant.core

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/** A worker's declared limits. */
data class WorkerSpec(
    val name: String,
    val timeoutMs: Long,
    val retries: Int = 0,
    val retryDelayMs: Long = 2_000,
)

/** A failure worth retrying, such as a busy server. IOExceptions count as temporary too. */
class TemporaryException(message: String) : Exception(message)

/** A worker failed and had no fallback. */
class WorkerFailedException(val worker: String, cause: Throwable) : Exception("$worker failed", cause)

data class WorkerRecord(
    val worker: String,
    val ok: Boolean,
    val usedFallback: Boolean,
    val attempts: Int,
    val millis: Long,
)

private const val LOG_LIMIT = 100

/** Plain code that runs workers, checks results, retries temporary errors and records each run. */
class Manager(private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val records = ArrayDeque<WorkerRecord>()

    val log: List<WorkerRecord>
        get() = synchronized(records) { records.toList() }

    /**
     * Runs [work] within the limits of [spec]. [work] gets the attempt number, starting at 0.
     * A result rejected by [check] counts as a permanent failure.
     */
    suspend fun <T : Any> run(
        spec: WorkerSpec,
        check: (T) -> Boolean = { true },
        fallback: (suspend (Throwable) -> T)? = null,
        work: suspend (attempt: Int) -> T,
    ): T {
        val start = clock()
        var attempts = 0
        var failure: Throwable
        while (true) {
            val attempt = attempts++
            try {
                val result = withTimeoutOrNull(spec.timeoutMs) { work(attempt) }
                    ?: throw TemporaryException("${spec.name} took too long")
                check(check(result)) { "${spec.name} returned an unusable result" }
                record(spec, ok = true, usedFallback = false, attempts, start)
                return result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            val temporary = failure is TemporaryException || failure is IOException
            if (!temporary || attempts > spec.retries) break
            delay(spec.retryDelayMs)
        }
        record(spec, ok = false, usedFallback = fallback != null, attempts, start)
        return fallback?.invoke(failure) ?: throw WorkerFailedException(spec.name, failure)
    }

    private fun record(spec: WorkerSpec, ok: Boolean, usedFallback: Boolean, attempts: Int, start: Long) {
        synchronized(records) {
            records.addLast(WorkerRecord(spec.name, ok, usedFallback, attempts, clock() - start))
            if (records.size > LOG_LIMIT) records.removeFirst()
        }
    }
}
