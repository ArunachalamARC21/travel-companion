package com.travelassistant.ui

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.OriginResolver
import com.travelassistant.core.PlanFrom
import com.travelassistant.core.PlanHolder
import com.travelassistant.core.Preferences
import com.travelassistant.core.StartKind
import com.travelassistant.core.Vehicle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SuggestionsViewModelTest {

    private val preferences = FakePreferencesRepository()
    private val suggestions = FakeSuggestionRepository()
    private val location = FakeLocationProvider()
    private val plan = PlanHolder()

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = SuggestionsViewModel(
        preferences, suggestions, OriginResolver(preferences, location, Manager()), plan,
    )

    @Test
    fun nothingIsRequestedUntilAsked() = runTest {
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(suggestions.origins.isEmpty())
        assertNull(vm.state.value.origin)
    }

    @Test
    fun everyTapReadsThePositionAgain() = runTest {
        location.location = GeoPoint(1.0, 2.0)
        val vm = viewModel()
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        location.location = GeoPoint(3.0, 4.0)
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        assertEquals(listOf(GeoPoint(1.0, 2.0), GeoPoint(3.0, 4.0)), suggestions.origins)
        assertEquals(StartKind.GPS, vm.state.value.origin!!.kind)
    }

    @Test
    fun saysWhenHomeBaseWasUsed() = runTest {
        val vm = viewModel()
        vm.suggest(permissionGranted = false, locationOn = false)
        advanceUntilIdle()
        assertEquals(listOf(Preferences.DEFAULT.homeLocation), suggestions.origins)
        assertEquals(StartKind.HOME_NO_PERMISSION, vm.state.value.origin!!.kind)
    }

    @Test
    fun searchesFromTheChosenTown() = runTest {
        plan.from.value = PlanFrom.Town("Ooty", "Nilgiris", GeoPoint(11.41, 76.7))
        val vm = viewModel()
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        assertEquals(listOf(GeoPoint(11.41, 76.7)), suggestions.origins)
    }

    @Test
    fun choosingAVehicleSavesItAndClearsOldResults() = runTest {
        val vm = viewModel()
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        vm.chooseVehicle(Vehicle.CAR)
        advanceUntilIdle()
        assertNull(vm.state.value.result)
        assertEquals(Vehicle.CAR, preferences.preferences.value.vehicle)
    }

    @Test
    fun ignoresSecondCallWhileLoading() = runTest {
        val vm = viewModel()
        vm.suggest(permissionGranted = true, locationOn = true)
        assertTrue(vm.state.value.loading)
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        assertEquals(1, suggestions.origins.size)
    }

    @Test
    fun showsErrorThenRecoversOnRetry() = runTest {
        val success = suggestions.result
        suggestions.result = Result.failure(Exception("No network"))
        val vm = viewModel()
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        assertEquals("No network", vm.state.value.error)
        assertFalse(vm.state.value.loading)

        suggestions.result = success
        vm.suggest(permissionGranted = true, locationOn = true)
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertNotNull(vm.state.value.result)
    }
}
