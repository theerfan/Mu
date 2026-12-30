package com.theerfan.mu.play

import com.theerfan.mu.song.Timing

/** Drag deltas are in playback seconds. The cursor and loop bounds are in original chart seconds. */
internal fun reviewPosition(
    position: Double, delta: Double, speed: Float, end: Double, loop: ClosedFloatingPointRange<Double>? = null,
): Double = (position + delta * speed).coerceIn(loop?.start ?: 0.0, loop?.endInclusive ?: end)

/** The note that has just crossed the line, without carrying a stale result across a rest. */
internal fun reviewJudgement(times: DoubleArray, cursor: Double, judged: Map<Int, Judgement>): Judgement? {
    val index = Timing.firstAtOrAfter(times, cursor + 0.0005) - 1
    if (index < 0 || cursor - times[index] > 1.0) return null
    return judged[index]
}
