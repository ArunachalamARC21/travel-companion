package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.RouteStop
import com.travelassistant.core.Stop
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FamousTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** A rough line through Coonoor. */
    private val throughCoonoor = listOf(
        GeoPoint(11.30, 76.80), GeoPoint(11.3437, 76.7947), GeoPoint(11.3564, 76.7997), GeoPoint(11.3636, 76.8043),
    )

    @Test
    fun listedPlacesOnTheWayComeInRoadOrder() = assertEquals(
        listOf("Indian Bakery (by Coonoor bus stand)", "Sim's Park", "Highfield Tea Estate"),
        famousAlong(throughCoonoor).map { it.name },
    )

    @Test
    fun everyEntryHasASourceThatIsNotWikipedia() {
        val links = FAMOUS_PLACES.map { it.sourceUrl!! } + TOWN_SPECIALITIES.map { it.sourceUrl }
        assertTrue(links.all { it.startsWith("https://") && "wiki" !in it })
    }

    @Test
    fun townsNotOnTheRouteAreLeftOut() {
        assertEquals(setOf("Coonoor"), specialitiesAlong(throughCoonoor).map { it.town }.toSet())
        assertTrue(specialitiesAlong(listOf(GeoPoint(11.0168, 76.9558))).isEmpty())
    }

    @Test
    fun aMapEntryForAListedPlaceIsNotOfferedTwice() {
        val park = RouteStop("Sim's Park", "Park", GeoPoint(11.3565, 76.7998), 0.0, 0.0)
        assertTrue(isListed(park, famousAlong(throughCoonoor)))
    }

    @Test
    fun yourOwnPlacesAreSavedAndShownOnlyNearTheRoad() {
        val file = File(folder.root, "mine.json")
        val near = Stop("Tea stall", GeoPoint(11.345, 76.795))
        val far = Stop("Far away", GeoPoint(10.0, 78.0))
        FilePlaceList(file).update { listOf(near, far) }
        val saved = FilePlaceList(file).places.value
        assertEquals(listOf(near, far), saved)
        assertEquals(listOf("Tea stall"), ownAlong(throughCoonoor, saved).map { it.name })
        assertFalse(ownAlong(emptyList(), saved).isNotEmpty())
    }
}
