package com.theerfan.mu.song

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/** Tab instructions only. Detection cannot confirm which fingering produced a pitch. */
data class Technique(val label: String, val slide: Boolean = false, val from: Int? = null)

fun Song.cues(): List<Technique?> {
    val last = mutableMapOf<Int, Int>()
    val outgoing = mutableSetOf<Int>()
    val slideOut = source.lowercase() in setOf("gp", "gp3", "gp4", "gp5", "gp6", "gp7", "gpx", "musicxml", "xml", "mxl", "tex")
    return events.mapIndexed { i, e ->
        val note = e.notes.singleOrNull()
        val prev = note?.let { last[it.string] }
        val linked = prev?.takeIf { events[it].notes.size == 1 && e.t - events[it].t <= 2.5 }
        val tech = e.tech + e.notes.flatMap { it.tech }
        val names = tech.mapNotNull(::techName)
        val incoming = e.notes.map { outgoing.remove(it.string) }.any { it }
        if (slideOut && "slide" in names && note != null) outgoing.add(note.string)
        e.notes.forEach { last[it.string] = i }
        when {
            "bend" in names -> {
                val b = tech.firstOrNull { techName(it) == "bend" } as? JsonObject
                val amount = (b?.get("semitones") as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.01..24.0 }
                Technique(amount?.let { "Bend +" + it.toString().removeSuffix(".0") } ?: "Bend")
            }
            "hammer" in names -> Technique("H", from = linked)
            "pull" in names -> Technique("P", from = linked)
            incoming || (!slideOut && "slide" in names) -> {
                val previous = linked?.let { events[it].notes.single().fret }
                val direction = if (previous == null) "" else if (note.fret > previous) " ↗" else " ↘"
                Technique("Slide$direction", slide = true, from = linked)
            }
            "palm_mute" in names -> Technique("P.M.")
            else -> null
        }
    }
}
