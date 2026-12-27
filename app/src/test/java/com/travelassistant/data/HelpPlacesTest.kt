package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.HelpKind
import com.travelassistant.core.Manager
import java.io.File
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HelpPlacesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val server = MockWebServer()

    @Before
    fun setUp() = server.start()

    @After
    fun tearDown() = server.close()

    private val road = listOf(GeoPoint(11.0, 76.9), GeoPoint(11.0, 77.0))

    private val reply = """{"elements":[
        {"type":"node","id":1,"lat":11.01,"lon":76.95,"tags":{"amenity":"fuel","phone":"+91 1; +91 2"}},
        {"type":"node","id":2,"lat":11.0,"lon":76.92,"tags":{"shop":"car_repair","name":"Raja Puncture Works"}},
        {"type":"way","id":3,"center":{"lat":11.0,"lon":76.93},"tags":{"shop":"motorcycle_repair","name":"Bike Point"}},
        {"type":"node","id":4,"lat":11.2,"lon":76.95,"tags":{"amenity":"fuel","name":"Too far"}},
        {"type":"node","id":5,"lat":11.0,"lon":76.94,"tags":{"name":"Tyre Museum Road"}},
        {"type":"node","id":6,"lat":11.0,"lon":76.94,"tags":{"amenity":"cafe","name":"Cafe"}}]}"""

    private fun store(file: File) = MapHelp(file, server.url("/"), OkHttpClient(), Manager(), now = { 7 })

    @Test
    fun placesNearTheRoadAreSavedAndReadBackWithoutTheServer() = runBlocking {
        server.enqueue(MockResponse.Builder().body(reply).build())
        val file = File(folder.root, "help.json")
        assertEquals(4, store(file).download(listOf(road)).getOrThrow())
        val saved = store(file).help.value
        assertEquals(7L, saved.savedAtMs)
        val petrol = saved.places.single { it.kind == HelpKind.PETROL }
        assertEquals("Petrol bunk" to "+91 1", petrol.name to petrol.phone)
        assertNull(saved.places.first { it.name == "Bike Point" }.phone)
        assertEquals(HelpKind.PUNCTURE, saved.places.first { it.name == "Raja Puncture Works" }.kind)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aFailedSearchKeepsWhatWasSaved() = runBlocking {
        server.enqueue(MockResponse.Builder().body(reply).build())
        server.enqueue(MockResponse.Builder().code(400).build())
        val help = store(File(folder.root, "help.json"))
        help.download(listOf(road))
        assertTrue(help.download(listOf(road)).isFailure)
        assertEquals(4, help.help.value.places.size)
    }

    @Test
    fun theNearestComeFirstWithADirection() {
        val here = GeoPoint(11.0, 76.91)
        val near = nearestHelp(parseHelp(reply), here, HelpKind.PETROL)
        assertEquals("Petrol bunk", near.first().first.name)
        assertEquals("east", compassWord(GeoPoint(11.0, 76.9), GeoPoint(11.0, 77.0)))
        assertEquals("south-west", compassWord(here, GeoPoint(10.9, 76.81)))
    }

    @Test
    fun onlyRoundedBoxesLeaveThePhone() {
        val query = helpQuery(listOf(listOf(GeoPoint(11.01234, 76.95678), GeoPoint(11.02345, 76.96789))))
        assertTrue("(10.9,76.9,11.1,77.1)" in query)
        assertTrue("11.01234" !in query)
    }
}
