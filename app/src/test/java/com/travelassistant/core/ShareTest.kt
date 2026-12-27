package com.travelassistant.core

import com.travelassistant.data.parseWeather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTest {
    @Test
    fun sharesTheWayAndALinkThatComesBack() {
        val home = Stop("Home", GeoPoint(11.0, 77.0))
        val trip = Trip().replacedBy(home, emptyList(), Stop("Valparai", GeoPoint(10.3, 76.9)), emptyList(), true)
        val text = shareText("Hills", trip)
        assertTrue("Home → Valparai → Home" in text)
        assertTrue("destination=11.0%2C77.0" in text && "waypoints=10.3%2C76.9" in text)
    }

    @Test
    fun rainIsReadFromTheForecast() {
        val body = """{"daily":{"precipitation_probability_max":[70],"precipitation_sum":[0.0],
            "temperature_2m_max":[30.4],"temperature_2m_min":[21.6]}}"""
        val day = parseWeather(body)!!
        assertTrue(day.rainLikely)
        assertEquals("22 to 30 °C · 70% chance of rain", day.text())
        assertFalse(day.copy(rainPercent = 10).rainLikely)
    }
}
