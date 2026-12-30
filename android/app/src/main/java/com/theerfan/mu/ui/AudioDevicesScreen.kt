package com.theerfan.mu.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.theerfan.mu.audio.AudioSession
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.audio.Port
import com.theerfan.mu.audio.Ports
import kotlinx.coroutines.delay
import kotlin.math.log10
import kotlin.math.roundToInt

@Composable
fun AudioDevicesScreen(hasMic: Boolean, requestMic: () -> Unit, onBack: () -> Unit,
                       landscape: Boolean, onLandscape: (Boolean) -> Unit) {
    val devices = LocalAudioDevices.current
    val ports = devices.ports
    val (ready, error) = rememberAudio(hasMic)
    var locked by remember { mutableStateOf(landscape) }
    val context = LocalContext.current
    val usb = devices.status
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Only prompt following a tap. The audio function can arrive well after MIDI.
    var connectPending by remember { mutableStateOf(false) }
    fun connect() {
        devices.useDirect(true)
        connectPending = !devices.status.allowed
    }
    LaunchedEffect(connectPending, usb.spark, hasMic) {
        if (hasMic && connectPending && usb.spark != null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                connectPending = false
                devices.requestSparkPermission()
            }
        }
    }
    var check by remember(ready, AudioSession.generation) { mutableStateOf(false) }
    if (check && ready) {
        SoundCheckScreen { check = false }
        return
    }
    MuScreen {
        CompositionLocalProvider(LocalOpenAudio provides null) {
            MuTopBar("Audio & display", onBack) {
                TextButton(onClick = {
                    if (devices.direct && !usb.allowed && hasMic) connect() else devices.retry()
                }) { Text("Retry", color = MuColors.cyan) }
            }
        }
        val display = @Composable {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Keep landscape", color = MuColors.text, fontWeight = FontWeight.Bold)
                    Text(if (locked) "Either side up" else "All screens follow rotation", color = MuColors.textDim, fontSize = 13.sp)
                }
                Switch(checked = locked, onCheckedChange = { locked = it; onLandscape(it) })
            }
        }
        if (!hasMic) { display(); MicNeeded(requestMic); return@MuScreen }
        KeepScreenOn()
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            val wide = maxWidth >= 600.dp
            val selection = @Composable {
                MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (devices.direct) {
                        Text("SPARK GO · DIRECT USB", style = OverlineStyle.copy(color = MuColors.cyan))
                        when {
                            usb.waitingForCable && ports.hasUsb ->
                                Text("Android has USB audio ports, but the GO isn’t visible for direct access.", color = MuColors.text)
                            usb.waitingForCable -> {
                                Text("No USB devices visible", color = MuColors.text, fontWeight = FontWeight.Bold)
                                Text("Unlock your phone, turn on the GO and reconnect the USB data cable. Keep this screen open.",
                                    color = MuColors.textDim)
                            }
                            usb.spark == null -> Text(usb.missing, color = MuColors.text)
                            !usb.allowed -> Text("Spark GO found · USB access needed", color = MuColors.text)
                            ready -> Text("Guitar in · headphones out", color = MuColors.primary)
                        }
                        if (!ready && (usb.host || usb.spark != null)) {
                            if (connectPending && usb.spark == null && !usb.scanFailed) {
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = MuColors.cyan)
                                Text("Checking for Spark GO audio…", color = MuColors.cyan)
                            } else {
                                ChunkyButton(if (usb.spark != null && !usb.allowed) "Allow USB access" else "Reconnect Spark GO",
                                    ::connect, Modifier.fillMaxWidth(), height = 48.dp)
                            }
                        }
                    } else {
                        PortPicker("INPUT", ports.inputs, devices.input, if (ready) AudioSession.route.input else null) {
                            devices.select(it, devices.output)
                        }
                        PortPicker("OUTPUT", ports.outputs, devices.output, if (ready) AudioSession.route.output else null) {
                            devices.select(devices.input, it)
                        }
                    }
                    val issue = devices.permissionError ?: error?.takeUnless {
                        devices.direct && (usb.spark == null || !usb.allowed)
                    }
                    issue?.let { Banner(it, MuColors.wrong) }
                    if (ready) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ChunkyButton("Sound check", { check = true }, Modifier.weight(1f), height = 48.dp)
                            TextButton(onClick = { NativeAudio.playTone(440f, 0.65f, 0.10f) }) {
                                Text("Test output", color = MuColors.cyan)
                            }
                        }
                    }
                    if (devices.direct) TextButton(onClick = { connectPending = false; devices.useDirect(false) }) {
                        Text("Use Android audio", color = MuColors.textDim)
                    }
                }
            }
            val diagnostics = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (ready) SignalPanel()
                    MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!devices.direct) {
                            ChunkyButton("Connect Spark GO", ::connect, Modifier.fillMaxWidth(), height = 48.dp)
                        }
                        Text("USB AUDIO", style = OverlineStyle.copy(color = MuColors.cyan))
                        val inputs = ports.inputs.count { it.usb }
                        val outputs = ports.outputs.count { it.usb }
                        Text("USB devices · ${if (usb.scanFailed) "scan failed" else usb.devices.size.toString()}",
                            color = MuColors.text, fontWeight = FontWeight.Bold)
                        Text("Android audio · $inputs USB in · $outputs USB out", color = MuColors.textDim, fontSize = 14.sp)
                        if (usb.devices.isNotEmpty()) Text(usb.summary, color = MuColors.cyan, fontSize = 13.sp)
                        val hint = when {
                            devices.direct && !ready && inputs == 1 && outputs == 1 ->
                                "If both ports belong to the GO, try Android’s USB audio path below."
                            devices.direct && usb.waitingForCable && !ports.hasUsb ->
                                "Still empty? Disconnect Bluetooth audio and restart the GO. Try the same cable with a computer to check the USB connection."
                            devices.direct && usb.spark == null -> null
                            devices.direct && ready -> "Plug headphones into the GO. Pick one string and watch the meter."
                            devices.direct && usb.allowed -> "USB access granted. If audio won’t start, close other audio apps and tap Reconnect Spark GO."
                            usb.spark != null && usb.allowed -> "Mu has USB access. Connect Spark GO to use it for guitar and headphones."
                            usb.spark != null -> "Direct USB uses the GO for both guitar and headphones. Allow access when Android asks."
                            usb.hasGo || devices.direct || !ports.hasUsb -> usb.missing
                            inputs == 0 -> "Android sees playback only. Recording needs a separate input."
                            outputs == 0 -> "Android sees recording only. Select an output to hear Mu."
                            else -> "Select both amp ports. Test output with headphones and pick one string."
                        }
                        if (hint != null && hint != error) Text(hint, color = MuColors.textDim, fontSize = 14.sp)
                        if ((!devices.direct || !ready) && inputs == 1 && outputs == 1) {
                            TextButton(onClick = {
                                connectPending = false
                                devices.select(Ports.USB, Ports.USB)
                            }) {
                                Text(if (devices.direct) "Use Android USB only" else "Use USB only", color = MuColors.primary)
                            }
                        }
                        TextButton(onClick = {
                            val report = devices.usbDetails(ready, error)
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("Mu USB diagnostics", report))
                            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "USB details copied", Toast.LENGTH_SHORT).show()
                        }) { Text("Copy USB details", color = MuColors.cyan) }
                    }
                }
            }
            val scroll = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 18.dp)
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).then(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) { selection(); display() }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 18.dp)) { diagnostics() }
            } else Column(scroll, verticalArrangement = Arrangement.spacedBy(12.dp)) { selection(); diagnostics(); display() }
        }
    }
}

