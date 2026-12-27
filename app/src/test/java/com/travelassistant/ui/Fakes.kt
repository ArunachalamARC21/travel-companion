package com.travelassistant.ui

import com.travelassistant.core.Fix
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.LocationProvider
import com.travelassistant.core.Preferences
import com.travelassistant.core.PreferencesRepository
import com.travelassistant.core.SuggestionRepository
import com.travelassistant.core.SuggestionResult
import com.travelassistant.core.RankedBy
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow

class FakePreferencesRepository : PreferencesRepository {
    override val preferences = MutableStateFlow(Preferences.DEFAULT)
    var failSave = false

    override suspend fun save(p: Preferences) {
        if (failSave) throw IllegalStateException("disk")
        preferences.value = p
    }
}

class FakeSuggestionRepository : SuggestionRepository {
    var result: Result<SuggestionResult> =
        Result.success(SuggestionResult(emptyList(), RankedBy.ON_PHONE, null))
    val origins = mutableListOf<GeoPoint>()

    override suspend fun suggest(origin: GeoPoint, prefs: Preferences): Result<SuggestionResult> {
        origins += origin
        return result
    }
}

class FakeLocationProvider(var location: GeoPoint? = null) : LocationProvider {
    var hang = false
    var fail = false

    var accuracyM: Float? = 10f
    var calls = 0

    override suspend fun current(): Fix? {
        calls++
        if (hang) awaitCancellation()
        if (fail) throw SecurityException("no permission")
        return location?.let { Fix(it, accuracyM) }
    }
}
