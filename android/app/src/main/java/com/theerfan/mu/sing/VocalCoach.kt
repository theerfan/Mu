package com.theerfan.mu.sing

import com.theerfan.mu.play.Notes
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Live directional coaching cue shown while singing. */
data class LiveVocalCue(
    val text: String,
    val direction: Int,      // -1 = too high (aim lower), 0 = on pitch / neutral, +1 = too low (aim higher)
    val inTune: Boolean,
    val close: Boolean,
    val centsError: Float?,
)

/** Actionable post-run coaching tip ("what happened + what to do"). */
data class CoachingTip(
    val title: String,
    val detail: String,
    val positive: Boolean = false,
)

data class NoteReport(
    val index: Int,
    val targetMidi: Int,
    val inTuneFrac: Float,
    val coverageFrac: Float,
    val meanCents: Float?,
    val stabilityStdCents: Float?,
    val scoopCents: Float?,
    val endSagCents: Float?,
    val entryDelaySec: Float?,
)

data class VocalSummary(
    val scorePct: Int,                // 0..100 overall score
    val stars: Int,                   // 0..3
    val pitchAccuracyPct: Int,        // 0..100
    val stabilityPct: Int,            // 0..100
    val timingPct: Int,               // 0..100
    val breathPct: Int,               // 0..100
    val meanBiasCents: Float?,        // negative = flat, positive = sharp
    val notesHit: Int,
    val notesTotal: Int,
    val noteReports: List<NoteReport>,
    val coachingTips: List<CoachingTip>,
)

/**
 * Pure vocal pitch scoring and coaching engine (unit-tested).
 * Computes signed cents error, detects flat/sharp tendency, pitch wobble, scooping, breath-support sag,
 * and late entries, and turns them into plain-English vocal coaching advice.
 */
object VocalCoach {
    const val IN_TUNE_CENTS = 45f
    const val PERFECT_CENTS = 25f
    const val CLOSE_CENTS = 90f

    /** Signed error in cents (heard - target). When [octaveFlexible] is true, folds by octaves into [-600, +600]. */
    fun signedCentsError(heardMidi: Float, targetMidi: Int, octaveFlexible: Boolean): Float {
        var diff = (heardMidi - targetMidi) * 100f
        if (octaveFlexible) {
            while (diff > 600f) diff -= 1200f
            while (diff < -600f) diff += 1200f
        }
        return diff
    }

    /** Real-time cue for the current target note and latest mic VocalFrame. */
    fun liveCue(target: VocalNote?, frame: VocalFrame?, octaveFlexible: Boolean): LiveVocalCue {
        if (target == null) {
            if (frame != null && frame.voiced && frame.midi > 0f) {
                val n = frame.midi.roundToInt()
                return LiveVocalCue("Hearing ${Notes.midiName(n)}", 0, inTune = false, close = false, centsError = null)
            }
            return LiveVocalCue("Get ready…", 0, inTune = false, close = false, centsError = null)
        }
        if (target.listenOnly) {
            return LiveVocalCue("Listen · ${Notes.midiName(target.midi)}", 0, inTune = false, close = true, centsError = null)
        }
        if (frame == null || !frame.voiced || frame.midi <= 0f) {
            return LiveVocalCue("Sing ${Notes.midiName(target.midi)}", 0, inTune = false, close = false, centsError = null)
        }
        val err = signedCentsError(frame.midi, target.midi, octaveFlexible)
        val a = abs(err)
        if (!octaveFlexible && a in 1050f..1350f) {
            return if (err < 0f) LiveVocalCue("Octave too low ↑", +1, inTune = false, close = false, centsError = err)
            else LiveVocalCue("Octave too high ↓", -1, inTune = false, close = false, centsError = err)
        }
        return when {
            a <= PERFECT_CENTS -> LiveVocalCue("Spot on! (${Notes.midiName(target.midi)})", 0, inTune = true, close = true, centsError = err)
            a <= IN_TUNE_CENTS -> LiveVocalCue("In tune", 0, inTune = true, close = true, centsError = err)
            err < -CLOSE_CENTS -> LiveVocalCue("Sing higher ↑", +1, inTune = false, close = false, centsError = err)
            err < 0f -> LiveVocalCue("Slightly flat ↑ (${err.roundToInt()}¢)", +1, inTune = false, close = true, centsError = err)
            err > CLOSE_CENTS -> LiveVocalCue("Sing lower ↓", -1, inTune = false, close = false, centsError = err)
            else -> LiveVocalCue("Slightly sharp ↓ (+${err.roundToInt()}¢)", -1, inTune = false, close = true, centsError = err)
        }
    }

