package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightBanAndMealsTest {
    private val ghat = listOf(GeoPoint(11.50, 77.14), GeoPoint(11.5528, 77.1389), GeoPoint(11.6233, 77.1293), GeoPoint(11.65, 77.127))
    private val elsewhere = listOf(GeoPoint(11.0, 76.9), GeoPoint(10.8, 76.6))

    @Test
    fun onlyRoadsUsingTheGhatAreWarned() {
        assertNull(nightBan(elsewhere, 60, 22 * 60, 0, false))
        assertTrue(nightBan(ghat, 60, 22 * 60, 0, false)!!.closed)
    }

    @Test
    fun aSafeStartClearsBothLegs() {
        val open = nightBan(ghat, 60, 8 * 60, 60, true)!!
        assertEquals(false, open.closed)
        val late = nightBan(ghat, 60, 20 * 60, 60, true)!!
        assertTrue(late.closed)
        assertEquals(false, nightBan(ghat, 60, late.safeStart!!, 60, true)!!.closed)
    }

    @Test
    fun mealsFollowTheRide() {
        val meals = mealStops(elsewhere, 120, 6 * 60, 7 * 60, true).map { it.meal }
        assertEquals(listOf(Meal.BREAKFAST, Meal.LUNCH, Meal.TEA), meals)
    }

    @Test
    fun threeOptionsPerMeal() {
        val at = elsewhere.first()
        val eating = Eating((1..5).map { Eatery("P$it", "Cafe", at, null, false) }, emptyList())
        val found = mealOptions(eating, listOf(MealStop(Meal.LUNCH, 780, at)), LocalDate.of(2026, 12, 28))
        assertEquals(3, found.single().second.size)
    }

    @Test
    fun mustVisitMatchesTheDestination() {
        assertTrue(mustVisit("Coonoor", GeoPoint(11.35, 76.8), 50.0).all { it.sourceUrl != null })
        assertTrue(mustVisit("Nowhere", GeoPoint(11.35, 76.8), 50.0).isEmpty())
    }
}
