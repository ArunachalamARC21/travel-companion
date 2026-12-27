package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimingTest {
    private val sun = SunTimes(rise = 6 * 60 + 30, set = 18 * 60)
    private val ride = Ride(km = 100.0, minutes = 120, roundTrip = true, LocalDate.of(2026, 12, 27), sun)

    private fun stop(name: String, atKm: Double, hours: String? = null) = PlannedStop(name, atKm, 30, hours, true)

    @Test
    fun commonOpeningHoursAreRead() {
        val hours = parseHours("Mo-Sa 09:00-13:00,14:00-18:00; Su off; PH off")!!
        assertTrue(hours.openAt(DayOfWeek.MONDAY, 9 * 60))
        assertFalse(hours.openAt(DayOfWeek.MONDAY, 13 * 60 + 30))
        assertFalse(hours.openAt(DayOfWeek.SUNDAY, 10 * 60))
        assertTrue(parseHours("18:00-02:00")!!.openAt(DayOfWeek.TUESDAY, 60))
        assertTrue(parseHours("24/7")!!.openAt(DayOfWeek.FRIDAY, 0))
    }

    @Test
    fun hoursThatAreNotUnderstoodAreNotGuessed() {
        assertNull(parseHours("sunrise-sunset"))
        assertNull(parseHours("Apr-Sep 09:00-17:00"))
        assertNull(parseHours("open daily"))
    }

    @Test
    fun sunriseAndSunsetAtCoimbatoreInDecember() {
        val times = sunTimes(LocalDate.of(2026, 12, 26), GeoPoint(11.0168, 76.9558))
        // About 06:37 and 18:05.
        assertTrue("${times.rise} ${times.set}", times.rise in 390..405 && times.set in 1078..1095)
    }

    @Test
    fun aPlaceShutOnTheWayThereIsLeftForTheWayBack() {
        val late = stop("Museum", 20.0, "10:00-17:00")
        val plan = schedule(ride, listOf(late, stop("End", 100.0)), "End", 7 * 60)
        val museum = plan.visits.single { it.stop.name == "Museum" }
        assertTrue(museum.returning && museum.fits)
        // 07:00 and 24 minutes of road.
        assertEquals("closed at 07:24 on the way there", museum.movedBecause)
        // 07:00, 2 h to the end, 30 min there, then 80 km back.
        assertEquals(7 * 60 + 120 + 30 + 96, museum.arrive)
    }

    @Test
    fun aStopDarkOnTheWayThereSaysSoWhenMoved() {
        val plan = schedule(ride, listOf(stop("Lake", 0.0), stop("End", 100.0)), "End", 4 * 60 + 45)
        assertEquals("dark at 04:45 on the way there", plan.visits.single { it.stop.name == "Lake" }.movedBecause)
    }

    @Test
    fun anEarlierStartIsSuggestedOnlyWhenMoreStopsFit() {
        val early = stop("Market", 50.0, "06:00-08:00")
        val oneWay = ride.copy(roundTrip = false)
        val plan = schedule(oneWay, listOf(early, stop("End", 100.0)), "End", 8 * 60)
        assertEquals(1, plan.fits)
        assertEquals(2, plan.fitsThen)
        assertEquals(6 * 60 + 30, plan.betterStart)
        assertNull(schedule(oneWay, listOf(stop("End", 100.0)), "End", 8 * 60).betterStart)
    }
}
