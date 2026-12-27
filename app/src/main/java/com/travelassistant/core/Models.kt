package com.travelassistant.core

@kotlinx.serialization.Serializable
data class GeoPoint(val lat: Double, val lng: Double)

/** How a ride is routed. The user's own vehicles are [MyVehicle]s; ROUGH is a 4x4 with rough roads chosen. */
enum class Vehicle {
    SCOOTY, CAR, BIKE, ROUGH;

    val isCar: Boolean get() = this == CAR || this == ROUGH
}

data class Preferences(
    val vehicle: Vehicle,
    val likes: List<String>,
    val avoid: List<String>,
    /** Display name of the home base. */
    val homeBase: String,
    /** Used as the search origin when the current location is unavailable. */
    val homeLocation: GeoPoint,
    val usualSpots: List<String>,
    val listening: List<String>,
    /** Optional kinds of place. Chosen on screen, not saved. */
    val extras: Extras = Extras(),
    val reach: Reach = Reach(),
) {
    companion object {
        val DEFAULT = Preferences(
            vehicle = Vehicle.SCOOTY,
            likes = listOf("forest roads", "greenery", "short scenic day trips"),
            avoid = listOf("city riding"),
            homeBase = "New Delhi",
            homeLocation = GeoPoint(28.6139, 77.2090),
            usualSpots = emptyList(),
            listening = listOf("music while riding", "talking while riding"),
        )
    }
}

/** A place found by search, before ranking. */
data class Candidate(
    val id: String,
    val name: String,
    val location: GeoPoint,
    val types: List<String>,
    val address: String,
    /** Straight-line distance from the search origin. */
    val distanceKm: Double,
    /** A rough measure of how well known the place is, from what the map records about it. */
    val fame: Int = 0,
    /** True if the place has its own Wikipedia article. */
    val notable: Boolean = false,
    /** What the map says it charges, if anything. */
    val fee: String? = null,
    /** Opening hours as the map writes them. */
    val hours: String? = null,
)

/** Kinds of place shown only when switched on. */
data class Extras(val heritage: Boolean = false, val mustSee: Boolean = false)

/** What the road network says about reaching a place. A field is null when it is not known. */
data class RoadInfo(
    val km: Double? = null,
    val minutes: Int? = null,
    /** How far the nearest car road is from the place. */
    val carRoadGapKm: Double? = null,
)

data class Suggestion(
    val place: Candidate,
    val reason: String,
    /** What kind of place this is, in words. */
    val kind: String = "",
    /** Fit with the preferences in percent, when Gemini scored it. */
    val fit: Int? = null,
    val road: RoadInfo? = null,
)

enum class RankedBy { GEMINI, ON_PHONE }

data class SuggestionResult(
    val items: List<Suggestion>,
    val rankedBy: RankedBy,
    /** Short message for the user, e.g. why on-phone ranking was used. */
    val note: String?,
    /** Filled when the Heritage switch is on. */
    val heritage: List<Suggestion> = emptyList(),
    /** Famous temples and landmarks, filled when Must-not-miss is on. */
    val mustSee: List<Suggestion> = emptyList(),
)
