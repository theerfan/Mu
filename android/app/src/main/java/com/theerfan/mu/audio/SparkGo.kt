package com.theerfan.mu.audio

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.Closeable

/** UAC1 layout observed on Spark GO USB. The separate 295d:0212 device is MIDI. */
internal object SparkFormat {
    fun matches(vendor: Int, product: Int) = vendor == 0x10d6 && product == 0x0211

    // Validate both streaming interfaces before claiming anything. Other devices or
    // firmware versions may reuse this USB ID with a different sample format.
    fun inputStride(raw: ByteArray): Int? {
        var p = 0
        var port = 0
        var pcm = false
        var format = false
        var output = false
        var input: Int? = null
        while (p < raw.size) {
            fun u(i: Int) = raw[p + i].toInt() and 255
            val n = u(0)
            if (n < 2 || n > raw.size - p) return null
            when (u(1)) {
                4 -> {
                    if (n < 9) return null
                    port = if (u(3) == 1 && u(5) == 1 && u(6) == 2 && u(7) == 0) u(2) else 0
                    format = false
                    pcm = false
                }
                0x24 -> if (port in 2..3 && n >= 3) {
                    if (u(2) == 1) pcm = n >= 7 && u(5) == 1 && u(6) == 0
                    if (u(2) == 2) format = n >= 11 && u(3) == 1 && u(4) == (if (port == 2) 2 else 1) &&
                        u(5) == 2 && u(6) == 16 && u(7) == 1 && u(8) == 0x44 && u(9) == 0xac && u(10) == 0
                }
                5 -> if (pcm && format && n >= 7 && (u(3) and 3) == 1 && u(6) == 1) {
                    val maxPacket = u(4) + (u(5) shl 8)
                    if (port == 2 && u(2) == 0x02 && maxPacket >= 180) output = true
                    if (port == 3 && u(2) == 0x81 && maxPacket in 88..192) input = maxPacket
                }
            }
            p += n
        }
        return input.takeIf { output }
    }
}

/** Android owns the USB permission. Mu temporarily claims only the audio interfaces.
 * NativeAudio.close() must join the transfer thread before releasing this handle. */
internal class SparkGo private constructor(private val connection: UsbDeviceConnection) : Closeable {
    private val claimed = mutableListOf<UsbInterface>()
    private val idle = mutableListOf<UsbInterface>()
    private var stride = 0

    private fun configure(device: UsbDevice) {
        stride = SparkFormat.inputStride(connection.rawDescriptors)
            ?: error("This Spark USB format is unsupported. Choose Android audio.")
        val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
        fun port(id: Int, alt: Int) = interfaces.singleOrNull { it.id == id && it.alternateSetting == alt }
            ?: error("Android didn't expose Spark GO interface $id (setting $alt). Reconnect the amp.")
        for (id in 1..3) {
            val iface = port(id, 0)
            check(iface.interfaceClass == 1 && connection.claimInterface(iface, true)) {
                "Android could not release Spark audio interface $id. Close other audio apps and retry."
            }
            claimed.add(iface)
        }
        for (id in 2..3) {
            check(connection.setInterface(port(id, 1))) { "Spark GO refused audio stream $id. Reconnect the amp." }
            idle.add(port(id, 0))
        }
        // This layout has a single fixed 44.1 kHz rate. The output endpoint also
        // advertises UAC1 sampling frequency control. A stall leaves the fixed rate.
        connection.controlTransfer(0x22, 1, 0x0100, 0x02, byteArrayOf(0x44, 0xac.toByte(), 0), 3, 150)
    }

    fun openEngine() = NativeAudio.openSpark(connection.fileDescriptor, stride)

    override fun close() {
        for (iface in idle.asReversed()) runCatching { connection.setInterface(iface) }
        for (iface in claimed.asReversed()) runCatching { connection.releaseInterface(iface) }
        connection.close()
    }

    companion object {
        val port = Port(-1, "spark-go-usb-direct", "Spark GO USB · direct", PortKind.USB)
        // Some Android builds mask or rewrite product strings. Check the device IDs
        // here and validate the complete audio layout before claiming interfaces.
        fun find(devices: Collection<UsbDevice>) = devices.singleOrNull {
            SparkFormat.matches(it.vendorId, it.productId)
        }
        fun connect(manager: UsbManager): SparkGo {
            val device = find(manager.deviceList.values) ?: error("Spark GO USB unavailable. Check power and the data cable. Disconnect Bluetooth audio.")
            check(manager.hasPermission(device)) { "Allow USB access in Audio to use Spark GO directly." }
            val connection = manager.openDevice(device) ?: error("Android could not open the Spark GO USB connection.")
            val amp = SparkGo(connection)
            try {
                amp.configure(device)
                return amp
            } catch (e: Exception) {
                amp.close()
                throw e
            }
        }
    }
}
