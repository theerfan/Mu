package com.theerfan.mu.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.play.Notes
import com.theerfan.mu.sing.VocalCoach
import com.theerfan.mu.sing.VocalFrame
import com.theerfan.mu.sing.VocalPrefs
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Free-singing Pitch Mirror: plots your continuous live vocal contour over the last 6 seconds and lets you tap
 * reference piano notes in your vocal range to practice matching pitch & vibrato.
 */
@Composable
fun PitchMirrorScreen(hasMic: Boolean, requestMic: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { VocalPrefs(context) }
    val range = remember { prefs.range() }
    val rootMidi = remember(range) { ((range.lowMidi + 3) / 12) * 12 } // nearest C inside range
    val scaleSteps = remember(rootMidi) { listOf(0, 2, 4, 5, 7, 9, 11, 12).map { (rootMidi + it).coerceIn(36, 84) } }

    MuScreen {
        MuTopBar("Pitch Mirror", onBack) { Pill(range.label, MuColors.pink, MuColors.pink.copy(alpha = 0.16f)) }
        if (!hasMic) { MicNeeded(requestMic); return@MuScreen }
        KeepScreenOn()
        val (ready, error) = rememberAudio(true)

        var targetMidi by remember { mutableIntStateOf(scaleSteps.first()) }
        var nowTime by remember { mutableDoubleStateOf(0.0) }
        val frames = remember { mutableStateListOf<VocalFrame>() }
        var latest by remember { mutableStateOf<VocalFrame?>(null) }

        LaunchedEffect(ready) {
            if (!ready) return@LaunchedEffect
            NativeAudio.startVocal(DoubleArray(0), BooleanArray(0), 0.0, 0f, 0.0, withBacking = false)
            val buf = FloatArray(64 * VocalFrame.FLOATS)
            while (true) {
                withFrameNanos { }
                nowTime = NativeAudio.songTime()
                val n = NativeAudio.pollVocal(buf)
                if (n > 0) {
                    val batch = VocalFrame.unpack(buf, n)
                    frames.addAll(batch)
                    latest = batch.lastOrNull()
                    val cutoff = nowTime - 7.0
                    while (frames.isNotEmpty() && frames.first().songTime < cutoff) frames.removeAt(0)
                }
            }
        }

        if (error != null) Banner(error, MuColors.wrong, Modifier.padding(horizontal = 20.dp))

        val cur = latest?.takeIf { it.voiced && it.midi > 0f && abs(nowTime - it.songTime) < 0.35 }
        val errCents = cur?.let { VocalCoach.signedCentsError(it.midi, targetMidi, octaveFlexible = false) }
        val inTune = errCents != null && abs(errCents) <= VocalCoach.IN_TUNE_CENTS
        val readoutCol = when {
            cur == null -> MuColors.textMuted
            inTune -> MuColors.perfect
            abs(errCents!!) <= VocalCoach.CLOSE_CENTS -> MuColors.ok
            else -> MuColors.wrong
        }

        val height = LocalConfiguration.current.screenHeightDp
        val compact = height < 480
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 14.dp)) {
            // Live big readout
            MuCard(Modifier.fillMaxWidth(), padding = if (compact) 6.dp else 16.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("TARGET ${Notes.midiName(targetMidi)}", style = OverlineStyle.copy(color = MuColors.cyan))
                        Text(
                            if (cur != null) Notes.midiName(cur.midi.roundToInt()) else "Sing a note",
                            color = readoutCol,
                            fontSize = if (compact) 22.sp else 36.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        val hint = when {
                            cur == null -> "Tap a key below to hear it"
                            inTune -> "Right on ${Notes.midiName(targetMidi)}!"
                            errCents!! < 0f -> "Aim higher ↑ (${errCents.roundToInt()}¢)"
                            else -> "Aim lower ↓ (+${errCents.roundToInt()}¢)"
                        }
                        Text(hint, color = readoutCol, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (cur != null) Text("%.1f Hz · %.0f dB".format(cur.freqHz, cur.rmsDb), color = MuColors.textMuted, fontSize = 12.sp)
                    }
                }
            }

            // Scrolling 6-second continuous vocal pitch graph
            val measurer = rememberTextMeasurer()
            val lo = scaleSteps.first() - 3
            val hi = scaleSteps.last() + 3
            val labels = remember(lo, hi, measurer) {
                val st = TextStyle(color = Color(0xFF9EA5B4), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                (lo..hi).associateWith { measurer.measure(Notes.midiName(it), st) }
            }
            Canvas(
                Modifier.fillMaxWidth().height((height - if (compact) 236 else 340).coerceAtLeast(90).dp).clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF0E1117)).border(1.dp, MuColors.stroke, RoundedCornerShape(22.dp))
            ) {
                val w = size.width; val h = size.height
                val gutterW = 40.dp.toPx()
                val rowH = h / (hi - lo + 1).toFloat()
                fun yFor(m: Float) = (hi - m + 0.5f) * rowH
                val windowSec = 6.0
                val rightX = w - 18.dp.toPx()
                val pps = ((rightX - gutterW) / windowSec).toFloat()
                fun xFor(t: Double) = rightX - ((nowTime - t) * pps).toFloat()

                // Target note highlighted band (±45 cents green zone)
                val ty = yFor(targetMidi.toFloat())
                drawRect(MuColors.perfect.copy(alpha = 0.16f), Offset(gutterW, ty - rowH * 0.45f), Size(w - gutterW, rowH * 0.90f))
                drawLine(MuColors.perfect.copy(alpha = 0.7f), Offset(gutterW, ty), Offset(w, ty), 2.dp.toPx())

                for (m in lo..hi) {
                    val y = yFor(m.toFloat())
                    drawLine(Color.White.copy(alpha = if (((m % 12) + 12) % 12 == 0) 0.14f else 0.05f), Offset(gutterW, y), Offset(w, y), 1f)
                    if (((m % 12) + 12) % 12 in setOf(0, 2, 4, 5, 7, 9, 11)) {
                        labels[m]?.let { drawText(it, topLeft = Offset((gutterW - it.size.width) / 2f, y - it.size.height / 2f)) }
                    }
                }

                // Continuous pitch ribbon
                var px = Float.NaN; var py = Float.NaN; var pt = -1e9
                for (f in frames) {
                    if (!f.voiced || f.midi <= 0f) { px = Float.NaN; continue }
                    val fx = xFor(f.songTime.toDouble())
                    if (fx < gutterW) continue
                    val fy = yFor(f.midi).coerceIn(6f, h - 6f)
                    val e = abs(VocalCoach.signedCentsError(f.midi, targetMidi, false))
                    val c = when { e <= VocalCoach.IN_TUNE_CENTS -> MuColors.perfect; e <= VocalCoach.CLOSE_CENTS -> MuColors.ok; else -> MuColors.pink }
                    if (!px.isNaN() && f.songTime - pt < 0.09 && abs(fy - py) < rowH * 4f) {
                        drawLine(c, Offset(px, py), Offset(fx, fy), 3.8.dp.toPx(), StrokeCap.Round)
                    } else {
                        drawCircle(c, 2.5.dp.toPx(), Offset(fx, fy))
                    }
                    px = fx; py = fy; pt = f.songTime.toDouble()
                }
                if (cur != null) {
                    val cy = yFor(cur.midi).coerceIn(6f, h - 6f)
                    drawCircle(readoutCol.copy(alpha = 0.35f), 12.dp.toPx(), Offset(rightX, cy))
                    drawCircle(Color.White, 6.dp.toPx(), Offset(rightX, cy))
                }
            }

            // Tappable reference piano scale keys
            Text("TAP A NOTE TO HEAR & MATCH", style = OverlineStyle)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (m in scaleSteps) {
                    val sel = m == targetMidi
                    Box(
                        Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (sel) MuColors.pink else MuColors.surfaceHi)
                            .border(1.dp, if (sel) Color.White.copy(alpha = 0.6f) else MuColors.stroke, RoundedCornerShape(14.dp))
                            .clickable(enabled = ready) {
                                targetMidi = m
                                NativeAudio.playTone(Notes.midiToHz(m.toDouble()).toFloat(), 1.0f, 0.4f)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(Notes.midiName(m), color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}
