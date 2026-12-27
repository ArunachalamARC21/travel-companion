package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import com.travelassistant.core.TemporaryException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Fake replies only. */
class DecisionsScorerTest {
    private val server = MockWebServer()
    private val places = listOf("Monkey Falls", "Aliyar Dam").mapIndexed { i, name ->
        Candidate("id$i", name, GeoPoint(11.4567, 77.1234), listOf("waterfall"), "Secret Street", 48.4)
    }

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private fun enqueue(code: Int, body: String) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun score() = runBlocking {
        DecisionsScorer("test-key", server.url("/"), OkHttpClient(), MemoryCache())
            .score(DECISION_MODEL, places, Preferences.DEFAULT, GeoPoint(11.0168, 76.9558))
    }

    @Test
    fun readsScoresAndSkipsUnansweredPlaces() {
        enqueue(200, """{"answers":{"p1_fit":{"score":2.4},"p1_green":{"noul":0.9}}}""")
        val scores = score()
        assertEquals(setOf("id0"), scores.keys)
        assertEquals(0.8, scores.getValue("id0").fit, 1e-9)
        assertEquals(0.9, scores.getValue("id0").green!!, 1e-9)
        assertNull(scores.getValue("id0").quiet)
    }

    @Test
    fun sendsKeyInHeaderAndNoCoordinatesOrAddresses() {
        enqueue(200, """{"answers":{"p1_fit":{"score":1}}}""")
        score()
        val request = server.takeRequest()
        val body = request.body!!.utf8()
        assertEquals("test-key", request.headers["x-goog-api-key"])
        assertTrue("test-key" !in request.url.toString())
        assertTrue("p2_trip" in body && DECISION_MODEL in body)
        // Measured from the rounded position (11.0, 77.0), not from the exact one.
        assertTrue("straightLineKm\\\":53" in body)
        listOf("11.45", "77.12", "Secret Street").forEach { assertTrue(it !in body) }
    }

    @Test
    fun quotaErrorIsTemporary() {
        enqueue(429, "")
        assertTrue(runCatching { score() }.exceptionOrNull() is TemporaryException)
    }

    @Test
    fun replyWithoutScoresIsRejected() {
        enqueue(200, """{"answers":{}}""")
        assertTrue(runCatching { score() }.exceptionOrNull() is IllegalStateException)
    }
}
