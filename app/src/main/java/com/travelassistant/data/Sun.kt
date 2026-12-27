package com.travelassistant.data

import com.travelassistant.core.GeoPoint
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** India Standard Time, in minutes ahead of UTC. */
private const val IST = 330

/** The sun's edge on the horizon, allowing for the air bending its light. */
private const val HORIZON_DEGREES = 90.833

/** Minutes after midnight in India. */
data class SunTimes(val rise: Int, val set: Int)

/** NOAA's sunrise equations, good to a few minutes. Worked out on the phone, for places in India. */
fun sunTimes(date: LocalDate, at: GeoPoint): SunTimes {
    val year = 2 * PI / date.lengthOfYear() * (date.dayOfYear - 1)
    val equationOfTime = 229.18 * (
        0.000075 + 0.001868 * cos(year) - 0.032077 * sin(year) -
            0.014615 * cos(2 * year) - 0.040849 * sin(2 * year)
        )
    val declination = 0.006918 - 0.399912 * cos(year) + 0.070257 * sin(year) -
        0.006758 * cos(2 * year) + 0.000907 * sin(2 * year) -
        0.002697 * cos(3 * year) + 0.00148 * sin(3 * year)
    val latitude = Math.toRadians(at.lat)
    val hourAngle = Math.toDegrees(
        acos(
            cos(Math.toRadians(HORIZON_DEGREES)) / (cos(latitude) * cos(declination)) -
                tan(latitude) * tan(declination),
        ),
    )
    fun local(angle: Double) = (720 - 4 * (at.lng + angle) - equationOfTime + IST).roundToInt()
    return SunTimes(rise = local(hourAngle), set = local(-hourAngle))
}
