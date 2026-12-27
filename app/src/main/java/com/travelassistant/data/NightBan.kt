package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Warning
import com.travelassistant.core.clockText
import kotlin.math.abs

/** Positions from OpenStreetMap. A road passing both uses the Dhimbam ghat (NH 948). */
private val BANNARI = GeoPoint(11.5528, 77.1389)
private val DHIMBAM = GeoPoint(11.6233, 77.1293)
private const val NEAR_KM = 2.0

/** Private two-wheelers and cars may use the road from 6 AM to 9 PM only. */
private const val OPENS = 6 * 60
private const val SHUTS = 21 * 60
private const val EARLIEST = 4 * 60
private const val DAY = 24 * 60

private const val ORDER_URL = "https://www.livelaw.in/pdf_upload/downloaded-414169.pdf"

fun usesDhimbam(points: List<GeoPoint>): Boolean {
    val line = thinned(points, 0.5).map { it.first }
    return listOf(BANNARI, DHIMBAM).all { end -> line.any { distanceKm(it, end) <= NEAR_KM } }
}

/** Minutes after midnight of the travel day at which the ghat is reached and left. */
data class Crossing(val returning: Boolean, val from: Int, val to: Int) {
    val closed: Boolean get() = !open(from) || !open(to)
}

private fun open(minute: Int) = Math.floorMod(minute, DAY) in OPENS until SHUTS

/** [safeStart] is the start time nearest the chosen one that clears every crossing, if any does. */
data class NightBan(val crossings: List<Crossing>, val safeStart: Int?) {
    val closed: Boolean get() = crossings.any { it.closed }
}

/** Null if the road doesn't use the ghat. [stay] is the time spent at stops before turning back. */
fun nightBan(points: List<GeoPoint>, minutes: Int, start: Int, stay: Int, roundTrip: Boolean): NightBan? {
    if (points.size < 2 || !usesDhimbam(points)) return null
    val km = points.zipWithNext { a, b -> distanceKm(a, b) }.sum()
    if (km <= 0) return null
    val ends = listOf(BANNARI, DHIMBAM).map { kmAlong(points, it) / km }.sorted()
    fun crossings(begin: Int): List<Crossing> {
        fun at(share: Double) = (share * minutes).toInt()
        val out = Crossing(false, begin + at(ends[0]), begin + at(ends[1]))
        if (!roundTrip) return listOf(out)
        val back = begin + minutes + stay
        return listOf(out, Crossing(true, back + at(1 - ends[1]), back + at(1 - ends[0])))
    }
    val now = crossings(start)
    val safe = if (now.none { it.closed }) start else {
        (EARLIEST until DAY step 30).filter { s -> crossings(s).none { it.closed } }.minByOrNull { abs(it - start) }
    }
    return NightBan(now, safe)
}

/** [other] names a route that does not use the ghat, if there is one. */
fun nightBanWarning(ban: NightBan, other: String?): Warning {
    val times = ban.crossings.joinToString(" and ") {
        val way = if (it.returning) "on the way back " else ""
        "${way}about ${clockText(it.from)}"
    }
    val advice = when {
        !ban.closed -> "You reach it $times, inside the open hours."
        ban.safeStart != null -> "CLOSED when you get there ($times). Start at ${clockText(ban.safeStart)} to clear it."
        else -> "CLOSED when you get there ($times). No start time clears it; plan a night's stay."
    }
    val avoid = other?.let { " $it does not use it." }.orEmpty()
    return Warning(
        null,
        "Bannari–Dhimbam ghat: two-wheelers and private cars only 6 AM to 9 PM. $advice$avoid",
        "Madras High Court order, 6 April 2022 (LiveLaw copy). No current official page found",
        ORDER_URL,
        "27 December 2026",
    )
}
