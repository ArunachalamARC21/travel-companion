package com.travelassistant.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GarageTest {
    private val jeep = MyVehicle("j", "Thar", VehicleType.FOURBY4, 4, Fuel.DIESEL, 12.0)

    @Test
    fun startsWithBothVehiclesAndKeepsAtLeastOne() {
        val start = RideSettings(scootyKmPerLitre = 50.0)
        assertEquals(listOf("My scooty", "My car"), start.garage().map { it.name })
        assertEquals(50.0, start.garage().first().mileage)
        val one = start.withoutVehicle("car")
        assertEquals(one, one.withoutVehicle("scooty"))
    }

    @Test
    fun aFourByFourTakesRoughRoadsOnlyWhenChosen() {
        assertEquals(Vehicle.CAR, jeep.type.routing(false))
        assertEquals(Vehicle.ROUGH, jeep.type.routing(true))
        assertEquals("j", RideSettings().withVehicle(jeep).copy(vehicleId = "j").current(Vehicle.ROUGH).id)
    }

    @Test
    fun costUsesThatFuelsPrice() {
        val ride = RideSettings(roundTrip = false, petrolPerLitre = 100.0, vehicleId = "j", prices = mapOf(Fuel.DIESEL to 90.0))
            .withVehicle(jeep)
        assertEquals(900.0, costEstimate(120.0, Vehicle.CAR, emptyMap(), ride).fuel!!, 0.01)
    }
}
