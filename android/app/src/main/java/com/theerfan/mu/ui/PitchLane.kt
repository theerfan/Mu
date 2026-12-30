package com.theerfan.mu.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.play.Notes
import com.theerfan.mu.sing.VocalCoach
import com.theerfan.mu.sing.VocalFrame
import com.theerfan.mu.sing.VocalNote
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private val LaneBgDark = Color(0xFF0F1218)
private val LaneBlackKey = Color(0xFF141822)
private val LaneWhiteKey = Color(0xFF1A202D)
private val LaneGutter = Color(0xFF0C0E13)
private val NoteSing = Color(0xFF2F8CFF)
private val NoteListen = Color(0xFF56638A)
private val NoteHit = Color(0xFF3BE37A)
private val NoteClose = Color(0xFFFFC53D)
private val NoteOff = Color(0xFFFF5C7A)

private fun isBlackKey(midi: Int): Boolean = ((midi % 12) + 12) % 12 in setOf(1, 3, 6, 8, 10)

/**
 * Yousician-style continuous vocal pitch roll:
 * - Horizontal semitone rows framed to [minMidi..maxMidi] with piano note names in the left gutter.
 * - Target vocal notes scroll right-to-left toward a crisp vertical playhead at 30% width.
 * - Live voice cursor + continuous painted pitch trail (green = in tune, amber = close, red = off, white = rest).
 */
