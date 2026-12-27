package com.travelassistant.data

import com.travelassistant.core.Candidate

/** Entries that are on the map but are not places to visit. */
internal val NOISE = Regex(
    "\\b(check ?dam|esz|buffer|proposed|entrance|check ?post|ticket counter|abandoned)\\b",
    RegexOption.IGNORE_CASE,
)

/** The same name this close together is one place mapped more than once. */
private const val SAME_PLACE_KM = 3.0

/** Keeps real places within the radius, each once. */
internal fun filterPlaces(places: List<Candidate>, radiusKm: Double = RADIUS_KM): List<Candidate> {
    val kept = mutableListOf<Candidate>()
    for (place in places.sortedBy { it.distanceKm }) {
        if (place.distanceKm > radiusKm || NOISE.containsMatchIn(place.name)) continue
        val duplicate = kept.any {
            it.id == place.id || (it.name.trim().equals(place.name.trim(), ignoreCase = true) &&
                distanceKm(it.location, place.location) < SAME_PLACE_KM)
        }
        if (!duplicate) kept += place
    }
    return kept
}
