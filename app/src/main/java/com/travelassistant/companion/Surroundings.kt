package com.travelassistant.companion

import com.travelassistant.core.NamedPlace
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Trip
import com.travelassistant.data.Eatery
import com.travelassistant.data.distanceKm
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What the app knows, written out to go with a question. It takes only these fields: there is no way
 * for a name or a contact to get in, and no exact position is written.
 */
data class Facts(
    val now: LocalDateTime,
    val area: String? = null,
    val here: GeoPoint? = null,
    val weather: String? = null,
    val vehicle: String? = null,
    val trip: Trip = Trip(),
    val food: List<Eatery> = emptyList(),
    val petrol: List<Pair<String, GeoPoint>> = emptyList(),
    val mechanics: List<NamedPlace> = emptyList(),
)

/** What is sent with a question, and the places in it that can be guided to. */
data class Surroundings(val text: String = "", val places: List<NamedPlace> = emptyList())

fun surroundings(facts: Facts): Surroundings {
    val places = facts.food.map { NamedPlace(it.name, it.point, it.hours) } +
        facts.petrol.map { NamedPlace(it.first, it.second) } + facts.mechanics +
        facts.trip.stops.map { NamedPlace(it.name, it.point) }
    val here = facts.here
    return Surroundings(describe(facts), places.sortedBy { p -> here?.let { distanceKm(it, p.point) } ?: 0.0 })
}

/** The known place a reply names, preferring the longest name. Only a place the app knows can be offered. */
fun placeNamed(reply: String, places: List<NamedPlace>): NamedPlace? =
    places.filter { it.name.length >= 4 && reply.contains(it.name, ignoreCase = true) }.maxByOrNull { it.name.length }

private const val LISTED = 6

fun describe(facts: Facts): String = buildString {
    val here = facts.here
    fun away(point: GeoPoint) = here?.let {
        val km = distanceKm(it, point)
        val shown = if (km < 10) "${(km * 10).roundToInt() / 10.0}" else "${km.roundToInt()}"
        " (about $shown km away in a straight line)"
    }.orEmpty()
    fun nearest(points: GeoPoint) = here?.let { distanceKm(it, points) } ?: 0.0

    appendLine("Time now: " + facts.now.format(DateTimeFormatter.ofPattern("EEEE d MMMM, h:mm a", Locale.ENGLISH)))
    appendLine("Where they are: " + (facts.area ?: "not known"))
    appendLine("Weather today: " + (facts.weather?.takeIf { it.isNotBlank() } ?: "not known"))
    appendLine("Vehicle: " + (facts.vehicle ?: "not known"))
    val trip = facts.trip
    if (trip.stops.isEmpty()) {
        appendLine("Trip: none open in the app.")
    } else {
        val route = listOfNotNull(trip.from?.name) + trip.stops.map { it.name }
        appendLine("Trip route, in order: " + route.joinToString(" to ") + if (trip.roundTrip) ", and back" else "")
        trip.stops.forEach { appendLine("Stop: ${it.name}${away(it.point)}") }
        val km = trip.legs.sumOf { it.km }
        if (km > 0) appendLine("Road distance of the whole route one way: ${km.roundToInt()} km")
    }
    val food = facts.food.sortedBy { nearest(it.point) }.take(LISTED)
    if (food.isEmpty()) appendLine("Food and shops: none known.")
    food.forEach { appendLine("Food or shop: ${it.name}, ${it.kind}${away(it.point)}") }
    val petrol = facts.petrol.sortedBy { nearest(it.second) }.take(LISTED)
    if (petrol.isEmpty()) appendLine("Petrol bunks: none saved in the app.")
    petrol.forEach { appendLine("Petrol bunk: ${it.first}${away(it.second)}") }
    facts.mechanics.sortedBy { nearest(it.point) }.take(LISTED)
        .forEach { appendLine("Mechanic or puncture shop: ${it.name}${away(it.point)}") }
}.trim()