@Composable
private fun PortPicker(title: String, ports: List<Port>, key: String, active: Port?, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(Ports.AUTO to "Auto · prefer USB", Ports.USB to "USB only", Ports.SYSTEM to "Android default") +
        ports.sortedByDescending { it.usb }.map { it.key to it.label }
    Column {
        Text(title, style = OverlineStyle)
        Box {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MuColors.surfaceHi)
                .clickable { expanded = true }.padding(horizontal = 12.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(options.find { it.first == key }?.second ?: "Disconnected", color = MuColors.text, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Text("▾", color = MuColors.cyan)
            }
            DropdownMenu(expanded, { expanded = false }) {
                options.forEach { (value, label) ->
                    DropdownMenuItem(text = { Text(if (value == key) "✓  $label" else label) },
                        onClick = { expanded = false; onSelect(value) })
                }
            }
        }
        if (active != null) Text("Active · ${active.label}", color = MuColors.primary, fontSize = 13.sp)
    }
}

@Composable
private fun SignalPanel() {
    val context = LocalContext.current
    var channel by remember { mutableIntStateOf(AudioSession.channel) }
    var gain by remember { mutableIntStateOf(AudioSession.gainDb) }
    var info by remember { mutableStateOf(FloatArray(14)) }
    LaunchedEffect(Unit) {
        while (true) {
            info = FloatArray(14).also { NativeAudio.captureInfo(it) }
            delay(65)
        }
    }
    val peak = info[4]
    fun db(value: Float) = 20f * log10(value.coerceAtLeast(.00001f))
    MuCard(Modifier.fillMaxWidth(), padding = 12.dp, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("INPUT LEVEL", style = OverlineStyle)
        LevelMeter(db(peak))
        val hint = when {
            peak >= .99f -> "Clipping · lower the gain or amp level"
            peak < .0001f -> "No signal · play a string and check the input"
            peak < .01f -> "Quiet · try more input gain"
            else -> "Signal on channel ${info[3].toInt()}"
        }
        Text(hint, color = if (peak >= .99f) MuColors.wrong else MuColors.textDim, fontSize = 13.sp)
        if (AudioSession.channels > 1) {
            Text("Use the channel that moves when you play.", color = MuColors.textDim, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (ch in 0..AudioSession.channels) {
                    val label = if (ch == 0) "Auto" else "Ch $ch"
                    FilterChip(selected = channel == ch, onClick = {
                        channel = ch
                        AudioSession.setCapture(context, ch, gain)
                    }, label = { Text(if (ch == 0) label else "$label · ${db(info[5 + ch]).roundToInt()} dB") })
                }
            }
        }
        Text("Detection gain   +$gain dB", color = MuColors.text, fontWeight = FontWeight.Bold)
        StudioSlider(gain.toFloat(), {
            gain = it.roundToInt()
            AudioSession.setCapture(context, channel, gain)
        }, "Detection gain", Modifier.fillMaxWidth(), range = 0f..30f, steps = 29)
        Text("Adjusts detection only. Monitor through the amp.", color = MuColors.textMuted, fontSize = 13.sp, lineHeight = 16.sp)
    }
}
