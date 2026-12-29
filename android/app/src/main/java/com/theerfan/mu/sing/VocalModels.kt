package com.theerfan.mu.sing

import android.content.Context
import com.theerfan.mu.audio.SynthNotes
import com.theerfan.mu.audio.Voice
import com.theerfan.mu.play.Notes
import com.theerfan.mu.song.Song
import kotlin.math.roundToInt

/** One continuous vocal pitch snapshot from native VocalTracker (~60 Hz). */
data class VocalFrame(
    val songTime: Float,
    val freqHz: Float,
    val midi: Float,
    val confidence: Float,
    val rmsDb: Float,
    val voiced: Boolean,
) {
    companion object {
        const val FLOATS = 6
        fun unpack(a: FloatArray, n: Int): List<VocalFrame> = List(n) { i ->
            val o = i * FLOATS
            VocalFrame(a[o], a[o + 1], a[o + 2], a[o + 3], a[o + 4], a[o + 5] > 0.5f)
        }
    }
}

enum class VocalCategory(val label: String) {
    WARMUP("Warmup"),
    TECHNIQUE("Technique"),
    EAR("Ear training"),
    SONG("Vocal song"),
}

/**
 * One target vocal note on the pitch lane.
 * [listenOnly] = true marks "call" phrases in Listen → Sing exercises: the piano plays them as a cue and
 * they are not scored against your mic.
 */
data class VocalNote(
    val t: Double,
    val dur: Double,
    val midi: Int,
    val lyric: String = "",
    val listenOnly: Boolean = false,
)

data class VocalExercise(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: VocalCategory,
    val level: Int,                     // 1..10
    val bpm: Double,
    val notes: List<VocalNote>,
    val accompaniment: List<SynthNotes.Note> = emptyList(),
    val coachingFocus: String = "",
    val fromSongId: String? = null,
) {
    val endTime: Double get() = notes.maxOfOrNull { it.t + it.dur } ?: 0.0
    val singableCount: Int get() = notes.count { !it.listenOnly }
    val minMidi: Int get() = notes.minOfOrNull { it.midi } ?: 60
    val maxMidi: Int get() = notes.maxOfOrNull { it.midi } ?: 72

    /** Returns a copy transposed by [semitones] (shifts melody and non-drum accompaniment together). */
    fun transposed(semitones: Int): VocalExercise {
        if (semitones == 0) return this
        return copy(
            notes = notes.map { it.copy(midi = (it.midi + semitones).coerceIn(36, 88)) },
            accompaniment = accompaniment.map { n ->
                if (n.voice == Voice.DRUMS) n else n.copy(midi = (n.midi + semitones).coerceIn(24, 96))
            },
        )
    }

    /** Piano guide notes (plays all notes, or slightly louder during listenOnly call phrases) scaled by [speed]. */
    fun guideSynth(speed: Double): SynthNotes = SynthNotes.of(
        notes.map { n ->
            SynthNotes.Note(
                t = n.t / speed,
                dur = maxOf(n.dur * 0.94, 0.12) / speed,
                midi = n.midi,
                vel = if (n.listenOnly) 0.92f else 0.72f,
                voice = Voice.KEYS,
            )
        }
    )

    /** Accompaniment chords / band scaled by [speed]. */
    fun bandSynth(speed: Double): SynthNotes = SynthNotes.of(
        accompaniment.map { n -> n.copy(t = n.t / speed, dur = n.dur / speed) }
    )
}

/** Comfortable vocal range in MIDI notes (e.g. Baritone A2=45 .. G4=67). */
data class VocalRange(val lowMidi: Int, val highMidi: Int) {
    val spanSemitones: Int get() = (highMidi - lowMidi).coerceAtLeast(1)
    val midMidi: Int get() = (lowMidi + highMidi) / 2
    val label: String get() = "${Notes.midiName(lowMidi)} – ${Notes.midiName(highMidi)}"

    /** Classifies the range into a familiar voice type label. */
    val voiceTypeLabel: String
        get() = when {
            midMidi <= 51 -> "Bass"
            midMidi <= 56 -> "Baritone"
            midMidi <= 60 -> "Tenor"
            midMidi <= 64 -> "Alto"
            midMidi <= 68 -> "Mezzo-Soprano"
            else -> "Soprano"
        }

