package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import com.travelassistant.core.TemporaryException
import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Fake replies only. */
class OverpassPlacesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()
    private val origin = GeoPoint(11.0168, 76.9558)
    private var time = 0L
    private val likes = Preferences.DEFAULT.likes

    private val reply = """{"elements":[
        {"type":"node","id":1,"lat":11.1,"lon":77.0,"tags":{"name":"Aruvi","name:en":"Monkey Falls","waterway":"waterfall"}},
        {"type":"way","id":2,"center":{"lat":11.2,"lon":76.9},"tags":{"name":"Aliyar Dam","waterway":"dam"}},
        {"type":"node","id":3,"lat":11.2,"lon":76.9,"tags":{"waterway":"dam"}},
        {"type":"node","id":4,"lat":11.2,"lon":76.9,"tags":{"name":"KFC Coonoor","amenity":"fast_food"}}
    ]}"""

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private val cacheDir: File by lazy { folder.newFolder() }

    private fun places(): OverpassPlaces {
        val cache = FilePlaceCache(cacheDir)
        return OverpassPlaces(server.url("/"), OkHttpClient(), cache, { System.currentTimeMillis() + time }, pauseMs = 0)
    }

    private fun enqueue(code: Int, body: String) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    /** A circle small enough to be one square of the grid. */
    private suspend fun search(from: GeoPoint = origin, words: List<String> = likes, radiusKm: Double = 20.0) =
        places().wide(from, words, radiusKm)

    @Test
    fun readsNodesAndWaysAndSkipsUnnamed() = runBlocking {
        enqueue(200, reply)
        val found = search().places

        assertEquals(listOf("node/1", "way/2"), found.map { it.id })
        assertEquals("Monkey Falls", found[0].name)
        assertEquals(listOf("waterfall"), found[0].types)
        assertTrue(found[0].distanceKm in 9.0..11.0)
        val request = server.takeRequest()
        assertTrue(request.headers["User-Agent"]!!.startsWith("TravelCompanion"))
    }

    @Test
    fun savedReplyIsReusedUntilItIsOld() = runBlocking {
        enqueue(200, reply)
        search()
        assertEquals(2, search(GeoPoint(11.02, 76.96)).places.size)
        assertEquals(1, server.requestCount)

        time = 8L * 24 * 60 * 60 * 1000
        enqueue(429, "")
        val old = search()
        assertEquals(2, old.places.size)
        assertEquals(false, old.partial)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun exactPositionIsNotSent() = runBlocking {
        enqueue(200, reply)
        search(GeoPoint(11.016789, 76.955812))
        val sent = server.takeRequest().body!!.utf8()
        assertTrue("11.016" !in sent && "76.955" !in sent)
    }

    @Test
    fun aWideSearchIsAskedInPartsAndSaysWhenSomeAreMissing() = runBlocking {
        val squares = squares(GeoPoint(11.0, 77.0), 360.0)
        assertTrue(squares.size in 4..12)
        enqueue(200, reply)
        repeat(2) { enqueue(429, "") }

        val found = search(radiusKm = 350.0)
        assertTrue(found.partial)
        assertEquals(1, found.read)
        assertEquals(squares.size, found.parts)
        // It stops asking after two failures in a row.
        assertEquals(3, server.requestCount)
    }

    @Test
    fun unfinishedSearchIsNotSaved() = runBlocking {
        enqueue(200, """{"elements":[],"remark":"runtime error: Query timed out"}""")
        val error = runCatching { search() }.exceptionOrNull()
        assertTrue(error is TemporaryException)
        assertEquals(0, cacheDir.listFiles()!!.size)
    }

    @Test
    fun damagedSavedReplyIsDownloadedAgain() = runBlocking {
        enqueue(200, reply)
        search()
        cacheDir.listFiles()!!.single().writeText("""{"elem""")

        enqueue(200, reply)
        assertEquals(2, search().places.size)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun otherLikesAreSearchedFor() = runBlocking {
        enqueue(200, reply)
        search(words = listOf("temples"))
        assertTrue("place_of_worship" in java.net.URLDecoder.decode(server.takeRequest().body!!.utf8(), "UTF-8"))
    }
}
