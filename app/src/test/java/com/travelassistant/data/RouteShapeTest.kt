package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.Extras
import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Preferences
import com.travelassistant.core.RouteOption
import com.travelassistant.core.RouteStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteShapeTest {
    /** A straight road going east, about 55 km long. */
    private val road = (0..50).map { GeoPoint(11.0, 76.0 + it * 0.01) }

    private fun place(name: String, lng: Double, lat: Double = 11.0, type: String = "viewpoint", fame: Int = 0) =
        Candidate(name, name, GeoPoint(lat, lng), listOf(type), "", 0.0, fame = fame, notable = fame > 0)

    private fun stops(places: List<Candidate>, extras: Extras = Extras()) = pickStops(
        alongRoute(road, places), 55.0, Preferences.DEFAULT.copy(extras = extras),
    ).map { it.name }

    @Test
    fun onlyPlacesBesideTheRoadAndAwayFromTheEndsAreStops() = assertEquals(
        listOf("Near"),
        stops(listOf(place("Near", 76.2, lat = 11.01), place("Far", 76.3, lat = 11.1), place("Start", 76.01))),
    )

    @Test
    fun theBetterKnownOfTwoNeighboursIsChosenAndStopsAreInRoadOrder() = assertEquals(
        listOf("Known", "Later"),
        stops(listOf(place("Later", 76.4), place("Plain", 76.150), place("Known", 76.151, fame = 9))),
    )

    @Test
    fun heritageShowsOnlyWhenSwitchedOn() {
        val fort = listOf(place("Fort", 76.25, type = "historic fort"))
        assertEquals(emptyList<String>(), stops(fort))
        assertEquals(listOf("Fort"), stops(fort, Extras(heritage = true)))
    }

    @Test
    fun placesAtTheEndsAreListedForThatTownWithFewTemples() {
        val start = road.first()
        val places = listOf(
            place("Temple 1", 76.0, type = "place_of_worship", fame = 9),
            place("Temple 2", 76.01, type = "place_of_worship", fame = 8),
            place("Temple 3", 76.02, type = "place_of_worship", fame = 7),
            place("Fort", 76.01, type = "historic fort", fame = 6),
            place("Unknown", 76.01),
            place("On the way", 76.25, fame = 9),
        )
        assertEquals(
            listOf("Temple 1", "Temple 2", "Fort"),
            townPlaces(places, start, 0.0, Preferences.DEFAULT).map { it.name },
        )
        assertTrue(inTown(places[0], start, road.last()))
        assertFalse(inTown(places.last(), start, road.last()))
    }

    @Test
    fun aDriveStopsAtTheChosenPlacesInRoadOrder() {
        val route = RouteOption(55.0, 60, road, emptyList())
        val chosen = listOf(
            RouteStop("Far", "", GeoPoint(11.0, 76.45), 49.0, 0.0),
            RouteStop("Near", "", GeoPoint(11.0, 76.1), 11.0, 0.0),
        )
        val via = viaPoints(route, chosen)
        assertEquals(listOf(76.1, 76.45), via.filter { it.isStop }.map { it.point.lng })
        // Steering points keep the chosen road between them, in order.
        assertTrue(via.any { !it.isStop })
        assertEquals(via.map { it.point.lng }.sorted(), via.map { it.point.lng })
    }

    @Test
    fun noticesARouteThatGoesOutAndBack() {
        assertFalse(doublesBack(road))
        assertTrue(doublesBack(road + road.reversed()))
    }

    @Test
    fun aLongRouteIsCutIntoJoinedPieces() {
        val cut = pieces(road, 20.0)
        assertEquals(3, cut.size)
        assertEquals(cut[0].last(), cut[1].first())
        assertEquals(road.last(), cut.last().last())
    }
}
