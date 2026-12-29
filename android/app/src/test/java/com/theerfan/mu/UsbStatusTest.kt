package com.theerfan.mu

import com.theerfan.mu.audio.*
import org.junit.Assert.*
import org.junit.Test

class UsbStatusTest {
    private val ampIn = Port(78, "usb/input", "Amp", PortKind.USB)
    private val ampOut = Port(77, "usb/output", "Amp", PortKind.USB)
    private val phone = Ports(listOf(Port(6, "mic", "Mic", PortKind.BUILTIN)),
        listOf(Port(4, "speaker", "Speaker", PortKind.BUILTIN)))
    private val playback = phone.copy(outputs = phone.outputs + ampOut)
    private val both = playback.copy(inputs = phone.inputs + ampIn)
    private val go = UsbEntry(42, 0x10d6, 0x0211, capture = true, playback = true)
    private val midi = UsbEntry(41, 0x295d, 0x0212, capture = false, playback = false)
    private val detected = UsbStatus(true, listOf(midi, go))
    private val allowed = detected.copy(allowed = true)
    private val direct = AudioRoute(SparkGo.port, SparkGo.port)

    private fun UsbStatus.resolve(ports: Ports, input: String = Ports.USB, output: String = Ports.USB,
                                  mode: UsbMode = UsbMode.AUTO, expect: Boolean = ports.hasUsb) =
        plan(ports, input, output, expect, mode)

    @Test fun missingAndroidPortCanUseAuthorizedGoForBothDirections() {
        for (ports in listOf(phone, playback, phone.copy(inputs = both.inputs))) {
            for (key in listOf(Ports.USB, Ports.AUTO)) {
                val blocked = detected.resolve(ports, key, key)
                assertNull(blocked.route)
                assertTrue(blocked.error!!.contains("USB access"))
                assertEquals(direct, allowed.resolve(ports, key, key).route)
            }
        }
    }

    @Test fun preferWorkingAndroidPairAndRespectExplicitChoices() {
        assertEquals(AudioRoute(ampIn, ampOut), allowed.resolve(both).route)
        assertEquals(direct, allowed.resolve(both, mode = UsbMode.SPARK).route)
        assertNull(allowed.resolve(playback, mode = UsbMode.ANDROID).route)
        assertNull(allowed.resolve(playback, output = ampOut.key).route)
        assertNull(allowed.resolve(phone, output = "speaker").route)
        assertEquals(AudioRoute(phone.inputs.single(), ampOut), allowed.resolve(playback, "mic", Ports.AUTO).route)
        assertEquals(AudioRoute(null, null), allowed.resolve(phone, Ports.SYSTEM, Ports.SYSTEM).route)
    }

    @Test fun midiDoesNotCarryAudioAndDoesNotOpenPhoneSpeaker() {
        val onlyMidi = UsbStatus(true, listOf(midi))
        for (mode in UsbMode.entries) {
            val result = onlyMidi.resolve(phone, Ports.AUTO, Ports.AUTO, mode)
            assertNull(result.route)
            assertTrue(result.error!!.contains("MIDI"))
        }
        assertNull(onlyMidi.spark)
        assertTrue(onlyMidi.summary.contains("295d:0212"))
        assertTrue(allowed.summary.contains("10d6:0211 · capture · playback"))
    }

    @Test fun disconnectedAndReattachedRequireFreshAccess() {
        val empty = UsbStatus(true)
        assertEquals(AudioRoute(null, null), empty.resolve(phone, Ports.AUTO, Ports.AUTO).route)
        assertNull(empty.resolve(phone, Ports.AUTO, Ports.AUTO, expect = true).route)
        assertNull(empty.resolve(phone, mode = UsbMode.SPARK).route)
        assertTrue(empty.resolve(phone).error!!.contains("data cable"))
        assertTrue(UsbStatus(false).resolve(phone).error!!.contains("USB host"))
        assertTrue(UsbStatus(true, scanFailed = true).resolve(phone).error!!.contains("list USB"))
        val replugged = UsbStatus(true, listOf(go.copy(deviceId = 99)))
        assertNull(replugged.resolve(phone, mode = UsbMode.SPARK).route)
        assertEquals(direct, replugged.copy(allowed = true).resolve(phone).route)
    }

    @Test fun emptySamsungScanIsDifferentFromFailedScanNoHostAndMidiOnly() {
        val empty = UsbStatus(true)
        assertTrue(empty.waitingForCable)
        assertFalse(UsbStatus(false).waitingForCable)
        assertFalse(empty.copy(scanFailed = true).waitingForCable)
        assertFalse(empty.copy(devices = listOf(midi)).waitingForCable)
        // A saved specific output cannot override Spark GO direct mode.
        for (snapshot in listOf(empty, empty.copy(devices = listOf(midi)), detected, allowed, empty)) {
            val result = snapshot.resolve(phone, Ports.USB, "speaker", mode = UsbMode.SPARK)
            assertEquals(if (snapshot.allowed) direct else null, result.route)
        }
    }

    @Test fun shortRetriesApplyOnlyToOneAuthorizedDirectAmp() {
        assertEquals(750L, allowed.retryDelayMs(true, 0))
        assertEquals(1800L, allowed.retryDelayMs(true, 1))
        assertNull(allowed.retryDelayMs(true, 2))
        assertNull(allowed.retryDelayMs(false, 0))
        assertNull(detected.retryDelayMs(true, 0))
        assertNull(UsbStatus(true).retryDelayMs(true, 0))
        assertNull(allowed.copy(devices = listOf(midi)).retryDelayMs(true, 0))
        assertNull(allowed.copy(devices = listOf(go, go.copy(deviceId = 99))).retryDelayMs(true, 0))
    }

    @Test fun diagnosticsRecordShortLivedUsbChangesWithoutSerialsOrPaths() {
        val history = UsbHistory()
        val empty = UsbStatus(true)
        val samples = listOf(empty, empty, UsbStatus(true, listOf(midi)), detected, allowed, empty)
        samples.forEachIndexed { i, status -> history.record(100L * i, status) }
        val report = history.report(600)
        assertTrue(report.contains("scans=6"))
        assertTrue(report.contains("400 ms ago · 295d:0212"))
        assertTrue(report.contains("10d6:0211 access=false"))
        assertTrue(report.contains("10d6:0211 access=true"))
        assertTrue(report.endsWith("100 ms ago · empty"))
        assertEquals(6, report.lines().size)
        repeat(20) { history.record(700L + it, if (it % 2 == 0) allowed else empty) }
        assertEquals(9, history.report(800).lines().size)
    }

    @Test fun multipleAmpsAndOtherUsbAdaptersAreNeverSilentlyClaimed() {
        val duplicate = allowed.copy(devices = listOf(go, go.copy(deviceId = 99)))
        assertNull(duplicate.resolve(playback).route)
        assertTrue(duplicate.resolve(phone, mode = UsbMode.SPARK).error!!.contains("Multiple"))
        val other = go.copy(vendor = 1, deviceId = 99)
        assertNull(allowed.copy(devices = listOf(other, go)).resolve(playback).route)
        assertNull(UsbStatus(true, listOf(other)).resolve(phone).route)
        assertTrue(UsbStatus(true).resolve(playback).error!!.contains("playback"))
    }
}
