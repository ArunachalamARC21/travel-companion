package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A turn from the routing server, at [index] of the route's points. */
data class Maneuver(val type: Int, val text: String, val index: Int)

class GuideRoute(val points: List<GeoPoint>, val maneuvers: List<Maneuver>, val minutes: Int) {
    /** Metres from the start to each point. */
    val along: DoubleArray = DoubleArray(points.size).also {
        for (i in 1 until points.size) it[i] = it[i - 1] + distanceKm(points[i - 1], points[i]) * 1000
    }
    val metres: Double get() = along.lastOrNull() ?: 0.0
}

/** Where a position falls on the route, and how far to the side of it. */
data class Spot(val alongM: Double, val offM: Double)

private const val M_PER_DEGREE = 111_320.0

/** The nearest point of the line, looking a little back and well ahead of [from] first. */
fun locate(route: GuideRoute, at: GeoPoint, from: Double = 0.0): Spot {
    fun search(low: Double, high: Double): Spot {
        var best = Spot(from, Double.MAX_VALUE)
        val east = M_PER_DEGREE * cos(at.lat * PI / 180)
        for (i in 0 until route.points.size - 1) {
            if (route.along[i + 1] < low || route.along[i] > high) continue
            val a = route.points[i]
            val b = route.points[i + 1]
            val ax = (a.lng - at.lng) * east
            val ay = (a.lat - at.lat) * M_PER_DEGREE
            val dx = (b.lng - a.lng) * east
            val dy = (b.lat - a.lat) * M_PER_DEGREE
            val length = dx * dx + dy * dy
            val share = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
            val off = hypot(ax + share * dx, ay + share * dy)
            if (off < best.offM) best = Spot(route.along[i] + share * (route.along[i + 1] - route.along[i]), off)
        }
        return best
    }
    val near = search(from - 100, from + 1_500)
    return if (near.offM <= OFF_ROUTE_M) near else search(0.0, route.metres)
}

const val OFF_ROUTE_M = 60.0
private const val OFF_FIXES = 3
private const val REROUTE_WAIT_MS = 30_000L
private const val REROUTE_MOST_MS = 5 * 60_000L
private const val ARRIVED_M = 40.0

/** When to ask for a new route: only after several fixes off it, and never more than twice a minute. */
class Rerouter {
    private var off = 0
    private var nextAt = 0L
    private var wait = REROUTE_WAIT_MS

    fun isOff(spot: Spot, accuracyM: Float): Boolean {
        off = if (spot.offM > OFF_ROUTE_M && spot.offM > accuracyM) off + 1 else 0
        return off >= OFF_FIXES
    }

    fun mayAsk(now: Long): Boolean {
        if (now < nextAt) return false
        nextAt = now + wait
        return true
    }

    /** Failures spread the tries further apart. */
    fun answered(ok: Boolean) {
        wait = if (ok) REROUTE_WAIT_MS else (wait * 2).coerceAtMost(REROUTE_MOST_MS)
        if (ok) off = 0
    }
}

/** What to show and say at one position. [turn] is null when the server gave none ahead. */
data class Step(val turn: Maneuver?, val toTurnM: Int, val leftM: Int, val arrived: Boolean)

fun step(route: GuideRoute, spot: Spot, at: GeoPoint): Step {
    val left = (route.metres - spot.alongM).coerceAtLeast(0.0)
    val turn = route.maneuvers.firstOrNull { route.along[it.index.coerceIn(route.points.indices)] > spot.alongM + 12 }
    val toTurn = turn?.let { route.along[it.index.coerceIn(route.points.indices)] - spot.alongM } ?: left
    val arrived = spot.offM < OFF_ROUTE_M && left < ARRIVED_M || distanceKm(at, route.points.last()) * 1000 < ARRIVED_M
    return Step(turn, toTurn.roundToInt(), left.roundToInt(), arrived)
}

/**
 * Each turn is spoken twice: early, about 20 seconds ahead, and again about 7 seconds ahead, with
 * floors so a slow or stopped vehicle still hears it in time.
 */
class Announcer {
    private val said = mutableSetOf<Pair<Int, Int>>()

    fun say(step: Step, speedMs: Float): String? {
        val turn = step.turn ?: return null
        val soon = maxOf(70.0, speedMs * 7.0)
        val early = maxOf(250.0, speedMs * 20.0)
        return when {
            step.toTurnM <= soon && said.add(turn.index to 2) -> {
                said.add(turn.index to 1)
                turn.text
            }
            step.toTurnM <= early && step.toTurnM > soon && said.add(turn.index to 1) ->
                "In ${spokenMetres(step.toTurnM)}, ${turn.text.replaceFirstChar { it.lowercase() }}"
            else -> null
        }
    }
}

fun spokenMetres(metres: Int): String =
    if (metres >= 1000) "${(metres / 100) / 10.0} kilometres" else "${(metres / 10.0).roundToInt() * 10} metres"

fun shownMetres(metres: Int): String =
    if (metres >= 1000) "${(metres / 100) / 10.0} km" else "${(metres / 10.0).roundToInt() * 10} m"

/** Open or closed by the map's hours at [now], and whether it will be shut [minutes] from now. */
fun openText(hours: String?, now: LocalDateTime, minutes: Int): String {
    val parsed = hours?.let(::parseHours) ?: return "Hours unknown"
    fun open(at: LocalDateTime) = parsed.openAt(at.dayOfWeek, at.hour * 60 + at.minute)
    val state = when (open(now)) {
        true -> "Open"
        false -> "Closed"
        null -> return "Hours unknown"
    }
    val later = open(now.plusMinutes(minutes.toLong()))
    return when {
        later == false -> "$state · closed when you arrive"
        state == "Closed" && later == true -> "Closed · open when you arrive"
        else -> state
    }
}
