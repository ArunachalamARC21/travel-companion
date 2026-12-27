package com.travelassistant.core

import kotlinx.coroutines.flow.Flow

interface PreferencesRepository {
    /** Emits Preferences.DEFAULT until the user saves something. */
    val preferences: Flow<Preferences>
    suspend fun save(p: Preferences)
}

interface LocationProvider {
    /** A new reading, not a saved one. Null if none is available. Foreground use only. */
    suspend fun current(): Fix?
}

interface SuggestionRepository {
    /** Failure messages are safe to show to the user and never contain keys. */
    suspend fun suggest(origin: GeoPoint, prefs: Preferences): Result<SuggestionResult>
}

interface TownSearch {
    /**
     * Towns in India matching [query], or any kind of place with [anyPlace]. Call only when the user
     * submits a search.
     */
    suspend fun search(query: String, anyPlace: Boolean = false): List<PlanFrom.Town>
}