    /** Full post-exercise vocal analysis and actionable coaching report. */
    fun analyzeSession(notes: List<VocalNote>, frames: List<VocalFrame>, octaveFlexible: Boolean): VocalSummary {
        val singable = notes.withIndex().filter { !it.value.listenOnly }
        if (singable.isEmpty()) {
            return VocalSummary(0, 0, 0, 0, 0, 0, null, 0, 0, emptyList(), emptyList())
        }
        val reports = ArrayList<NoteReport>(singable.size)
        val allMiddleErrors = ArrayList<Float>()
        val stabilities = ArrayList<Float>()
        val scoops = ArrayList<Float>()
        val sags = ArrayList<Float>()
        val entryDelays = ArrayList<Float>()
        var hitCount = 0

        for ((idx, note) in singable) {
            val window = frames.filter { it.songTime >= note.t - 0.12 && it.songTime <= note.t + note.dur + 0.06 }
            val voiced = window.filter { it.voiced && it.midi > 0f }
            val expectedFrames = maxOf(1, (note.dur * 55.0).roundToInt())
            val coverage = (voiced.size.toFloat() / expectedFrames).coerceIn(0f, 1f)
            if (voiced.isEmpty()) {
                reports += NoteReport(idx, note.midi, 0f, 0f, null, null, null, null, null)
                continue
            }
            val errs = voiced.map { it.songTime to signedCentsError(it.midi, note.midi, octaveFlexible) }
            val inTuneFrac = errs.count { abs(it.second) <= IN_TUNE_CENTS }.toFloat() / maxOf(expectedFrames, voiced.size)
            val meanErr = errs.map { it.second }.average().toFloat()
            if (inTuneFrac >= 0.45f) hitCount++

            // Entry delay: first voiced frame relative to note start
            val firstT = voiced.first().songTime
            val delaySec = (firstT - note.t.toFloat()).coerceIn(-0.15f, note.dur.toFloat())
            entryDelays += delaySec

            // Middle 60% of the note for steady-state pitch & wobble
            val tStartMid = note.t + note.dur * 0.20
            val tEndMid = note.t + note.dur * 0.80
            val midErrs = errs.filter { it.first >= tStartMid && it.first <= tEndMid }.map { it.second }
            val steadyErrs = if (midErrs.size >= 3) midErrs else errs.map { it.second }
            val steadyMean = steadyErrs.average().toFloat()
            if (abs(steadyMean) < 400f) allMiddleErrors += steadyMean
            val std = if (steadyErrs.size >= 3) {
                val variance = steadyErrs.map { (it - steadyMean) * (it - steadyMean) }.average()
                sqrt(variance).toFloat()
            } else null
            if (std != null && abs(steadyMean) < 350f) stabilities += std

            // Scoop check (only on notes >= 0.5s): first 25% significantly lower than steady middle
            var scoop: Float? = null
            var sag: Float? = null
            if (note.dur >= 0.5 && midErrs.size >= 3) {
                val early = errs.filter { it.first < note.t + note.dur * 0.25 }.map { it.second }
                if (early.size >= 2) {
                    scoop = early.average().toFloat() - steadyMean
                    if (abs(steadyMean) < 200f) scoops += scoop
                }
                val late = errs.filter { it.first > note.t + note.dur * 0.75 }.map { it.second }
                if (late.size >= 2) {
                    sag = late.average().toFloat() - steadyMean
                    if (abs(steadyMean) < 200f) sags += sag
                }
            }

            reports += NoteReport(idx, note.midi, inTuneFrac.coerceIn(0f, 1f), coverage, steadyMean, std, scoop, sag, delaySec)
        }

        val pitchAcc = (reports.map { it.inTuneFrac }.average() * 100.0).roundToInt().coerceIn(0, 100)
        val avgStd = if (stabilities.isEmpty()) 45f else stabilities.average().toFloat()
        val stabilityPct = ((1f - (avgStd - 10f) / 45f).coerceIn(0f, 1f) * 100f).roundToInt()
        val avgDelay = if (entryDelays.isEmpty()) 0.35f else entryDelays.map { abs(it) }.average().toFloat()
        val timingPct = ((1f - (avgDelay - 0.05f) / 0.35f).coerceIn(0f, 1f) * 100f).roundToInt()
        val breathPct = (reports.map { it.coverageFrac }.average() * 100.0).roundToInt().coerceIn(0, 100)

        val overall = (pitchAcc * 0.55f + stabilityPct * 0.20f + timingPct * 0.10f + breathPct * 0.15f).roundToInt().coerceIn(0, 100)
        val stars = when { overall >= 85 -> 3; overall >= 65 -> 2; overall >= 40 -> 1; else -> 0 }
        val meanBias = if (allMiddleErrors.isEmpty()) null else allMiddleErrors.average().toFloat()

        val tips = buildCoachingTips(meanBias, stabilities, scoops, sags, entryDelays, breathPct, pitchAcc)
        return VocalSummary(
            scorePct = overall,
            stars = stars,
            pitchAccuracyPct = pitchAcc,
            stabilityPct = stabilityPct,
            timingPct = timingPct,
            breathPct = breathPct,
            meanBiasCents = meanBias,
            notesHit = hitCount,
            notesTotal = singable.size,
            noteReports = reports,
            coachingTips = tips,
        )
    }