@Composable
fun PitchLane(
    notes: List<VocalNote>,
    speed: Double,
    songTime: Double,
    frames: List<VocalFrame>,
    minMidi: Int,
    maxMidi: Int,
    octaveFlexible: Boolean,
    modifier: Modifier = Modifier,
    waitingIndex: Int? = null,
    onTap: (() -> Unit)? = null,
    onScrubBy: ((Double) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val lo = minMidi - 2
    val hi = maxMidi + 2
    val noteLabels = remember(lo, hi, measurer) {
        val style = TextStyle(color = Color(0xFFAEB5C4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        val cStyle = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Black)
        (lo..hi).associateWith { m ->
            measurer.measure(Notes.midiName(m), if (((m % 12) + 12) % 12 == 0) cStyle else style)
        }
    }
    val lyricLayouts = remember(notes, measurer) {
        val style = TextStyle(color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
        notes.map { n -> n.lyric.ifEmpty { Notes.midiName(n.midi) } }.distinct().associateWith { measurer.measure(it, style) }
    }

    fun Density.playhead(width: Float) = maxOf(width * .30f, 80.dp.toPx())
    fun Density.scrollScale(width: Float) = ((width - playhead(width)) / 3.2f).coerceIn(110.dp.toPx(), 240.dp.toPx())
    Canvas(modifier.chartGestures(onTap, onScrubBy) { scrollScale(it) }) {
        val w = size.width
        val h = size.height
        val topPad = 60.dp.toPx().coerceAtMost(h * 0.22f)
        val botPad = 10.dp.toPx()
        val laneH = (h - topPad - botPad).coerceAtLeast(40f)
        val gutterW = 44.dp.toPx()
        val nowX = playhead(w)
        val pps = scrollScale(w)
        val spanSemi = (hi - lo).coerceAtLeast(8).toFloat()
        val rowH = laneH / (spanSemi + 1f)

        fun yForMidi(midi: Float): Float = topPad + (hi - midi + 0.5f) * rowH
        fun xForTime(t: Double): Float = nowX + ((t - songTime) * pps).toFloat()

        // Background
        drawRect(LaneBgDark, Offset.Zero, Size(w, h))

        // Horizontal piano-roll semitone stripes
        for (m in lo..hi) {
            val yTop = topPad + (hi - m) * rowH
            val black = isBlackKey(m)
            drawRect(if (black) LaneBlackKey else LaneWhiteKey, Offset(gutterW, yTop), Size(w - gutterW, rowH))
            val isC = ((m % 12) + 12) % 12 == 0
            drawLine(
                Color.White.copy(alpha = if (isC) 0.16f else 0.05f),
                Offset(gutterW, yTop + rowH),
                Offset(w, yTop + rowH),
                if (isC) 1.2.dp.toPx() else 0.8.dp.toPx(),
            )
        }

        val tMin = songTime - (nowX - gutterW) / pps - 0.5
        val tMax = songTime + (w - nowX) / pps + 0.5

        // Helper to find active target note at practice time t
        fun activeNoteAt(t: Double): VocalNote? {
            for (n in notes) {
                val nt = n.t / speed
                val nd = n.dur / speed
                if (t >= nt - 0.08 && t <= nt + nd + 0.05) return n
            }
            return null
        }

        val reviewing = onScrubBy != null
        val latest = if (reviewing) frames.lastOrNull { it.songTime <= songTime && it.songTime >= songTime - .15 }
            else frames.lastOrNull()

        // Target vocal bars
        clipRect(gutterW, topPad, w, h - botPad) {
            val barH = (rowH * 0.82f).coerceIn(14.dp.toPx(), 34.dp.toPx())
            for ((idx, n) in notes.withIndex()) {
                val nt = n.t / speed
                val nd = n.dur / speed
                if (nt + nd < tMin || nt > tMax) continue
                val x0 = xForTime(nt)
                val x1 = xForTime(nt + nd).coerceAtLeast(x0 + 18.dp.toPx())
                val cy = yForMidi(n.midi.toFloat())
                val top = cy - barH / 2f
                val radius = CornerRadius(barH / 2f)
                val isWaitingHere = idx == waitingIndex
                val isActive = songTime >= nt && songTime <= nt + nd

                // Check if currently singing this note in tune
                val singingInTune = isActive && !n.listenOnly && latest != null && latest.voiced &&
                    abs(VocalCoach.signedCentsError(latest.midi, n.midi, octaveFlexible)) <= VocalCoach.IN_TUNE_CENTS

                val baseColor = when {
                    n.listenOnly -> NoteListen.copy(alpha = 0.72f)
                    singingInTune -> NoteHit
                    isWaitingHere -> MuColors.cyan
                    else -> NoteSing
                }
                drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(x0, top + 2.dp.toPx()), Size(x1 - x0, barH), radius)
                drawRoundRect(baseColor, Offset(x0, top), Size(x1 - x0, barH), radius)
                if (isWaitingHere || singingInTune) {
                    drawRoundRect(Color.White.copy(alpha = 0.9f), Offset(x0, top), Size(x1 - x0, barH), radius, style = Stroke(2.2.dp.toPx()))
                }

                // Dim already-passed section slightly (only for non-waiting notes)
                val playedTo = nowX.coerceIn(x0, x1)
                if (playedTo - x0 > 1f && !isWaitingHere && !n.listenOnly) {
                    clipRect(x0, top, playedTo, top + barH) {
                        drawRoundRect(Color.Black.copy(alpha = 0.30f), Offset(x0, top), Size(x1 - x0, barH), radius)
                    }
                }

                // Lyric / solfege text inside the bar
                val label = lyricLayouts[n.lyric.ifEmpty { Notes.midiName(n.midi) }]
                if (label != null && x1 - x0 > 24.dp.toPx()) {
                    clipRect(x0 + 6.dp.toPx(), top, x1 - 4.dp.toPx(), top + barH) {
                        drawText(label, topLeft = Offset(x0 + 10.dp.toPx(), cy - label.size.height / 2f))
                    }
                }
            }

            // Continuous painted pitch trail from mic VocalFrames
            var prevX = Float.NaN
            var prevY = Float.NaN
            var prevT = -1e9
            val traceEnd = if (reviewing) tMax else songTime + .15
            for (f in frames) {
                if (f.songTime < tMin - 0.1 || f.songTime > traceEnd) continue
                if (!f.voiced || f.midi <= 0f) {
                    prevX = Float.NaN
                    continue
                }
                val target = activeNoteAt(f.songTime.toDouble())
                // Display pitch folded to target octave when octaveFlexible is on so trail aligns cleanly with bars
                var displayMidi = f.midi
                if (octaveFlexible && target != null) {
                    while (displayMidi - target.midi > 6f) displayMidi -= 12f
                    while (displayMidi - target.midi < -6f) displayMidi += 12f
                }
                val fx = xForTime(f.songTime.toDouble())
                val fy = yForMidi(displayMidi).coerceIn(topPad + 4f, h - botPad - 4f)
                val segColor = when {
                    target == null || target.listenOnly -> Color.White.copy(alpha = 0.7f)
                    else -> {
                        val err = abs(VocalCoach.signedCentsError(f.midi, target.midi, octaveFlexible))
                        when {
                            err <= VocalCoach.IN_TUNE_CENTS -> NoteHit
                            err <= VocalCoach.CLOSE_CENTS -> NoteClose
                            else -> NoteOff
                        }
                    }
                }
                if (!prevX.isNaN() && f.songTime - prevT < 0.08 && abs(fy - prevY) < rowH * 4.5f) {
                    drawLine(segColor.copy(alpha = 0.35f), Offset(prevX, prevY), Offset(fx, fy), 9.dp.toPx(), StrokeCap.Round)
                    drawLine(segColor, Offset(prevX, prevY), Offset(fx, fy), 4.dp.toPx(), StrokeCap.Round)
                } else {
                    drawCircle(segColor, 3.dp.toPx(), Offset(fx, fy))
                }
                prevX = fx; prevY = fy; prevT = f.songTime.toDouble()
            }
        }

        // Playhead vertical line
        val headColor = if (waitingIndex != null) MuColors.cyan else Color.White
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, headColor.copy(alpha = 0.22f), Color.Transparent),
                startX = nowX - 14.dp.toPx(),
                endX = nowX + 14.dp.toPx(),
            ),
            Offset(nowX - 14.dp.toPx(), topPad),
            Size(28.dp.toPx(), laneH),
        )
        drawLine(headColor.copy(alpha = 0.92f), Offset(nowX, topPad), Offset(nowX, h - botPad), 2.8.dp.toPx(), StrokeCap.Round)

        // Glowing live voice cursor right on the playhead
        if (latest != null && latest.voiced && latest.midi > 0f && abs(songTime - latest.songTime) < 0.25) {
            val target = activeNoteAt(songTime)
            var displayMidi = latest.midi
            if (octaveFlexible && target != null) {
                while (displayMidi - target.midi > 6f) displayMidi -= 12f
                while (displayMidi - target.midi < -6f) displayMidi += 12f
            }
            val cy = yForMidi(displayMidi).coerceIn(topPad + 6f, h - botPad - 6f)
            val dotCol = when {
                target == null || target.listenOnly -> Color.White
                else -> {
                    val err = abs(VocalCoach.signedCentsError(latest.midi, target.midi, octaveFlexible))
                    when {
                        err <= VocalCoach.IN_TUNE_CENTS -> NoteHit
                        err <= VocalCoach.CLOSE_CENTS -> NoteClose
                        else -> NoteOff
                    }
                }
            }
            drawCircle(dotCol.copy(alpha = 0.35f), 14.dp.toPx(), Offset(nowX, cy))
            drawCircle(Color.White, 8.dp.toPx(), Offset(nowX, cy))
            drawCircle(dotCol, 5.5.dp.toPx(), Offset(nowX, cy))
        }

        // Left piano-note gutter
        drawRect(LaneGutter, Offset(0f, topPad), Size(gutterW, laneH))
        drawLine(Color.White.copy(alpha = 0.20f), Offset(gutterW, topPad), Offset(gutterW, h - botPad), 1.5.dp.toPx())
        // Draw labels every semitone if spacious, else natural notes + C
        val showAll = rowH >= 15.dp.toPx()
        for (m in lo..hi) {
            if (!showAll && isBlackKey(m)) continue
            val layout = noteLabels[m] ?: continue
            val cy = yForMidi(m.toFloat())
            if (cy - layout.size.height / 2f < topPad || cy + layout.size.height / 2f > h - botPad) continue
            drawText(layout, topLeft = Offset((gutterW - layout.size.width) / 2f, cy - layout.size.height / 2f))
        }
    }
}
