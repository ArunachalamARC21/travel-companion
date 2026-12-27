package com.travelassistant.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class HelpKind(val title: String) {
    PETROL("Petrol bunks"), CHARGING("Charging points"), PUNCTURE("Puncture and tyre shops"), MECHANIC("Mechanics")
}

/** Somewhere to get help on the road, as the map records it. */
@Serializable
data class HelpPlace(
    val kind: HelpKind,
    val name: String,
    /** What the map calls it, such as "Motorcycle repair". */
    val detail: String,
    val point: GeoPoint,
    val phone: String? = null,
    /** For a fuel bunk: the map says it sells CNG, or says it has no diesel. */
    val cng: Boolean = false,
    val noDiesel: Boolean = false,
)

/** Help places saved for a trip, so they can be read with no connection. */
@Serializable
data class HelpData(val savedAtMs: Long = 0, val places: List<HelpPlace> = emptyList())

interface HelpStore {
    val help: StateFlow<HelpData>

    /** Saves what lies near [lines]. Returns how many places, or a failure whose message is safe to show. */
    suspend fun download(lines: List<List<GeoPoint>>): Result<Int>
}
