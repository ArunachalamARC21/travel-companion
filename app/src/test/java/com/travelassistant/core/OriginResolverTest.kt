package com.travelassistant.core

import com.travelassistant.ui.FakeLocationProvider
import com.travelassistant.ui.FakePreferencesRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class OriginResolverTest {

    private val location = FakeLocationProvider()
    private val resolver = OriginResolver(FakePreferencesRepository(), location, Manager())

    private suspend fun resolve(permission: Boolean = true, on: Boolean = true, from: PlanFrom = PlanFrom.MyLocation) =
        resolver.resolve(from, permission, on)

    @Test
    fun readsPositionAfreshEveryTime() = runTest {
        location.location = GeoPoint(1.0, 2.0)
        assertEquals(GeoPoint(1.0, 2.0), resolve().point)
        location.location = GeoPoint(3.0, 4.0)
        assertEquals(GeoPoint(3.0, 4.0), resolve().point)
        assertEquals(2, location.calls)
    }

    @Test
    fun saysGpsOnlyForAnExactReading() = runTest {
        location.location = GeoPoint(1.0, 2.0)
        location.accuracyM = 12f
        assertEquals(StartKind.GPS, resolve().kind)
        location.accuracyM = 900f
        assertEquals(StartKind.APPROXIMATE, resolve().kind)
    }

    @Test
    fun worksAgainAfterLocationIsSwitchedBackOn() = runTest {
        location.location = GeoPoint(1.0, 2.0)
        val off = resolve(on = false)
        assertEquals(StartKind.HOME_LOCATION_OFF, off.kind)
        assertEquals(Preferences.DEFAULT.homeLocation, off.point)
        assertEquals(GeoPoint(1.0, 2.0), resolve(on = true).point)
    }

    @Test
    fun usesHomeBaseWithoutPermissionOrReading() = runTest {
        assertEquals(StartKind.HOME_NO_PERMISSION, resolve(permission = false).kind)
        assertEquals(StartKind.HOME_NO_FIX, resolve().kind)
        location.fail = true
        assertEquals("New Delhi", resolve().name)
        location.fail = false
        location.hang = true
        assertEquals(StartKind.HOME_NO_FIX, resolve().kind)
    }

    @Test
    fun aChosenTownNeedsNoPosition() = runTest {
        val town = PlanFrom.Town("Ooty", "Nilgiris", GeoPoint(11.41, 76.70))
        val origin = resolve(permission = false, from = town)
        assertEquals(StartKind.TOWN, origin.kind)
        assertEquals(town.point, origin.point)
        assertEquals(0, location.calls)
    }
}
