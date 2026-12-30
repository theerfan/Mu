package com.theerfan.mu.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.play.Judgement
import com.theerfan.mu.song.Song
import com.theerfan.mu.song.Timing
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PauseGlyph(modifier: Modifier, color: Color) = Canvas(modifier) {
    val w = size.width; val h = size.height; val bw = w * 0.26f
    drawRoundRect(color, Offset(w * 0.18f, h * 0.15f), Size(bw, h * 0.7f), CornerRadius(bw / 3))
    drawRoundRect(color, Offset(w * 0.82f - bw, h * 0.15f), Size(bw, h * 0.7f), CornerRadius(bw / 3))
}

fun clock(sec: Double): String { val s = sec.coerceAtLeast(0.0).toInt(); return "%d:%02d".format(s / 60, s % 60) }

/**
 * The song minimap as a scrubber. Tapping anywhere on the bar jumps playback to that moment. Dragging from
 * either end (or dragging active loop handles) sets a looping range; drag handles back to the ends to clear it.
 */
@Composable
fun ScrubMinimap(
    song: Song, times: DoubleArray, songTime: Double, endTime: Double, judged: Map<Int, Judgement>, loop: ClosedFloatingPointRange<Double>?,
    onSeek: (Double) -> Unit, onLoop: (ClosedFloatingPointRange<Double>?) -> Unit, modifier: Modifier = Modifier,
    onCommit: () -> Unit = {},
) {
    val seek by rememberUpdatedState(onSeek); val setLoop by rememberUpdatedState(onLoop)
    val commit by rememberUpdatedState(onCommit)
    val curLoop by rememberUpdatedState(loop); val end by rememberUpdatedState(maxOf(endTime, 1.0))
    var dragging by remember { mutableIntStateOf(0) }   // 0 playhead, 1 range start, 2 range end
    var dragTime by remember { mutableStateOf<Double?>(null) }   // playhead follows the finger; the jump happens on release
    val playhead = dragTime ?: songTime
    Box(modifier) {
        SongMinimap(song, times, playhead, endTime, judged, Modifier.matchParentSize())
        Canvas(Modifier.matchParentSize()
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    // Tapping anywhere on the minimap always seeks (never blocked by end handles).
                    seek(minimapTime(o.x, w, h, end))
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        dragging = handleAt(o.x, curLoop, w, h, end)
                        if (dragging == 0) dragTime = minimapTime(o.x, w, h, end)
                    },
                    onDrag = { change, _ ->
                        val w = size.width.toFloat(); val h = size.height.toFloat()
                        val t = minimapTime(change.position.x, w, h, end)
                        val span = curLoop ?: 0.0..end
                        val minGap = minOf(2.0, end * 0.25)
                        when (dragging) {
                            1 -> setLoop(rangeOrWhole(minOf(t, span.endInclusive - minGap), span.endInclusive, end))
                            2 -> setLoop(rangeOrWhole(span.start, maxOf(t, span.start + minGap), end))
                            else -> dragTime = t
                        }
                    },
                    onDragEnd = {
                        if (dragging == 1 || dragging == 2) commit()
                        else dragTime?.let { seek(it) }
                        dragTime = null
                        dragging = 0
                    },
                    onDragCancel = { dragTime = null; dragging = 0 },
                )
            }) {
            val w = size.width; val h = size.height
            val span = loop ?: 0.0..end
            val x0 = minimapX(span.start, w, h, end)
            val x1 = minimapX(span.endInclusive, w, h, end)
            val limited = loop != null && (span.start > 0.35 || span.endInclusive < end - 0.35)
            if (limited) {
                val capsule = Path().apply {
                    addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(h / 2f, h / 2f)))
                }
                clipPath(capsule) {
                    if (x0 > 0f) drawRect(Color.Black.copy(alpha = 0.58f), Offset(0f, 0f), Size(x0, h))
                    if (x1 < w) drawRect(Color.Black.copy(alpha = 0.58f), Offset(x1, 0f), Size(w - x1, h))
                }
                val knob = h * 0.44f
                for (x in listOf(x0, x1)) {
                    drawCircle(Color.Black.copy(alpha = 0.35f), knob, Offset(x, h / 2f + 1.2.dp.toPx()))
                    drawCircle(Color.White, knob, Offset(x, h / 2f))
                    drawCircle(MuColors.primary, knob * 0.42f, Offset(x, h / 2f))
                }
            }
            if (playhead >= 0) {
                val px = minimapX(playhead, w, h, end)
                drawLine(Color.White, Offset(px, 3.dp.toPx()), Offset(px, h - 3.dp.toPx()), 2.4.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/** 1 = start handle, 2 = end handle, 0 = playhead scrub. Tight grab zone when no loop is active so scrubbing works near edges. */
private fun handleAt(x: Float, loop: ClosedFloatingPointRange<Double>?, w: Float, h: Float, end: Double): Int {
    val span = loop ?: 0.0..end
    val grab = if (loop != null) maxOf(h * 0.85f, 28f) else maxOf(h * 0.5f, 18f)
    val start = minimapX(span.start, w, h, end)
    val stop = minimapX(span.endInclusive, w, h, end)
    val nearStart = abs(x - start) < grab
    val nearEnd = abs(x - stop) < grab
    return when {
        nearStart && nearEnd -> if (abs(x - stop) <= abs(x - start)) 2 else 1
        nearEnd -> 2
        nearStart -> 1
        else -> 0
    }
}

/** Null when the handles are back at the two ends, so the whole song plays. */
private fun rangeOrWhole(start: Double, end: Double, songEnd: Double): ClosedFloatingPointRange<Double>? {
    val a = start.coerceIn(0.0, songEnd)
    val b = end.coerceIn(0.0, songEnd)
    if (a <= 0.4 && b >= songEnd - 0.4) return null
    if (b - a < 1.0) return null
    return a..b
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun StudioSlider(value: Float, onValue: (Float) -> Unit, label: String, modifier: Modifier,
                         enabled: Boolean = true, tint: Color = MuColors.primary, range: ClosedFloatingPointRange<Float> = 0f..1f, steps: Int = 0) {
    Slider(value, onValue, modifier.semantics { contentDescription = label }, enabled = enabled, valueRange = range, steps = steps,
        thumb = { Box(Modifier.size(18.dp).clip(CircleShape).background(if (enabled) Color.White else MuColors.textMuted)) },
        track = {
            val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0x30FFFFFF))) {
                if (enabled) Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(tint))
            }
        })
}