    /** Computes the best semitone shift so [ex] sits comfortably inside the middle 75% of this vocal range. */
    fun bestTransposeFor(ex: VocalExercise): Int {
        if (ex.notes.isEmpty()) return 0
        val exMid = (ex.minMidi + ex.maxMidi) / 2.0
        // Aim slightly below the absolute top so beginners don't strain on high notes.
        val sweetCenter = lowMidi + spanSemitones * 0.45
        val raw = (sweetCenter - exMid).roundToInt()
        val shiftedLo = ex.minMidi + raw
        val shiftedHi = ex.maxMidi + raw
        return when {
            shiftedHi > highMidi - 1 -> raw - (shiftedHi - (highMidi - 1))
            shiftedLo < lowMidi + 1 -> raw + ((lowMidi + 1) - shiftedLo)
            else -> raw
        }.coerceIn(-18, 18)
    }

    fun fits(ex: VocalExercise): Boolean = ex.minMidi >= lowMidi && ex.maxMidi <= highMidi
}

enum class VoicePreset(val title: String, val range: VocalRange) {
    BASS("Bass", VocalRange(40, 62)),          // E2 - D4
    BARITONE("Baritone", VocalRange(45, 67)),  // A2 - G4
    TENOR("Tenor", VocalRange(48, 72)),        // C3 - C5
    ALTO("Alto", VocalRange(53, 76)),          // F3 - E5
    MEZZO("Mezzo", VocalRange(57, 79)),        // A3 - G5
    SOPRANO("Soprano", VocalRange(60, 84)),    // C4 - C6
}

/** Persistent singing settings & vocal range (SharedPreferences "vocal"). */
class VocalPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("vocal", Context.MODE_PRIVATE)

    val rangeCalibrated: Boolean get() = prefs.getBoolean("range_set", false)

    fun range(): VocalRange = VocalRange(
        prefs.getInt("low_midi", VoicePreset.BARITONE.range.lowMidi),
        prefs.getInt("high_midi", VoicePreset.BARITONE.range.highMidi),
    )

    fun setRange(r: VocalRange) {
        val lo = r.lowMidi.coerceIn(36, 76)
        val hi = r.highMidi.coerceIn(lo + 6, 88)
        prefs.edit().putInt("low_midi", lo).putInt("high_midi", hi).putBoolean("range_set", true).apply()
    }

    fun octaveFlexible(): Boolean = prefs.getBoolean("octave_flex", false)
    fun setOctaveFlexible(v: Boolean) = prefs.edit().putBoolean("octave_flex", v).apply()

    fun bandVolume(): Float = prefs.getFloat("band_vol", 0.3f)
    fun setBandVolume(v: Float) = prefs.edit().putFloat("band_vol", v.coerceIn(0f, 1f)).apply()
    fun guideVolume(): Float = prefs.getFloat("guide_vol", 0.55f)
    fun setGuideVolume(v: Float) = prefs.edit().putFloat("guide_vol", v.coerceIn(0f, 1f)).apply()
}

/** Converts an imported Song (e.g. a Songsterr vocal track) into a singable VocalExercise. */
object VocalSongAdapter {
    fun fromSong(songId: String, song: Song): VocalExercise {
        val bpm = song.tempoMap.firstOrNull()?.bpm ?: 100.0
        val notes = song.events.mapNotNull { e ->
            val top = e.notes.maxByOrNull { it.midi } ?: return@mapNotNull null
            VocalNote(t = e.t, dur = maxOf(e.dur, 0.2), midi = top.midi, lyric = e.chord ?: Notes.midiName(top.midi))
        }
        val acc = song.backing?.parts.orEmpty().flatMap { p ->
            val voice = when (p.kind) { "bass" -> Voice.BASS; "drums" -> Voice.DRUMS; "keys" -> Voice.KEYS; else -> Voice.PLUCK }
            p.notes.filter { it.size >= 3 }.map { n ->
                SynthNotes.Note(n[0], n[1], n[2].toInt(), n.getOrElse(3) { 0.7 }.toFloat() * 0.7f, voice)
            }
        }
        val level = ((notes.size / maxOf(song.endTime, 1.0) * 2.0) + ((notes.maxOfOrNull { it.midi } ?: 60) - (notes.minOfOrNull { it.midi } ?: 60)) / 5.0)
            .roundToInt().coerceIn(2, 9)
        return VocalExercise(
            id = "vocal:$songId",
            title = song.title,
            subtitle = song.artist.ifEmpty { "Imported vocal track" },
            category = VocalCategory.SONG,
            level = level,
            bpm = bpm,
            notes = notes,
            accompaniment = acc,
            coachingFocus = "Follow the vocal melody line and match pitch & phrasing with the band.",
            fromSongId = songId,
        )
    }
}
