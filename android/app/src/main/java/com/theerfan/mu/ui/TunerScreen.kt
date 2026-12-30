package com.theerfan.mu.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.AudioSession
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.play.Notes
import com.theerfan.mu.song.Song
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Tuner state helpers (pure, unit-tested). */
object TunerMath {
    fun targets(song: Song?) = song?.let { s -> s.tuning.map { it + s.capo } } ?: Song.STANDARD_TUNING

    // Compare the open strings before applying the capo. It shifts every sounding pitch equally.
    fun changes(song: Song?): Set<Int> = if (song == null || song.stringCount != Song.STANDARD_TUNING.size) emptySet()
        else song.tuning.indices.filterTo(mutableSetOf()) { song.tuning[it] != Song.STANDARD_TUNING[it] }

    /** Nearest note and deviation in cents. */
    fun nearest(hz: Double): Pair<Int, Double> { val m = Notes.hzToMidi(hz); val n = m.roundToInt(); return n to (m - n) * 100 }
    fun centsFrom(hz: Double, targetMidi: Int) = (Notes.hzToMidi(hz) - targetMidi) * 100.0
    /** Tiny fluctuations around concert pitch should never flip the sign of zero. */
    fun centsLabel(cents: Double): String {
        val amount = abs(cents).roundToInt()
        return when {
            amount == 0 -> "0"
            cents < 0 -> "-$amount"
            else -> "+$amount"
        }
    }
    /** Closest open string of a tuning (MIDI list), by semitone distance. */
    fun nearestString(hz: Double, tuning: List<Int>): Int = tuning.indices.minBy { abs(Notes.hzToMidi(hz) - tuning[it]) }
    fun median(v: List<Double>): Double = v.sorted().let { if (it.isEmpty()) 0.0 else it[it.size / 2] }
}

@Composable
fun TunerScreen(
    hasMic: Boolean, requestMic: () -> Unit, onBack: () -> Unit,
    song: Song? = null, session: Pair<Boolean, String?>? = null,
) {
    MuScreen {
        val changed = remember(song) { TunerMath.changes(song) }
        var locked by rememberSaveable { mutableStateOf(changed.singleOrNull()) }
        var capoOn by rememberSaveable { mutableStateOf(true) }
        MuTopBar("Tuner", onBack) {
            if (song != null && song.capo > 0) {
                TunerToggle("Capo ${song.capo}", capoOn, MuColors.star) { capoOn = !capoOn }
            }
            TunerToggle("Auto", locked == null, MuColors.cyan) { locked = null }
        }
        if (!hasMic) { MicNeeded(requestMic); return@MuScreen }
        KeepScreenOn()
        // Song setup already owns the USB stream. Keep the same connection while tuning.
        val (ready, error) = session ?: rememberAudio(true)
        val tuning = remember(song, capoOn) { if (capoOn || song == null) TunerMath.targets(song) else song.tuning }
        val name = song?.tuningLabel ?: "Standard"
        val capo = if (capoOn) song?.capo ?: 0 else 0
        val label = if (capo > 0) "$name · Capo $capo" else name
        var freq by remember { mutableFloatStateOf(0f) }
        var level by remember { mutableFloatStateOf(-100f) }
        var voiced by remember { mutableStateOf(false) }
        var holding by remember { mutableStateOf(false) }
        LaunchedEffect(ready, locked, tuning) {
            voiced = false
            holding = false
            level = -100f
            if (!ready) return@LaunchedEffect
            NativeAudio.startTuner()
            val buf = FloatArray(4); val hist = ArrayDeque<Double>()
            var silentFrames = 0
            while (true) {
                val active = NativeAudio.tuner(buf)
                level = buf[2]
                if (active && buf[3] > 0.5f && buf[0] > 0f) {
                    holding = false
                    hist.addLast(buf[0].toDouble()); if (hist.size > 5) hist.removeFirst()
                    freq = TunerMath.median(hist.toList()).toFloat(); voiced = true; silentFrames = 0
                } else {
                    // Bridge short gaps, then label the last reading while the
                    // needle settles. A new pluck gets a fresh median.
                    if (++silentFrames == 4) { holding = true; hist.clear() }
                    if (silentFrames > 15) voiced = false
                }
                delay(33)
            }
        }
        if (error != null) Banner(error, MuColors.wrong, Modifier.padding(horizontal = 20.dp))
        TunerDisplay(freq.toDouble(), voiced && ready, holding, level, ready, locked, tuning, label, capo, changed) { locked = it }
    }
}

