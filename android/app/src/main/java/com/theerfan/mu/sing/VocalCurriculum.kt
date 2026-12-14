package com.theerfan.mu.sing

import com.theerfan.mu.audio.SynthNotes
import com.theerfan.mu.audio.Voice

/**
 * Built-in structured singing lessons & warmups (all authored in C4 base, then automatically transposed to the
 * singer's VocalRange at runtime). Includes piano chord accompaniment so every exercise feels musical.
 */
object VocalCurriculum {
    val all: List<VocalExercise> by lazy {
        listOf(
            pitchLock(),
            fiveNoteScale(),
            breathAndSustain(),
            majorArpeggio(),
            intervalJumps(),
            minorPentatonicFlow(),
            risingTideEtude(),
        )
    }

    fun byId(id: String): VocalExercise? = all.firstOrNull { it.id == id }

    private fun chordPad(out: MutableList<SynthNotes.Note>, t: Double, dur: Double, rootMidi: Int, intervals: List<Int>, vel: Float = 0.42f) {
        val base = rootMidi - 12
        for (iv in intervals) out += SynthNotes.Note(t, dur, base + iv, vel, Voice.KEYS)
        out += SynthNotes.Note(t, dur, base - 12, vel * 0.9f, Voice.BASS)
    }

    /** 1. Pitch Lock 101: Call-and-Response single tones (Listen -> Sing). */
    private fun pitchLock(): VocalExercise {
        val bpm = 76.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val steps = listOf(0 to "Do", 2 to "Re", 4 to "Mi", 7 to "Sol", 4 to "Mi", 0 to "Do")
        var t = 0.0
        for ((semi, solfege) in steps) {
            val m = 60 + semi
            // Call (Listen): 2 beats piano, 1 beat breath, then 3 beats Sing, 1 beat rest
            chordPad(acc, t, beat * 2.2, 60, listOf(0, 4, 7))
            notes += VocalNote(t, beat * 2.0, m, "Listen: $solfege", listenOnly = true)
            t += beat * 3.0
            chordPad(acc, t, beat * 3.0, 60, listOf(0, 4, 7))
            notes += VocalNote(t, beat * 2.8, m, solfege, listenOnly = false)
            t += beat * 4.0
        }
        return VocalExercise(
            id = "sing:pitch-lock",
            title = "Pitch Lock 101",
            subtitle = "Listen first, then match and hold each note steady",
            category = VocalCategory.WARMUP,
            level = 1,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Hear the piano cue in your head during the breath beat, then land straight on center without sliding up.",
        )
    }

    /** 2. 5-Note Major Scale climbing through 4 keys. */
    private fun fiveNoteScale(): VocalExercise {
        val bpm = 92.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val pattern = listOf(0 to "Ah", 2 to "Ah", 4 to "Ah", 5 to "Ah", 7 to "Ah", 5 to "Ah", 4 to "Ah", 2 to "Ah", 0 to "Ah")
        var t = 0.0
        for (keyShift in listOf(0, 1, 2, 3)) {
            val root = 60 + keyShift
            // 2-beat chord cue before each key modulation
            chordPad(acc, t, beat * 2.0, root, listOf(0, 4, 7), vel = 0.5f)
            notes += VocalNote(t, beat * 1.5, root, "Key", listenOnly = true)
            t += beat * 2.0
            chordPad(acc, t, beat * 4.0, root, listOf(0, 4, 7))
            chordPad(acc, t + beat * 4.0, beat * 5.0, root, listOf(0, 4, 7))
            for ((idx, pair) in pattern.withIndex()) {
                val (semi, syl) = pair
                val dur = if (idx == pattern.lastIndex) beat * 1.8 else beat * 0.9
                notes += VocalNote(t, dur, root + semi, syl)
                t += if (idx == pattern.lastIndex) beat * 2.5 else beat
            }
        }
        return VocalExercise(
            id = "sing:five-note-scale",
            title = "5-Note Warmup Scale",
            subtitle = "1-2-3-4-5-4-3-2-1 rising by half steps",
            category = VocalCategory.WARMUP,
            level = 2,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Keep your jaw relaxed and connect each step smoothly on one continuous stream of air.",
        )
    }

