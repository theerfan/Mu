package com.theerfan.mu.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.*
import kotlinx.coroutines.delay
import kotlin.math.ceil
import kotlin.math.sqrt

private enum class Stage { READY, CAPTURE, REPORT, REPLAY, FAILED }

@Composable
internal fun SoundCheckScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    KeepScreenOn()
    val route = AudioSession.route
    val context = LocalContext.current
    val offset = remember(route) { CalibrationStore(context).let { it.tap(route) ?: it.loopback(route) } }
    val generation = AudioSession.generation
    var stage by remember { mutableStateOf(Stage.READY) }
    var report by remember { mutableStateOf<SoundCheck.Report?>(null) }
    var elapsed by remember { mutableDoubleStateOf(0.0) }
    DisposableEffect(Unit) {
        onDispose {
            if (AudioSession.generation == generation) {
                NativeAudio.stopAll()
                NativeAudio.clearCheck()
            }
        }
    }
    LaunchedEffect(stage) {
        if (stage == Stage.CAPTURE) {
            report = null
            elapsed = 0.0
            val clicks = SoundCheck.clicks
            NativeAudio.startClicks(clicks, BooleanArray(clicks.size) { true }, 0.25, 0.13f, false)
            val started = SystemClock.elapsedRealtime()
            if (NativeAudio.beginCheck(SoundCheck.pluckAt, SoundCheck.duration)) {
                while (elapsed < SoundCheck.duration + 0.25 && SystemClock.elapsedRealtime() - started < 10000L) {
                    delay(30)
                    elapsed = NativeAudio.songTime()
                }
                val bins = NativeAudio.finishCheck()
                if (bins.isNotEmpty() && elapsed >= SoundCheck.duration) {
                    report = SoundCheck.analyze(bins)
                    stage = Stage.REPORT
                    return@LaunchedEffect
                }
            }
            NativeAudio.stopAll()
            NativeAudio.clearCheck()
            stage = Stage.FAILED
        } else if (stage == Stage.REPLAY) {
            if (NativeAudio.replayCheck()) {
                val started = SystemClock.elapsedRealtime()
                do {
                    delay(30)
                    elapsed = (SystemClock.elapsedRealtime() - started) / 1000.0 - 0.04
                } while (elapsed < SoundCheck.duration)
                NativeAudio.stopAll()
                stage = Stage.REPORT
            } else stage = Stage.FAILED
        }
    }
    MuScreen {
        CompositionLocalProvider(LocalOpenAudio provides null) { MuTopBar("Sound check", onBack) }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            val wide = maxWidth >= 620.dp
            val inputs = @Composable {
                MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("INPUT", style = OverlineStyle)
                    Text(route.input?.label ?: "System input", color = MuColors.text, fontWeight = FontWeight.Bold)
                    Text("OUTPUT", style = OverlineStyle)
                    Text(route.output?.label ?: "System output", color = MuColors.text, fontWeight = FontWeight.Bold)
                    Text(offset?.let { "Calibrated · %.0f ms".format(it) } ?: "Timing not calibrated",
                        color = if (offset == null) MuColors.star else MuColors.primary)
                    Text("Detection gain +${AudioSession.gainDb} dB", color = MuColors.textDim, fontSize = 13.sp)
                    Text("The clip stays in memory. Leaving this check erases it.", color = MuColors.textDim, fontSize = 13.sp)
                }
            }
            val panel = @Composable {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    when (stage) {
                        Stage.READY, Stage.FAILED -> {
                            if (stage == Stage.FAILED) Banner("Check interrupted. Verify your audio connection.", MuColors.wrong)
                            Text("Hear what Mu heard", color = MuColors.text, fontSize = 23.sp, fontWeight = FontWeight.Black)
                            Text("Wear headphones. Mute the strings through five quiet clicks, then pick one open string at the prompt and let it ring.", color = MuColors.textDim)
                            ChunkyButton("Start 7.5 s check", { stage = Stage.CAPTURE }, Modifier.fillMaxWidth(), height = 52.dp)
                        }
                        Stage.CAPTURE -> {
                            val play = elapsed >= SoundCheck.pluckAt
                            Text(if (play) "Pick one open string" else "Mute the strings", color = if (play) MuColors.primary else MuColors.star,
                                fontSize = 25.sp, fontWeight = FontWeight.Black)
                            val count = ceil((if (play) SoundCheck.duration else SoundCheck.pluckAt) - elapsed.coerceAtLeast(0.0)).toInt().coerceAtLeast(0)
                            Text(if (play) "Let it ring · $count s" else "Wait for the green prompt · $count s", color = MuColors.text)
                            LinearProgressIndicator(progress = { (elapsed / SoundCheck.duration).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = MuColors.primary)
                            TextButton(onClick = onBack) { Text("Cancel and erase", color = MuColors.cyan) }
                        }
                        Stage.REPORT, Stage.REPLAY -> report?.let { r ->
                            Text(r.note?.let { "$it · %.1f Hz".format(r.pitch) + " · " }.orEmpty() + r.signal.label,
                                color = if (r.signal == SoundCheck.Signal.PITCH) MuColors.primary else MuColors.star,
                                fontSize = 19.sp, fontWeight = FontWeight.Black)
                            Text("Noise ${r.noiseDb} dBFS · Peak ${r.peakDb} dBFS" + (r.decayDb?.let { "\nDecay $it dB in 1 s" } ?: ""),
                                fontSize = 13.sp, color = MuColors.textDim)
                            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                                val mid = size.height / 2
                                val dx = size.width / r.envelope.size
                                r.envelope.forEachIndexed { i, rms ->
                                    val x = (i + 0.5f) * dx
                                    val h = mid * sqrt(rms).coerceIn(.045f, 1f)
                                    drawLine(if (i < SoundCheck.pluckAt * 20) MuColors.cyan else MuColors.primary,
                                        Offset(x, mid - h), Offset(x, mid + h), dx * .64f, cap = StrokeCap.Round)
                                }
                                if (stage == Stage.REPLAY) {
                                    val x = size.width * (elapsed / SoundCheck.duration).toFloat()
                                    drawLine(MuColors.text, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ChunkyButton(if (stage == Stage.REPLAY) "Stop" else "Hear input", {
                                    if (stage == Stage.REPLAY) { NativeAudio.stopAll(); stage = Stage.REPORT }
                                    else { elapsed = 0.0; stage = Stage.REPLAY }
                                }, Modifier.weight(1f), height = 48.dp)
                                TextButton(onClick = { NativeAudio.stopAll(); stage = Stage.CAPTURE }) { Text("Retry", color = MuColors.cyan) }
                            }
                            Text(if (r.bleed) "Possible playback bleed. Repeated clicks reached the input. Lower playback and check headphone routing."
                                else "No repeated click peaks detected.", color = if (r.bleed) MuColors.star else MuColors.textDim, fontSize = 13.sp)
                            Text(r.signal.hint, color = MuColors.text, fontSize = 14.sp)
                        }
                    }
                }
            }
            val scroll = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 20.dp)
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Box(Modifier.weight(.85f).then(scroll)) { inputs() }
                Box(Modifier.weight(1.15f).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) { panel() }
            } else Column(scroll, verticalArrangement = Arrangement.spacedBy(14.dp)) { panel(); inputs() }
        }
    }
}
