package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnPhoneScorerTest {
    private fun place(id: String, name: String, type: String, km: Double = 50.0) =
        Candidate(id, name, GeoPoint(11.0 + id.length / 10.0 + id.first().code / 1000.0, 77.0), listOf(type), "", km)

    private val falls = place("falls", "Monkey Falls", "waterfall")
    private val temple = place("temple", "Perur Temple", "attraction")
    private val museum = place("museum", "City Museum", "attraction", km = 4.0)

    private fun order(prefs: Preferences) =
        OnPhoneScorer.pick(listOf(museum, temple, falls), prefs, 3).map { it.place.id }

    @Test
    fun defaultPreferencesPutNatureFirstAndTownLast() =
        assertEquals(listOf("falls", "temple", "museum"), order(Preferences.DEFAULT))

    @Test
    fun likesChangeTheOrder() =
        assertEquals("temple", order(Preferences.DEFAULT.copy(likes = listOf("temples"))).first())

    @Test
    fun avoidLowersTheScore() {
        val avoiding = Preferences.DEFAULT.copy(avoid = listOf("falls"))
        assertTrue(OnPhoneScorer.score(falls, avoiding) < OnPhoneScorer.score(falls, Preferences.DEFAULT))
    }

    @Test
    fun pickedSetIsVaried() {
        val many = (1..5).map { place("w$it", "Falls $it", "waterfall") } + place("d", "Aliyar Dam", "dam")
        assertTrue("d" in OnPhoneScorer.pick(many, Preferences.DEFAULT, 3).map { it.place.id })
    }
}
