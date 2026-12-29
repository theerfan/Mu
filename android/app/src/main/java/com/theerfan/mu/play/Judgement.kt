package com.theerfan.mu.play

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Kind { HIT, PARTIAL, WRONG, MISS, EXTRA }
enum class Grade { PERFECT, GOOD, OK, NONE }

enum class NoteResult { ON_TIME, EARLY, LATE, OCTAVE, WRONG, MISSED, EXTRA, MATCHED, SKIPPED }

/** One judgement from the native scorer (mucore PlayAnalyzer). */
data class Judgement(
    val kind: Kind, val grade: Grade, val index: Int, val dtMs: Float, val songTime: Float,
    val detMidi: Int, val cents: Float, val chordScore: Float, val missingPc: Int, val extraPc: Int,
    val untimed: Boolean = false, // Wait mode matches and skips have no timing offset.
) {
    val result: NoteResult get() = when (kind) {
        Kind.HIT -> when {
            untimed -> NoteResult.MATCHED
            grade == Grade.PERFECT -> NoteResult.ON_TIME
            dtMs < 0 -> NoteResult.EARLY
            else -> NoteResult.LATE
        }
        Kind.PARTIAL -> NoteResult.OCTAVE
        Kind.WRONG -> NoteResult.WRONG
        Kind.MISS -> if (untimed) NoteResult.SKIPPED else NoteResult.MISSED
        Kind.EXTRA -> NoteResult.EXTRA
    }

    fun resultText(chord: Boolean) = when (result) {
        NoteResult.ON_TIME -> "On time"
        NoteResult.EARLY -> "Early · ${abs(dtMs).roundToInt()} ms"
        NoteResult.LATE -> "Late · ${dtMs.roundToInt()} ms"
        NoteResult.OCTAVE -> "Octave off"
        NoteResult.WRONG -> when {
            chord -> "Wrong chord"
            detMidi < 0 -> "No clear pitch"
            else -> "Wrong note"
        }
        NoteResult.MISSED -> "Missed"
        NoteResult.EXTRA -> "Extra note"
        NoteResult.MATCHED -> "Matched"
        NoteResult.SKIPPED -> "Skipped"
    }

    companion object {
        const val FLOATS = 10
        fun unpack(a: FloatArray, n: Int): List<Judgement> = List(n) { i ->
            val o = i * FLOATS
            Judgement(
                Kind.entries[a[o].toInt().coerceIn(0, 4)], Grade.entries[a[o + 1].toInt().coerceIn(0, 3)], a[o + 2].toInt(),
                a[o + 3], a[o + 4], a[o + 5].toInt(), a[o + 6], a[o + 7], a[o + 8].toInt(), a[o + 9].toInt(),
            )
        }
    }
}

object Notes {
    private val PC = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    fun pcName(pc: Int) = if (pc in 0..11) PC[pc] else "?"
    fun midiName(m: Int) = if (m < 0) "?" else PC[m % 12] + (m / 12 - 1)
    fun midiToHz(m: Double) = 440.0 * Math.pow(2.0, (m - 69) / 12.0)
    fun hzToMidi(hz: Double) = 69 + 12 * Math.log(hz / 440.0) / Math.log(2.0)
}

/** Points per judgement: timing grade x pitch factor (ARCHITECTURE.md §5). */
fun points(j: Judgement): Int {
    val timing = when (j.grade) { Grade.PERFECT -> 100; Grade.GOOD -> 70; Grade.OK -> 40; Grade.NONE -> 0 }
    return when (j.kind) { Kind.HIT -> timing; Kind.PARTIAL -> timing / 2; else -> 0 }
}

