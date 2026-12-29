package com.theerfan.mu.audio

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import android.os.Build
import kotlin.math.pow

/** Owns the engine for the resumed screen. All lifecycle and control calls run on the main thread. */
object AudioSession {
    private const val TAG = "MuAudio"
    private var active = false
    private var sessionId = 0
    private var spark: SparkGo? = null
    private val effects = mutableListOf<AudioEffect>()
    var sampleRate = 0; private set
    var lastError: String? = null; private set
    var effectsReport = ""; private set

    var route = AudioRoute(null, null); private set
    var channels = 1; private set
    var channel = 0; private set
    var gainDb = 0; private set
    var generation = 0; private set

    fun acquire(context: Context, devices: AudioDevices): Boolean {
        if (active) {
            lastError = "Audio is already in use. Tap Retry."
            return false
        }
        val plan = devices.plan
        val requested = plan.route ?: return fail(plan.error ?: "Device unavailable")
        val sr: Int
        if (requested.input == SparkGo.port) {
            val amp = try { devices.connectSpark() } catch (e: Exception) {
                return fail(e.message ?: "Spark GO could not start. Reconnect and retry.")
            }
            spark = amp
            sr = amp.openEngine()
            sessionId = 0
            effectsReport = "Spark GO direct USB"
        } else {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val raw = requested.input?.usb == true || am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
            sr = NativeAudio.open(raw, requested.input?.id ?: 0, requested.output?.id ?: 0, requested.input?.channels ?: 1)
        }
        if (sr <= 0) return fail("Cannot open this input and output together ($sr). Check the USB cable and close other recording apps.")
        sampleRate = sr
        if (spark == null) disableEffects()
        if (!NativeAudio.start()) return fail("Audio did not start. Check microphone access and try again.")
        val info = FloatArray(14)
        if (!NativeAudio.captureInfo(info)) return fail(disconnectMessage())
        val inputId = info[0].toInt()
        val outputId = info[1].toInt()
        route = if (spark != null) requested else {
            requested.verify(inputId, outputId)?.let { return fail(it) }
            devices.ports.actual(inputId, outputId)
        }
        channels = info[2].toInt()
        val prefs = context.getSharedPreferences("audio-devices", Context.MODE_PRIVATE)
        val key = route.input?.key
        channel = prefs.getInt("channel-$key", 0).takeIf { it in 0..channels } ?: 0
        gainDb = prefs.getInt("gain-$key", 0).coerceIn(0, 30)
        applyCapture()
        NativeAudio.setUserOffsetMs(CalibrationStore(context).effective(route))
        lastError = null
        active = true
        generation++
        Log.i(TAG, "Opened ${route.label} ($inputId → $outputId), $channels input channels at $sr Hz")
        return true
    }

    fun disconnectMessage(): String {
        if (spark == null) return "Audio disconnected. Reconnect the device or retry in Audio."
        val reason = NativeAudio.sparkFailure() ?: "Spark GO USB transfer stopped."
        return "$reason Reconnect the amp and tap Retry."
    }

    fun recordingError(context: Context): String? {
        if (!active || sessionId <= 0) return null
        val am = context.getSystemService(AudioManager::class.java)
        val config = runCatching { am.activeRecordingConfigurations }
            .getOrNull()?.firstOrNull { it.clientAudioSessionId == sessionId } ?: return null
        if (Build.VERSION.SDK_INT >= 29 && config.isClientSilenced)
            return "Android muted this input. Check microphone privacy and close other recording apps, then retry in Audio."
        val port = config.audioDevice
        if (route.input?.usb == true && port != null && port.id != route.input?.id)
            return "Android moved recording away from the USB input. Reconnect the device or retry in Audio."
        return null
    }

    fun setCapture(context: Context, selected: Int, boost: Int) {
        if (!active) return
        channel = selected.coerceIn(0, channels)
        gainDb = boost.coerceIn(0, 30)
        applyCapture()
        val key = route.input?.key
        context.getSharedPreferences("audio-devices", Context.MODE_PRIVATE).edit()
            .putInt("channel-$key", channel).putInt("gain-$key", gainDb).apply()
    }

    private fun applyCapture() = NativeAudio.setCapture(channel, 10.0.pow(gainDb / 20.0).toFloat())

    private fun fail(message: String): Boolean {
        lastError = message
        Log.w(TAG, message)
        closeStreams()
        return false
    }

    fun release() {
        if (!active) return
        generation++
        active = false
        NativeAudio.stopAll()
        closeStreams()
    }

    fun status(): DoubleArray = DoubleArray(14).also { NativeAudio.status(it) }

    private fun closeStreams() {
        NativeAudio.close()
        spark?.close()
        spark = null
        effects.forEach { runCatching { it.release() } }
        effects.clear()
    }

    private fun disableEffects() {
        val sid = status()[4].toInt()
        sessionId = sid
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
