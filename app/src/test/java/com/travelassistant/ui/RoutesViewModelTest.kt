package com.travelassistant.ui

import com.travelassistant.core.PlaceList
import com.travelassistant.core.Stop
import com.travelassistant.data.kmAlong
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import com.travelassistant.core.Drive
import com.travelassistant.core.Extras
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.RouteStop
import com.travelassistant.core.TownSearch
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Via
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoutesViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val stop = RouteStop("Dam", "Dam or reservoir", GeoPoint(11.0, 76.5), 20.0, 0.1, why = "Checked")
    private val plain = RouteStop("Joshy", "Viewpoint", GeoPoint(11.0, 76.6), 30.0, 0.1)
    private val inTown = RouteStop("Fort", "Fort", GeoPoint(10.8, 76.6), 50.0, 1.0)
    private val option = RouteOption(
        50.0, 90, listOf(GeoPoint(11.0, 76.9), GeoPoint(10.8, 76.6)), emptyList(),
        famous = listOf(stop), stops = listOf(plain), endPlaces = listOf(inTown),
    )
    private val driven = mutableListOf<List<Via>>()

    private val planner = object : RoutePlanner {
        override suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras) =
            Result.success(RoutePlan(listOf(option), verdict = ""))

        override suspend fun drive(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, via: List<Via>): Result<Drive> {
            driven += via
            return Result.success(Drive(60.0, 120, emptyList()))
        }
    }

    private val saved = object : PlaceList {
        override val places = MutableStateFlow(listOf(Stop("Lake", GeoPoint(11.4, 76.7))))
        override fun update(change: (List<Stop>) -> List<Stop>) {
            places.value = change(places.value)
        }
    }

    private fun model(): RoutesViewModel {
        val preferences = FakePreferencesRepository()
        val resolver = OriginResolver(preferences, FakeLocationProvider(GeoPoint(11.0, 76.9)), Manager())
        val towns = object : TownSearch {
            override suspend fun search(query: String, anyPlace: Boolean) = emptyList<PlanFrom.Town>()
        }
        return RoutesViewModel(planner, resolver, PlanHolder(), towns, preferences, myPlaces = saved)
    }

    @Test
    fun aPlaceAddedToTheTripIsDrivenThroughEvenFarOffAndSurvivesPlanningAgain() = runTest {
        val model = model()
        model.open(Destination("Malampuzha", GeoPoint(10.8, 76.6)))
        model.find(permissionGranted = false, locationOn = false)
        advanceUntilIdle()
        assertTrue(model.state.value.mine.isEmpty())

        model.include("Lake")
        advanceUntilIdle()
        assertTrue(model.state.value.chosen.any { it.name == "Lake" })
        assertTrue(driven.last().any { it.point == GeoPoint(11.4, 76.7) })

        model.find(permissionGranted = false, locationOn = false)
        advanceUntilIdle()
        assertTrue("Lake" in model.state.value.applied)

        model.tick("Lake")
        assertTrue(model.state.value.chosen.none { it.name == "Lake" })
    }

    @Test
    fun aPlaceOffTheRoadIsTimedWhereTheDrivenRoadReachesIt() {
        val there = listOf(GeoPoint(11.0, 76.9), GeoPoint(11.0, 76.8), GeoPoint(11.4, 76.7), GeoPoint(10.8, 76.6))
        assertTrue(kmAlong(there, GeoPoint(11.4, 76.7)) > 40.0)
    }

    @Test
    fun allPlacesAreOneListInRoadOrderAndTaggedByTrust() {
        val places = routePlaces(option, emptyList(), "Start", "End")
        assertEquals(listOf("Dam", "Joshy", "Fort"), places.map { it.stop.name })
        assertEquals(listOf("time not verified", "not verified", "not verified"), places.map { it.tag })
    }

    @Test
    fun suggestedStopsAreTickedAndRecalculatedOnlyOnOk() = runTest {
        val model = model()
        model.open(Destination("Malampuzha", GeoPoint(10.8, 76.6)))
        model.find(permissionGranted = false, locationOn = false)
        advanceUntilIdle()
        // Places on the way are ticked for you; ones in town are not.
        assertEquals(setOf("Dam"), model.state.value.applied)
        assertEquals(1, driven.size)

        model.tick("Fort")
        advanceUntilIdle()
        assertEquals(1, driven.size)
        model.recalculate()
        advanceUntilIdle()
        assertEquals(listOf(stop.point, inTown.point), driven.last().filter { it.isStop }.map { it.point })

        model.tick("Fort")
        model.tick("Dam")
        model.recalculate()
        advanceUntilIdle()
        assertNull(model.state.value.drive)
        assertEquals(2, driven.size)
    }
}
