package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.RuleElement
import com.travelassistant.core.Stop
import com.travelassistant.core.Vehicle
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesTest {
    private val monday = LocalDate.of(2026, 12, 28)

    private fun warn(vehicle: Vehicle, vararg tags: Pair<String, String>) =
        mapWarnings(listOf(RuleElement("NICE Road", tags.toMap(), onRoute = true)), vehicle, monday).map { it.text }

    @Test
    fun theMostParticularTagForTheVehicleWins() {
        assertTrue(warn(Vehicle.SCOOTY, "motorcycle" to "private").single().endsWith("private"))
        assertTrue(warn(Vehicle.CAR, "motorcycle" to "no").isEmpty())
        assertTrue(warn(Vehicle.SCOOTY, "access" to "no", "motorcycle" to "yes").isEmpty())
        val buses = RuleElement("Park", mapOf("access" to "no", "bus" to "yes"), near = "Park")
        assertTrue(mapWarnings(listOf(buses), Vehicle.CAR, monday).single().text.endsWith("public transport only"))
        assertTrue(warn(Vehicle.CAR, "access" to "permit").single().endsWith("permit needed"))
    }

    @Test
    fun timedRulesFollowTheTravelDay() {
        assertTrue("22:00-05:00" in warn(Vehicle.SCOOTY, "motorcycle:conditional" to "no @ (22:00-05:00)").single())
        assertTrue(warn(Vehicle.SCOOTY, "motorcycle:conditional" to "no @ (Sa,Su 06:00-18:00)").isEmpty())
        assertTrue("dated rule" in warn(Vehicle.CAR, "motor_vehicle:conditional" to "no @ (Nov-Apr)").single())
    }

    @Test
    fun closedDaysAreReportedAndUnknownHoursSayNothing() {
        assertNotNull(closedDay("Museum", "Tu-Su 10:00-17:00", monday, "your hours"))
        assertNull(closedDay("Museum", "10:00-17:00", monday, "your hours"))
        assertNull(closedDay("Museum", null, monday, "your hours"))
    }

    @Test
    fun listedRulesComeOnlyNearTheirPlaceAndOnTheirDay() {
        val malampuzha = listOf(GeoPoint(10.83, 76.66), GeoPoint(10.8302, 76.6838))
        val onMonday = listedWarnings(malampuzha, monday).map { it.text }
        assertTrue(onMonday.any { "snake park" in it } && onMonday.none { "swimming pool" in it })
        assertTrue(listedWarnings(listOf(GeoPoint(12.0, 78.0), GeoPoint(12.1, 78.0)), monday).isEmpty())
        assertTrue(LISTED_RULES.all { ".nic.in" in it.url || "keralatourism.org" in it.url })
    }

    @Test
    fun aBanTheRouteServiceAlreadyObeysIsNotWarnedOnTheRoute() {
        assertTrue(warn(Vehicle.CAR, "access" to "no").isEmpty())
        val beside = RuleElement("Fort", mapOf("access" to "no"), near = "Fort")
        assertEquals(1, mapWarnings(listOf(beside), Vehicle.CAR, monday).size)
    }

    @Test
    fun aStubBesideTheRouteAndAPrivateDriveAreNotOnIt() {
        val route = listOf(GeoPoint(11.0, 76.90), GeoPoint(11.0, 76.92))
        fun way(id: Int, road: String, points: String) =
            """{"type":"way","id":$id,"tags":{"highway":"$road","access":"private","name":"W$id"},"geometry":[$points]}"""
        val stub = way(1, "primary", """{"lat":11.0,"lon":76.9050},{"lat":11.00008,"lon":76.9051}""")
        val drive = way(2, "service", """{"lat":11.0,"lon":76.906},{"lat":11.0,"lon":76.908}""")
        val body = """{"elements":[$stub,$drive]}"""
        assertTrue(ruleElements(body, route, emptyList()).isEmpty())
    }

    @Test
    fun aRoadCrossingTheRouteIsNotOnIt() {
        val route = listOf(GeoPoint(11.0, 76.90), GeoPoint(11.0, 76.92))
        fun way(id: Int, points: String) =
            """{"type":"way","id":$id,"tags":{"highway":"tertiary","motorcycle":"private","name":"W$id"},"geometry":[$points]}"""
        val body = """{"elements":[
            ${way(1, """{"lat":11.0,"lon":76.905},{"lat":11.0,"lon":76.906},{"lat":11.0,"lon":76.907}""")},
            ${way(2, """{"lat":10.999,"lon":76.91},{"lat":11.0,"lon":76.91},{"lat":11.001,"lon":76.91}""")}]}"""
        val found = ruleElements(body, route, listOf(Stop("Far", GeoPoint(12.0, 78.0))))
        assertEquals(listOf("W1"), found.map { it.name })
    }
}
