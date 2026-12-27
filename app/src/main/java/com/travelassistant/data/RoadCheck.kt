package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.RoadInfo
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Workers
import kotlin.math.roundToInt

/** How many places the matrix missed are asked about one by one. */
private const val SINGLE_LIMIT = 6

/** Road distance, ride time and car access for a shortlist of places. */
internal class RoadCheck(private val valhalla: ValhallaClient, private val manager: Manager) {

    private class Legs(val list: List<RoadLeg?>)

    private class Gaps(val list: List<Double?>)

    private class One(val leg: RoadLeg?)

    /** Keyed by place id. Places nothing is known about are left out. */
    suspend fun check(origin: GeoPoint, places: List<Candidate>, vehicle: Vehicle): Map<String, RoadInfo> {
        if (places.isEmpty()) return emptyMap()
        val from = near(origin)
        val targets = places.map { it.location }
        val costing = costing(vehicle)

        val gaps = if (vehicle.isCar) {
            manager.run(Workers.CHECK_CAR_ROADS, fallback = { Gaps(emptyList()) }) {
                Gaps(valhalla.carRoadGaps(targets))
            }.list
        } else {
            emptyList()
        }
        var serverDown = false
        val legs = manager.run(
            Workers.ROAD_DISTANCES,
            fallback = {
                serverDown = true
                Legs(emptyList())
            },
        ) { Legs(valhalla.matrix(from, targets, costing)) }.list.toMutableList()
        while (legs.size < places.size) legs += null

        if (!serverDown) {
            places.indices.filter { legs[it] == null }.take(SINGLE_LIMIT).forEach { index ->
                legs[index] = single(from, targets[index], costing)
            }
        }
        return places.withIndex().mapNotNull { (index, place) ->
            val leg = legs[index]
            val gap = gaps.getOrNull(index)
            if (leg == null && gap == null) null else place.id to RoadInfo(leg?.km, leg?.minutes, gap)
        }.toMap()
    }

    /** Road distance for each of [places], asked one at a time. */
    suspend fun singles(origin: GeoPoint, places: List<Candidate>, vehicle: Vehicle): Map<String, RoadInfo> =
        places.mapNotNull { place ->
            val leg = single(near(origin), place.location, costing(vehicle)) ?: return@mapNotNull null
            place.id to RoadInfo(leg.km, leg.minutes)
        }.toMap()

    private suspend fun single(from: GeoPoint, to: GeoPoint, costing: String): RoadLeg? =
        manager.run(Workers.ONE_ROAD_DISTANCE, fallback = { One(null) }) {
            val route = valhalla.route(listOf(from, to), costing).first()
            One(RoadLeg(route.km, route.minutes))
        }.leg

    /** Rounded to about 1 km, which is close enough for a distance to a day trip. */
    private fun near(origin: GeoPoint) =
        GeoPoint((origin.lat * 100).roundToInt() / 100.0, (origin.lng * 100).roundToInt() / 100.0)
}
