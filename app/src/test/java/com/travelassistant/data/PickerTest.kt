package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerTest {
    private fun place(id: String, name: String, lat: Double = 11.0 + id.first().code / 100.0) =
        Candidate(id, name, GeoPoint(lat, 77.0), emptyList(), "", 48.4)

    private val places = listOf(
        place("a", "A Falls"), place("b", "B Falls"), place("c", "C Dam"), place("d", "D Viewpoint"),
    )

    private fun fit(value: Double) = PlaceScores(value, null, null, null)

    private fun pick(scores: Map<String, PlaceScores>, count: Int) =
        pickPlaces(places, scores, Preferences.DEFAULT, count)

    @Test
    fun bestFitFirstWithVariety() {
        val scores = mapOf("a" to fit(0.9), "b" to fit(0.85), "c" to fit(0.8))
        assertEquals(listOf("a", "c", "b"), pick(scores, 3).map { it.place.id })
    }

    @Test
    fun missingScoresAreFilledOnThePhone() {
        val picks = pick(mapOf("c" to fit(0.5)), 3)
        assertEquals("c", picks.first().place.id)
        assertEquals(3, picks.map { it.place.id }.distinct().size)
    }

    @Test
    fun tiesGoToTheBetterOnPhoneScore() {
        val scores = mapOf("c" to fit(0.7), "a" to fit(0.7))
        assertEquals("a", pick(scores, 1).single().place.id)
    }

    @Test
    fun oneSpotIsNotSuggestedTwice() {
        val close = listOf(place("a", "A Falls", 11.0), place("c", "C Dam", 11.001), place("d", "D Peak", 11.5))
        val scores = mapOf("a" to fit(0.9), "c" to fit(0.8), "d" to fit(0.5))
        assertEquals(listOf("a", "d"), pickPlaces(close, scores, Preferences.DEFAULT, 2).map { it.place.id })
    }

    @Test
    fun reasonUsesOnlyTheProbabilities() = assertEquals(
        "A longish ride for your scooty: 48 km in a straight line, road distance not known. " +
            "Waterfall. Fit with your preferences: 80%. Very likely green surroundings, likely away from town crowds.",
        pick(mapOf("a" to PlaceScores(0.8, 0.95, 0.7, 0.3)), 1).single().reason,
    )
}
