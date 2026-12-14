package com.theerfan.mu

import com.theerfan.mu.sing.VocalCoach
import com.theerfan.mu.sing.VocalCurriculum
import com.theerfan.mu.sing.VocalFrame
import com.theerfan.mu.sing.VocalNote
import com.theerfan.mu.sing.VocalRange
import com.theerfan.mu.sing.VoicePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class VocalTest {
    @Test fun unpackMatchesNativeLayout() {
        val raw = floatArrayOf(1.25f, 440f, 69.1f, 0.92f, -24f, 1f)
        val f = VocalFrame.unpack(raw, 1).single()
        assertEquals(1.25f, f.songTime, 1e-5f)
        assertEquals(440f, f.freqHz, 1e-5f)
        assertEquals(69.1f, f.midi, 1e-5f)
        assertTrue(f.voiced)
    }

    @Test fun curriculumValidAndTransposesToAnyVoiceRange() {
        assertTrue(VocalCurriculum.all.size >= 7)
        for (ex in VocalCurriculum.all) {
            assertTrue("${ex.id}: notes", ex.singableCount > 0)
            assertTrue("${ex.id}: duration", ex.endTime > 5.0)
            assertTrue("${ex.id}: guide", ex.guideSynth(1.0).size == ex.notes.size)
            for (preset in listOf(VoicePreset.BASS, VoicePreset.BARITONE, VoicePreset.SOPRANO)) {
                val shift = preset.range.bestTransposeFor(ex)
                val tr = ex.transposed(shift)
                assertTrue("${ex.id} for ${preset.title} fits low", tr.minMidi >= preset.range.lowMidi - 2)
                assertTrue("${ex.id} for ${preset.title} fits high", tr.maxMidi <= preset.range.highMidi + 2)
            }
        }
    }

    @Test fun liveCuesAndOctaveFlexibility() {
        val target = VocalNote(0.0, 1.0, 60, "Do")
        val onPitch = VocalFrame(0.5f, 261.6f, 60.05f, 0.9f, -25f, true)
        val flat = VocalFrame(0.5f, 250f, 59.4f, 0.9f, -25f, true)
        val octLow = VocalFrame(0.5f, 130.8f, 48.0f, 0.9f, -25f, true)
        assertTrue(VocalCoach.liveCue(target, onPitch, false).inTune)
        assertEquals(+1, VocalCoach.liveCue(target, flat, false).direction)
        assertFalse(VocalCoach.liveCue(target, octLow, false).inTune)
        assertTrue(VocalCoach.liveCue(target, octLow, octaveFlexible = true).inTune)
    }

    private fun synthFrames(notes: List<VocalNote>, centsOffsetAt: (noteIdx: Int, frac: Float) -> Float): List<VocalFrame> {
        val out = ArrayList<VocalFrame>()
        for ((idx, n) in notes.withIndex()) {
            val steps = (n.dur * 60).toInt()
            for (k in 0 until steps) {
                val frac = k.toFloat() / maxOf(1, steps - 1)
                val t = (n.t + frac * n.dur).toFloat()
                val midi = n.midi + centsOffsetAt(idx, frac) / 100f
                out += VocalFrame(t, 440f, midi, 0.9f, -22f, true)
            }
        }
        return out
    }

    @Test fun coachDiagnosesCleanFlatWobbleScoopAndSag() {
        val notes = listOf(
            VocalNote(0.0, 2.0, 60, "Do"),
            VocalNote(2.5, 2.0, 62, "Re"),
            VocalNote(5.0, 2.0, 64, "Mi"),
        )
        // 1. Clean singing -> 3 stars + centered intonation positive tip
        val clean = VocalCoach.analyzeSession(notes, synthFrames(notes) { _, _ -> 3f }, false)
        assertEquals(3, clean.stars)
        assertTrue("clean score ${clean.scorePct}", clean.scorePct >= 90)
        assertTrue(clean.coachingTips.any { it.positive })

        // 2. Consistently flat (-28 cents) -> detects flat singing
        val flat = VocalCoach.analyzeSession(notes, synthFrames(notes) { _, _ -> -28f }, false)
        assertTrue("flat tip", flat.coachingTips.any { it.title.contains("flat", ignoreCase = true) })

        // 3. Wobbly sustained pitch (±45c oscillation) -> detects wobble
        val wobble = VocalCoach.analyzeSession(notes, synthFrames(notes) { _, f -> (45.0 * sin(f * 30.0)).toFloat() }, false)
        assertTrue("wobble tip", wobble.coachingTips.any { it.title.contains("wobble", ignoreCase = true) })

        // 4. Scooping from -70c at note start -> detects scoop
        val scoop = VocalCoach.analyzeSession(notes, synthFrames(notes) { _, f -> if (f < 0.25f) -70f else 0f }, false)
        assertTrue("scoop tip", scoop.coachingTips.any { it.title.contains("scoop", ignoreCase = true) })

        // 5. Breath support sag (-40c at end of note) -> detects breath support sag
        val sag = VocalCoach.analyzeSession(notes, synthFrames(notes) { _, f -> if (f > 0.75f) -40f else 0f }, false)
        assertTrue("sag tip", sag.coachingTips.any { it.title.contains("breath", ignoreCase = true) })
    }
}