    /** 3. Breath & Sustain Control: long 3-second tones to train zero sag & zero wobble. */
    private fun breathAndSustain(): VocalExercise {
        val bpm = 72.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val phrases = listOf(
            0 to "Ooh",
            4 to "Ooh",
            7 to "Ahh",
            5 to "Ahh",
            2 to "Eee",
            0 to "Mmm",
        )
        var t = 0.0
        for ((semi, vowel) in phrases) {
            val m = 60 + semi
            chordPad(acc, t, beat * 1.5, m, listOf(0, 4, 7), vel = 0.45f)
            notes += VocalNote(t, beat * 1.2, m, "Cue", listenOnly = true)
            t += beat * 2.0
            chordPad(acc, t, beat * 4.0, m, listOf(0, 4, 7), vel = 0.36f)
            notes += VocalNote(t, beat * 3.8, m, vowel)
            t += beat * 5.0
        }
        return VocalExercise(
            id = "sing:breath-sustain",
            title = "Steady Breath & Sustain",
            subtitle = "Long 3-second holds to eliminate pitch sag and wobble",
            category = VocalCategory.TECHNIQUE,
            level = 2,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Keep your pitch line dead flat all the way to the end of each bar — don't let breath drop on the last second.",
        )
    }

    /** 4. Major Arpeggio (1-3-5-8-5-3-1): jumping cleanly across chord tones. */
    private fun majorArpeggio(): VocalExercise {
        val bpm = 88.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val arp = listOf(0 to "Do", 4 to "Mi", 7 to "Sol", 12 to "Do'", 7 to "Sol", 4 to "Mi", 0 to "Do")
        var t = 0.0
        for (shift in listOf(0, 2, 4, 2, 0)) {
            val root = 58 + shift
            chordPad(acc, t, beat * 1.8, root, listOf(0, 4, 7), vel = 0.5f)
            notes += VocalNote(t, beat * 1.4, root, "Key", listenOnly = true)
            t += beat * 2.0
            chordPad(acc, t, beat * 7.5, root, listOf(0, 4, 7))
            for ((idx, pair) in arp.withIndex()) {
                val (semi, syl) = pair
                val dur = if (idx == 3 || idx == arp.lastIndex) beat * 1.6 else beat * 0.92
                notes += VocalNote(t, dur, root + semi, syl)
                t += if (idx == 3 || idx == arp.lastIndex) beat * 2.0 else beat
            }
            t += beat
        }
        return VocalExercise(
            id = "sing:major-arpeggio",
            title = "Major Arpeggio Leaps",
            subtitle = "1-3-5-8-5-3-1 across chord tones",
            category = VocalCategory.TECHNIQUE,
            level = 3,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "On the jump up to the octave (Do'), keep your throat open and avoid scooping up from underneath.",
        )
    }

    /** 5. Ear Training: Interval Jumps (Listen -> Sing pairs from M2 to Octave). */
    private fun intervalJumps(): VocalExercise {
        val bpm = 80.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val jumps = listOf(
            2 to "2nd",
            4 to "Maj 3rd",
            5 to "4th",
            7 to "5th",
            9 to "6th",
            12 to "Octave",
        )
        var t = 0.0
        val root = 58
        for ((semi, label) in jumps) {
            // Listen pair
            chordPad(acc, t, beat * 2.5, root, listOf(0, 7), vel = 0.4f)
            notes += VocalNote(t, beat * 1.0, root, "Listen", listenOnly = true)
            notes += VocalNote(t + beat * 1.1, beat * 1.2, root + semi, label, listenOnly = true)
            t += beat * 3.5
            // Sing pair
            chordPad(acc, t, beat * 3.0, root, listOf(0, 7), vel = 0.35f)
            notes += VocalNote(t, beat * 1.2, root, "Root")
            notes += VocalNote(t + beat * 1.4, beat * 1.8, root + semi, label)
            t += beat * 4.5
        }
        return VocalExercise(
            id = "sing:interval-jumps",
            title = "Interval Ear Training",
            subtitle = "Hit 2nds, 3rds, 4ths, 5ths, 6ths and Octaves cold",
            category = VocalCategory.EAR,
            level = 4,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Lock the distance in your ear during the Listen cue before singing it back.",
        )
    }

