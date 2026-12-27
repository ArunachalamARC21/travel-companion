package com.travelassistant.data

import com.travelassistant.core.Song
import java.text.Normalizer

private val MARKS = Regex("\\p{Mn}+")
private val BRACKETS = Regex("\\(.*?\\)|\\[.*?]")
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")

/** Lower case words, without accents or punctuation. */
private fun words(text: String): List<String> =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
        .split(NOT_WORD).filter { it.isNotEmpty() }

private fun compact(text: String) = words(text).joinToString("")

/** A title without "(From ...)", "- Remastered" and the like. */
private fun bareTitle(title: String) =
    compact(title.substringBefore(" - ").replace(BRACKETS, " ")).ifEmpty { compact(title) }

/** The same song whatever the capitals and punctuation. */
fun songKey(song: Song): String = "${bareTitle(song.title)}|${compact(song.artist)}"

/** 1 for equal texts, falling with each letter that has to be changed. */
private fun alike(a: String, b: String): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    var previous = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        row[0] = i
        for (j in 1..b.length) {
            val change = previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
            row[j] = minOf(change, previous[j] + 1, row[j - 1] + 1)
        }
        previous = row
    }
    return 1.0 - previous[b.length].toDouble() / maxOf(a.length, b.length)
}

internal fun titleScore(wanted: String, found: String): Double {
    val a = bareTitle(wanted)
    val b = bareTitle(found)
    val score = alike(a, b)
    // "Munbe Vaa" against "Munbe Vaa En Anbe" is likely but not certain.
    val begins = minOf(a.length, b.length) >= 5 && (a.startsWith(b) || b.startsWith(a))
    return if (begins) maxOf(score, 0.7) else score
}

/** 1 if one of [found] is the wanted artist, 0.5 if only part of a name agrees, else 0. */
internal fun artistScore(wanted: String, found: List<String>): Double {
    val all = compact(wanted)
    val named = words(wanted).filter { it.length > 2 }.toSet()
    var best = 0.0
    for (artist in found) {
        val one = compact(artist)
        if (one.isEmpty() || all.isEmpty()) continue
        val parts = words(artist).filter { it.length > 2 }
        val whole = alike(one, all) >= 0.85 || (one.length >= 5 && one in all) || (all.length >= 5 && all in one) ||
            (parts.size > 1 && named.containsAll(parts))
        if (whole) return 1.0
        if (parts.any { it in named }) best = 0.5
    }
    return best
}

private val CREDITS = Regex("[,&/;+]|\\b(?:feat|ft|featuring|and|with)\\b\\.?", RegexOption.IGNORE_CASE)

/** True if one of the [named] artists is among those credited, allowing for spelling variants. */
internal fun isBy(credit: String, named: List<String>): Boolean =
    (credit.split(CREDITS) + credit).any { it.isNotBlank() && artistScore(it, named) == 1.0 }

/** Certain enough to play without asking. */
internal fun isSure(song: Song, title: String, artists: List<String>): Boolean =
    titleScore(song.title, title) >= 0.85 && artistScore(song.artist, artists) == 1.0
