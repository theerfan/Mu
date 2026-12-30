package com.theerfan.mu

import com.theerfan.mu.play.Grade
import com.theerfan.mu.play.Judgement
import com.theerfan.mu.play.Kind
import com.theerfan.mu.play.reviewJudgement
import com.theerfan.mu.play.reviewPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ReviewTest {
    @Test fun dragFollowsPlaybackScaleInBothDirections() {
        assertEquals(3.0, reviewPosition(4.0, -2.0, .5f, 8.0), 1e-9)
        assertEquals(7.0, reviewPosition(4.0, 2.0, 1.5f, 8.0), 1e-9)
    }

    @Test fun scrubbingStaysInsideTheSongAndActiveLoop() {
        assertEquals(0.0, reviewPosition(2.0, -5.0, 1f, 8.0), 1e-9)
        assertEquals(8.0, reviewPosition(7.0, 5.0, 1f, 8.0), 1e-9)
        val loop = 2.0..5.0
        assertEquals(2.0, reviewPosition(3.0, -5.0, .5f, 8.0, loop), 1e-9)
        assertEquals(5.0, reviewPosition(3.0, 5.0, .5f, 8.0, loop), 1e-9)
    }

    @Test fun rewindShowsTheOriginalResultAndRestsClearTheLabel() {
        val times = doubleArrayOf(.5, .75, 1.0, 3.0)
        val missed = Judgement(Kind.MISS, Grade.NONE, 0, 0f, .5f, -1, 0f, -1f, -1, -1)
        val late = missed.copy(kind = Kind.HIT, grade = Grade.OK, index = 1, dtMs = 98f)
        val results = mapOf(0 to missed, 1 to late, 2 to missed.copy(index = 2))
        assertNull(reviewJudgement(times, .45, results))
        assertSame(late, reviewJudgement(times, .8, results))
        assertSame(missed, reviewJudgement(times, .5, results))
        assertSame(late, reviewJudgement(times, .75, results))
        assertNull(reviewJudgement(times, 2.5, results))
        assertNull(reviewJudgement(times, 3.0, results))
        assertNull(reviewJudgement(doubleArrayOf(), 0.0, emptyMap()))
    }
}
