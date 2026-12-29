package com.theerfan.mu.song

/** Song-time helpers: tempo scaling, beat grid from the tempo map, metronome/count-in clicks. */
object Timing {
    /** Seconds of quarter-note beat `beat` at 100 % tempo, from a tempo map of (beat, bpm) points. */
    fun beatToSec(tempoMap: List<TempoPoint>, beat: Double): Double {
        val map = tempoMap.sortedBy { it.beat }.ifEmpty { listOf(TempoPoint(0.0, 120.0)) }
        var t = 0.0
        var prevBeat = 0.0
        var bpm = map.first().bpm
        for (p in map) {
            if (p.beat > beat) break
            if (p.beat > prevBeat) { t += (p.beat - prevBeat) * 60.0 / bpm; prevBeat = p.beat }
            bpm = p.bpm
        }
        return t + (beat - prevBeat) * 60.0 / bpm
    }

    // The tempo map uses quarter notes. One displayed beat is 4 / denominator
    // quarters and its duration may change even inside a bar.
    data class Beat(val t: Double, val inBar: Int, val count: Int, val duration: Double)
    class Grid(val beats: List<Beat>, val end: Double) {
        val times = DoubleArray(beats.size) { beats[it].t }
        val bars = beats.filter { it.inBar == 0 }.map { it.t }.toDoubleArray()

        fun at(pos: Double) = beats[(firstAtOrAfter(times, pos + 0.000501) - 1).coerceAtLeast(0)]

        /** Complete bars, including the one under the playhead. */
        fun fourBars(pos: Double): ClosedFloatingPointRange<Double> {
            val first = (firstAtOrAfter(bars, pos + 0.000501) - 1).coerceAtLeast(0)
            return bars[first]..(bars.getOrNull(first + 4) ?: end)
        }
    }

    fun grid(song: Song): Grid {
        val end = song.endTime
        val map = song.tempoMap.sortedBy { it.beat }.ifEmpty { listOf(TempoPoint(0.0, 120.0)) }
        var index = 0
        var start = 0.0
        var elapsed = 0.0
        var bpm = map.first().bpm
        fun seconds(q: Double): Double {
            while (index < map.size && map[index].beat <= q) {
                val point = map[index++]
                elapsed += (point.beat - start) * 60 / bpm
                start = point.beat
                bpm = point.bpm
            }
            return elapsed + (q - start) * 60 / bpm
        }

        val changes = song.timeSig.associateBy { it.bar }
        val beats = ArrayList<Beat>()
        var sig = TimeSig()
        var bar = 0
        var q = 0.0
        var t = seconds(0.0)
        // Match the native click bank. Imported chart times are rounded to ms.
        while (beats.size < 20000) {
            sig = changes[bar++] ?: sig
            require(sig.num > 0 && sig.den > 0)
            for (beat in 0 until sig.num) {
                if (beats.size >= 20000 || (beats.isNotEmpty() && t >= end - 0.0005)) return Grid(beats, end)
                q += 4.0 / sig.den
                val next = seconds(q)
                beats += Beat(t, beat, sig.num, next - t)
                t = next
            }
        }
        return Grid(beats, end)
    }

    data class Countdown(val firstBeat: Double, val interval: Double, val count: Int) {
        fun remaining(time: Double) = ((firstBeat - time) / interval).coerceIn(0.0, count.toDouble())
    }

    data class Clicks(val times: DoubleArray, val accents: BooleanArray, val leadInSec: Double, val countdown: Countdown?)

    fun clicks(song: Song, speed: Double, countInBeats: Int, throughSong: Boolean): Clicks =
        clicksFrom(grid(song), speed, 0.0, countInBeats, throughSong)

    /** The count-in follows the local pulse. A Wait resume has no countdown or duplicate click. */
    fun clicksFrom(grid: Grid, speed: Double, t0: Double, countIn: Int, throughSong: Boolean, loopEnd: Double? = null): Clicks {
        val start = if (countIn == 0) t0 + 0.02 else t0 - 0.0005 / speed
        val i = firstAtOrAfter(grid.times, start * speed)
        val beat = grid.beats.getOrNull(i)
        val length = (beat ?: grid.beats.last()).duration / speed
        val first = beat?.t?.div(speed) ?: t0
        // Stop the click at the same exclusive boundary as the backing and scorer.
        val stop = loopEnd?.let { firstAtOrAfter(grid.times, it - 0.0005).coerceAtLeast(i) } ?: grid.beats.size
        val n = countIn + if (throughSong) stop - i else 0
        val times = DoubleArray(n)
        val accents = BooleanArray(n)
        for (k in 0 until countIn) {
            times[k] = first - (countIn - k) * length
            accents[k] = k == 0
        }
        if (throughSong) for (j in i until stop) {
            times[countIn + j - i] = grid.times[j] / speed
            accents[countIn + j - i] = grid.beats[j].inBar == 0
        }
        return if (countIn > 0) Clicks(times, accents, t0 - times.first() + 0.3, Countdown(first, length, countIn))
        else Clicks(times, accents, 0.04, null)
    }

    /** Expected events for the native scorer: times scaled by speed, notes flattened. */
    data class Expected(val times: DoubleArray, val counts: IntArray, val midis: IntArray)

    fun expected(song: Song, speed: Double): Expected {
        val times = DoubleArray(song.events.size) { song.events[it].t / speed }
        val counts = IntArray(song.events.size) { song.events[it].notes.size.coerceAtMost(8) }
        val midis = song.events.flatMap { e -> e.notes.take(8).map { it.midi } }.toIntArray()
        return Expected(times, counts, midis)
    }

    /** First index with event time >= t (events sorted). */
    fun firstAtOrAfter(times: DoubleArray, t: Double): Int {
        var lo = 0; var hi = times.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (times[mid] < t) lo = mid + 1 else hi = mid }
        return lo
    }

    // A section ends at the next section's downbeat. That attack belongs to the next section.
    fun loopEndIndex(times: DoubleArray, end: Double): Int = firstAtOrAfter(times, end - 1e-6)
}
