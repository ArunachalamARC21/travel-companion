package com.travelassistant.data

import com.travelassistant.core.Preferences
import com.travelassistant.core.Vehicle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PreferencesRepositoryTest {
    private class FakeDao : PreferencesDao {
        private val row = MutableStateFlow<PreferencesEntity?>(null)
        override fun observe() = row
        override suspend fun upsert(row: PreferencesEntity) {
            this.row.value = row
        }
    }

    @Test
    fun emitsDefaultUntilSavedThenTheSavedValue() = runTest {
        val repository = RoomPreferencesRepository(FakeDao())
        assertEquals(Preferences.DEFAULT, repository.preferences.first())

        val changed = Preferences.DEFAULT.copy(
            vehicle = Vehicle.CAR,
            likes = listOf("waterfalls, \"quiet\" ones"),
            avoid = emptyList(),
        )
        repository.save(changed)

        assertEquals(changed, repository.preferences.first())
    }
}
