package com.theerfan.mu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.AudioSession
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.play.Notes
import com.theerfan.mu.sing.VocalFrame
import com.theerfan.mu.sing.VocalPrefs
import com.theerfan.mu.sing.VocalRange
import com.theerfan.mu.sing.VoicePreset
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class RangeStep { IDLE, LOW, HIGH }

/**
 * Interactive Vocal Range Finder: detects your comfortable lowest and highest sustained notes via VocalTracker,
 * or lets you pick a voice-type preset / fine-tune manually. All singing lessons auto-transpose to fit.
 */
@Composable
fun VocalRangeScreen(hasMic: Boolean, requestMic: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { VocalPrefs(context) }
    MuScreen {
        MuTopBar("Vocal range", onBack)
        if (!hasMic) { MicNeeded(requestMic); return@MuScreen }
        KeepScreenOn()
        val (ready, error) = rememberAudio(true)

        var lowMidi by remember { mutableIntStateOf(prefs.range().lowMidi) }
        var highMidi by remember { mutableIntStateOf(prefs.range().highMidi) }
        var step by remember { mutableStateOf(RangeStep.IDLE) }
        var liveMidi by remember { mutableFloatStateOf(-1f) }
        var liveVoiced by remember { mutableStateOf(false) }
        var candidateLow by remember { mutableIntStateOf(999) }
        var candidateHigh by remember { mutableIntStateOf(-1) }

        LaunchedEffect(ready, step) {
            if (!ready) return@LaunchedEffect
            NativeAudio.startVocal(DoubleArray(0), BooleanArray(0), 0.0, 0f, 0.0, withBacking = false)
            val buf = FloatArray(32 * VocalFrame.FLOATS)
            var stableMidi = -1
            var stableCount = 0
            var tick = 0
            while (true) {
                if (++tick % 25 == 0 && AudioSession.reconnectIfNeeded(context)) {
                    NativeAudio.startVocal(DoubleArray(0), BooleanArray(0), 0.0, 0f, 0.0, withBacking = false)
                }
                val n = NativeAudio.pollVocal(buf)
                if (n > 0) {
                    val frames = VocalFrame.unpack(buf, n)
                    for (f in frames) {
                        liveVoiced = f.voiced
                        liveMidi = if (f.voiced) f.midi else -1f
                        if (f.voiced && f.midi in 36f..88f) {
                            val r = f.midi.roundToInt()
                            if (abs(r - stableMidi) <= 1) stableCount++ else { stableMidi = r; stableCount = 1 }
                            // Require ~0.35s (~20 frames) of steady singing so coughs/glitches don't skew range
                            if (stableCount >= 18) {
                                if (step == RangeStep.LOW && r < candidateLow) candidateLow = r
                                if (step == RangeStep.HIGH && r > candidateHigh) candidateHigh = r
                            }
                        } else {
                            stableCount = 0
                        }
                    }
                }
                delay(20)
            }
        }

        val currentRange = VocalRange(lowMidi, highMidi)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (error != null) Banner(error, MuColors.wrong)

            // Current Range Summary
            MuCard(Modifier.fillMaxWidth()) {
                Text("YOUR COMFORTABLE RANGE", style = OverlineStyle.copy(color = MuColors.pink))
                Spacer(Modifier.height(4.dp))
                Text("${currentRange.voiceTypeLabel} · ${currentRange.label}", style = MaterialTheme.typography.headlineSmall, color = MuColors.text)
                Text("${currentRange.spanSemitones} semitones · lessons automatically transpose to fit this range.", color = MuColors.textDim, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RangeAdjuster("LOWEST", lowMidi, onHear = { NativeAudio.playTone(Notes.midiToHz(lowMidi.toDouble()).toFloat(), 0.9f, 0.4f) },
                        onChange = { lowMidi = it.coerceIn(36, highMidi - 6); prefs.setRange(VocalRange(lowMidi, highMidi)) }, Modifier.weight(1f))
                    RangeAdjuster("HIGHEST", highMidi, onHear = { NativeAudio.playTone(Notes.midiToHz(highMidi.toDouble()).toFloat(), 0.9f, 0.4f) },
                        onChange = { highMidi = it.coerceIn(lowMidi + 6, 88); prefs.setRange(VocalRange(lowMidi, highMidi)) }, Modifier.weight(1f))
                }
            }

            // Guided 2-step mic range finder
            MuCard(Modifier.fillMaxWidth()) {
                Text("GUIDED MIC CHECK", style = OverlineStyle.copy(color = MuColors.cyan))
                Spacer(Modifier.height(6.dp))
                val heard = if (liveVoiced && liveMidi > 0f) Notes.midiName(liveMidi.roundToInt()) else "–"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when (step) {
                                RangeStep.IDLE -> "Sing your lowest and highest comfortable notes"
                                RangeStep.LOW -> "Sing comfortably DOWN on 'Ahhh' and hold your lowest note…"
                                RangeStep.HIGH -> "Now sing comfortably UP on 'Ahhh' and hold your highest note…"
                            },
                            color = MuColors.text, style = MaterialTheme.typography.titleMedium,
                        )
                        if (step == RangeStep.LOW && candidateLow < 999) {
                            Text("Lowest steady note heard: ${Notes.midiName(candidateLow)}", color = MuColors.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        } else if (step == RangeStep.HIGH && candidateHigh > 0) {
                            Text("Highest steady note heard: ${Notes.midiName(candidateHigh)}", color = MuColors.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                    Box(Modifier.size(64.dp).clip(CircleShape).background(if (liveVoiced) MuColors.pink.copy(alpha = 0.22f) else MuColors.surfaceHi)
                        .border(2.dp, if (liveVoiced) MuColors.pink else MuColors.stroke, CircleShape), contentAlignment = Alignment.Center) {
                        Text(heard, color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                when (step) {
                    RangeStep.IDLE -> ChunkyButton("Start 2-step check", {
                        candidateLow = 999; candidateHigh = -1; step = RangeStep.LOW
                        NativeAudio.playTone(Notes.midiToHz(52.0).toFloat(), 0.7f, 0.3f)
                    }, Modifier.fillMaxWidth(), color = MuColors.pink, lip = Color(0xFFB3326A), textColor = Color.White, enabled = ready, height = 54.dp)
                    RangeStep.LOW -> ChunkyButton(
                        if (candidateLow < 999) "Use ${Notes.midiName(candidateLow)} → Next (High note)" else "Skip to High note",
                        {
                            if (candidateLow < 999) { lowMidi = candidateLow.coerceIn(36, 72); if (highMidi < lowMidi + 8) highMidi = (lowMidi + 14).coerceAtMost(88) }
                            step = RangeStep.HIGH
                            NativeAudio.playTone(Notes.midiToHz((lowMidi + 12).toDouble()).toFloat(), 0.7f, 0.3f)
                        },
                        Modifier.fillMaxWidth(), color = MuColors.accent, lip = MuColors.accentLip, textColor = Color.White, height = 54.dp,
                    )
                    RangeStep.HIGH -> ChunkyButton(
                        if (candidateHigh > 0) "Save ${Notes.midiName(lowMidi)} – ${Notes.midiName(candidateHigh.coerceAtLeast(lowMidi + 6))}" else "Finish",
                        {
                            if (candidateHigh > 0) highMidi = candidateHigh.coerceIn(lowMidi + 6, 88)
                            prefs.setRange(VocalRange(lowMidi, highMidi))
                            step = RangeStep.IDLE
                        },
                        Modifier.fillMaxWidth(), height = 54.dp,
                    )
                }
            }

            // Quick voice-type presets
            SectionHeader("Or pick a voice preset")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in VoicePreset.entries.chunked(2)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (p in row) {
                            val sel = lowMidi == p.range.lowMidi && highMidi == p.range.highMidi
                            MuCard(
                                Modifier.weight(1f),
                                onClick = {
                                    lowMidi = p.range.lowMidi; highMidi = p.range.highMidi
                                    prefs.setRange(p.range)
                                    NativeAudio.playTone(Notes.midiToHz(p.range.midMidi.toDouble()).toFloat(), 0.7f, 0.35f)
                                },
                                padding = 14.dp,
                            ) {
                                Text(p.title, color = if (sel) MuColors.pink else MuColors.text, fontWeight = FontWeight.Black, fontSize = 15.sp)
                                Text(p.range.label, color = MuColors.textMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RangeAdjuster(label: String, midi: Int, onHear: () -> Unit, onChange: (Int) -> Unit, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x14FFFFFF)).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = OverlineStyle)
        Spacer(Modifier.height(4.dp))
        Text(Notes.midiName(midi), color = Color.White, fontWeight = FontWeight.Black, fontSize = 24.sp, modifier = Modifier.clickable(onClick = onHear))
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable { onChange(midi - 1) }, contentAlignment = Alignment.Center) {
                Text("−", color = Color.White, fontWeight = FontWeight.Black)
            }
            Box(Modifier.size(32.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable { onChange(midi + 1) }, contentAlignment = Alignment.Center) {
                Text("+", color = Color.White, fontWeight = FontWeight.Black)
            }
        }
    }
}
