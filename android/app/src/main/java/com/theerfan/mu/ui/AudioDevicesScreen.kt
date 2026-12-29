package com.theerfan.mu.ui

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
    LaunchedEffect(devices, ready) {
        while (!ready) { devices.inspectUsb(); delay(1500) }
    }
    MuScreen {
        CompositionLocalProvider(LocalOpenAudio provides null) {
            MuTopBar("Audio & display", onBack) {
                TextButton(onClick = devices::retry) { Text("Retry", color = MuColors.cyan) }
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
                    if (devices.sparkPresent || devices.direct) {
                        Text("SPARK GO · EXPERIMENTAL", style = OverlineStyle.copy(color = MuColors.cyan))
                        if (devices.direct && ready) Text("Spark GO USB · direct in and out", color = MuColors.primary)
                        if (!devices.direct || (!devices.sparkAllowed && devices.sparkPresent)) {
                            TextButton(onClick = { devices.useDirect(true) }) {
                                Text(if (devices.direct) "Allow USB access" else "Use Spark GO directly", color = MuColors.primary)
                            }
                        }
                        if (devices.direct) TextButton(onClick = { devices.useDirect(false) }) {
                            Text("Return to Android audio", color = MuColors.cyan)
                        }
                    }
                    if (!devices.direct) {
                        PortPicker("INPUT", ports.inputs, devices.input, if (ready) AudioSession.route.input else null) {
                            devices.select(it, devices.output)
                        }
                        PortPicker("OUTPUT", ports.outputs, devices.output, if (ready) AudioSession.route.output else null) {
                            devices.select(devices.input, it)
                        }
                    }
                    if (error != null) Banner(error, MuColors.wrong)
                    if (ready) {
                        ChunkyButton("Test output", {
                            NativeAudio.playTone(440f, 0.65f, 0.10f)
                        }, Modifier.fillMaxWidth(), height = 48.dp)
                    }
                }
            }
            val diagnostics = @Composable {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (ready) SignalPanel()
                    MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("USB AMP", style = OverlineStyle.copy(color = MuColors.cyan))
                        val hint = when {
                            devices.direct -> "Direct mode uses the GO for capture and playback. Plug headphones into the GO and check the input meter. Unplugging stops the session."
                            !ports.hasUsb && devices.usbSummary.isNotEmpty() -> "The amp is on the USB bus, but Android exposes no usable audio ports. Check USB audio routing and tap Retry."
                            !ports.hasUsb -> "Android reports no USB audio devices. Connect the amp with a data cable, check USB audio routing and tap Retry."
                            ports.inputs.none { it.usb } -> "Android only sees USB playback. It needs a recording input to hear the guitar over USB."
                            ports.outputs.none { it.usb } -> "Android only sees USB input. Choose a separate output to hear Mu."
                            else -> "Select the amp for both directions. Plug headphones into the amp. Test output, then play a single string."
                        }
                        Text(hint, color = MuColors.textDim, fontSize = 14.sp)
                        if (devices.usbSummary.isNotBlank()) Text(devices.usbSummary, color = MuColors.cyan, fontSize = 13.sp)
                        if (!devices.direct) Text("Choose USB only for both directions to prevent fallback to the mic or speaker.", color = MuColors.textMuted, fontSize = 13.sp)
                        if (!devices.direct) TextButton(onClick = { devices.select(Ports.USB, Ports.USB) }) {
                            Text("Use USB only", color = MuColors.primary)
                        }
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
    MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
        Slider(value = gain.toFloat(), onValueChange = {
            gain = it.roundToInt()
            AudioSession.setCapture(context, channel, gain)
        }, valueRange = 0f..30f, steps = 29)
        Text("Only affects note detection. Monitor your guitar through the amp.", color = MuColors.textMuted, fontSize = 13.sp)
    }
}