@Composable
internal fun MixLevel(label: String, level: Float, enabled: Boolean = true, tint: Color = MuColors.primary,
                      onLevel: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (enabled) MuColors.text else MuColors.textMuted, fontWeight = FontWeight.Bold,
            fontSize = 14.sp, modifier = Modifier.width(104.dp))
        StudioSlider(level, { onLevel(if (it < .025f) 0f else (it * 100).roundToInt() / 100f) },
            label, Modifier.weight(1f), enabled, tint)
        Box(Modifier.width(48.dp), contentAlignment = Alignment.CenterEnd) {
            Text(when {
                !enabled -> "—"
                level == 0f -> "Off"
                else -> "${(level * 100).roundToInt()}%"
            }, color = if (enabled && level > 0f) tint else MuColors.textMuted, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
    }
}

/**
 * Shown over the highway while paused: resume, tempo, Wait Mode, looping (with optional auto speed-up)
 * and ways out. Positions are score seconds (100 % tempo).
 */
@Composable
fun PausePanel(
    song: Song, grid: Timing.Grid, pos: Double, speed: Float, onSpeed: (Float) -> Unit,
    waitMode: Boolean, onWaitMode: (Boolean) -> Unit,
    autoSpeedUp: Boolean, onAutoSpeedUp: (Boolean) -> Unit,
    loop: ClosedFloatingPointRange<Double>?, onLoop: (ClosedFloatingPointRange<Double>?) -> Unit,
    onResume: () -> Unit, onRestart: () -> Unit, onFinish: (() -> Unit)?, onQuit: () -> Unit, preparing: String?, audioError: String?,
    mix: @Composable () -> Unit, modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.widthIn(max = 1000.dp).fillMaxWidth()) {
        val wide = maxWidth >= 624.dp
        val showTempoTitle = if (wide) maxWidth >= 840.dp else maxWidth >= 415.dp
        val card = Modifier.then(if (wide) Modifier.fillMaxHeight() else Modifier).clip(RoundedCornerShape(24.dp)).background(Color(0xF2101113))
            .border(1.dp, MuColors.stroke, RoundedCornerShape(24.dp))
        Row(Modifier.fillMaxWidth().then(if (wide) Modifier.heightIn(max = 390.dp).height(IntrinsicSize.Max) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                Modifier.weight(1f).then(card).verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(if (wide) 4.dp else 12.dp),
            ) {
                if (audioError != null) Banner(audioError, MuColors.wrong, action = "Audio", onAction = LocalOpenAudio.current ?: {})
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            val section = song.sections.lastOrNull { it.start <= pos + 0.01 }
                            Text(if (section != null && song.capo == 0 && song.isStandardTuning) "PAUSED · ${section.name}" else "PAUSED",
                                style = OverlineStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (song.capo > 0) Pill("Capo ${song.capo}", MuColors.cyan, MuColors.cyan.copy(alpha = 0.16f))
                            if (!song.isStandardTuning) Pill(song.tuningLabel, MuColors.orange, MuColors.orange.copy(alpha = 0.16f))
                        }
                        Text("${clock(pos)} / ${clock(song.endTime)}",
                            color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ChunkyButton(preparing ?: "Resume", onResume, Modifier.width(132.dp), icon = Icons.Filled.PlayArrow, enabled = preparing == null, height = 54.dp)
                }
                if (!wide) mix()
                // Tempo
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showTempoTitle) Text("Tempo", color = MuColors.textDim, modifier = Modifier.width(64.dp))
                    StepButton("−") { onSpeed(((speed - 0.05f) * 20).roundToInt() / 20f) }
                    Text("${(speed * 100).roundToInt()}%", color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 17.sp,
                        modifier = Modifier.semantics { contentDescription = "Tempo" }.width(64.dp).padding(horizontal = 6.dp), maxLines = 1)
                    StepButton("+") { onSpeed(((speed + 0.05f) * 20).roundToInt() / 20f) }
                    Spacer(Modifier.width(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (p in listOf(0.5f, 0.75f, 1f)) Chip("${(p * 100).roundToInt()}%", abs(speed - p) < 0.01f) { onSpeed(p) }
                    }
                }
                // Wait Mode toggle
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Wait Mode", color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Wait for each correct note or chord", color = MuColors.textMuted, fontSize = 12.sp)
                    }
                    Switch(checked = waitMode, onCheckedChange = onWaitMode, colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White, checkedTrackColor = MuColors.cyan, checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = MuColors.textMuted, uncheckedTrackColor = MuColors.surfaceHi, uncheckedBorderColor = MuColors.stroke))
                }
                // Loop
                Text("LOOP", style = OverlineStyle)
                val loopScroll = rememberScrollState()
                Row(Modifier.drawWithContent {
                    drawContent()
                    val fade = 18.dp.toPx()
                    val edge = Color(0xFF101113)
                    if (loopScroll.canScrollForward) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, edge), size.width - fade, size.width))
                    if (loopScroll.canScrollBackward) drawRect(Brush.horizontalGradient(listOf(edge, Color.Transparent), 0f, fade))
                }.horizontalScroll(loopScroll), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("Off", loop == null) { onLoop(null) }
                    val range = grid.fourBars(pos)
                    if (range.endInclusive > range.start) {
                        val count = (Timing.firstAtOrAfter(grid.bars, range.endInclusive) - Timing.firstAtOrAfter(grid.bars, range.start)).coerceAtLeast(1)
                        Chip(if (count == 1) "Loop 1 bar" else "Loop $count bars", loop == range) { onLoop(range) }
                    }
                    for (sec in song.sections) {
                        if (sec.end - sec.start < 1.0) continue
                        Chip(sec.name, loop != null && abs(loop.start - sec.start) < 0.01 && abs(loop.endInclusive - sec.end) < 0.01) {
                            onLoop(sec.start..sec.end)
                        }
                    }
                }
                if (loop != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Auto speed-up (+5%)", color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("After a clean loop (85% or better), up to full speed", color = MuColors.textMuted, fontSize = 12.sp)
                        }
                        Switch(checked = autoSpeedUp, onCheckedChange = onAutoSpeedUp, colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White, checkedTrackColor = MuColors.primary, checkedBorderColor = Color.Transparent,
                            uncheckedThumbColor = MuColors.textMuted, uncheckedTrackColor = MuColors.surfaceHi, uncheckedBorderColor = MuColors.stroke))
                    }
                }
                Text(if (loop == null) "Tap to jump · Drag the ends to loop" else
                    "Looping ${clock(loop.start)}–${clock(loop.endInclusive)}. Drag the handles on the bar to resize it.",
                    color = MuColors.textMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextAction("Restart", Icons.Filled.Refresh, onRestart)
                    if (onFinish != null) TextAction("Results", null, onFinish)
                    Spacer(Modifier.weight(1f))
                    TextAction("Quit", null, onQuit, MuColors.wrong)
                }
            }
            if (wide) Column(Modifier.weight(1f).then(card).verticalScroll(rememberScrollState()).padding(14.dp)) {
                mix()
            }
        }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(Modifier.size(38.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 20.sp)
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(if (selected) MuColors.primary.copy(.18f) else Color(0x14FFFFFF)).clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(label, color = if (selected) MuColors.primary else MuColors.textDim, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun TextAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit, color: Color = MuColors.textDim) {
    Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { androidx.compose.material3.Icon(icon, null, tint = color, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(label, color = color, fontWeight = FontWeight.Bold, fontSize = 14.sp)
    }
}

/** A quiet backdrop keeps the string colours readable. Warm the edge on repeated misses. */
@Composable
fun StageBackground(streak: Int, struggle: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val green = lerp(Color(0xFF142723), Color(0xFF124936), (streak / 20f).coerceIn(0f, 1f))
        val edge = lerp(green, Color(0xFF44252D), struggle.coerceIn(0f, 1f))
        drawRect(Brush.verticalGradient(listOf(Color(0xFF0B1115), Color(0xFF080C10))))
        drawRect(Brush.radialGradient(listOf(edge, Color.Transparent),
            center = Offset(size.width * .22f, 0f), radius = size.width * .7f))
    }
}
