package com.travelassistant.core

import kotlinx.serialization.Serializable

/** Something worth stopping for on the way. */
@Serializable
data class RouteStop(
    val name: String,
    val kind: String,
    val point: GeoPoint,
    /** How far along the route it is. */
    val atKm: Double,
    /** Straight-line distance from the route. */
    val offKm: Double,
    /** What to buy, eat or see, and why. Only places from the checked list have these. */
    val what: String? = null,
    val why: String? = null,
    val source: String? = null,
    val sourceUrl: String? = null,
    /** From the map: the charge and the opening hours, where it records them. */
    val fee: String? = null,
    val hours: String? = null,
)

@Serializable
data class RouteOption(
    val km: Double,
    val minutes: Int,
    val points: List<GeoPoint>,
    val steps: List<String>,
    /** Kilometres through city centres and other dense streets. Null if it could not be checked. */
    val cityKm: Double? = null,
    /** Kilometres of small roads through built-up areas. Null if it could not be checked. */
    val narrowKm: Double? = null,
    /** Share of the route through open country, from 0 to 1. Null if it could not be checked. */
    val openShare: Double? = null,
    /** Kilometres the map marks as unpaved or track. Null if it could not be checked. */
    val roughKm: Double? = null,
    /** How many scenic places lie close to the route. */
    val sights: Int = 0,
    /** What this route is best at, such as "Scenic". */
    val tags: List<String> = emptyList(),
    /** For a route longer than is recommended: what it offers and what it costs. */
    val tradeOff: String? = null,
    /** Town riding on stretches that every compared route also has. It is left out of comparisons. */
    val sharedTownKm: Double = 0.0,
    /** For the route with the least town riding: how much less, and what that costs in time. */
    val townNote: String? = null,
    val stops: List<RouteStop> = emptyList(),
    /** Well-known places in the town the trip starts from, and in the one it ends in. */
    val startPlaces: List<RouteStop> = emptyList(),
    val endPlaces: List<RouteStop> = emptyList(),
    /** Checked places beside this route, and what towns on it are known for. */
    val famous: List<RouteStop> = emptyList(),
    val townKnown: List<TownKnown> = emptyList(),
)

/** Something a town is known for, with no particular shop to go to. */
@Serializable
data class TownKnown(
    val town: String,
    val point: GeoPoint,
    val what: String,
    val why: String,
    val source: String,
    val sourceUrl: String,
)

/** A point a drive must pass. [isStop] is false for one that only keeps to the chosen road. */
data class Via(val point: GeoPoint, val isStop: Boolean)

/** The road from start to end through the chosen stops. */
data class Drive(val km: Double, val minutes: Int, val points: List<GeoPoint>)

@Serializable
data class RoutePlan(
    /** The fastest first. */
    val options: List<RouteOption>,
    /** Which option has the least town riding, if that can be told. */
    val quieter: Int? = null,
    /** Says which route avoids town stretches, or why that can't be said. */
    val verdict: String,
)

interface RoutePlanner {
    /** Failure messages are safe to show to the user. */
    suspend fun plan(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, extras: Extras = Extras()): Result<RoutePlan>

    /** One road passing [via] in order. */
    suspend fun drive(from: GeoPoint, to: GeoPoint, vehicle: Vehicle, via: List<Via>): Result<Drive> =
        Result.failure(UnsupportedOperationException("Stops can't be routed."))
}
