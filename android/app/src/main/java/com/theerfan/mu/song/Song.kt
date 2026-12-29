package com.theerfan.mu.song

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Song JSON (schema 1) as written by importer/mu-import.mjs; see ARCHITECTURE.md §6. */
@Serializable
data class Song(
    val schema: Int = 1,
    val title: String = "Untitled",
    val artist: String = "",
    val source: String = "",
    val track: String = "",
    val duration: Double? = null,
    val tuning: List<Int> = STANDARD_TUNING,
    val capo: Int = 0,
    val tempoMap: List<TempoPoint> = listOf(TempoPoint(0.0, 120.0)),
    val timeSig: List<TimeSig> = listOf(TimeSig(0, 4, 4)),
    val sections: List<Section> = emptyList(),
    val events: List<SongEvent> = emptyList(),
    val backing: BackingInfo? = null,
) {
    val stringCount: Int get() = tuning.size
    val endTime: Double get() = maxOf(duration ?: 0.0, events.maxOfOrNull { it.t + it.dur } ?: 0.0)
    val chordCount: Int get() = events.count { it.isChord }
    val isStandardTuning: Boolean get() = tuning == STANDARD_TUNING
    val requiresSetupNote: Boolean get() = capo > 0 || !isStandardTuning

    /** Human-readable tuning name (e.g. "Standard", "Drop D", "E♭ Standard", or note names low→high). */
    val tuningLabel: String get() = KNOWN_TUNINGS[tuning] ?: tuning.joinToString(" ") { PC[((it % 12) + 12) % 12] }

    /** String labels top-to-bottom (string 1 = highest string .. string N = lowest string), matching tab order. */
    fun stringLabels(): List<String> = tuning.reversed().mapIndexed { idx, midi ->
        val name = PC[((midi % 12) + 12) % 12]
        if (idx == 0 && midi >= 64) name.lowercase() else name
    }

    companion object {
        val STANDARD_TUNING = listOf(40, 45, 50, 55, 59, 64)
        private val PC = arrayOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
        private val KNOWN_TUNINGS = mapOf(
            listOf(40, 45, 50, 55, 59, 64) to "Standard",
            listOf(38, 45, 50, 55, 59, 64) to "Drop D",
            listOf(39, 44, 49, 54, 58, 63) to "E♭ Standard",
            listOf(38, 43, 48, 53, 57, 62) to "D Standard",
            listOf(36, 43, 48, 53, 57, 62) to "Drop C",
            listOf(38, 45, 50, 55, 57, 62) to "DADGAD",
            listOf(38, 43, 50, 55, 59, 62) to "Open G",
            listOf(38, 45, 50, 54, 57, 62) to "Open D",
            listOf(40, 47, 52, 56, 59, 64) to "Open E",
        )
    }
}

@Serializable data class TempoPoint(val beat: Double, val bpm: Double)
@Serializable data class TimeSig(val bar: Int = 0, val num: Int = 4, val den: Int = 4)
@Serializable data class Section(val name: String, val start: Double, val end: Double)

/** Other instruments of the source (bass, drums, other guitars, keys), played by the synth as the band. */
@Serializable data class BackingInfo(val file: String? = null, val offsetSec: Double = 0.0, val parts: List<BackingPart> = emptyList())

/** kind: "bass" | "drums" | "keys" | "guitar"; notes: [t, dur, midi, velocity 0..1] (drums: GM percussion key as midi). */
@Serializable data class BackingPart(val name: String = "", val kind: String = "guitar", val notes: List<List<Double>> = emptyList())

@Serializable
data class SongNote(val string: Int, val fret: Int, val midi: Int, val tech: List<JsonElement> = emptyList())

