package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.RoadInfo
import com.travelassistant.core.Vehicle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleFitTest {
    private val place = Candidate("a", "A Falls", GeoPoint(11.0, 77.0), emptyList(), "", 30.0)
    private val near = RoadInfo(km = 35.0, minutes = 55)
    private val far = RoadInfo(km = 110.0, minutes = 190)

    @Test
    fun scootyPrefersShortGreenRides() {
        assertTrue(
            VehicleFit.adjust(place, near, Vehicle.SCOOTY, green = true) >
                VehicleFit.adjust(place, near, Vehicle.SCOOTY, green = false),
        )
        assertTrue(VehicleFit.allowed(place, near, Vehicle.SCOOTY))
        assertTrue(VehicleFit.allowed(place, far, Vehicle.SCOOTY))
        assertFalse(VehicleFit.allowed(place, RoadInfo(km = 160.0, minutes = 320), Vehicle.SCOOTY))
    }

    @Test
    fun carAllowsLongTripsButNeedsACarRoad() {
        assertTrue(VehicleFit.allowed(place, far, Vehicle.CAR))
        assertTrue(
            VehicleFit.adjust(place, far, Vehicle.CAR, true) > VehicleFit.adjust(place, near, Vehicle.CAR, true),
        )
        assertFalse(VehicleFit.allowed(place, RoadInfo(carRoadGapKm = 1.8), Vehicle.CAR))
    }

    @Test
    fun theSentenceNamesTheDifference() {
        assertEquals(
            "Short green ride for your scooty: 35 km by road, about 55 min each way.",
            VehicleFit.sentence(place, near, Vehicle.SCOOTY, true),
        )
        assertEquals(
            "Longer drive for your car: 110 km by road, about 3 h 10 min each way. A car road goes right there.",
            VehicleFit.sentence(place, far.copy(carRoadGapKm = 0.05), Vehicle.CAR, true),
        )
    }
}
