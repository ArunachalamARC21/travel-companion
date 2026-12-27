package com.travelassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RideTest {
    @Test
    fun aRoundTripRidesTwiceAndEachStopCountsOnce() {
        val ride = RideSettings(notes = mapOf("Dam" to PlaceNote(minutes = 60)))
        assertEquals(TimeEstimate(rideMinutes = 180, stopMinutes = 90), timeEstimate(90, listOf("Dam", "Town"), ride))
        assertEquals(90, timeEstimate(90, emptyList(), ride.copy(roundTrip = false)).totalMinutes)
    }

    @Test
    fun fuelComesFromYourFiguresAndOtherCostsOnlyFromASource() {
        val ride = RideSettings(
            scootyKmPerLitre = 50.0, petrolPerLitre = 100.0, notes = mapOf("Park" to PlaceNote(cost = 30.0)),
        )
        val places = mapOf("Park" to null, "Lake" to NO_FEE, "Fort" to "20 INR", "Dam" to null)
        val cost = costEstimate(50.0, Vehicle.SCOOTY, places, ride)
        assertEquals(200.0, cost.fuel!!, 0.001)
        assertEquals(230.0, cost.known, 0.001)
        assertEquals(2, cost.unknown)
        assertNull(costEstimate(50.0, Vehicle.CAR, places, ride).fuel)
    }

    @Test
    fun nothingIsSaidToBeLeftWithoutTheFuelFigure() {
        val noFuel = CostEstimate(km = 100.0, fuel = null, entered = 100.0, unknown = 0)
        assertNull(budgetLeft(500.0, noFuel))
        assertEquals(-50.0, budgetLeft(50.0, noFuel)!!, 0.001)
        assertEquals(200.0, budgetLeft(500.0, noFuel.copy(fuel = 200.0))!!, 0.001)
    }

    @Test
    fun clockTimesAreReadAndWritten() {
        assertEquals(450, parseClock("7:30"))
        assertEquals("07:30", clockText(450))
        assertNull(parseClock("25:00"))
    }

    @Test
    fun onlyMoreThanTwoOnAScootyIsWarnedAbout() {
        assertNull(seatWarning(RideSettings().current(Vehicle.SCOOTY), 2))
        assertNotNull(seatWarning(RideSettings().current(Vehicle.SCOOTY), 3))
        assertNull(seatWarning(RideSettings().current(Vehicle.CAR), 4))
    }
}
