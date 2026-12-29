package com.theerfan.mu.audio

import com.theerfan.mu.play.Notes
import kotlin.math.log10
import kotlin.math.roundToInt

/** Ten-millisecond bins measured on the detector input. The muted section uses irregular click spacing. */
object SoundCheck {
    val clicks = doubleArrayOf(1.3, 1.76, 2.33, 2.74, 3.31)
    const val pluckAt = 4.0
    const val duration = 7.5

    enum class Signal(val label: String, val hint: String) {
        NONE("No clear signal", "Check the input and channel, then turn up the guitar and try again."),
        CLIP("Input clipping", "Lower detection gain or amp output and repeat the check."),
        NOISE("No distinct pick", "Mute the strings through all five clicks. Try a clean amp preset and pick once at the prompt."),
        UNCLEAR("Heard a pick, pitch unclear", "Try one open string on a clean preset. Let it ring without other strings."),
        PITCH("Pitch detected", "Try your usual amp preset and compare the recordings."),
    }

    data class Report(val signal: Signal, val noiseDb: Int, val peakDb: Int, val pitch: Float?,
                      val decayDb: Int?, val bleed: Boolean, val envelope: List<Float>) {
        val note get() = pitch?.let { Notes.midiName(Notes.hzToMidi(it.toDouble()).roundToInt()) }
    }

    private fun db(x: Float) = (20 * log10(x.toDouble().coerceAtLeast(0.00001))).roundToInt()

    fun analyze(data: FloatArray): Report {
        val n = data.size / 3
        require(n == (duration * 100).roundToInt())
        val rms = List(n) { data[3 * it] }
        val noise = rms.subList(20, 110).sorted()[45]
        // Require at least three transients with a common delay, well above the local baseline.
        val bleed = (-4..22).any { lag ->
            clicks.count { click ->
                val i = (click * 100).roundToInt() + lag
                val before = rms.subList(i - 9, i - 3).average().toFloat()
                rms.subList(i, i + 4).max() > maxOf(0.00035f, noise * 4, before * 3)
            } >= 3
        }
        val start = (pluckAt * 100).toInt()
        val peak = (start until n).maxOf { data[it * 3 + 1] }
        val pick = (start until n).maxBy { rms[it] }
        val pitched = (maxOf(start, pick - 12) until minOf(n, pick + 115)).mapNotNull {
            data[it * 3 + 2].takeIf { hz -> hz in 35f..1500f && rms[it] > noise * 1.6f }
        }.sorted()
        val median = pitched.getOrNull(pitched.size / 2)
        val hz = median?.takeIf { mid -> pitched.count { it in mid * 0.97f..mid * 1.03f } >= maxOf(3, pitched.size / 2) }
        val signal = when {
            peak >= 0.994f -> Signal.CLIP
            peak < 0.001f -> Signal.NONE
            rms[pick] < maxOf(0.0004f, noise * 2.5f) -> Signal.NOISE
            hz == null -> Signal.UNCLEAR
            else -> Signal.PITCH
        }
        val decay = if (pick + 105 <= n && signal in listOf(Signal.PITCH, Signal.UNCLEAR))
            db(rms[pick]) - db(rms.subList(pick + 95, pick + 105).average().toFloat()) else null
        return Report(signal, db(noise), db(peak), hz, decay, bleed, rms.chunked(5).map { it.max() })
    }
}