@Serializable
data class SongEvent(
    val t: Double,
    val dur: Double = 0.0,
    val chord: String? = null,
    val notes: List<SongNote> = emptyList(),
    val tech: List<JsonElement> = emptyList(),
) {
    val isChord: Boolean get() = notes.size >= 2
    /** Technique names, e.g. "hammer", "bend", "strum_down" (objects contribute their "type"). */
    val techNames: List<String>
        get() = tech.mapNotNull(::techName)
}

internal fun techName(value: JsonElement): String? = when (value) {
    is JsonPrimitive -> value.contentOrNull
    is JsonObject -> (value["type"] as? JsonPrimitive)?.contentOrNull
    else -> null
}

class SongFormatException(message: String) : Exception(message)

object SongParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }

    /** Parses and validates; events are sorted by time. Throws SongFormatException with a readable reason. */
    fun parse(text: String): Song {
        val song = try {
            json.decodeFromString(Song.serializer(), text)
        } catch (e: Exception) {
            throw SongFormatException("Not a Mu song JSON: ${e.message?.lineSequence()?.firstOrNull() ?: e.javaClass.simpleName}")
        }
        if (song.schema != 1) throw SongFormatException("Unsupported schema ${song.schema} (expected 1)")
        if (song.events.isEmpty()) throw SongFormatException("Song has no events")
        if (song.tuning.isEmpty() || song.tuning.any { it !in 0..127 }) throw SongFormatException("Bad tuning")
        if (song.capo !in 0..24) throw SongFormatException("Invalid capo fret")
        if (song.tempoMap.isEmpty() || song.tempoMap.any { !it.bpm.isFinite() || it.bpm <= 0 || !it.beat.isFinite() || it.beat < 0 })
            throw SongFormatException("Bad tempo map")
        if (song.timeSig.any { it.num !in 1..64 || it.den !in 1..64 || it.bar < 0 })
            throw SongFormatException("Bad time signature")
        if (song.duration?.let { !it.isFinite() || it < 0 } == true || song.sections.any { !it.start.isFinite() || !it.end.isFinite() || it.start < 0 || it.end < it.start })
            throw SongFormatException("Bad duration or section")
        song.events.forEachIndexed { i, e ->
            if (!e.t.isFinite() || !e.dur.isFinite() || e.t < 0 || e.dur < 0 || !(e.t + e.dur).isFinite())
                throw SongFormatException("Event $i has invalid timing")
            if (e.notes.isEmpty()) throw SongFormatException("Event $i has no notes")
            e.notes.forEach { n ->
                if (n.string !in 1..song.stringCount) throw SongFormatException("Event $i: string ${n.string} outside 1..${song.stringCount}")
                if (n.fret !in 0..99) throw SongFormatException("Event $i has an invalid fret")
                if (n.midi !in 20..110) throw SongFormatException("Event $i: MIDI ${n.midi} out of range")
            }
        }
        // A single attack can be split across voices in the same tab. Match the browser importer.
        val events = ArrayList<SongEvent>()
        for (e in song.events.sortedBy { it.t }) {
            val prev = events.lastOrNull()
            if (prev != null && prev.t == e.t) {
                events[events.lastIndex] = prev.copy(
                    dur = maxOf(prev.dur, e.dur), chord = prev.chord ?: e.chord,
                    notes = (prev.notes + e.notes).distinctBy { it.string }, tech = (prev.tech + e.tech).distinct(),
                )
            } else {
                events += if (e.isChord) e.copy(notes = e.notes.distinctBy { it.string }) else e
            }
        }
        // Keep a final attack with no duration inside the exclusive playback boundary.
        val end = song.endTime
        val duration = if (events.last().t >= end - 0.001) end + 0.5 else song.duration
        val sections = song.sections.sortedBy { it.start }.distinctBy { it.start }.mapNotNull { section ->
            val stop = minOf(section.end, duration?.coerceAtLeast(end) ?: end)
            if (stop > section.start) section.copy(end = stop) else null
        }
        return song.copy(duration = duration, events = events, sections = sections, tempoMap = song.tempoMap.sortedBy { it.beat })
    }
}
