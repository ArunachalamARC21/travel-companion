package com.travelassistant.data

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NominatimTest {
    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private val towns by lazy { NominatimTowns(server.url("/"), OkHttpClient(), MemoryCache(), Throttle(0)) }

    @Test
    fun searchesIndiaOnlyIdentifiesItselfAndAsksOnce() = runBlocking {
        server.enqueue(
            MockResponse.Builder().body(
                """[{"name":"Udhagamandalam","display_name":"Udhagamandalam, Nilgiris, India","lat":"11.41","lon":"76.70"}]""",
            ).build(),
        )
        val first = towns.search("Ooty")
        val again = towns.search(" ooty ")

        assertEquals(first, again)
        assertEquals("Nilgiris, India", first.single().detail)
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("in", request.url.queryParameter("countrycodes"))
        assertTrue(request.headers["User-Agent"]!!.startsWith("TravelCompanion"))
    }

    @Test
    fun anEmptySearchSendsNothing() = runBlocking {
        assertTrue(towns.search("  ").isEmpty())
        assertEquals(0, server.requestCount)
    }
}
