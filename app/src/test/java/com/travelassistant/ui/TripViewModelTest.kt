package com.travelassistant.ui

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.OfflineFiles
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.Extras
import com.travelassistant.core.RoutePlanner
import com.travelassistant.core.Stop
import com.travelassistant.core.Trip
import com.travelassistant.core.TripStore
import com.travelassistant.core.Vehicle
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TripViewModelTest {

    private val store = object : TripStore {
        override val trip = MutableStateFlow(Trip())
        override fun update(change: (Trip) -> Trip) {
            trip.value = change(trip.value)
        }
    }
    private var failRoutes = false
    private var failMap = false
    private var covered = emptyList<GeoPoint>()

    private val planner = object : RoutePlanner {
        override suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras): Result<RoutePlan> {
            if (failRoutes) return Result.failure(Exception("no"))
            val fast = RouteOption(10.0, 20, listOf(from, to), emptyList())
            return Result.success(RoutePlan(listOf(fast, fast.copy(km = 12.0)), quieter = 1, verdict = ""))
        }
    }
    private val files = object : OfflineFiles {
        override val mapPath = "map"
        override suspend fun saveMap(points: List<GeoPoint>, progress: (Float) -> Unit): Result<Unit> {
            covered = points
            return if (failMap) Result.failure(Exception("No map")) else Result.success(Unit)
        }
        override fun mapBytes() = 1L
        override fun roadBytes() = 0L
        override suspend fun importRoads(source: () -> InputStream) = Result.success(Unit)
    }

    private val start = GeoPoint(1.0, 2.0)
    private val stops = listOf(Stop("A", GeoPoint(3.0, 4.0)), Stop("B", GeoPoint(5.0, 6.0)))

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = TripViewModel(
        store, planner, files,
        OriginResolver(FakePreferencesRepository(), FakeLocationProvider(start), Manager()), PlanHolder(),
    ).also { vm -> stops.forEach(vm::add) }

    @Test
    fun savesTheQuieterRouteForEachLegAndThenTheMap() = runTest {
        val vm = viewModel()
        vm.saveForOffline(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        val trip = store.trip.value
        assertEquals(listOf(12.0, 12.0), trip.legs.map { it.km })
        assertEquals(start, trip.start)
        assertTrue(trip.mapSaved)
        assertTrue(covered.containsAll(stops.map { it.point } + start))
    }

    @Test
    fun theMapIsStillSavedWhenRoutesFail() = runTest {
        failRoutes = true
        val vm = viewModel()
        vm.saveForOffline(true, true)
        advanceUntilIdle()
        assertTrue(store.trip.value.mapSaved)
        assertTrue("not every route" in vm.state.value.message!!)
    }

    @Test
    fun saveAgainWithoutAConnectionKeepsTheWorkingTrip() = runTest {
        val vm = viewModel()
        vm.saveForOffline(true, true)
        advanceUntilIdle()
        val saved = store.trip.value
        failRoutes = true
        failMap = true
        vm.saveForOffline(true, true)
        advanceUntilIdle()
        assertEquals(saved, store.trip.value)
        assertTrue("was kept" in vm.state.value.message!!)
    }

    @Test
    fun nothingIsSavedFromAGuessedStart() = runTest {
        val vm = viewModel()
        vm.saveForOffline(permissionGranted = false, locationOn = false)
        advanceUntilIdle()
        assertTrue(store.trip.value.legs.isEmpty())
        assertFalse(store.trip.value.mapSaved)
        assertTrue("couldn't be read" in vm.state.value.message!!)
    }

    @Test
    fun aFailedMapIsSaidAndNotMarkedSaved() = runTest {
        failMap = true
        val vm = viewModel()
        vm.saveForOffline(true, true)
        advanceUntilIdle()
        assertFalse(store.trip.value.mapSaved)
        assertEquals("No map", vm.state.value.message)
    }
}
