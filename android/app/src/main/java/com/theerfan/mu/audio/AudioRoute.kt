package com.theerfan.mu.audio

import android.content.Context

/** Unspecified ports use the Android media defaults. Bind calibration to both ends. */
data class AudioRoute(val input: Port?, val output: Port?) {
    val speaker get() = output?.kind == PortKind.BUILTIN
    val bluetooth get() = output?.kind == PortKind.BLUETOOTH
    val canMonitor get() = (input?.usb == true || input?.kind == PortKind.WIRED) &&
        (output?.usb == true || output?.kind == PortKind.WIRED)
    val sparkDirect get() = input == SparkGo.port && output == SparkGo.port
    val loopback get() = speaker && input?.kind == PortKind.BUILTIN
    val label get() = "${input?.label ?: "System input"} → ${output?.label ?: "System output"}"
    val name get() = if (loopback) "SPEAKER" else "${input?.key}→${output?.key}"

    fun verify(inputId: Int, outputId: Int): String? = when {
        input != null && input.id != inputId -> "Android did not confirm ${input.label} as input. Check the USB connection or choose another input."
        output != null && output.id != outputId -> "Android did not confirm ${output.label} as output. Playback stopped. Check the media output in Android."
        else -> null
    }
}

/** Per-route offsets (ms): loopback residual and tap-along offset. Effective = tap if set, else loopback, else 0. */
class CalibrationStore(context: Context) {
    private val prefs = context.getSharedPreferences("calibration", Context.MODE_PRIVATE)
    fun loopback(r: AudioRoute): Float? = prefs.getFloat("${r.name}_loopback", Float.NaN).takeIf { !it.isNaN() }
    fun tap(r: AudioRoute): Float? = prefs.getFloat("${r.name}_tap", Float.NaN).takeIf { !it.isNaN() }
    fun setLoopback(r: AudioRoute, ms: Float) = prefs.edit().putFloat("${r.name}_loopback", ms).apply()
    fun setTap(r: AudioRoute, ms: Float) = prefs.edit().putFloat("${r.name}_tap", ms).apply()
    fun clear(r: AudioRoute) = prefs.edit().remove("${r.name}_loopback").remove("${r.name}_tap").apply()
    fun effective(r: AudioRoute): Float = tap(r) ?: loopback(r) ?: 0f
}
