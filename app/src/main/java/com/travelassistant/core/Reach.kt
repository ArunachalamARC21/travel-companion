package com.travelassistant.core

import kotlin.math.roundToInt

/** How far to look and how long there is, for suggestions. [radiusKm] is one way, by road. */
data class Reach(
    val radiusKm: Double = DEFAULT_RADIUS_KM,
    /** Hours available for the whole outing. Null means not said. */
    val hours: Double? = null,
    val roundTrip: Boolean = true,
    val stopMinutes: Int = 30,
)

const val DEFAULT_RADIUS_KM = 200.0

/** The longest one-way distance offered for each kind of vehicle. */
fun maxRadiusKm(vehicle: Vehicle): Double = when (vehicle) {
    Vehicle.SCOOTY -> 150.0
    Vehicle.BIKE -> 250.0
    Vehicle.CAR, Vehicle.ROUGH -> 500.0
}

/** Typical speed door to door on these roads, for an estimate before a route is asked for. */
private fun speedKmh(vehicle: Vehicle) = when (vehicle) {
    Vehicle.SCOOTY -> 30.0
    Vehicle.BIKE -> 38.0
    Vehicle.CAR, Vehicle.ROUGH -> 40.0
}

fun driveMinutes(roadKm: Double, vehicle: Vehicle): Int = (roadKm / speedKmh(vehicle) * 60).roundToInt()

private const val LONG_DRIVE = 4 * 60
private const val BETWEEN_BREAKS = 2 * 60
const val BREAK_MINUTES = 15

/** Above 4 hours one way there is a break about every 2 hours. */
fun breaksOneWay(minutes: Int): Int = if (minutes <= LONG_DRIVE) 0 else (minutes - 1) / BETWEEN_BREAKS

/** Longer than this out and back is more than one day's ride. */
private const val MOST_IN_A_DAY = 14 * 60

/** The whole outing: the driving, the breaks and the stop. */
fun outingMinutes(oneWayMinutes: Int, reach: Reach): Int {
    val ways = if (reach.roundTrip) 2 else 1
    return ways * (oneWayMinutes + breaksOneWay(oneWayMinutes) * BREAK_MINUTES) + reach.stopMinutes
}

fun needsOvernight(totalMinutes: Int): Boolean = totalMinutes > MOST_IN_A_DAY

/** False only if the time said is too short for it. */
fun fitsTime(totalMinutes: Int, reach: Reach): Boolean = reach.hours?.let { totalMinutes <= it * 60 } ?: true
