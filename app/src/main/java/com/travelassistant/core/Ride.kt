package com.travelassistant.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/** What the user told the app about one place. */
@Serializable
data class PlaceNote(
    /** Opening hours, in the form "09:00-17:00". */
    val hours: String? = null,
    /** Rupees spent there, apart from fuel. */
    val cost: Double? = null,
    val minutes: Int? = null,
    /** A rule the user knows about, in their own words. */
    val rule: String? = null,
)

/** The user's own figures for a ride. Nothing that isn't typed by the user has a value. */
@Serializable
data class RideSettings(
    val people: Int = 1,
    /** How far Explore looks, one way. */
    val radiusKm: Double = DEFAULT_RADIUS_KM,
    val hours: Double? = null,
    val budget: Double? = null,
    val minutesPerStop: Int = 30,
    val roundTrip: Boolean = true,
    /** Minutes after midnight that the ride starts. */
    val startMinute: Int = 7 * 60,
    val scootyKmPerLitre: Double? = null,
    val carKmPerLitre: Double? = null,
    val petrolPerLitre: Double? = null,
    /** Empty until the user changes a vehicle; see [garage]. */
    val vehicles: List<MyVehicle> = emptyList(),
    val vehicleId: String? = null,
    val prices: Map<Fuel, Double> = emptyMap(),
    /** Only asked of a 4x4. */
    val roughRoads: Boolean = false,
    /** By place name. */
    val notes: Map<String, PlaceNote> = emptyMap(),
) {
    fun note(place: String): PlaceNote = notes[place] ?: PlaceNote()
}

interface RideStore {
    val ride: StateFlow<RideSettings>
    fun update(change: (RideSettings) -> RideSettings)
}

/** Time for a whole ride. */
data class TimeEstimate(val rideMinutes: Int, val stopMinutes: Int) {
    val totalMinutes: Int get() = rideMinutes + stopMinutes
}

/** [oneWayMinutes] is the drive to the destination; [places] are the stops, the destination included. */
fun timeEstimate(oneWayMinutes: Int, places: List<String>, ride: RideSettings): TimeEstimate = TimeEstimate(
    rideMinutes = if (ride.roundTrip) oneWayMinutes * 2 else oneWayMinutes,
    stopMinutes = places.sumOf { ride.note(it).minutes ?: ride.minutesPerStop },
)

/** "09:05" for 545. */
fun clockText(minute: Int): String {
    val day = Math.floorMod(minute, 24 * 60)
    return "%02d:%02d".format(java.util.Locale.US, day / 60, day % 60)
}

/** Minutes after midnight for "7", "07:30" or "7.30", or null. */
fun parseClock(text: String): Int? {
    val parts = text.trim().split(':', '.')
    if (parts.size > 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts.getOrNull(1)?.let { it.toIntOrNull() ?: return null } ?: 0
    return if (hour in 0..23 && minute in 0..59) hour * 60 + minute else null
}

fun RideSettings.withNote(place: String, change: (PlaceNote) -> PlaceNote): RideSettings {
    val next = change(note(place))
    return copy(notes = if (next == PlaceNote()) notes - place else notes + (place to next))
}

/** What the map says when a place charges nothing. */
const val NO_FEE = "no entry fee"

/** [fuel] is null without a mileage and a price. [unknown] is how many stops have no figure. */
data class CostEstimate(val km: Double, val fuel: Double?, val entered: Double, val unknown: Int) {
    val known: Double get() = (fuel ?: 0.0) + entered
}

/**
 * What remains of [budget], or null if that can't be said: without the fuel figure, only an
 * overspend already certain is reported.
 */
fun budgetLeft(budget: Double, cost: CostEstimate): Double? =
    (budget - cost.known).takeIf { cost.fuel != null || it < 0 }

/** [places] maps each stop to what the map says it charges, if anything. */
fun costEstimate(oneWayKm: Double, vehicle: Vehicle, places: Map<String, String?>, ride: RideSettings): CostEstimate {
    val km = if (ride.roundTrip) oneWayKm * 2 else oneWayKm
    val mine = ride.current(vehicle)
    // For an EV the mileage is the range and the price is for a full charge, so the sum is the same.
    val mileage = mine.mileage
    val price = ride.price(mine.fuel)
    return CostEstimate(
        km = km,
        fuel = if (mileage == null || price == null) null else km / mileage * price,
        entered = places.keys.sumOf { ride.note(it).cost ?: 0.0 },
        // Only the user's own figure, or the map saying it is free, settles a stop's cost.
        unknown = places.count { (name, fee) -> ride.note(name).cost == null && fee != NO_FEE },
    )
}
