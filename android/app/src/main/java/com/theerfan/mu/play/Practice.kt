package com.theerfan.mu.play

import com.theerfan.mu.song.Song
import com.theerfan.mu.song.Timing
import kotlin.math.abs
import kotlin.math.roundToInt

/** Score positions never depend on playback speed. Both ranges have exclusive ends. */
data class Passage(
    val bar: Int, val lastBar: Int, val before: Double, val start: Double, val end: Double,
    val after: Double, val first: Int, val until: Int,
) {
    val label get() = if (lastBar == bar) "Bar $bar" else "Bars $bar–$lastBar"
    fun window(context: Boolean) = before..(if (context) after else end)
}

data class Attempt(
    val speed: Int, val total: Int, val hits: Int, val early: Int, val late: Int,
    val missed: Int, val wrong: Int, val skipped: Int, val distance: Int?,
) {
    val errors get() = wrong + missed + skipped
    val issues get() = errors + early + late

    // Offer a gentler retry after a difficult take. Always leave the original tempo selectable.
    val slowerSpeed get() = (speed - 15).coerceAtLeast(40)
    val suggestedSpeed get() = if (speed > 75 && hits * 4 < total * 3) slowerSpeed.coerceAtLeast(75) else speed
    val details get() = listOf(early to "early", late to "late", wrong to "wrong pitch", missed to "missed", skipped to "skipped")
        .filter { it.first > 0 }.joinToString(" · ") { (n, label) -> "$n $label" }.ifEmpty { "All targets matched" }
    // Shrink very small samples so one missed attack doesn't always win.
    val severity get() = (errors + 0.55 * (early + late)) / (total + 2)
}

data class PassageResult(val part: Passage, val latest: Attempt, val previous: Attempt?) {
    val priority get() = latest.severity * if ((previous?.issues ?: 0) > 0) 1.5 else 1.0
}

/** One session per arrangement. Retain counts, never audio or an unbounded list of takes. */
class PracticeBook(song: Song, grid: Timing.Grid) {
    private val parts = buildList {
        val bars = grid.bars
        val times = DoubleArray(song.events.size) { song.events[it].t }
        fun boundary(index: Int) = if (index >= bars.size) times.size
            else Timing.firstAtOrAfter(times, bars[index] - 0.0005)
        for (i in bars.indices step 2) {
            val first = boundary(i)
            val until = boundary(i + 2)
            if (until > first) add(Passage(i + 1, minOf(i + 2, bars.size), bars.getOrElse(i - 1) { 0.0 },
                bars[i], bars.getOrElse(i + 2) { grid.end }, bars.getOrElse(i + 3) { grid.end }, first, until))
        }
    }
    private val history = mutableMapOf<Int, PassageResult>()

    fun record(judged: Map<Int, Judgement>, speed: Float, from: Int = 0, until: Int = Int.MAX_VALUE): List<PassageResult> {
        for (p in parts) {
            val marks = (maxOf(from, p.first) until minOf(until, p.until)).mapNotNull(judged::get)
            if (marks.isEmpty()) continue
            val hits = marks.filter { it.kind == Kind.HIT }
            val timed = hits.filterNot { it.untimed }
            val a = Attempt((speed * 100).roundToInt(), marks.size, hits.size,
                timed.count { it.result == NoteResult.EARLY }, timed.count { it.result == NoteResult.LATE },
                marks.count { it.result == NoteResult.MISSED }, marks.count { it.kind == Kind.WRONG || it.kind == Kind.PARTIAL },
                marks.count { it.result == NoteResult.SKIPPED },
                timed.takeIf { it.isNotEmpty() }?.map { abs(it.dtMs) }?.average()?.roundToInt())
            history[p.bar] = PassageResult(p, a, history[p.bar]?.latest)
        }
        return history.values.sortedBy { it.part.bar }
    }
}