/** Short feedback line for the play screen. */
fun feedback(j: Judgement, expectedMidi: List<Int>?): String {
    val timing = when {
        j.grade == Grade.PERFECT -> "Perfect"
        j.dtMs < 0 -> "Early ${abs(j.dtMs).roundToInt()} ms"
        else -> "Late ${j.dtMs.roundToInt()} ms"
    }
    return when (j.kind) {
        Kind.HIT -> timing
        Kind.PARTIAL -> "$timing · octave off (${Notes.midiName(j.detMidi)})"
        Kind.WRONG -> if (expectedMidi != null && expectedMidi.size >= 2) {
            val parts = buildList {
                if (j.missingPc >= 0) add("missing ${Notes.pcName(j.missingPc)}")
                if (j.extraPc >= 0) add("extra ${Notes.pcName(j.extraPc)}")
            }
            "Wrong chord" + if (parts.isNotEmpty()) ": " + parts.joinToString(", ") else ""
        } else if (j.detMidi >= 0) "Wrong note: ${Notes.midiName(j.detMidi)}" + (expectedMidi?.firstOrNull()?.let { " (want ${Notes.midiName(it)})" } ?: "")
        else "No clear pitch"
        Kind.MISS -> "Miss"
        Kind.EXTRA -> "Extra note"
    }
}

data class HitTiming(val early: Int, val onTime: Int, val late: Int, val meanMs: Float, val meanDistanceMs: Float)

data class Summary(
    val total: Int, val perfect: Int, val good: Int, val ok: Int, val partial: Int, val wrong: Int, val miss: Int, val extra: Int,
    val score: Int, val maxScore: Int, val bestStreak: Int, val timing: HitTiming?, val chordHits: Int, val chordTotal: Int,
    val matched: Int = 0, val skipped: Int = 0,
) {
    val hits get() = perfect + good + ok + matched
    val accuracyPct get() = if (total == 0) 0f else 100f * hits / total
}

/** Aggregates judgements for an expected-event list of size `total` (one judgement per event index + extras). */
fun summarize(js: List<Judgement>, total: Int, isChord: (Int) -> Boolean): Summary {
    val byIndex = HashMap<Int, Judgement>()
    var extra = 0
    for (j in js) if (j.kind == Kind.EXTRA) extra++ else if (j.index in 0 until total && j.index !in byIndex) byIndex[j.index] = j
    var streak = 0; var best = 0
    for (i in 0 until total) {
        val j = byIndex[i]
        if (j != null && j.kind == Kind.HIT) { streak++; best = maxOf(best, streak) } else streak = 0
    }
    val hits = byIndex.values.filter { it.kind == Kind.HIT }
    val timed = hits.filterNot { it.untimed }
    val skipped = byIndex.values.count { it.result == NoteResult.SKIPPED }
    return Summary(
        total = total,
        perfect = timed.count { it.grade == Grade.PERFECT }, good = timed.count { it.grade == Grade.GOOD }, ok = timed.count { it.grade == Grade.OK },
        partial = byIndex.values.count { it.kind == Kind.PARTIAL }, wrong = byIndex.values.count { it.kind == Kind.WRONG },
        matched = hits.size - timed.size, skipped = skipped,
        miss = total - byIndex.values.count { it.kind != Kind.MISS } - skipped,
        extra = extra, score = byIndex.values.sumOf { points(it) }, maxScore = 100 * total, bestStreak = best,
        timing = if (timed.isEmpty()) null else HitTiming(
            timed.count { it.result == NoteResult.EARLY }, timed.count { it.result == NoteResult.ON_TIME },
            timed.count { it.result == NoteResult.LATE }, timed.map { it.dtMs }.average().toFloat(),
            timed.map { abs(it.dtMs) }.average().toFloat(),
        ),
        chordHits = hits.count { isChord(it.index) }, chordTotal = (0 until total).count(isChord),
    )
}

/** 0–3 stars from the share of the maximum score: 40 %, 70 %, 90 %. */
val STAR_THRESHOLDS = floatArrayOf(0.4f, 0.7f, 0.9f)
fun stars(score: Int, maxScore: Int): Int = if (maxScore <= 0) 0 else STAR_THRESHOLDS.count { score >= it * maxScore }
