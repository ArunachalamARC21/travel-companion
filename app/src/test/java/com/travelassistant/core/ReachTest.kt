package com.travelassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReachTest {
    @Test
    fun eachKindOfVehicleHasItsOwnLimit() {
        assertEquals(150.0, maxRadiusKm(Vehicle.SCOOTY), 0.0)
        assertEquals(250.0, maxRadiusKm(Vehicle.BIKE), 0.0)
        assertEquals(500.0, maxRadiusKm(Vehicle.CAR), 0.0)
        assertEquals(500.0, maxRadiusKm(Vehicle.ROUGH), 0.0)
    }

    @Test
    fun breaksStartAboveFourHoursOneWay() {
        assertEquals(0, breaksOneWay(240))
        assertEquals(2, breaksOneWay(241))
        assertEquals(4, breaksOneWay(540))
    }

    @Test
    fun theOutingCountsTheReturnTheStopAndTheBreaks() {
        assertEquals(2 * 60 + 30, outingMinutes(60, Reach()))
        assertEquals(60 + 30, outingMinutes(60, Reach(roundTrip = false)))
        assertEquals(2 * (300 + 30) + 30, outingMinutes(300, Reach()))
    }

    @Test
    fun timeAndOvernightAreJudgedOnTheWholeOuting() {
        assertTrue(fitsTime(150, Reach(hours = 2.5)))
        assertFalse(fitsTime(151, Reach(hours = 2.5)))
        assertTrue(fitsTime(5000, Reach()))
        assertTrue(needsOvernight(outingMinutes(driveMinutes(350.0, Vehicle.CAR), Reach())))
        assertFalse(needsOvernight(outingMinutes(driveMinutes(150.0, Vehicle.CAR), Reach())))
    }
}
