package com.travelassistant.ui

import com.travelassistant.core.Preferences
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreferencesViewModelTest {

    private val repository = FakePreferencesRepository()

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun loadsStoredPreferences() = runTest {
        val vm = PreferencesViewModel(repository)
        advanceUntilIdle()
        assertEquals("city riding", vm.form.avoid)
        assertEquals("New Delhi", vm.form.homeBase)
    }

    @Test
    fun newEmissionDoesNotOverwriteEdits() = runTest {
        val vm = PreferencesViewModel(repository)
        advanceUntilIdle()
        vm.edit(vm.form.copy(likes = "hills, "))
        repository.preferences.value = Preferences.DEFAULT.copy(vehicle = Vehicle.CAR)
        advanceUntilIdle()
        assertEquals("hills, ", vm.form.likes)

        vm.discard()
        assertEquals(Vehicle.CAR, vm.form.vehicle)
    }

    @Test
    fun saveParsesCommaSeparatedText() = runTest {
        val vm = PreferencesViewModel(repository)
        advanceUntilIdle()
        vm.edit(vm.form.copy(vehicle = Vehicle.CAR, likes = " hills , ,waterfalls,"))
        vm.save()
        advanceUntilIdle()
        assertEquals(listOf("hills", "waterfalls"), repository.preferences.value.likes)
        assertEquals(Vehicle.CAR, repository.preferences.value.vehicle)
        assertEquals("Saved", vm.message)
    }

    @Test
    fun savingKeepsAVehicleChosenElsewhere() = runTest {
        val vm = PreferencesViewModel(repository)
        advanceUntilIdle()
        vm.edit(vm.form.copy(likes = "hills"))
        repository.preferences.value = Preferences.DEFAULT.copy(vehicle = Vehicle.CAR)
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()
        assertEquals(Vehicle.CAR, repository.preferences.value.vehicle)
    }

    @Test
    fun failedSaveKeepsEdits() = runTest {
        repository.failSave = true
        val vm = PreferencesViewModel(repository)
        advanceUntilIdle()
        vm.edit(vm.form.copy(likes = "hills"))
        vm.save()
        advanceUntilIdle()
        assertEquals("hills", vm.form.likes)
        assertEquals("Could not save preferences.", vm.message)
    }
}
