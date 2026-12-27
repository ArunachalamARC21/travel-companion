package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceKindsTest {
    private fun place(type: String, notable: Boolean = false, fame: Int = 0) =
        Candidate(type, type, GeoPoint(11.0, 77.0), listOf(type), "", 1.0, fame = fame, notable = notable)

    private val prefs = Preferences.DEFAULT

    @Test
    fun theDefaultListIsScenicPlaces() {
        for (type in listOf("viewpoint", "beach", "peak", "waterfall")) {
            assertTrue(type, PlaceKinds.isDefault(place(type), prefs))
        }
        assertFalse(PlaceKinds.isDefault(place("historic fort"), prefs))
        assertFalse(PlaceKinds.isDefault(place("museum"), prefs))
    }

    @Test
    fun templesAreDefaultOnlyForSomeoneWhoLikesThem() {
        val temple = place("place_of_worship")
        assertFalse(PlaceKinds.isDefault(temple, prefs.copy(likes = listOf("forests"))))
        assertTrue(PlaceKinds.isDefault(temple, prefs.copy(likes = listOf("Temples"))))
    }

    @Test
    fun mustSeeNeedsAWellKnownPlace() {
        assertTrue(PlaceKinds.isMustSee(place("place_of_worship", notable = true)))
        assertFalse(PlaceKinds.isMustSee(place("place_of_worship")))
        assertFalse(PlaceKinds.isMustSee(place("waterfall", notable = true)))
        assertEquals("Archaeological site", PlaceKinds.word(place("historic archaeological_site")))
    }
}
