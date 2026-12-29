package com.theerfan.mu

import com.theerfan.mu.play.Grade
import com.theerfan.mu.play.Judgement
import com.theerfan.mu.play.Kind
import com.theerfan.mu.play.feedback
import com.theerfan.mu.play.stars
import com.theerfan.mu.play.summarize
import com.theerfan.mu.ui.TunerMath
import com.theerfan.mu.song.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayTest {
    private fun j(kind: Kind, grade: Grade, idx: Int, dt: Float = 0f, det: Int = -1, miss: Int = -1, extra: Int = -1) =
        Judgement(kind, grade, idx, dt, 0f, det, 0f, -1f, miss, extra)

    @Test fun unpackMatchesNativeLayout() {
        val a = floatArrayOf(2f, 1f, 5f, -42f, 3.5f, 50f, 12f, 0.3f, 11f, -1f)
        val x = Judgement.unpack(a, 1).single()
        assertEquals(Kind.WRONG, x.kind); assertEquals(Grade.GOOD, x.grade); assertEquals(5, x.index)
        assertEquals(-42f, x.dtMs); assertEquals(50, x.detMidi); assertEquals(11, x.missingPc)
    }

    @Test fun summaryCountsAndStreaks() {
        val js = listOf(
            j(Kind.HIT, Grade.PERFECT, 0, 10f), j(Kind.HIT, Grade.GOOD, 1, 60f), j(Kind.WRONG, Grade.PERFECT, 2, 5f, det = 50),
            j(Kind.MISS, Grade.NONE, 3), j(Kind.HIT, Grade.OK, 4, -100f), j(Kind.PARTIAL, Grade.PERFECT, 5), j(Kind.EXTRA, Grade.NONE, -1),
        )
        val s = summarize(js, 7) { it == 1 || it == 2 }
        assertEquals(1, s.perfect); assertEquals(1, s.good); assertEquals(1, s.ok); assertEquals(1, s.partial)
        assertEquals(1, s.wrong); assertEquals(2, s.miss)  // index 3 + index 6 never judged
        assertEquals(1, s.extra); assertEquals(2, s.bestStreak)
        assertEquals(100 + 70 + 40 + 50, s.score); assertEquals(700, s.maxScore)
        assertEquals(1, s.chordHits); assertEquals(2, s.chordTotal)
    }

    @Test fun feedbackTexts() {
        assertEquals("Perfect", feedback(j(Kind.HIT, Grade.PERFECT, 0, 12f), listOf(40)))
        assertEquals("Late 62 ms", feedback(j(Kind.HIT, Grade.GOOD, 0, 62f), listOf(40)))
        assertEquals("Early 101 ms", feedback(j(Kind.HIT, Grade.OK, 0, -101f), listOf(40)))
        assertEquals("Wrong note: D3 (want A2)", feedback(j(Kind.WRONG, Grade.PERFECT, 0, det = 50), listOf(45)))
        assertEquals("Wrong chord: missing B", feedback(j(Kind.WRONG, Grade.PERFECT, 0, miss = 11), listOf(48, 52, 55, 59)))
        assertEquals("Wrong chord: missing B, extra C", feedback(j(Kind.WRONG, Grade.GOOD, 0, 50f, miss = 11, extra = 0), listOf(48, 52, 55, 59)))
    }

    @Test fun noteResultsDistinguishTimingPitchAndUntimedWaitMode() {
        val perfect = j(Kind.HIT, Grade.PERFECT, 2, -12f)
        assertEquals("On time", perfect.resultText(false))
        assertEquals("Early · 47 ms", j(Kind.HIT, Grade.GOOD, 3, -46.6f).resultText(false))
        assertEquals("Late · 112 ms", j(Kind.HIT, Grade.OK, 0, 112.2f).resultText(true))
        val wrong = j(Kind.WRONG, Grade.PERFECT, 3, det = 50)
        assertEquals("No clear pitch", wrong.copy(detMidi = -1).resultText(false))
        assertEquals("Wrong note", wrong.resultText(false))
        assertEquals("Wrong chord", wrong.resultText(true))
        assertEquals("Octave off", j(Kind.PARTIAL, Grade.GOOD, 0).resultText(false))
        val miss = j(Kind.MISS, Grade.NONE, 1)
        assertEquals("Missed", miss.resultText(false))
        assertEquals("Matched", perfect.copy(untimed = true).resultText(false))
        assertEquals("Skipped", miss.copy(untimed = true).resultText(false))
    }

    @Test fun opposingOffsetsAndUntimedTargetsDoNotFakePerfectTiming() {
        val late = j(Kind.HIT, Grade.GOOD, 1, 80f)
        val wait = listOf(j(Kind.HIT, Grade.PERFECT, 0), j(Kind.MISS, Grade.NONE, 1)).map { it.copy(untimed = true) }
        val s = summarize(wait, 2) { false }
        assertEquals(null, s.timing)
        assertEquals(0, s.perfect)
        assertEquals(1, s.matched)
        assertEquals(1, s.skipped)
        assertEquals(0, s.miss)
        assertEquals(50f, s.accuracyPct, 0f)
        val mix = listOf(late.copy(index = 0, dtMs = -80f), late, j(Kind.WRONG, Grade.OK, 2, 100f), wait.first().copy(index = 3))
        val timing = summarize(mix, 4) { false }.timing!!
        assertEquals(0f, timing.meanMs, 0f)
        assertEquals(80f, timing.meanDistanceMs, 0f)
        assertEquals(1, timing.early)
        assertEquals(1, timing.late)
        assertEquals(0, timing.onTime)
    }

    @Test fun songTunerUsesSoundingOpenStringsWithoutChangingTheHomeTuner() {
        val drop = Song(tuning = listOf(38, 45, 50, 55, 59, 64))
        assertEquals(38, TunerMath.targets(drop).first())
        assertEquals(setOf(0), TunerMath.changes(drop.copy(capo = 2)))
        assertTrue(TunerMath.changes(Song(capo = 3)).isEmpty())
        assertEquals(listOf(40, 47, 52, 57, 61, 66), TunerMath.targets(drop.copy(capo = 2)))
        assertEquals(Song.STANDARD_TUNING, TunerMath.targets(null))
    }

    @Test fun tunerMath() {
        val (n, c) = TunerMath.nearest(110.0)
        assertEquals(45, n); assertEquals(0.0, c, 1e-6)
        val (n2, c2) = TunerMath.nearest(442.0)
        assertEquals(69, n2); assertTrue(c2 in 7.0..8.5)
        assertEquals(0, TunerMath.nearestString(83.0, listOf(40, 45, 50, 55, 59, 64)))
        assertEquals(3.0, TunerMath.median(listOf(5.0, 1.0, 3.0)), 0.0)
    }

    @Test fun tunerDoesNotFlipBetweenPositiveAndNegativeZero() {
        for (cents in listOf(-0.49, -0.0, 0.0, 0.49)) assertEquals("0", TunerMath.centsLabel(cents))
        assertEquals("-1", TunerMath.centsLabel(-0.5))
        assertEquals("+1", TunerMath.centsLabel(0.5))
        assertEquals("+17", TunerMath.centsLabel(17.1))
        assertEquals("-13", TunerMath.centsLabel(-13.2))
    }

    @Test fun starThresholds() {
        assertEquals(0, stars(0, 0)); assertEquals(0, stars(399, 1000)); assertEquals(1, stars(400, 1000))
        assertEquals(2, stars(700, 1000)); assertEquals(2, stars(899, 1000)); assertEquals(3, stars(900, 1000))
    }
}
