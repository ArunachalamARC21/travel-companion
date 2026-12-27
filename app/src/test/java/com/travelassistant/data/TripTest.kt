package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.Extras
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.Stop
import com.travelassistant.core.Trip
import com.travelassistant.core.Vehicle
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val a = Stop("Falls", GeoPoint(11.0, 76.9))
    private val b = Stop("Dam", GeoPoint(11.1, 76.8))
    private val leg = RouteOption(10.0, 20, listOf(a.point, b.point), listOf("Head north"))

    @Test
    fun aSavedTripIsStillThereAfterRestarting() {
        val file = File(folder.root, "trip.json")
        FileTripStore(file).update { it.add(a).copy(legs = listOf(leg), start = b.point, mapAround = listOf(a.point, b.point)) }
        val again = FileTripStore(file).trip.value
        assertEquals(listOf(a), again.stops)
        assertEquals(leg, again.legs.single())
        assertTrue(again.mapSaved)
    }

    @Test
    fun aDamagedFileMeansAnEmptyTrip() {
        val file = folder.newFile("trip.json").apply { writeText("{not json") }
        assertEquals(Trip(), FileTripStore(file).trip.value)
    }

    @Test
    fun aSavedDriveKeepsItsStartWhenStopsAreEdited() {
        val start = Stop("Coimbatore", GeoPoint(11.0, 77.0))
        val saved = Trip().add(Stop("Old", b.point)).replacedBy(start, listOf(a), b, listOf(start.point, b.point))
        assertEquals(listOf(a, b), saved.stops)
        assertEquals(start, saved.from)
        assertEquals(start, saved.moveUp(1).from)
        assertEquals(start, saved.remove(0).remove(0).from)
        assertEquals(start, saved.add(Stop("More", a.point)).from)
        assertEquals(null, saved.withoutStart().from)
    }

    @Test
    fun changingTheStopsDropsTheOldRoutes() {
        val trip = Trip().add(a).add(b).copy(legs = listOf(leg), mapAround = listOf(a.point, b.point))
        assertEquals(listOf(b, a), trip.moveUp(1).stops)
        assertTrue(trip.moveUp(1).legs.isEmpty())
        assertEquals(trip, trip.add(a))
    }

    @Test
    fun theSavedMapStaysUsableWhileItCoversTheTrip() {
        val trip = Trip().add(a).add(b).copy(mapAround = listOf(a.point, b.point))
        assertTrue(trip.remove(0).mapSaved)
        assertTrue(trip.moveUp(1).mapSaved)
        assertFalse(trip.add(Stop("Far", GeoPoint(12.0, 77.5))).mapSaved)
    }

    private class Fixed(val result: Result<RoutePlan>) : RoutePlanner {
        var calls = 0
        override suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras) =
            result.also { calls++ }
    }

    private fun plan(online: Fixed, offline: Fixed?) =
        runBlocking { FallbackPlanner(online) { offline }.plan(a.point, b.point, Vehicle.CAR) }

    private val good = Result.success(RoutePlan(listOf(leg), verdict = "One road."))
    private val bad = Result.failure<RoutePlan>(Exception("No network"))

    @Test
    fun thePhoneIsUsedOnlyWhenTheServerFails() {
        val offline = Fixed(good)
        assertEquals("One road.", plan(Fixed(good), offline).getOrThrow().verdict)
        assertEquals(0, offline.calls)

        assertEquals("Worked out on your phone. One road.", plan(Fixed(bad), offline).getOrThrow().verdict)
        assertEquals("No network", plan(Fixed(bad), null).exceptionOrNull()!!.message)
        assertTrue("doesn't cover" in plan(Fixed(bad), Fixed(bad)).exceptionOrNull()!!.message!!)
    }

    @Test
    fun onlyARoadFileIsAccepted() {
        fun tar(name: String) = folder.newFile().apply {
            val header = ByteArray(1024)
            name.toByteArray().copyInto(header)
            "ustar".toByteArray().copyInto(header, 257)
            writeBytes(header)
        }
        assertTrue(looksLikeRoadFile(tar("index.bin")))
        assertTrue(looksLikeRoadFile(tar("2/000/727/412.gph")))
        assertFalse(looksLikeRoadFile(tar("photo.jpg")))
        assertFalse(looksLikeRoadFile(folder.newFile().apply { writeText("hello") }))
    }
}
