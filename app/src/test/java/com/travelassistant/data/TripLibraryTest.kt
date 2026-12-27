package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Stop
import com.travelassistant.core.Trip
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TripLibraryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home = Stop("Home", GeoPoint(11.0, 77.0))
    private fun to(name: String) = Trip().replacedBy(home, emptyList(), Stop(name, GeoPoint(10.5, 76.9)), emptyList())

    private var time = 0L
    private fun store() = FileTripStore(File(folder.root, "trip.json")) { ++time }

    @Test
    fun keepsFifteenAndSaysWhichWentAndEditingDoesNotCopy() {
        val store = store()
        (1..15).forEach { assertNull(store.save(to("Place $it"))) }
        assertEquals("Place 1", store.save(to("Place 16")))
        assertEquals(15, store.saved.value.size)
        store.update { it.add(Stop("Extra", GeoPoint(10.0, 76.0))) }
        assertNull(store.save(store.trip.value))
        assertEquals(15, store.saved.value.size)
        assertEquals(2, store().saved.value.first().trip.stops.size)
    }

    @Test
    fun aRoundTripComesBackThroughItsStops() {
        val trip = Trip().replacedBy(home, listOf(Stop("A", home.point)), Stop("B", home.point), emptyList(), true)
        assertEquals(listOf("A", "Home"), trip.returnStops().map { it.name })
    }

    @Test
    fun theTripFromBeforeTheListIsKept() {
        File(folder.root, "trip.json")
            .writeText("""{"stops":[{"name":"Valparai","point":{"lat":10.3,"lng":76.9}}]}""")
        assertEquals(listOf("Valparai"), store().saved.value.map { it.name })
    }
}
