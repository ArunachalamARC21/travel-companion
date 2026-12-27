package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuideTest {
    // North about 1.1 km, then east about 1.1 km.
    private val route = GuideRoute(
        listOf(GeoPoint(11.0, 77.0), GeoPoint(11.01, 77.0), GeoPoint(11.01, 77.01)),
        listOf(Maneuver(10, "Turn right.", 1)),
        4,
    )

    private fun at(point: GeoPoint) = step(route, locate(route, point), point)

    @Test
    fun aTurnIsSpokenEarlyThenNearAndOnlyOnce() {
        val announcer = Announcer()
        assertNull(announcer.say(at(GeoPoint(11.001, 77.0)), 10f))
        assertTrue(announcer.say(at(GeoPoint(11.0082, 77.0)), 10f)!!.startsWith("In "))
        assertEquals("Turn right.", announcer.say(at(GeoPoint(11.0096, 77.0)), 10f))
        assertNull(announcer.say(at(GeoPoint(11.0097, 77.0)), 10f))
    }

    @Test
    fun arrivalAndLeavingTheRoute() {
        assertTrue(at(GeoPoint(11.01, 77.0099)).arrived)
        assertFalse(at(GeoPoint(11.005, 77.0)).arrived)
        val rerouter = Rerouter()
        val off = locate(route, GeoPoint(11.005, 77.002))
        assertFalse(rerouter.isOff(off, 5f))
        assertFalse(rerouter.isOff(off, 5f))
        assertTrue(rerouter.isOff(off, 5f))
        assertTrue(rerouter.mayAsk(100_000))
        assertFalse(rerouter.mayAsk(110_000))
        rerouter.answered(false)
        assertTrue(rerouter.mayAsk(131_000))
        assertFalse(rerouter.mayAsk(170_000))
    }

    @Test
    fun openingIsSaidOnlyFromRealHours() {
        val evening = LocalDateTime.of(2026, 12, 28, 20, 50)
        assertEquals("Hours unknown", openText(null, evening, 5))
        assertEquals("Open · closed when you arrive", openText("Mo-Su 09:00-21:00", evening, 20))
        assertEquals("Open", openText("Mo-Su 09:00-21:00", evening, 5))
    }
}