    /** 6. Minor Pentatonic Flow: soulful phrasing & agility. */
    private fun minorPentatonicFlow(): VocalExercise {
        val bpm = 96.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val root = 57 // A3 base
        val phrases = listOf(
            listOf(0 to 1.0, 3 to 1.0, 5 to 1.0, 7 to 2.0),
            listOf(10 to 1.0, 7 to 1.0, 5 to 1.0, 3 to 2.0),
            listOf(0 to 0.75, 3 to 0.75, 5 to 0.75, 7 to 0.75, 10 to 1.0, 12 to 2.0),
            listOf(12 to 1.0, 10 to 1.0, 7 to 1.0, 5 to 1.0, 3 to 1.0, 0 to 2.5),
        )
        var t = 0.0
        for ((pIdx, phrase) in phrases.withIndex()) {
            val totalBeats = phrase.sumOf { it.second }
            chordPad(acc, t, totalBeats * beat, root, listOf(0, 3, 7), vel = 0.42f)
            // subtle groove kick/hat
            for (b in 0 until totalBeats.toInt()) {
                if (b % 2 == 0) acc += SynthNotes.Note(t + b * beat, 0.2, 36, 0.45f, Voice.DRUMS)
                else acc += SynthNotes.Note(t + b * beat, 0.12, 38, 0.35f, Voice.DRUMS)
            }
            for ((idx, step) in phrase.withIndex()) {
                val (semi, lenB) = step
                val syl = if (pIdx % 2 == 0) "Oh" else "La"
                notes += VocalNote(t, lenB * beat * 0.9, root + semi, if (idx == 0) syl else "·")
                t += lenB * beat
            }
            t += beat * 1.5
        }
        return VocalExercise(
            id = "sing:pentatonic-flow",
            title = "Minor Pentatonic Groove",
            subtitle = "Agile blues & pop phrases over a steady beat",
            category = VocalCategory.TECHNIQUE,
            level = 5,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Stay light on the faster notes and land cleanly on the long target notes without overshooting.",
        )
    }

    /** 7. Full Vocal Etude: Rising Tide (16-bar melodic song with progression I-V-vi-IV). */
    private fun risingTideEtude(): VocalExercise {
        val bpm = 86.0
        val beat = 60.0 / bpm
        val notes = ArrayList<VocalNote>()
        val acc = ArrayList<SynthNotes.Note>()
        val root = 58
        // 4-bar chord progression (I, V, vi, IV) repeated twice with a rising second chorus
        val bars = listOf(
            // Verse (gentle mid-range)
            Triple(0, listOf(0, 4, 7), listOf(Triple(4, 1.5, "Rise"), Triple(2, 0.5, "up"), Triple(0, 1.8, "now"))),
            Triple(7, listOf(0, 4, 7), listOf(Triple(2, 1.5, "hold"), Triple(4, 0.5, "the"), Triple(7, 1.8, "line"))),
            Triple(9, listOf(0, 3, 7), listOf(Triple(9, 1.5, "feel"), Triple(7, 0.5, "the"), Triple(4, 1.8, "air"))),
            Triple(5, listOf(0, 4, 7), listOf(Triple(5, 1.5, "calm"), Triple(4, 0.5, "and"), Triple(2, 1.8, "clear"))),
            // Chorus (soaring higher)
            Triple(0, listOf(0, 4, 7), listOf(Triple(7, 1.5, "Sing"), Triple(9, 0.5, "out"), Triple(12, 1.8, "wide"))),
            Triple(7, listOf(0, 4, 7), listOf(Triple(11, 1.5, "let"), Triple(9, 0.5, "it"), Triple(7, 1.8, "shine"))),
            Triple(9, listOf(0, 3, 7), listOf(Triple(9, 1.0, "high"), Triple(12, 1.0, "and"), Triple(7, 1.8, "true"))),
            Triple(5, listOf(0, 4, 7), listOf(Triple(5, 1.0, "ev-"), Triple(4, 1.0, "ery"), Triple(0, 2.2, "note"))),
        )
        var t = 0.0
        for ((chOff, chIv, melody) in bars) {
            chordPad(acc, t, beat * 4.0, root + chOff, chIv, vel = 0.42f)
            acc += SynthNotes.Note(t, 0.25, 36, 0.45f, Voice.DRUMS)
            acc += SynthNotes.Note(t + beat * 2, 0.25, 36, 0.40f, Voice.DRUMS)
            acc += SynthNotes.Note(t + beat, 0.15, 42, 0.22f, Voice.DRUMS)
            acc += SynthNotes.Note(t + beat * 3, 0.15, 42, 0.22f, Voice.DRUMS)
            var mt = t
            for ((semi, lenB, lyric) in melody) {
                notes += VocalNote(mt, lenB * beat * 0.92, root + semi, lyric)
                mt += lenB * beat
            }
            t += beat * 4.0
        }
        return VocalExercise(
            id = "sing:rising-tide",
            title = "Rising Tide (Vocal Etude)",
            subtitle = "Full verse + chorus melody with accompaniment",
            category = VocalCategory.SONG,
            level = 6,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Combine pitch accuracy, steady sustain, and breath planning between verse and chorus.",
        )
    }
}
