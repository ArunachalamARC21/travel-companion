package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import com.travelassistant.core.Manager
import com.travelassistant.core.RoutePlan
import com.travelassistant.core.Vehicle
import com.travelassistant.core.Via
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTest {
    private val from = GeoPoint(11.0, 76.9)
    private val to = GeoPoint(11.1, 76.7)

    private fun route(shape: String, km: Double) = ValhallaRoute(km, 60, emptyList(), shape, emptyList())

    private class FakeEngine(
        val replies: MutableList<List<ValhallaRoute>>,
        val edges: Map<String, List<RoadEdge>>,
    ) : RouteEngine {
        val asked = mutableListOf<Map<String, Double>>()

        override suspend fun route(
            points: List<GeoPoint>,
            costing: String,
            options: Map<String, Double>,
            alternates: Int,
        ): List<ValhallaRoute> {
            asked += options
            return if (replies.isEmpty()) error("no route") else replies.removeAt(0)
        }

        override suspend fun edges(shape: String, costing: String): List<RoadEdge> =
            edges[shape] ?: error("not checked")
    }

    private fun plan(engine: FakeEngine) =
        runBlocking { RoutingService(engine, Manager()).plan(from, to, Vehicle.SCOOTY) }

    @Test
    fun saysWhichRouteAvoidsTheCity() {
        val engine = FakeEngine(
            mutableListOf(listOf(route("fast", 30.0), route("green", 35.0))),
            mapOf(
                "fast" to listOf(RoadEdge(6.0, 12, "primary"), RoadEdge(24.0, 2, "primary")),
                "green" to listOf(RoadEdge(1.0, 9, "primary"), RoadEdge(36.0, 1, "tertiary")),
            ),
        )
        val plan = plan(engine).getOrThrow()
        assertEquals(2, plan.options.size)
        assertEquals(1, plan.quieter)
        assertTrue(plan.verdict.startsWith("Route B avoids city stretches"))
        assertEquals(listOf("Fastest"), plan.options[0].tags)
        assertEquals(listOf("Avoids city", "Scenic", "Least town riding"), plan.options[1].tags)
    }

    private fun tags(townOfFast: Double, townOfOther: Double, otherKm: Double): List<List<String>> {
        fun edges(town: Double) = listOf(RoadEdge(town, 12, "primary"), RoadEdge(20.0, 1, "primary"))
        val engine = FakeEngine(
            mutableListOf(listOf(route("fast", 100.0), route("other", otherKm))),
            mapOf("fast" to edges(townOfFast), "other" to edges(townOfOther)),
        )
        return plan(engine).getOrThrow().options.map { it.tags }
    }

    @Test
    fun avoidsCityNeedsARealSavingWithoutABigDetour() {
        assertTrue("Avoids city" in tags(20.0, 12.0, 115.0)[1])
        // Less than 3 km saved.
        assertTrue(tags(10.0, 7.5, 110.0).none { "Avoids city" in it })
        // Less than a quarter saved.
        assertTrue(tags(40.0, 32.0, 110.0).none { "Avoids city" in it })
        // More than a fifth longer: offered apart, with no other label.
        assertEquals(listOf("Optional longer route", "Least town riding"), tags(20.0, 5.0, 130.0)[1])
    }

    @Test
    fun theQuietestRouteIsAlwaysMarkedWithNumbers() {
        val plan = planOf(Measured(73.0, 184, 24.0, 0.3), Measured(75.0, 194, 22.0, 0.3))
        assertTrue("Least town riding" in plan.options[1].tags)
        assertEquals("2.0 km less town riding than route A, +10 min", plan.options[1].townNote)
        // Too little to be recommended.
        assertNull(plan.quieter)
    }

    @Test
    fun townStreetsSharedByEveryRouteAreNotCompared() {
        // Two roads that leave town together for 10 km, then part.
        val start = (0..10).map { GeoPoint(11.0, 76.0 + it * 0.009) }
        val north = start + (1..20).map { GeoPoint(11.0 + it * 0.004, 76.09 + it * 0.009) }
        val south = start + (1..20).map { GeoPoint(11.0 - it * 0.004, 76.09 + it * 0.009) }
        fun road(points: List<GeoPoint>) = ValhallaRoute(30.0, 60, points, "", emptyList())
        // Town for the first third of each.
        val edges = listOf(RoadEdge(9.0, 12, "primary"), RoadEdge(21.0, 1, "primary"))
        assertEquals(9.0, sharedTownKm(road(north), edges, listOf(road(south))), 0.001)
        val later = listOf(RoadEdge(20.0, 1, "primary"), RoadEdge(9.0, 12, "primary"), RoadEdge(1.0, 1, "primary"))
        assertEquals(0.0, sharedTownKm(road(north), later, listOf(road(south))), 0.001)
        assertEquals(listOf(9.0), townStretches(road(north), later).map { it.km })
    }

    @Test
    fun asksForARoadAroundATownOnTheWay() {
        val line = (0..50).map { GeoPoint(11.0, 76.0 + it * 0.01) }
        val around = line.map { GeoPoint(it.lat + if (it.lng in 76.2..76.3) 0.02 else 0.0, it.lng) }
        val kept = mutableListOf<List<GeoPoint>>()
        val engine = object : RouteEngine {
            override suspend fun route(
                points: List<GeoPoint>, costing: String, options: Map<String, Double>, alternates: Int,
            ) = listOf(ValhallaRoute(55.0, 100, line, "main", emptyList()))

            override suspend fun edges(shape: String, costing: String) =
                if (shape == "main") {
                    listOf(RoadEdge(22.0, 1, "primary"), RoadEdge(8.0, 12, "primary"), RoadEdge(25.0, 1, "primary"))
                } else {
                    listOf(RoadEdge(58.0, 1, "primary"))
                }

            override suspend fun avoiding(
                from: GeoPoint, to: GeoPoint, costing: String, areas: List<GeoPoint>,
            ): ValhallaRoute {
                kept += areas
                return ValhallaRoute(58.0, 108, around, "around", emptyList())
            }
        }
        val plan = runBlocking { RoutingService(engine, Manager()).plan(from, to, Vehicle.SCOOTY) }.getOrThrow()
        assertEquals(1, kept.first().size)
        assertEquals(listOf("Avoids city", "Scenic", "Least town riding"), plan.options[1].tags)
        assertEquals(1, plan.quieter)
    }

    /** A route as measured on the road: length, time, town km and share of open country. */
    private class Measured(val km: Double, val minutes: Int, val town: Double, val open: Double)

    private fun planOf(vararg measured: Measured): RoutePlan {
        val routes = measured.mapIndexed { i, m -> ValhallaRoute(m.km, m.minutes, emptyList(), "r$i", emptyList()) }
        val edges = measured.mapIndexed { i, m ->
            val open = m.km * m.open
            "r$i" to listOf(
                RoadEdge(m.town, 12, "primary"),
                RoadEdge(open, 1, "primary"),
                RoadEdge(m.km - m.town - open, 4, "primary"),
            )
        }.toMap()
        return plan(FakeEngine(mutableListOf(routes), edges)).getOrThrow()
    }

    /** Coimbatore to Coonoor by scooty, as measured. */
    @Test
    fun coonoorTooLongARouteDoesNotBlockTheLabelAndIsNotShown() {
        val plan = planOf(
            Measured(73.0, 184, 31.1, 0.31),
            Measured(78.0, 204, 22.1, 0.29),
            Measured(90.0, 251, 23.7, 0.25),
        )
        assertEquals(listOf(73.0, 78.0), plan.options.map { it.km })
        assertEquals(listOf("Avoids city", "Least town riding"), plan.options[1].tags)
        assertEquals(1, plan.quieter)
    }

    /** Coimbatore to Palapetty: 209 km to save about 1 km of town riding. */
    @Test
    fun palapettyALongRouteThatOffersNothingBetterIsHidden() {
        val plan = planOf(Measured(138.0, 267, 30.2, 0.21), Measured(209.0, 481, 29.2, 0.24))
        assertEquals(listOf(138.0), plan.options.map { it.km })
        assertNull(plan.quieter)
        assertTrue("longer without being better" in plan.verdict)
    }

    @Test
    fun aLongerRouteSaysWhatItOffersAndCostsAndIsNotSelected() {
        val plan = planOf(Measured(100.0, 200, 20.0, 0.2), Measured(125.0, 260, 8.0, 0.5))
        val long = plan.options[1]
        assertEquals(listOf("Optional longer route", "Least town riding"), long.tags)
        assertEquals(
            "12 km less town riding, more open country, +25 km, +1 h compared with the fastest",
            long.tradeOff,
        )
        assertNull(plan.quieter)
    }

    @Test
    fun aLongListOfStopsIsAskedForInParts() {
        val sizes = mutableListOf<Int>()
        val engine = object : RouteEngine {
            override suspend fun route(
                points: List<GeoPoint>, costing: String, options: Map<String, Double>, alternates: Int,
            ) = error("not used")

            override suspend fun edges(shape: String, costing: String) = error("not used")

            override suspend fun via(from: GeoPoint, to: GeoPoint, via: List<Via>, costing: String): ValhallaRoute {
                sizes += via.size + 2
                return route("part", 10.0)
            }
        }
        val stops = (1..15).map { Via(GeoPoint(11.0, 76.0 + it * 0.01), true) }
        val drive = runBlocking { RoutingService(engine, Manager()).drive(from, to, Vehicle.CAR, stops) }.getOrThrow()
        assertEquals(listOf(10, 8), sizes)
        assertEquals(20.0, drive.km, 0.001)
    }

    @Test
    fun asksAgainUntilThereAreThreeRoutes() {
        val engine = FakeEngine(
            mutableListOf(
                listOf(route("a", 30.0)),
                listOf(route("b", 34.0)),
                // Too long to be a sensible choice.
                listOf(route("far", 60.0)),
                listOf(route("c", 35.0)),
            ),
            emptyMap(),
        )
        assertEquals(listOf(30.0, 34.0, 35.0), plan(engine).getOrThrow().options.map { it.km })
    }

    @Test
    fun doesNotOfferTheSameRoadTwice() {
        val engine = FakeEngine(
            mutableListOf(listOf(route("a", 30.0)), listOf(route("a", 30.0)), listOf(route("b", 35.0))),
            mapOf("a" to listOf(RoadEdge(30.0, 1, "primary")), "b" to listOf(RoadEdge(3.0, 6, "residential"))),
        )
        val plan = plan(engine).getOrThrow()
        assertEquals(2, plan.options.size)
        assertEquals(0, plan.quieter)
        assertEquals(3.0, plan.options[1].narrowKm!!, 0.001)
    }

    @Test
    fun oneRoadOrNoCheckIsSaidPlainly() {
        val one = plan(FakeEngine(mutableListOf(listOf(route("a", 30.0))), emptyMap())).getOrThrow()
        assertEquals(1, one.options.size)
        assertNull(one.options[0].cityKm)

        val unchecked = plan(
            FakeEngine(mutableListOf(listOf(route("a", 30.0), route("b", 35.0))), emptyMap()),
        ).getOrThrow()
        assertNull(unchecked.quieter)
        assertTrue("couldn't be checked" in unchecked.verdict)
    }

    @Test
    fun noRouteAtAllIsAClearFailure() =
        assertTrue(plan(FakeEngine(mutableListOf(), emptyMap())).exceptionOrNull()!!.message!!.startsWith("Couldn't"))
}