@Composable
private fun TunerToggle(label: String, active: Boolean, tint: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.padding(horizontal = 3.dp).clip(shape)
        .background(if (active) tint.copy(alpha = .15f) else MuColors.surface)
        .border(1.dp, if (active) tint.copy(.6f) else MuColors.stroke, shape)
        .semantics { selected = active }
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 11.dp, vertical = 10.dp)) {
        Text(label, color = if (active) tint else MuColors.textDim, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
    }
}

@Composable
private fun TunerDisplay(freq: Double, voiced: Boolean, holding: Boolean, level: Float, ready: Boolean, locked: Int?, tuning: List<Int>, tuningLabel: String, capo: Int, changed: Set<Int>, onLock: (Int) -> Unit) {
    val note = if (voiced) TunerMath.nearest(freq).first else -1
    val near = locked ?: if (voiced) TunerMath.nearestString(freq, tuning) else -1
    val midi = tuning.getOrNull(near)
    val cents = if (voiced && midi != null) TunerMath.centsFrom(freq, midi) else 0.0
    val inTune = voiced && !holding && abs(cents) <= 5
    val target = when { !voiced || holding -> MuColors.textMuted; inTune -> MuColors.perfect; abs(cents) <= 15 -> MuColors.ok; else -> MuColors.wrong }
    val color by animateColorAsState(target, label = "tunerColor")
    val needle by animateFloatAsState(if (voiced) cents.coerceIn(-50.0, 50.0).toFloat() else 0f, spring(dampingRatio = 0.7f, stiffness = 120f), label = "needle")
    val status = when {
        !ready -> "Check audio"
        !voiced -> if (locked == null) "Pluck one string" else "Pluck string ${tuning.size - locked}"
        holding -> "Last reading"
        inTune -> "In tune"
        abs(cents) > 250 -> "Check the string"
        cents < 0 -> "Flat · tune up"
        else -> "Sharp · tune down"
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val wide = maxWidth >= 560.dp
        val gaugeWidth = if (wide) ((maxHeight - 141.dp) * 1.75f).coerceIn(180.dp, 420.dp) else 320.dp
        val gauge = @Composable {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Dial(gaugeWidth, needle, color)
                Text(if (voiced) Notes.midiName(note) else "—", fontSize = 38.sp, fontWeight = FontWeight.Black,
                    color = if (voiced) Color.White else MuColors.textMuted)
                Text(if (voiced) "%s cents · %.1f Hz".format(TunerMath.centsLabel(cents), freq) else if (ready) "Listening" else "Input inactive", color = MuColors.textDim,
                    fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(status, color = if (voiced) color else MuColors.textDim, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
        val strings = @Composable {
            Column(Modifier.widthIn(max = 400.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.widthIn(max = 380.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(tuningLabel, color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        val hint = when {
                            locked == null -> "Tap a string to lock its pitch"
                            capo > 0 -> "String ${tuning.size - locked} · ${Notes.midiName(tuning[locked] - capo)} open → ${Notes.midiName(tuning[locked])} with capo"
                            else -> "String ${tuning.size - locked} · ${Notes.midiName(tuning[locked])} · %.1f Hz".format(Notes.midiToHz(tuning[locked].toDouble()))
                        }
                        Text(hint, color = MuColors.textDim, fontSize = 13.sp, lineHeight = 16.sp)
                    }
                    if (locked != null) {
                        val hz = Notes.midiToHz(tuning[locked].toDouble()).toFloat()
                        TextButton(enabled = ready, onClick = { NativeAudio.playTone(hz, 0.8f, 0.12f) },
                            modifier = Modifier.border(1.dp, MuColors.cyan.copy(.55f), RoundedCornerShape(16.dp))) {
                            Text("▶ Hear ${Notes.midiName(tuning[locked])}", color = if (ready) MuColors.cyan else MuColors.textMuted)
                        }
                    }
                }
                val showRetuning = changed.isNotEmpty() && (locked == null || changed.singleOrNull() != locked)
                if (showRetuning) {
                    val targets = changed.sorted().joinToString("  ·  ") { "${tuning.size - it} to ${Notes.midiName(tuning[it] - capo)}" }
                    Text("Tune open ${if (changed.size == 1) "string" else "strings"} $targets", color = MuColors.star,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Headstock(tuning, near, inTune, changed, onLock)
                val open = LocalOpenAudio.current
                Column(Modifier.widthIn(max = 380.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = open != null, role = Role.Button) { open?.invoke() }.padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    LevelMeter(level)
                    val input = if (ready) AudioSession.route.input?.label ?: "System input" else "Input inactive"
                    Text("$input  ·  Switch", color = MuColors.cyan, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
        val scroll = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 10.dp)
        if (wide) {
            Row(scroll, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { gauge() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { strings() }
            }
        } else Column(scroll, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            gauge()
            strings()
        }
    }
}

@Composable
private fun Dial(width: androidx.compose.ui.unit.Dp, needle: Float, color: Color) {
    Box(Modifier.widthIn(max = width).fillMaxWidth().aspectRatio(1.75f), contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxSize()) {
            val r = minOf(size.width / 2f, size.height * 0.95f) - 10.dp.toPx()
            val c = Offset(size.width / 2, size.height * 0.97f)
            val tl = Offset(c.x - r, c.y - r); val sz = Size(2 * r, 2 * r); val sw = 16.dp.toPx()
            // zones: red / amber / green / amber / red across -50..+50 cents mapped to 180°..360°
            fun ang(cn: Float) = 270f + cn / 50f * 80f
            drawArc(Color(0x1AFFFFFF), ang(-50f), 160f, false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
            drawArc(MuColors.ok.copy(alpha = 0.35f), ang(-15f), ang(15f) - ang(-15f), false, tl, sz, style = Stroke(sw))
            drawArc(MuColors.perfect, ang(-5f), ang(5f) - ang(-5f), false, tl, sz, style = Stroke(sw))
            for (k in -50..50 step 5) {
                val a = Math.toRadians(ang(k.toFloat()).toDouble()); val major = k % 25 == 0
                val r1 = r - sw - (if (major) 18.dp.toPx() else 10.dp.toPx()); val r2 = r - sw - 4.dp.toPx()
                drawLine(Color.White.copy(alpha = if (major) 0.6f else 0.22f),
                    Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()), Offset(c.x + r2 * cos(a).toFloat(), c.y + r2 * sin(a).toFloat()),
                    strokeWidth = if (major) 4f else 2.5f, cap = StrokeCap.Round)
            }
            // needle
            val a = Math.toRadians(ang(needle).toDouble())
            val tip = Offset(c.x + (r - 6.dp.toPx()) * cos(a).toFloat(), c.y + (r - 6.dp.toPx()) * sin(a).toFloat())
            drawLine(color.copy(alpha = 0.25f), c, tip, strokeWidth = 14.dp.toPx(), cap = StrokeCap.Round)
            drawLine(color, c, tip, strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(color, 11.dp.toPx(), c); drawCircle(MuColors.bg, 5.dp.toPx(), c)
        }
    }
}

/** Tap either bank of pegs to lock one target, even when the pitch crosses another note. */
@Composable
private fun Headstock(tuning: List<Int>, near: Int, inTune: Boolean, changed: Set<Int>, onLock: (Int) -> Unit) {
    val split = (tuning.size + 1) / 2
    val left = (0 until split).reversed()
    val right = split until tuning.size
    Row(Modifier.widthIn(max = 380.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for (i in left) StringPeg(tuning, i, near == i, inTune, i in changed, onLock) }
        Canvas(Modifier.weight(1f).height((58 * split - 6).dp).padding(horizontal = 14.dp)) {
            val w = size.width; val h = size.height
            val body = Path().apply {
                moveTo(w * 0.32f, h); lineTo(w * 0.68f, h)
                cubicTo(w * 0.72f, h * 0.6f, w * 0.88f, h * 0.3f, w * 0.84f, h * 0.04f)
                quadraticTo(w * 0.5f, -h * 0.04f, w * 0.16f, h * 0.04f)
                cubicTo(w * 0.12f, h * 0.3f, w * 0.28f, h * 0.6f, w * 0.32f, h)
                close()
            }
            drawPath(body, Brush.verticalGradient(listOf(Color(0xFF2A2C30), Color(0xFF16171A))))
            drawPath(body, Color(0x33FFFFFF), style = Stroke(2f))
            // nut and strings running to the pegs
            drawRoundRect(Color(0xFFE8E8EA), Offset(w * 0.3f, h * 0.9f), Size(w * 0.4f, 6f), CornerRadius(3f))
            for (k in tuning.indices) {
                val peg = if (k < split) (split - 1 - k).toFloat() else k - split + (split - right.count()) * 0.5f
                val px = if (k < split) w * 0.2f else w * 0.8f
                val py = h * (0.5f + peg) / split
                val sx = w * (0.33f + 0.34f * (k + 0.5f) / tuning.size)
                val lit = k == near
                val col = if (lit) (if (inTune) MuColors.perfect else MuColors.strings[(tuning.lastIndex - k) % MuColors.strings.size]) else Color.White.copy(alpha = 0.35f)
                drawLine(col, Offset(sx, h), Offset(sx, h * 0.9f), strokeWidth = if (lit) 4f else 2f)
                drawLine(col, Offset(sx, h * 0.9f), Offset(px, py), strokeWidth = if (lit) 4f else 2f)
                drawCircle(Color(0xFFC9CBD0), 7.dp.toPx(), Offset(px, py))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { for (i in right) StringPeg(tuning, i, near == i, inTune, i in changed, onLock) }
    }
}

@Composable
private fun StringPeg(tuning: List<Int>, i: Int, active: Boolean, inTune: Boolean, changed: Boolean, onLock: (Int) -> Unit) {
    val lane = MuColors.strings[(tuning.lastIndex - i) % MuColors.strings.size]
    val bg = when { active && inTune -> MuColors.perfect; active -> lane; else -> MuColors.surfaceHi }
    val label = Notes.midiName(tuning[i])
    Box(Modifier.size(52.dp).clip(CircleShape).background(bg)
        .border(if (changed) 3.dp else 2.dp, if (changed) MuColors.star else if (active) Color.White.copy(alpha = 0.6f) else lane.copy(alpha = 0.5f), CircleShape)
        .semantics { contentDescription = "String ${tuning.size - i}, $label"; selected = active }
        .clickable(role = Role.Button) { onLock(i) }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val ink = if (active) Color(0xFF0C141B) else Color.White
            Text("${tuning.size - i}", color = ink.copy(.8f), fontSize = 11.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold)
            Text(label, color = ink, fontSize = 17.sp, lineHeight = 19.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
internal fun LevelMeter(levelDb: Float) {
    val f = ((levelDb + 70f) / 70f).coerceIn(0f, 1f)
    val shown by animateFloatAsState(f, label = "level")
    Row(Modifier.widthIn(max = 380.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        MicGlyph(Modifier.size(18.dp), MuColors.textMuted)
        Spacer(Modifier.size(10.dp))
        Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color(0x1AFFFFFF))) {
            Box(Modifier.fillMaxWidth(shown).height(8.dp).background(when { levelDb >= -0.1f -> MuColors.wrong; levelDb > -6f -> MuColors.star; else -> MuColors.primary }))
        }
        Spacer(Modifier.size(10.dp))
        Text("%.0f dBFS".format(levelDb), color = MuColors.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}
