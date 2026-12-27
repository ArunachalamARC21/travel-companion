package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDate

enum class Meal(val label: String, val usual: Int, val opens: Int, val shuts: Int) {
    BREAKFAST("Breakfast", 8 * 60 + 30, 7 * 60, 10 * 60),
    LUNCH("Lunch", 13 * 60, 12 * 60, 14 * 60 + 30),
    TEA("Tea", 16 * 60 + 30, 16 * 60, 17 * 60 + 30),
    DINNER("Dinner", 20 * 60, 19 * 60, 22 * 60),
}

/** Where the rider will be when a meal is due. */
data class MealStop(val meal: Meal, val minute: Int, val point: GeoPoint)

/** A place to eat or a local shop, from the map. */
data class Eatery(val name: String, val kind: String, val point: GeoPoint, val hours: String?, val isShop: Boolean)

data class TownPoint(val name: String, val point: GeoPoint)

data class Eating(val places: List<Eatery>, val towns: List<TownPoint>)

private const val NEAR_MEAL_KM = 4.0
const val MEAL_OPTIONS = 3

/** The meals falling within the ride: the way there, [stay] at the far end and, if [roundTrip], back. */
fun mealStops(points: List<GeoPoint>, minutes: Int, start: Int, stay: Int, roundTrip: Boolean): List<MealStop> {
    if (points.size < 2 || minutes <= 0) return emptyList()
    val line = thinned(points, 0.5)
    val km = line.last().second
    val turn = start + minutes
    val end = turn + stay + if (roundTrip) minutes else 0
    return Meal.entries.filter { it.opens < end && it.shuts > start }.map { meal ->
        val time = meal.usual.coerceIn(start, end)
        val share = when {
            time <= turn -> (time - start).toDouble() / minutes
            !roundTrip || time <= turn + stay -> 1.0
            else -> 1.0 - (time - turn - stay).toDouble() / minutes
        }
        val at = share.coerceIn(0.0, 1.0) * km
        MealStop(meal, time, (line.firstOrNull { it.second >= at } ?: line.last()).first)
    }
}

/** Up to three places to eat near each meal, nearest first. None is repeated or known to be shut. */
fun mealOptions(eating: Eating, stops: List<MealStop>, date: LocalDate): List<Pair<MealStop, List<Eatery>>> {
    val used = mutableSetOf<String>()
    return stops.map { stop ->
        val options = eating.places
            .filter { !it.isShop && it.name !in used && distanceKm(it.point, stop.point) <= NEAR_MEAL_KM }
            .filter { place ->
                place.hours?.let(::parseHours)?.openAt(date.dayOfWeek, Math.floorMod(stop.minute, 24 * 60)) != false
            }
            .sortedBy { distanceKm(it.point, stop.point) }
            .distinctBy { it.name }
            .take(MEAL_OPTIONS)
        used += options.map { it.name }
        stop to options
    }
}

fun townNear(eating: Eating, point: GeoPoint): String? =
    eating.towns.minByOrNull { distanceKm(it.point, point) }?.takeIf { distanceKm(it.point, point) <= 8.0 }?.name
