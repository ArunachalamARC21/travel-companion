package com.travelassistant.data

import com.travelassistant.core.parseClock
import java.time.DayOfWeek

private val DAYS = listOf("Mo", "Tu", "We", "Th", "Fr", "Sa", "Su")

/** For each day of the week, the minutes it is open. A span may run past midnight. */
internal class OpeningHours(private val week: List<List<IntRange>>) {
    fun openOn(day: DayOfWeek): Boolean = week[day.ordinal].isNotEmpty()

    fun openAt(day: DayOfWeek, minute: Int): Boolean =
        week[day.ordinal].any { minute in it } ||
            week[(day.ordinal + 6) % 7].any { minute + 24 * 60 in it }
}

/**
 * The common forms of OpenStreetMap's opening_hours, such as "Mo-Sa 09:00-13:00,14:00-18:00; Su off".
 * Anything else gives null, so hours are never guessed. Public holidays are not considered.
 */
internal fun parseHours(text: String): OpeningHours? {
    if (text.trim() == "24/7") return OpeningHours(List(7) { listOf(0 until 24 * 60) })
    val week = MutableList(7) { emptyList<IntRange>() }
    var any = false
    for (rule in text.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
        if (rule.startsWith("PH")) continue
        val startsWithDay = DAYS.any { rule.startsWith(it) }
        val days = if (startsWithDay) daysOf(rule.substringBefore(' ')) ?: return null else (0..6).toList()
        val rest = if (startsWithDay) rule.substringAfter(' ', "").trim() else rule
        val spans = if (rest == "off" || rest == "closed") {
            emptyList()
        } else {
            rest.split(',').map { span(it.trim()) ?: return null }
        }
        days.forEach { week[it] = spans }
        any = true
    }
    return if (any) OpeningHours(week) else null
}

private fun daysOf(text: String): List<Int>? = text.split(',').filter { it != "PH" }.flatMap { part ->
    val ends = part.split('-').map { DAYS.indexOf(it) }
    if (ends.size > 2 || ends.any { it < 0 }) return null
    val (from, to) = ends.first() to ends.last()
    generateSequence(from) { if (it == to) null else (it + 1) % 7 }.toList()
}

/** "09:00-17:30". The last minute is the one before closing. */
private fun span(text: String): IntRange? {
    val ends = text.split('-')
    if (ends.size != 2) return null
    val open = parseClock(ends[0]) ?: return null
    val close = if (ends[1].trim() == "24:00") 24 * 60 else parseClock(ends[1]) ?: return null
    return if (close > open) open until close else open until close + 24 * 60
}
