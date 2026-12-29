package com.theerfan.mu.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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
    var sparkPresent by mutableStateOf(false); private set
    var sparkAllowed by mutableStateOf(false); private set
    private val prefs = context.getSharedPreferences("audio-devices", Context.MODE_PRIVATE)
    var direct by mutableStateOf(prefs.getBoolean("spark-direct", false)); private set
    var ports by mutableStateOf(Ports.read(manager)); private set
    var usbSummary by mutableStateOf(""); private set
    private var expectUsb by mutableStateOf(ports.hasUsb)
    var input by mutableStateOf(prefs.getString("input", null) ?: Ports.AUTO); private set
    var output by mutableStateOf(prefs.getString("output", null) ?: Ports.AUTO); private set
    var revision by mutableStateOf(0); private set
    val plan get() = ports.plan(input, output, expectUsb || sparkPresent)

    fun start() { refresh(); manager.registerAudioDeviceCallback(this, Handler(Looper.getMainLooper())) }
    fun stop() = manager.unregisterAudioDeviceCallback(this)
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()

    fun useDirect(value: Boolean) {
        direct = value
        prefs.edit().putBoolean("spark-direct", value).apply()
        retry()
        if (value && !sparkAllowed && sparkPresent) {
            val amp = runCatching { SparkGo.find(usb) }.getOrNull() ?: return
            val intent = Intent("${app.packageName}.SPARK_PERMISSION").setPackage(app.packageName)
            // Check hasPermission on resume / refresh, never trust broadcast extras.
            runCatching {
                usb.requestPermission(amp, PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE))
            }.onFailure { retry() }
        }
    }

    internal fun connectSpark() = SparkGo.connect(usb)

    // Check USB separately from Android audio ports. A GO may appear on the bus
    // even when the framework cannot create a capture or playback port.
    fun inspectUsb() {
        val amp = runCatching { SparkGo.find(usb) }.getOrNull()
        val allowed = amp != null && usb.hasPermission(amp)
        if (sparkPresent != (amp != null) || (direct && sparkAllowed != allowed)) revision++
        if (amp != null) expectUsb = true
        sparkPresent = amp != null
        sparkAllowed = allowed
        usbSummary = runCatching {
            usb?.deviceList?.values.orEmpty().mapNotNull { device ->
                val streams = (0 until device.interfaceCount).map { device.getInterface(it) }
                    .filter { it.interfaceClass == UsbConstants.USB_CLASS_AUDIO && it.interfaceSubclass == 2 }
                if (streams.isEmpty()) return@mapNotNull null
                val endpoints = streams.flatMap { port -> (0 until port.endpointCount).map { port.getEndpoint(it) } }
                    .filter { it.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && it.attributes and 0x30 != 0x10 }
                val names = listOfNotNull(
                    "capture".takeIf { endpoints.any { ep -> ep.direction == UsbConstants.USB_DIR_IN } },
                    "playback".takeIf { endpoints.any { ep -> ep.direction == UsbConstants.USB_DIR_OUT } },
                )
                val id = "%04x:%04x".format(device.vendorId, device.productId)
                "${device.productName ?: "USB audio"} ($id) · ${names.joinToString(" + ")}"
            }.joinToString("\n")
        }.getOrDefault("")
    }

    private fun refresh() {
        inspectUsb()
        val next = Ports.read(manager)
        if (next.hasUsb) expectUsb = true
        if (next != ports) { ports = next; if (!direct) revision++ }
    }
    fun select(inputKey: String, outputKey: String) {
        input = inputKey
        output = outputKey
        prefs.edit().putString("input", input).putString("output", output).apply()
        expectUsb = ports.hasUsb
        retry()
    }
    fun retry() { refresh(); revision++ }
}