    private fun buildCoachingTips(
        meanBias: Float?,
        stabilities: List<Float>,
        scoops: List<Float>,
        sags: List<Float>,
        entryDelays: List<Float>,
        breathPct: Int,
        pitchAcc: Int,
    ): List<CoachingTip> = buildList {
        if (breathPct < 35) {
            add(CoachingTip(
                "Sing out louder & fuller",
                "The mic only heard steady voice on $breathPct% of the notes. Move slightly closer to the phone, take a deep belly breath, and sing with a clear, confident tone.",
            ))
            return@buildList
        }

        // 1. Flat vs Sharp tendency
        if (meanBias != null) {
            when {
                meanBias <= -18f -> add(CoachingTip(
                    "Singing flat (${meanBias.roundToInt()}¢ low)",
                    "You're consistently landing slightly below the pitch. Lift your soft palate (like the start of a yawn), stand tall, and mentally aim at the top edge of the bar.",
                ))
                meanBias >= 18f -> add(CoachingTip(
                    "Singing sharp (+${meanBias.roundToInt()}¢ high)",
                    "You're pushing slightly above the pitch. Relax your jaw, tongue, and neck — let the air flow gently instead of forcing volume on higher notes.",
                ))
                else -> add(CoachingTip(
                    "Centered intonation (${"%+.0f".format(meanBias)}¢)",
                    "Your pitch center is right on target! Keep trusting your ear and matching the piano cue cleanly.",
                    positive = true,
                ))
            }
        }

        // 2. Pitch stability / wobble
        if (stabilities.isNotEmpty()) {
            val avgStd = stabilities.average().toFloat()
            if (avgStd > 28f) {
                add(CoachingTip(
                    "Steady out pitch wobble (±${avgStd.roundToInt()}¢)",
                    "Sustained notes are wavering a bit. Practice holding one comfortable note on 'oo' or a lip trill ('brrr') with completely even airflow from your diaphragm.",
                ))
            } else if (avgStd <= 16f && pitchAcc >= 70) {
                add(CoachingTip(
                    "Rock-steady tone",
                    "Great pitch control on sustained notes (±${avgStd.roundToInt()}¢).",
                    positive = true,
                ))
            }
        }

        // 3. Scooping into notes from below
        if (scoops.size >= 2) {
            val avgScoop = scoops.average().toFloat()
            if (avgScoop < -32f) {
                add(CoachingTip(
                    "Avoid scooping up into notes",
                    "You tend to start notes ~${abs(avgScoop).roundToInt()}¢ low and slide up. Hear the target pitch in your head a split-second early and attack right on the note.",
                ))
            }
        }

        // 4. Pitch sag at the end of held notes (breath support drop)
        if (sags.size >= 2) {
            val avgSag = sags.average().toFloat()
            if (avgSag < -22f) {
                add(CoachingTip(
                    "Keep breath support through note endings",
                    "Your pitch dips ~${abs(avgSag).roundToInt()}¢ near the end of held notes. Keep your ribcage expanded and steady air support all the way until the bar ends.",
                ))
            }
        }

        // 5. Late entries
        if (entryDelays.size >= 2) {
            val avgEntry = entryDelays.average().toFloat()
            if (avgEntry > 0.18f) {
                add(CoachingTip(
                    "Enter right on the beat",
                    "You averaged ${(avgEntry * 1000).roundToInt()} ms late starting notes. Take your breath one beat earlier so your voice starts right as the bar hits the line.",
                ))
            }
        }

        // 6. Breath coverage
        if (breathPct in 35..65) {
            add(CoachingTip(
                "Hold notes for their full length",
                "Notes cut out early (held $breathPct% of total duration). Try the 'Steady Breath & Sustain' drill or slow the tempo down slightly.",
            ))
        }
    }.take(4)
}
