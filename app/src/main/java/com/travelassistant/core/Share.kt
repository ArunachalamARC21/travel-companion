package com.travelassistant.core

/**
 * The trip in words with a Google Maps link. Only the start saved with the trip is included, never
 * where the phone is now.
 */
fun shareText(name: String, trip: Trip): String {
    if (trip.stops.isEmpty()) return name
    val start = trip.from
    // Without a saved start there is nowhere to come back to.
    val round = trip.roundTrip && start != null
    val back = if (round) trip.returnStops() else emptyList()
    val links = mapsLinks(
        start?.point,
        if (round) start!!.point else trip.stops.last().point,
        if (round) (trip.stops + back.dropLast(1)).map { it.point } else trip.stops.dropLast(1).map { it.point },
        Vehicle.CAR,
    )
    val way = (listOfNotNull(start) + trip.stops + back).joinToString(" → ") { it.name }
    return (listOf(name, way) + links).joinToString("\n")
}
