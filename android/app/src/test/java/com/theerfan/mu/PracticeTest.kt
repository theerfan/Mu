package com.theerfan.mu

import com.theerfan.mu.play.*
import com.theerfan.mu.song.*
import org.junit.Assert.*
import org.junit.Test

class PracticeTest {
    private val song = Song(duration = 12.0,
        timeSig = listOf(TimeSig(0, 6, 8), TimeSig(2, 3, 4)),
        tempoMap = listOf(TempoPoint(0.0, 120.0), TempoPoint(6.0, 90.0)),
        events = listOf(0.0, 1.5, 3.0, 5.0, 7.0, 9.0, 11.0).map { SongEvent(it) })
    private val book = PracticeBook(song, Timing.grid(song))
    private fun hit(i: Int, dt: Float = 0f) = Judgement(Kind.HIT, if (dt == 0f) Grade.PERFECT else Grade.GOOD,
        i, dt, 0f, 40, 0f, 1f, -1, -1)
    private fun miss(i: Int) = hit(i).copy(kind = Kind.MISS, grade = Grade.NONE)
    @Test fun retryTempoOnlySlowsChallengingPassagesAndKeepsTheChosenSpeedAvailable() {
        val hard = Attempt(100, 8, 5, 0, 0, 3, 0, 0, null)
        assertEquals(85, hard.suggestedSpeed)
        assertEquals(100, hard.speed)
        assertEquals(100, hard.copy(hits = 6, missed = 2).suggestedSpeed)
        assertEquals(75, hard.copy(speed = 80).suggestedSpeed)
        assertEquals(70, hard.copy(speed = 70).suggestedSpeed)
        assertEquals(40, hard.copy(speed = 40).slowerSpeed)
    }

    @Test fun originalPositionsAndOnlyScoredBarsSurviveRetry() {
        val marks = song.events.indices.associateWith { if (it in 2..3) miss(it) else hit(it) }
        val hardest = book.record(marks, 1f).maxBy { it.priority }
        assertEquals("Bars 3–4", hardest.part.label)
        assertEquals(1.5..7.0, hardest.part.window(false))
        assertEquals(1.5..9.0, hardest.part.window(true))
        assertEquals(2, hardest.part.first)
        assertEquals(4, hardest.part.until)
        val second = book.record(mapOf(2 to hit(2, -60f), 3 to hit(3, 60f)), .85f)[1]
        assertEquals(hardest.latest, second.previous)
        assertEquals(85, second.latest.speed)
        assertEquals(60, second.latest.distance)
        assertEquals(1, second.latest.early)
        assertEquals(1, second.latest.late)
    }
    @Test fun loopPreservesPreviousAttemptAndPrioritizesRecurringProblems() {
        val marks = mapOf(2 to miss(2), 3 to hit(3), 4 to miss(4), 5 to hit(5))
        book.record(marks, .8f, 4, 6)
        val result = book.record(marks, 1f)
        assertEquals(5, result.maxBy { it.priority }.part.bar)
        assertEquals(80, result.last().previous!!.speed)
        assertNull(result.first().previous)
        assertEquals("Bar 7", book.record(mapOf(6 to hit(6)), 1f).last().part.label)
    }
    @Test fun importCuesFollowTheSameStringAndIncludeBendDistance() {
        val test = SongParser.parse("""{"events":[
          {"t":0,"notes":[{"string":6,"fret":0,"midi":40}]},
          {"t":1,"notes":[{"string":6,"fret":2,"midi":42,"tech":["hammer"]}]},
          {"t":2,"notes":[{"string":6,"fret":5,"midi":45}],"tech":["slide"]},
          {"t":3,"notes":[{"string":6,"fret":5,"midi":45}],"tech":[{"type":"bend","semitones":1.5}]}
        ]}""")
        assertEquals(listOf(null, "H", "Slide ↗", "Bend +1.5"), test.cues().map { it?.label })
        assertEquals(1, test.cues()[2]?.from)
    }

    @Test fun waitsAndSkipsAreNotTimingData() {
        val r = book.record(mapOf(3 to hit(3).copy(untimed = true), 2 to miss(2).copy(untimed = true)), .7f).single()
        assertEquals(1, r.latest.skipped)
        assertEquals(0, r.latest.missed)
        assertNull(r.latest.distance)
    }
}
