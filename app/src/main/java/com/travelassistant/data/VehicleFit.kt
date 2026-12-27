package com.travelassistant.data

import com.travelassistant.core.maxRadiusKm
import com.travelassistant.core.Candidate
import com.travelassistant.core.RoadInfo
import com.travelassistant.core.Vehicle
import kotlin.math.roundToInt

/** How the vehicle changes which places suit a ride. */
internal object VehicleFit {

    /** Longest one-way road distance suggested for a scooty. */
    private val SCOOTY_MAX_KM = maxRadiusKm(Vehicle.SCOOTY)

    /** A car road ending farther from the place than this does not count as reaching it. */
    private const val CAR_GAP_KM = 0.5

    /** Roads here are winding, so this is used when the road distance is not known. */
    private const val ROAD_PER_STRAIGHT_KM = 1.4

    private fun km(place: Candidate, road: RoadInfo?) = road?.km ?: (place.distanceKm * ROAD_PER_STRAIGHT_KM)

    fun allowed(place: Candidate, road: RoadInfo?, vehicle: Vehicle): Boolean = when (vehicle) {
        Vehicle.SCOOTY -> km(place, road) <= SCOOTY_MAX_KM
        Vehicle.CAR, Vehicle.ROUGH -> (road?.carRoadGapKm ?: 0.0) <= CAR_GAP_KM
        Vehicle.BIKE -> true
    }

    /** Added to a fit that runs from 0 to 1. */
    fun adjust(place: Candidate, road: RoadInfo?, vehicle: Vehicle, green: Boolean): Double {
        val km = km(place, road)
        val distance = when (vehicle) {
            Vehicle.SCOOTY -> when {
                km <= 50 -> if (green) 0.25 else 0.1
                km <= SCOOTY_MAX_KM -> -0.15
                else -> -0.5
            }
            Vehicle.CAR, Vehicle.ROUGH, Vehicle.BIKE -> when {
                km < 35 -> -0.2
                km < 65 -> 0.0
                km <= 300 -> 0.2
                else -> 0.0
            }
        }
        return distance - if (allowed(place, road, vehicle)) 0.0 else 0.5
    }

    /** One sentence saying why the distance does or does not suit this vehicle. */
    fun sentence(place: Candidate, road: RoadInfo?, vehicle: Vehicle, green: Boolean): String {
        val byRoad = road?.km
        val distance = when {
            byRoad == null -> "${place.distanceKm.roundToInt()} km in a straight line, road distance not known"
            road.minutes == null -> "${byRoad.roundToInt()} km by road"
            else -> "${byRoad.roundToInt()} km by road, about ${VehicleTime.text(road.minutes)} each way"
        }
        val km = km(place, road)
        return when (vehicle) {
            Vehicle.SCOOTY -> {
                val lead = when {
                    km <= 50 && green -> "Short green ride for your scooty"
                    km <= 50 -> "Short ride for your scooty"
                    km <= SCOOTY_MAX_KM -> "A longish ride for your scooty"
                    else -> "Long for a scooty"
                }
                "$lead: $distance."
            }
            Vehicle.BIKE -> "${if (km >= 65) "Longer" else "Easy"} ride for your bike: $distance."
            Vehicle.CAR, Vehicle.ROUGH -> {
                val lead = if (km >= 65) "Longer drive for your car" else "Easy drive for your car"
                val gap = road?.carRoadGapKm
                val end = when {
                    gap == null -> ""
                    gap <= CAR_GAP_KM -> " A car road goes right there."
                    else -> " The car road stops about ${(gap * 10).roundToInt() / 10.0} km short."
                }
                "$lead: $distance.$end"
            }
        }
    }
}

object VehicleTime {
    fun text(minutes: Int): String = when {
        minutes < 60 -> "$minutes min"
        minutes % 60 == 0 -> "${minutes / 60} h"
        else -> "${minutes / 60} h ${minutes % 60} min"
    }
}
