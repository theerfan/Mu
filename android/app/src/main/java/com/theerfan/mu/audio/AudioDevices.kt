package com.theerfan.mu.audio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

enum class PortKind { BUILTIN, WIRED, USB, BLUETOOTH, OTHER }

// Android port IDs are different for capture and playback and can change on every plug.
data class Port(val id: Int, val key: String, val label: String, val kind: PortKind, val channels: Int = 1) {
    val usb get() = kind == PortKind.USB
}

data class Ports(val inputs: List<Port>, val outputs: List<Port>) {
    val hasUsb get() = inputs.any { it.usb } || outputs.any { it.usb }

    fun plan(input: String, output: String, expectUsb: Boolean = hasUsb): RoutePlan {
        fun resolve(key: String, list: List<Port>, direction: String): Port? {
            if (key == SYSTEM || (key == AUTO && !expectUsb)) return null
            val matches = list.filter { if (key == AUTO || key == USB) it.usb else it.key == key }
            require(matches.isNotEmpty()) {
                val name = if (key == AUTO || key == USB) "USB" else "Selected"
                "$name $direction unavailable. Connect the device or choose another $direction in Audio."
            }
            require(matches.size == 1) { "Multiple devices match. Select a specific $direction in Audio." }
            return matches.single()
        }
        val request = runCatching { AudioRoute(resolve(input, inputs, "input"), resolve(output, outputs, "output")) }
        return RoutePlan(request.getOrNull(), request.exceptionOrNull()?.message)
    }

    fun actual(inputId: Int, outputId: Int) =
        AudioRoute(inputs.find { it.id == inputId }, outputs.find { it.id == outputId })

    companion object {
        const val AUTO = "auto"
        const val SYSTEM = "system"
        const val USB = "usb-only"

        fun read(manager: AudioManager): Ports {
            fun ports(input: Boolean): List<Port> {
                val flags = if (input) AudioManager.GET_DEVICES_INPUTS else AudioManager.GET_DEVICES_OUTPUTS
                val ports = manager.getDevices(flags).mapNotNull { info ->
                    val kind = when (info.type) {
                        AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> PortKind.USB
                        AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> PortKind.BUILTIN
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG -> PortKind.WIRED
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> PortKind.BLUETOOTH
                        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_DOCK, AudioDeviceInfo.TYPE_LINE_DIGITAL -> PortKind.OTHER
                        else -> return@mapNotNull null
                    }
                    val product = info.productName.toString().trim()
                    val label = when (kind) {
                        PortKind.BUILTIN -> if (input) "Built-in mic" else "Device speaker"
                        PortKind.USB -> "USB · $product"
                        PortKind.WIRED -> if (input) "Wired mic" else "Wired headphones"
                        PortKind.BLUETOOTH -> "Bluetooth · $product"
                        PortKind.OTHER -> product
                    }
                    val count = if (kind == PortKind.USB && input)
                        info.channelCounts.filter { it in 1..8 }.maxOrNull() ?: 2 else 1
                    // Built-in front/back microphones often share a product name.
                    val location = if (Build.VERSION.SDK_INT >= 28 && kind == PortKind.BUILTIN) info.address else ""
                    Port(info.id, "${info.type}/$product/$location", if (location.isBlank()) label else "$label · $location", kind, count)
                }
                return ports.map { p ->
                    if (ports.count { it.key == p.key } == 1) p
                    else p.copy(key = "${p.key}#${p.id}", label = "${p.label} #${p.id}")
                }.sortedBy { it.id }
            }
            return Ports(ports(true), ports(false))
        }
    }
}

data class RoutePlan(val route: AudioRoute?, val error: String?)

