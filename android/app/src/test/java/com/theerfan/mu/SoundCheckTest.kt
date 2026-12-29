package com.theerfan.mu

import com.theerfan.mu.audio.SoundCheck
import com.theerfan.mu.audio.SoundCheck.Signal
import org.junit.Assert.*
import org.junit.Test

class SoundCheckTest {
    private val data = FloatArray(750 * 3)
    private fun sample(bin: Int, rms: Float, hz: Float = 0f) {
        data[bin * 3] = rms
        data[bin * 3 + 1] = rms * 1.5f
        data[bin * 3 + 2] = hz
    }

    @Test fun silencePickPitchAndClippingHaveDifferentAdvice() {
        assertEquals(Signal.NONE, SoundCheck.analyze(data).signal)
        sample(415, .12f)
        assertEquals(Signal.UNCLEAR, SoundCheck.analyze(data).signal)
        for (i in 416..520) sample(i, .012f, 110f)
        val report = SoundCheck.analyze(data)
        assertEquals("A2", report.note)
        assertEquals(Signal.PITCH, report.signal)
        assertEquals(20, report.decayDb)
        sample(450, .7f)
        assertEquals(Signal.CLIP, SoundCheck.analyze(data).signal)
    }

    @Test fun repeatedBleedNeedsMatchingDelayAndQuietBaseline() {
        sample(134, .09f)
        sample(180, .09f)
        sample(254, .09f)
        assertFalse(SoundCheck.analyze(data).bleed)
        sample(335, .09f)
        assertTrue(SoundCheck.analyze(data).bleed)
        for (i in 0..749) sample(i, .03f)
        val noise = SoundCheck.analyze(data)
        assertFalse(noise.bleed)
        assertEquals(Signal.NOISE, noise.signal)
    }
}
