package com.theerfan.mu.audio

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log

/**
 * Owns the native engine lifecycle. Screens that need audio call acquire()/release(); the streams run while at
 * least one screen holds them. Input preset: UNPROCESSED if the device advertises it, else VOICE_RECOGNITION;
 * any AGC / noise suppressor / echo canceller attached to the input session is disabled.
 */
object AudioSession {
    private const val TAG = "MuAudio"
    private var users = 0
    private val effects = mutableListOf<AudioEffect>()
    var sampleRate = 0; private set
    var lastError: String? = null; private set
    var effectsReport = ""; private set

    @Synchronized
    fun acquire(context: Context): Boolean {
        if (users > 0) {
            users++
            if (isDisconnected()) reconnectLocked(context)
            return lastError == null
        }
        return if (openAndStartLocked(context)) { users = 1; true } else false
    }

    @Synchronized
    fun release() {
        if (users == 0) return
        if (--users == 0) {
            NativeAudio.stopAll()
            NativeAudio.close()
            releaseEffectsLocked()
        }
    }

    /** Reopens Oboe streams if Android disconnected them (e.g. headphones plugged/unplugged). Returns true if reconnected. */
    @Synchronized
    fun reconnectIfNeeded(context: Context): Boolean {
        if (users == 0 || !isDisconnected()) return false
        Log.i(TAG, "Audio stream disconnected; reopening")
        return reconnectLocked(context)
    }

    fun isDisconnected(): Boolean = status()[9] > 0.5

    fun status(): DoubleArray = DoubleArray(14).also { NativeAudio.status(it) }

    private fun reconnectLocked(context: Context): Boolean {
        NativeAudio.stopAll()
        NativeAudio.close()
        releaseEffectsLocked()
        return openAndStartLocked(context)
    }

    private fun openAndStartLocked(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sr = NativeAudio.open(unprocessed)
        if (sr <= 0) { lastError = "Audio open failed ($sr)"; return false }
        sampleRate = sr
        disableEffectsLocked()
        if (!NativeAudio.start()) {
            NativeAudio.close()
            releaseEffectsLocked()
            lastError = "Audio start failed"
            return false
        }
        NativeAudio.setUserOffsetMs(CalibrationStore(context).effective(AudioRoute.current(context)))
        lastError = null
        return true
    }

    private fun releaseEffectsLocked() {
        effects.forEach { runCatching { it.release() } }
        effects.clear()
    }

    private fun disableEffectsLocked() {
        val sid = status()[4].toInt()
        val report = StringBuilder()
        if (sid <= 0) { effectsReport = "no input session"; return }
        fun tryDisable(name: String, available: Boolean, make: () -> AudioEffect?) {
            if (!available) { report.append("$name n/a; "); return }
            val e = runCatching { make() }.getOrNull()
            if (e == null) { report.append("$name none; "); return }
            runCatching { e.enabled = false }.onFailure { Log.w(TAG, "disable $name", it) }
            effects += e; report.append("$name off; ")
        }
        tryDisable("AGC", AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(sid) }
        tryDisable("NS", NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(sid) }
        tryDisable("AEC", AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(sid) }
        effectsReport = report.toString().trim()
    }
}
