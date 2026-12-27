package com.travelassistant.core

import kotlinx.serialization.Serializable

enum class VehicleType(val label: String, val seats: Int) {
    SCOOTY("Scooty", 2), BIKE("Bike", 2), CAR("Hatchback or sedan", 5), SUV("SUV", 7), FOURBY4("4x4", 5);

    /** The kind of routing this type gets. Only a 4x4 can be sent down rough roads, and only if chosen. */
    fun routing(roughRoads: Boolean): Vehicle = when (this) {
        SCOOTY -> Vehicle.SCOOTY
        BIKE -> Vehicle.BIKE
        CAR, SUV -> Vehicle.CAR
        FOURBY4 -> if (roughRoads) Vehicle.ROUGH else Vehicle.CAR
    }
}

/** [unit] is what the price and the mileage are counted in. */
enum class Fuel(val label: String, val unit: String) {
    PETROL("Petrol", "litre"), DIESEL("Diesel", "litre"), CNG("CNG", "kg"), EV("EV", "full charge")
}

@Serializable
data class MyVehicle(
    val id: String,
    val name: String,
    val type: VehicleType,
    val seats: Int,
    val fuel: Fuel = Fuel.PETROL,
    /** Kilometres a litre or a kg, or for an EV the range in kilometres on a full charge. */
    val mileage: Double? = null,
)

/** The vehicles on the phone, or the two the app started with. There is always at least one. */
fun RideSettings.garage(): List<MyVehicle> = vehicles.ifEmpty {
    listOf(
        MyVehicle("scooty", "My scooty", VehicleType.SCOOTY, 2, mileage = scootyKmPerLitre),
        MyVehicle("car", "My car", VehicleType.CAR, 5, mileage = carKmPerLitre),
    )
}

/** The vehicle in use for [routing]: the chosen one if it is of that kind, else the first that is. */
fun RideSettings.current(routing: Vehicle): MyVehicle {
    fun fits(v: MyVehicle) = v.type.routing(roughRoads = false) == routing ||
        v.type.routing(roughRoads = true) == routing
    val all = garage()
    return all.firstOrNull { it.id == vehicleId && fits(it) } ?: all.firstOrNull(::fits) ?: all.first()
}

fun RideSettings.price(fuel: Fuel): Double? = prices[fuel] ?: petrolPerLitre.takeIf { fuel == Fuel.PETROL }

/** Adds [vehicle], or replaces the one with its id. */
fun RideSettings.withVehicle(vehicle: MyVehicle): RideSettings {
    val all = garage()
    val next = if (all.any { it.id == vehicle.id }) all.map { if (it.id == vehicle.id) vehicle else it }
    else all + vehicle
    return copy(vehicles = next)
}

/** Removes a vehicle, unless it is the only one. */
fun RideSettings.withoutVehicle(id: String): RideSettings {
    val next = garage().filterNot { it.id == id }
    return if (next.isEmpty()) this else copy(vehicles = next, vehicleId = vehicleId.takeUnless { it == id })
}

/** A warning for more people than the vehicle seats, or null. */
fun seatWarning(vehicle: MyVehicle, people: Int): String? =
    if (people > vehicle.seats) "${vehicle.name} seats ${vehicle.seats}. You have entered $people people." else null
