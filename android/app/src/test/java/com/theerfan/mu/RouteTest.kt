package com.theerfan.mu

import com.theerfan.mu.audio.*
import com.theerfan.mu.play.Notes
import com.theerfan.mu.ui.TunerMath
import org.junit.Assert.*
import org.junit.Test

class RouteTest {
    private val ampIn = Port(78, "usb/input", "Amp", PortKind.USB, 2)
    private val ampOut = Port(77, "usb/output", "Amp", PortKind.USB)
    private val mic = Port(6, "mic", "Mic", PortKind.BUILTIN)
    private val speaker = Port(4, "speaker", "Speaker", PortKind.BUILTIN)
    private val phone = Ports(listOf(mic), listOf(speaker))
    private val attached = Ports(listOf(mic, ampIn), listOf(speaker, ampOut, Port(88, "bt", "BT", PortKind.BLUETOOTH)))

    @Test fun autoUsesBothAmpPortsAndVerifiesThemIndependently() {
        val pair = attached.plan(Ports.AUTO, Ports.AUTO).route!!
        assertEquals(AudioRoute(ampIn, ampOut), pair)
        assertNull(pair.verify(78, 77))
        assertNotNull(pair.verify(6, 77))
        assertNotNull(pair.verify(78, 4))
        assertNotNull(pair.verify(0, 0))
        assertFalse(pair.loopback)
    }
    @Test fun liveGuitarRequiresExternalInputAndWiredOrUsbOutput() {
        val wired = Port(9, "wire", "Headphones", PortKind.WIRED)
        val direct = AudioRoute(SparkGo.port, SparkGo.port)
        assertTrue(direct.canMonitor && direct.sparkDirect)
        assertTrue(AudioRoute(ampIn, wired).canMonitor)
        assertTrue(AudioRoute(ampIn, ampOut).canMonitor)
        assertFalse(AudioRoute(mic, ampOut).canMonitor)
        assertFalse(AudioRoute(ampIn, speaker).canMonitor)
        assertFalse(AudioRoute(ampIn, attached.outputs.last()).canMonitor)
        assertFalse(AudioRoute(ampIn, null).canMonitor)
        assertFalse(AudioRoute(null, wired).canMonitor)
    }
    @Test fun noImplicitSpeakerFallback() {
        assertNull(phone.plan(ampIn.key, ampOut.key).route)
        assertNull(phone.plan(Ports.USB, Ports.USB).route)
        assertEquals(AudioRoute(ampIn, ampOut), attached.plan(Ports.USB, Ports.USB).route)
        assertNull(phone.plan(Ports.AUTO, Ports.AUTO, expectUsb = true).route)
        assertNull(Ports(attached.inputs, phone.outputs).plan(Ports.AUTO, Ports.AUTO).route)
        assertNull(Ports(phone.inputs, attached.outputs).plan(Ports.AUTO, Ports.AUTO).route)
        assertEquals(AudioRoute(null, null), phone.plan(Ports.AUTO, Ports.AUTO).route)
        assertEquals(AudioRoute(ampIn, speaker), attached.plan(ampIn.key, speaker.key).route)
    }
    @Test fun ambiguousInterfacesRequireAChoice() {
        val other = Port(99, "other", "Second USB input", PortKind.USB)
        val devices = Ports(attached.inputs + other, attached.outputs)
        assertNull(devices.plan(Ports.AUTO, Ports.AUTO).route)
        assertEquals(other, devices.plan("other", Ports.AUTO).route!!.input)
    }
    @Test fun calibrationUsesBoundEndpointsAndSurvivesPortRenumbering() {
        val pair = attached.actual(78, 77)
        assertEquals(pair.name, AudioRoute(ampIn.copy(id = 9), ampOut.copy(id = 10)).name)
        assertNotEquals(pair.name, AudioRoute(mic, ampOut).name)
        assertEquals("SPEAKER", attached.actual(6, 4).name)
        assertTrue(attached.actual(6, 4).loopback)
        assertFalse(attached.actual(78, 4).loopback)
    }
    @Test fun stringLockDoesNotFollowNearestNoteOrOctave() {
        for (target in listOf(40, 45, 50, 55, 59, 64)) {
            for (delta in listOf(-12.0, -1.2, 0.0, 0.8, 12.0))
                assertEquals(delta * 100, TunerMath.centsFrom(Notes.midiToHz(target + delta), target), 0.001)
        }
        assertEquals(2400.0, TunerMath.centsFrom(Notes.midiToHz(64.0), 40), 0.001)
    }

    @Test fun sparkLayoutAndAlternateSettings() {
        // Configuration descriptor read from Spark GO USB 10d6:0211. No device strings.
        val raw = """
            09 02 e4 00 04 01 00 80 32 09 04 00 00 01 03 00 00 00 09 21 10 01 00 01
            22 72 00 07 05 82 03 40 00 09 09 04 01 00 00 01 01 00 00 0a 24 01 00 01
            4e 00 02 02 03 0c 24 02 01 01 01 00 02 03 00 00 00 09 24 03 03 01 03 00
            09 00 0c 24 02 02 01 02 00 01 01 00 00 00 09 24 03 04 01 01 00 0b 00 0a
            24 06 09 01 01 03 02 02 00 07 24 05 0b 01 0a 00 09 24 06 0a 02 01 03 00
            00 09 04 02 00 00 01 02 00 00 09 04 02 01 01 01 02 00 00 07 24 01 01 01
            01 00 0e 24 02 01 02 02 10 01 44 ac 00 00 00 00 09 05 02 09 c0 00 01 00
            00 07 25 01 01 01 01 00 09 04 03 00 00 01 02 00 00 09 04 03 01 01 01 02
            00 00 07 24 01 04 01 01 00 0b 24 02 01 01 02 10 01 44 ac 00 09 05 81 05
            58 00 01 00 00 07 25 01 00 00 00 00
        """.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()
        assertTrue(SparkFormat.matches(0x10d6, 0x0211))
        assertFalse(SparkFormat.matches(0x295d, 0x0212)) // MIDI only
        assertEquals(88, SparkFormat.inputStride(raw))
        assertNull(SparkFormat.inputStride(raw.copyOf(190)))
        val other = raw.clone()
        other[other.lastIndexOf(0x44.toByte())] = 0x80.toByte()
        assertNull(SparkFormat.inputStride(other))
        raw[0] = 0
        assertNull(SparkFormat.inputStride(raw))
    }
}
