package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.Preferences

/** Which places belong to the default list and which to the optional switches. */
internal object PlaceKinds {

    /** Viewpoints, beaches, mountains and scenic spots. */
    private val SCENIC = setOf(
        "waterfall", "dam", "viewpoint", "picnic_site", "attraction", "nature_reserve",
        "national_park", "protected_area", "beach", "peak", "water",
    )

    private const val WORSHIP = "place_of_worship"

    fun isHeritage(place: Candidate): Boolean = place.types.any { it.startsWith("historic ") }

    /** A temple or landmark well enough known to have its own article. */
    fun isMustSee(place: Candidate): Boolean = place.notable &&
        (isHeritage(place) || place.types.any { it == WORSHIP || it == "attraction" || it == "museum" })

    /** Temples join the default list only for someone who lists them as a like. */
    fun isDefault(place: Candidate, prefs: Preferences): Boolean {
        if (place.types.any { it == WORSHIP }) return prefs.likes.any { "temple" in it.lowercase() }
        if (isHeritage(place) || place.types.any { it == "museum" }) return false
        return place.types.any { it in SCENIC }
    }

    /** The best known first, then the nearest. */
    fun best(places: List<Candidate>, count: Int): List<Candidate> =
        places.sortedWith(compareByDescending<Candidate> { it.fame }.thenBy { it.distanceKm }).take(count)

    fun word(place: Candidate): String = when {
        place.types.any { it == WORSHIP } -> "Temple or place of worship"
        isHeritage(place) -> place.types.first { it.startsWith("historic ") }
            .removePrefix("historic ").replace('_', ' ').replaceFirstChar { it.uppercase() }
        place.types.any { it == "museum" } -> "Museum"
        else -> "Landmark"
    }
}
