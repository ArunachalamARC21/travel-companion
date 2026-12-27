package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.Preferences
import com.travelassistant.core.RankedBy
import com.travelassistant.core.Reach
import com.travelassistant.core.SuggestionResult
import com.travelassistant.core.Vehicle
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The whole chain against fake replies; nothing here reaches a real service. */
class SuggestionRepositoryTest {
    private val server = MockWebServer()
    private val cache = MemoryCache()
    private val manager = Manager()
    private val placeRequests = CopyOnWriteArrayList<RecordedRequest>()
    private val models = CopyOnWriteArrayList<String>()
    private var placesCode = 200
    private var failingModels = emptySet<String>()
    private var routingCode = 200
    /** Road km to the place with each index; the server answers in the order asked. */
    private var roadKm: (Int) -> Double = { 40.0 }
    private val origin = GeoPoint(11.0168, 76.9558)

    private val names = listOf(
        "Monkey Falls", "Aliyar Dam", "Loam View Point", "Top Falls", "Upper Dam", "Green Hills", "Bird Falls",
    )

    private fun placesJson() = names.withIndex().joinToString(",", "{\"elements\":[", "]}") { (i, name) ->
        """{"type":"node","id":$i,"lat":${11.3 + i * 0.05},"lon":76.9,"tags":{"name":"$name","tourism":"viewpoint"}}"""
    }

    private fun scoresJson() = (1..names.size).joinToString(",", "{\"answers\":{", "}}") {
        """"p${it}_fit":{"score":2.4},"p${it}_green":{"noul":0.9}"""
    }

    private fun matrixJson(body: String): String {
        // Targets are sent as latitudes 11.30, 11.35, ... so the place index can be read back.
        val targets = body.substringAfter("\"targets\"").substringBefore("]")
        val cells = Regex("\"lat\":([0-9.]+)").findAll(targets).map {
            val index = Math.round((it.groupValues[1].toDouble() - 11.3) / 0.05).toInt()
            """{"distance":${roadKm(index)},"time":3600}"""
        }.joinToString(",")
        return """{"sources_to_targets":[[$cells]]}"""
    }

    private fun reply(code: Int, body: String) = MockResponse.Builder().code(code).body(body).build()

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                if (path.endsWith("sources_to_targets")) return reply(routingCode, matrixJson(request.body!!.utf8()))
                if (path.endsWith("locate")) return reply(routingCode, "[]")
                if (path.endsWith("interpreter")) {
                    placeRequests += request
                    return reply(placesCode, placesJson())
                }
                val body = request.body!!.utf8()
                val model = listOf(DECISION_MODEL, BACKUP_DECISION_MODEL).first { "\"$it\"" in body }
                models += model
                return if (model in failingModels) reply(429, "") else reply(200, scoresJson())
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.close()

    private fun suggest(
        key: String = "test-key",
        prefs: Preferences = Preferences.DEFAULT,
    ): Result<SuggestionResult> = runBlocking {
        val client = OkHttpClient()
        DefaultSuggestionRepository(
            OverpassPlaces(server.url("/"), client, cache, pauseMs = 0),
            DecisionsScorer(key, server.url("/"), client, cache),
            RoadCheck(ValhallaClient(server.url("/"), client, cache, Throttle(0)), manager),
            manager,
        ).suggest(origin, prefs)
    }

    private fun assertFive(result: SuggestionResult, rankedBy: RankedBy) {
        assertEquals(5, result.items.map { it.place.id }.distinct().size)
        assertTrue(result.items.all { it.reason.isNotBlank() })
        assertEquals(rankedBy, result.rankedBy)
    }

    @Test
    fun suggestsFivePlacesWithTheMainModel() {
        assertFive(suggest().getOrThrow(), RankedBy.GEMINI)
        assertEquals(listOf(DECISION_MODEL), models)
        assertTrue(manager.log.all { it.ok })
    }

    @Test
    fun repeatingTheSameRequestSendsNothing() {
        val first = suggest().getOrThrow()
        val asked = placeRequests.size
        val second = suggest().getOrThrow()

        assertEquals(first, second)
        assertEquals(asked, placeRequests.size)
        assertEquals(1, models.size)
    }

    @Test
    fun backupModelIsUsedWhenTheMainOneFails() {
        failingModels = setOf(DECISION_MODEL)
        assertFive(suggest().getOrThrow(), RankedBy.GEMINI)
        assertEquals(listOf(DECISION_MODEL, BACKUP_DECISION_MODEL), models)
    }

    @Test
    fun ranksOnPhoneWhenBothModelsFail() {
        failingModels = setOf(DECISION_MODEL, BACKUP_DECISION_MODEL)
        val result = suggest().getOrThrow()
        assertFive(result, RankedBy.ON_PHONE)
        assertTrue(result.note!!.contains("on your phone"))
    }

    @Test
    fun noKeyMeansNoScoringRequest() {
        assertFive(suggest(key = "").getOrThrow(), RankedBy.ON_PHONE)
        assertTrue(models.isEmpty())
    }

    @Test
    fun scootyAndCarGetDifferentPlacesAndSayWhy() {
        // The first five places are far by road and the last two near.
        roadKm = { if (it < 2) 150.0 + it else 30.0 + it }
        val scooty = suggest().getOrThrow()
        val car = suggest(prefs = Preferences.DEFAULT.copy(vehicle = Vehicle.CAR)).getOrThrow()

        assertTrue(scooty.items.none { it.road!!.km!! > 80 })
        assertTrue(car.items.map { it.place.id }.containsAll(listOf("node/0", "node/1")))
        assertTrue(scooty.items.all { "scooty" in it.reason })
        assertTrue(car.items.all { "car" in it.reason })
    }

    @Test
    fun stillSuggestsWhenRoutingIsDown() {
        routingCode = 400
        val result = suggest().getOrThrow()
        assertFive(result, RankedBy.GEMINI)
        assertTrue(result.note!!.contains("estimated"))
    }

    @Test
    fun placeSearchFailureWithNothingSavedGivesAClearMessage() {
        placesCode = 400
        val message = suggest().exceptionOrNull()!!.message!!
        assertTrue(message.startsWith("Couldn't search for places"))
        assertEquals(2, placeRequests.size)
    }

    @Test
    fun placesThatDoNotFitTheTimeAreLeftOutAndSaid() {
        // 40 km by road on a scooty is 80 minutes each way, plus the stop.
        val short = suggest(prefs = Preferences.DEFAULT.copy(reach = Reach(150.0, hours = 2.0))).getOrThrow()
        assertTrue(short.items.isEmpty())
        assertTrue(short.note!!.contains("don't fit your 2 h"))
    }

}