// One observer for the entire activity. Selections survive navigation and replugging.
// Once Auto has seen USB, keep it quiet after an unplug until the user reselects Auto.
class AudioDevices(context: Context) : AudioDeviceCallback() {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val app = context.applicationContext
    private val usb = context.getSystemService(UsbManager::class.java)
    private val host = app.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
    private val prefs = context.getSharedPreferences("audio-devices", Context.MODE_PRIVATE)
    private var mode by mutableStateOf(when {
        prefs.getBoolean("spark-direct", false) -> UsbMode.SPARK
        prefs.contains("spark-direct") -> UsbMode.ANDROID
        else -> UsbMode.AUTO
    })
    internal var status by mutableStateOf(UsbStatus.read(usb, host)); private set
    private val history = UsbHistory().apply { record(SystemClock.elapsedRealtime(), status) }
    var ports by mutableStateOf(Ports.read(manager)); private set
    private var expectUsb by mutableStateOf(ports.hasUsb || status.hasGo)
    var input by mutableStateOf(prefs.getString("input", null) ?: Ports.AUTO); private set
    var output by mutableStateOf(prefs.getString("output", null) ?: Ports.AUTO); private set
    var revision by mutableStateOf(0); private set
    val plan get() = status.plan(ports, input, output, expectUsb, mode)
    val direct get() = mode == UsbMode.SPARK || plan.route?.input == SparkGo.port
    var permissionError by mutableStateOf<String?>(null); private set
    private val permissionAction = "${app.packageName}.SPARK_PERMISSION"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Query the current connection and permission, never trust intent extras.
            inspectUsb()
            if (intent.action == permissionAction && mode == UsbMode.SPARK && status.spark != null && !status.allowed)
                permissionError = "USB access wasn't granted. Tap Allow USB access to try again."
        }
    }

    fun start() {
        ContextCompat.registerReceiver(app, receiver, IntentFilter(permissionAction).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
        manager.registerAudioDeviceCallback(this, Handler(Looper.getMainLooper()))
    }
    fun stop() {
        manager.unregisterAudioDeviceCallback(this)
        app.unregisterReceiver(receiver)
    }
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()

    fun useDirect(value: Boolean) {
        mode = if (value) UsbMode.SPARK else UsbMode.ANDROID
        prefs.edit().putBoolean("spark-direct", value).apply()
        permissionError = null
        retry()
    }

    fun requestSparkPermission() {
        permissionError = null
        if (mode != UsbMode.SPARK || status.allowed) return
        runCatching {
            val amp = SparkGo.find(usb.deviceList.values) ?: return inspectUsb()
            // The USB attach chooser may already have granted access while Mu was paused.
            if (usb.hasPermission(amp)) return inspectUsb()
            val intent = Intent(permissionAction).setPackage(app.packageName)
            usb.requestPermission(amp, PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        }.onFailure { permissionError = "Android couldn't request USB access. Reconnect the amp and try again." }
    }

    internal fun connectSpark() = SparkGo.connect(usb)

    fun inspectUsb() {
        val next = UsbStatus.read(usb, host)
        history.record(SystemClock.elapsedRealtime(), next)
        if (next == status) return
        val previous = plan
        val ampChanged = next.spark != status.spark
        if (ampChanged || next.allowed) permissionError = null
        if (next.hasGo) expectUsb = true
        status = next
        if (previous != plan || (ampChanged && direct)) revision++
    }

    // Explicit clipboard action only. Leave out serials, device paths and user-assigned names.
    fun usbDetails(ready: Boolean, error: String?) = buildString {
        fun selection(key: String) = when (key) {
            Ports.AUTO, Ports.USB, Ports.SYSTEM -> key
            else -> "specific"
        }
        @Suppress("DEPRECATION")
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
        appendLine("Mu $version · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("USB host=${status.host} scanFailed=${status.scanFailed} inputs=${ports.inputs.count { it.usb }} outputs=${ports.outputs.count { it.usb }}")
        appendLine(status.summary.ifBlank { "No USB devices listed" })
        appendLine("Android route${if (direct) " (inactive)" else ""} ${selection(input)} → ${selection(output)}")
        appendLine("GO direct=$direct permission=${status.allowed} ready=$ready")
        if (ready) appendLine("Active ${AudioSession.route.input?.kind} → ${AudioSession.route.output?.kind} at ${AudioSession.sampleRate} Hz")
        (permissionError ?: error)?.let { appendLine(it) }
        appendLine(history.report(SystemClock.elapsedRealtime()))
    }

    internal fun refresh() {
        inspectUsb()
        val next = Ports.read(manager)
        if (next.hasUsb) expectUsb = true
        if (next != ports) {
            val wasDirect = direct
            ports = next
            if (!wasDirect || !direct) revision++
        }
    }
    fun select(inputKey: String, outputKey: String) {
        input = inputKey
        output = outputKey
        mode = UsbMode.AUTO
        prefs.edit().putString("input", input).putString("output", output).remove("spark-direct").apply()
        expectUsb = ports.hasUsb || status.hasGo
        retry()
    }
    fun retry() { refresh(); revision++ }
}
