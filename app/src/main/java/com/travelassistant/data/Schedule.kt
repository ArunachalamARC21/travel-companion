package com.travelassistant.data

import com.travelassistant.core.clockText
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** A place to visit. [hours] is null when unknown. [daylight] is true if it is for seeing. */
data class PlannedStop(
    val name: String,
    val atKm: Double,
    val minutes: Int,
    val hours: String?,
    val daylight: Boolean,
    val temple: Boolean = false,
)

/** [open] is null when the hours are unknown or written in a way that isn't understood. */
data class Visit(
    val stop: PlannedStop,
    val arrive: Int,
    val returning: Boolean,
    val open: Boolean?,
    val dark: Boolean,
    /** True if [arrive] is in the morning dark. */
    val beforeSunrise: Boolean = false,
    /** For a stop left for the way back: what was wrong on the way there. */
    val movedBecause: String? = null,
) {
    val fits: Boolean get() = open != false && !(stop.daylight && dark)
}

/** [betterStart] is another start time at which more stops fit, with how many fit then. */
data class Schedule(val visits: List<Visit>, val betterStart: Int? = null, val fitsThen: Int = 0) {
    val fits: Int get() = visits.count { it.fits }
}

private const val SHIFT_STEP = 30
private const val SHIFT_MOST = 180
private const val EARLIEST_START = 4 * 60

/** The road: [km] one way to the destination, taking [minutes]. */
data class Ride(val km: Double, val minutes: Int, val roundTrip: Boolean, val date: LocalDate, val sun: SunTimes)

/** Arrival times with the named stops visited on the way back and the rest on the way there. */
private fun visits(ride: Ride, stops: List<PlannedStop>, start: Int, back: Set<String>): List<Visit> {
    val order = stops.filter { it.name !in back }.sortedBy { it.atKm }.map { it to false } +
        stops.filter { it.name in back }.sortedByDescending { it.atKm }.map { it to true }
    var time = start
    var at = 0.0
    var turned = false
    return order.map { (stop, returning) ->
        // The first stop on the way back is reached by way of the destination.
        val km = if (returning && !turned) (ride.km - at) + (ride.km - stop.atKm) else abs(stop.atKm - at)
        turned = returning
        if (ride.km > 0) time += (km / ride.km * ride.minutes).roundToInt()
        at = stop.atKm
        val minute = Math.floorMod(time, 24 * 60)
        val day = ride.date.plusDays(Math.floorDiv(time, 24 * 60).toLong()).dayOfWeek
        val visit = Visit(
            stop, time, returning,
            open = stop.hours?.let(::parseHours)?.openAt(day, minute),
            dark = minute < ride.sun.rise || minute > ride.sun.set,
            beforeSunrise = minute < ride.sun.rise,
        )
        time += stop.minutes
        visit
    }
}

/** Moves a stop to the way back only when that makes it fit and costs no other stop. */
private fun best(ride: Ride, stops: List<PlannedStop>, start: Int, destination: String): List<Visit> {
    var back = emptySet<String>()
    var current = visits(ride, stops, start, back)
    if (!ride.roundTrip) return current
    val reasons = mutableMapOf<String, String>()
    for (stop in stops.sortedBy { it.atKm }) {
        val there = current.first { it.stop.name == stop.name }
        if (stop.name == destination || there.fits) continue
        val tried = visits(ride, stops, start, back + stop.name)
        if (tried.first { it.stop.name == stop.name }.fits && tried.count { it.fits } > current.count { it.fits }) {
            back = back + stop.name
            current = tried
            val why = if (there.open == false) "closed" else "dark"
            reasons[stop.name] = "$why at ${clockText(there.arrive)} on the way there"
        }
    }
    return current.map { if (it.returning) it.copy(movedBecause = reasons[it.stop.name]) else it }
}

/** [stops] includes the destination, named [destination], which is where the ride turns round. */
fun schedule(ride: Ride, stops: List<PlannedStop>, destination: String, start: Int): Schedule {
    val now = best(ride, stops, start, destination)
    var result = Schedule(now)
    if (result.fits == stops.size) return result
    // The smallest change first, so a later one wins only by fitting more.
    for (shift in (SHIFT_STEP..SHIFT_MOST step SHIFT_STEP).flatMap { listOf(-it, it) }) {
        val other = start + shift
        if (other < EARLIEST_START || other >= 24 * 60) continue
        val fits = best(ride, stops, other, destination).count { it.fits }
        if (fits > maxOf(result.fits, result.fitsThen)) result = result.copy(betterStart = other, fitsThen = fits)
    }
    return result
}
