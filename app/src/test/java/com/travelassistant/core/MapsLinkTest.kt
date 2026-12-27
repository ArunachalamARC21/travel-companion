package com.travelassistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsLinkTest {
    private val end = GeoPoint(10.8, 76.6)
    private fun stops(count: Int) = (1..count).map { GeoPoint(11.0, it.toDouble()) }

    @Test
    fun stopsGoInOrderInTheModeForTheVehicle() {
        val link = mapsLinks(null, end, stops(2), Vehicle.SCOOTY).single()
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&destination=10.8%2C76.6" +
                "&waypoints=11.0%2C1.0%7C11.0%2C2.0&travelmode=two-wheeler",
            link,
        )
        val car = mapsLinks(GeoPoint(11.0, 76.9), end, emptyList(), Vehicle.CAR).single()
        assertTrue("origin=11.0%2C76.9" in car && car.endsWith("travelmode=driving"))
        assertFalse("waypoints" in car)
    }

    @Test
    fun theDestinationStaysTheChosenPlaceWithStopsBetween() {
        val start = GeoPoint(11.0168, 76.9558)
        for (vehicle in Vehicle.entries) {
            for (count in listOf(1, 3)) {
                val link = mapsLinks(start, end, stops(count), vehicle).single()
                assertTrue("origin=11.0168%2C76.9558&destination=10.8%2C76.6&waypoints=11.0%2C1.0" in link)
                assertEquals((1..count).joinToString("%7C") { "11.0%2C$it.0" },
                    link.substringAfter("waypoints=").substringBefore("&"))
            }
        }
    }

    @Test
    fun nineStopsFitInOneLink() =
        assertEquals(1, mapsLinks(null, end, stops(9), Vehicle.CAR).size)

    @Test
    fun moreStopsAreSplitAndEveryStopIsKept() {
        val (first, second) = mapsLinks(null, end, stops(12), Vehicle.CAR)
        assertTrue("destination=11.0%2C10.0" in first)
        assertTrue("origin=11.0%2C10.0" in second)
        assertTrue("waypoints=11.0%2C11.0%7C11.0%2C12.0" in second)
    }
}
