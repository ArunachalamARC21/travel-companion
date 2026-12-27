package com.travelassistant.data

import com.travelassistant.core.Candidate
import com.travelassistant.core.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceFilterTest {
    private fun place(id: String, name: String, km: Double, lat: Double = 11.0) =
        Candidate(id, name, GeoPoint(lat, 77.0), emptyList(), "", km)

    private fun ids(vararg places: Candidate) = filterPlaces(places.toList()).map { it.id }

    @Test
    fun keepsExactlyUpTo200Km() =
        assertEquals(listOf("a"), ids(place("a", "A", 200.0), place("b", "B", 200.1)))

    @Test
    fun dropsRepeatedIdsAndNearbySameNames() = assertEquals(
        listOf("a", "c"),
        ids(
            place("a", "Chimmini Dam", 10.0),
            place("a", "Chimmini Dam", 10.0),
            place("b", "chimmini dam ", 11.0, lat = 11.01),
            place("c", "Chimmini Dam", 50.0, lat = 11.4),
        ),
    )

    @Test
    fun dropsMapNoise() = assertEquals(
        listOf("d"),
        ids(
            place("a", "Check Dam", 5.0),
            place("b", "Anamalai Tiger Reserve Buffer Area", 6.0),
            place("c", "Sanctuary entrance", 7.0),
            place("d", "Aliyar Dam", 8.0),
        ),
    )
}
