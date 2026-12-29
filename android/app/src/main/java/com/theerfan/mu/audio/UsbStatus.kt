package com.theerfan.mu.audio

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager

/** Android's media ports and USB host inventory can appear independently and in either order. */
internal data class UsbEntry(
    val deviceId: Int, val vendor: Int, val product: Int, val capture: Boolean, val playback: Boolean,
) {
    val spark get() = SparkFormat.matches(vendor, product)
    val midi get() = vendor == 0x295d && product == 0x0212
    val description get() = buildString {
        if (spark) append("Spark GO USB · ")
        if (midi) append("Spark GO MIDI · ")
        append("%04x:%04x".format(vendor, product))
        if (capture) append(" · capture")
        if (playback) append(" · playback")
    }

    companion object {
        fun read(device: UsbDevice): UsbEntry {
            var capture = false
            var playback = false
            for (i in 0 until device.interfaceCount) {
                val port = device.getInterface(i)
                if (port.interfaceClass != UsbConstants.USB_CLASS_AUDIO || port.interfaceSubclass != 2) continue
                for (j in 0 until port.endpointCount) {
                    val ep = port.getEndpoint(j)
                    if (ep.type != UsbConstants.USB_ENDPOINT_XFER_ISOC || ep.attributes and 0x30 == 0x10) continue
                    if (ep.direction == UsbConstants.USB_DIR_IN) capture = true else playback = true
                }
            }
            return UsbEntry(device.deviceId, device.vendorId, device.productId, capture, playback)
        }
    }
}

internal data class UsbStatus(
    val host: Boolean, val devices: List<UsbEntry> = emptyList(),
    val allowed: Boolean = false, val scanFailed: Boolean = false,
) {
    val spark = devices.singleOrNull { it.spark }
    val hasGo = devices.any { it.spark || it.midi }
    val summary get() = devices.joinToString("\n") { it.description }
    val waitingForCable get() = host && !scanFailed && devices.isEmpty()
    val missing get() = when {
        scanFailed -> "Android couldn't list USB devices. Reconnect and tap Retry."
        devices.count { it.spark } > 1 -> "Multiple Spark GO audio devices found. Connect just one."
        devices.any { it.midi } -> "Only Spark GO MIDI is visible. Disconnect Bluetooth audio and reconnect the powered amp by USB."
        !host && devices.isEmpty() -> "This phone doesn't report USB host support. Direct USB needs a USB host."
        devices.isEmpty() -> "Android sees no USB devices. Unlock the phone, power on the GO and reconnect the USB data cable."
        else -> "Spark GO audio hasn't appeared. Disconnect Bluetooth audio and reconnect the powered amp by USB."
    }

    // Allow a short settling period if Android lists the amp before streaming
    // is possible. Missing hardware or permission must wait for a real change.
    fun retryDelayMs(direct: Boolean, attempt: Int): Long? = when {
        !direct || scanFailed || spark == null || !allowed -> null
        attempt == 0 -> 750L
        attempt == 1 -> 1800L
        else -> null
    }

    fun plan(ports: Ports, input: String, output: String, expectUsb: Boolean, mode: UsbMode): RoutePlan {
        fun prefersUsb(key: String) = key == Ports.AUTO || key == Ports.USB
        val missingInput = ports.inputs.none { it.usb }
        val missingOutput = ports.outputs.none { it.usb }
        // Never replace a specific selection or resolve ambiguity by taking another interface.
        val fallback = mode == UsbMode.AUTO && prefersUsb(input) && prefersUsb(output) &&
            (missingInput || missingOutput) && ports.inputs.count { it.usb } <= 1 &&
            ports.outputs.count { it.usb } <= 1 && devices.none { !it.spark && (it.capture || it.playback) }
        if (mode == UsbMode.SPARK || (fallback && spark != null)) {
            if (spark == null) return RoutePlan(null, missing)
            if (!allowed) return RoutePlan(null, if (mode == UsbMode.SPARK)
                "Spark GO needs USB access. Tap Allow USB access in Audio."
                else "Spark GO detected. Tap Connect Spark GO in Audio and allow USB access.")
            return RoutePlan(AudioRoute(SparkGo.port, SparkGo.port), null)
        }
        val android = ports.plan(input, output, expectUsb || hasGo)
        if (android.route != null) return android
        fun needsUsb(key: String) = key == Ports.USB || (key == Ports.AUTO && (expectUsb || hasGo))
        if ((missingInput && needsUsb(input)) || (missingOutput && needsUsb(output))) {
            val reason = when {
                spark != null -> "Android lacks a USB audio port. Choose Connect Spark GO in Audio for direct USB."
                hasGo || (!ports.hasUsb && devices.none { it.capture || it.playback }) -> missing
                missingInput && missingOutput -> "Android exposes no USB audio ports. Check USB audio routing and tap Retry."
                missingInput -> "Android only offers USB playback. Choose a recording input in Audio."
                else -> "Android only offers USB recording. Choose an output in Audio."
            }
            return RoutePlan(null, reason)
        }
        return android
    }

    companion object {
        fun read(manager: UsbManager?, host: Boolean): UsbStatus {
            if (manager == null) return UsbStatus(host, scanFailed = host)
            return runCatching {
                val list = manager.deviceList.values
                val amp = SparkGo.find(list)
                val allowed = amp != null && runCatching { manager.hasPermission(amp) }.getOrDefault(false)
                UsbStatus(host, list.map(UsbEntry::read).sortedBy { it.deviceId }, allowed)
            }.getOrElse { UsbStatus(host, scanFailed = true) }
        }
    }
}

internal enum class UsbMode { AUTO, SPARK, ANDROID }
