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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.theerfan.mu.play.NoteResult
import com.theerfan.mu.play.Judgement
import com.theerfan.mu.play.Kind
import com.theerfan.mu.song.Difficulty
import com.theerfan.mu.song.Song
import com.theerfan.mu.song.SongEvent
import com.theerfan.mu.song.SongNote
import com.theerfan.mu.song.Timing
import com.theerfan.mu.song.cues
import kotlin.math.hypot

private val ResultInk = Color(0xFF151922)
private val Success = Color(0xFF36DE88)
private val TimingAmber = Color(0xFFFFC44F)
private val MissNote = Color(0xFFFF6372)

fun judgementColor(j: Judgement): Color = when (j.result) {
    NoteResult.ON_TIME, NoteResult.MATCHED -> Success
    NoteResult.EARLY, NoteResult.LATE -> TimingAmber
    NoteResult.OCTAVE -> MuColors.partial
    NoteResult.WRONG, NoteResult.MISSED -> MissNote
    NoteResult.EXTRA, NoteResult.SKIPPED -> Color(0xFFBBC2CF)
}

// Correct pitches turn green. Direction and timing are carried by the stamp and label.
private fun scoredFill(j: Judgement) = if (j.kind == Kind.HIT) Success else judgementColor(j)

// Flat charcoal board, bright strings, fret-coloured note capsules.
private val Board = Color(0xFF1F2124)
private val BoardGutter = Color(0xFF15171A)
private val BoardLine = Color(0xFF0E0E0E)
private val FutureDot = Color(0xFFB5B5B5)
private val Tick = Color(0xFFE7FF8A)
private val WoundString = Color(0xFFE5CFA0)
private val PlainString = Color(0xFFF3F5F8)

/** Note colours by fret (open strings grey, then a fixed colour per fret, repeating from 6). */
private val FretColors = listOf(
    Color(0xFF8D9199), Color(0xFFEF762A), Color(0xFFBA48DF), Color(0xFFF3A306), Color(0xFFEC537D), Color(0xFF28A7EA),
)
fun fretColor(fret: Int): Color = if (fret <= 0) FretColors[0] else FretColors[1 + (fret - 1) % (FretColors.size - 1)]

/** Chord blocks, by root pitch class. A is green and D is blue, matching the play-screen design. */
private val ChordPalette = listOf(
    Color(0xFFE24B4B), Color(0xFFE0569A), Color(0xFF2F86D6), Color(0xFF7A45D4),
    Color(0xFFF08A1C), Color(0xFFD4A017), Color(0xFF1AA39A), Color(0xFFE07A28),
    Color(0xFFC43AD0), Color(0xFF5FBF2E), Color(0xFFE05A78), Color(0xFF3AA0E0),
)

private fun chordRoot(name: String?): Int? {
    if (name.isNullOrBlank()) return null
    val n = name.trim()
    val base = when (n[0].uppercaseChar()) {
        'C' -> 0; 'D' -> 2; 'E' -> 4; 'F' -> 5; 'G' -> 7; 'A' -> 9; 'B' -> 11
        else -> return null
    }
    val acc = when {
        n.length > 1 && (n[1] == '#' || n[1] == '♯') -> 1
        n.length > 1 && (n[1] == 'b' || n[1] == '♭') -> -1
        else -> 0
    }
    return (base + acc).mod(12)
}

private fun chordFill(name: String?, midi: Int): Color = ChordPalette[chordRoot(name) ?: (midi.mod(12))]

private fun chordLabel(e: SongEvent): String = Difficulty.chordSymbol(e.chord ?: Difficulty.chordName(e))

/** True when the tab marks an up-strum. Anything else (including a plain chord) is a down-strum. */
private fun strumUp(e: SongEvent): Boolean = e.techNames.any { it == "strum_up" }

/** Brighter, still saturated. Mixing toward white washes the chord color out. */
private fun Color.brighten(by: Float) = Color(
    (red * (1f + by)).coerceAtMost(1f),
    (green * (1f + by)).coerceAtMost(1f),
    (blue * (1f + by)).coerceAtMost(1f),
    alpha,
)
private fun Color.darken(by: Float) = Color(red * (1f - by), green * (1f - by), blue * (1f - by), alpha)

/** One chord on the highway: a solid slab across the board, chevrons fading along the strum. */
private class ChordMark(
    val index: Int,
    val x0: Float, val x1: Float,
    val yTop: Float, val yBot: Float,
    val up: Boolean,
    val color: Color,
    val name: String,
    val fade: Float,
    val judgement: Judgement?,
    val waiting: Boolean,
    val notes: List<SongNote>,
)

/** Seconds of look-ahead the highway aims for. */
const val HIGHWAY_LOOKAHEAD_SEC = 2.2f

/**
 * Face-on Yousician-style fretboard. Notes scroll right to left toward a crisp vertical playhead about a third
 * of the way in. Single notes are fret-coloured capsules along their string; chords are solid blocks across the
 * board with directional strum chevrons and navy fret diagrams floating above. A white ball rides a dotted pitch
 * arc across every event. String 1 (high e) is thinnest on top, string 6 (low E) is thickest on bottom, with
 * tuning labels on the left gutter.
 */
@Composable
fun Highway(
    song: Song, speed: Double, times: DoubleArray, beatTimes: DoubleArray, grid: Timing.Grid, songTime: Double,
    judged: Map<Int, Judgement>, modifier: Modifier = Modifier, waitingIndex: Int? = null, latest: Judgement? = null, preview: Boolean = false,
    onTap: (() -> Unit)? = null, onScrubBy: ((Double) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val resultText = remember(song, latest, measurer) {
        latest?.let {
            measurer.measure(it.resultText(song.events.getOrNull(it.index)?.isChord == true),
                TextStyle(color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold))
        }
    }
    val cues = remember(song) { song.cues() }
    val cueText = remember(cues, measurer) {
        cues.filterNotNull().map { it.label }.distinct().associateWith {
            measurer.measure(it, TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black))
        }
    }
    val fretText = remember(song, measurer) {
        HashMap<Int, TextLayoutResult>().also { m ->
            for (f in song.events.asSequence().flatMap { it.notes }.map { it.fret }.distinct()) m[f] = measurer.measure(
                f.toString(),
                TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold),
            )
        }
    }
    val chordText = remember(song, measurer) {
        song.events.filter { it.notes.size >= 2 }.map { chordLabel(it) }.distinct().associateWith { name ->
            val sp = when { name.length <= 2 -> 30.sp; name.length <= 4 -> 22.sp; else -> 16.sp }
            measurer.measure(name, TextStyle(color = Color.White, fontSize = sp, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic))
        }
    }
    val cardTitle = remember(song, measurer) {
        song.events.map { e ->
            if (e.notes.size < 2) null
            else measurer.measure(chordLabel(e), TextStyle(color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold))
        }
    }
    val fretNums = remember(measurer) {
        val style = TextStyle(color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        (1..24).associateWith { measurer.measure(it.toString(), style) }
    }
    val stringLabels = remember(song, measurer) {
        val style = TextStyle(color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Black)
        song.stringLabels().map { measurer.measure(it, style) }
    }
    val strings = song.stringCount
    val denseGap = remember(times) {
        val gaps = times.toList().zipWithNext { a, b -> b - a }.filter { it > 0.03 }.sorted()
        if (gaps.isEmpty()) 1.0 else gaps[(gaps.size * 0.15).toInt().coerceAtMost(gaps.size - 1)]
    }
    fun Density.playhead(width: Float) = maxOf(width * .32f, 60.dp.toPx())
    fun Density.scrollScale(width: Float) = maxOf(
        ((width - playhead(width)) / HIGHWAY_LOOKAHEAD_SEC).coerceIn(140.dp.toPx(), 300.dp.toPx()),
        (34.dp.toPx() / denseGap).toFloat(),
    ).coerceAtMost(520.dp.toPx())
    Canvas(modifier.chartGestures(onTap, onScrubBy) { scrollScale(it) }.semantics {
        if (resultText != null) {
            contentDescription = resultText.layoutInput.text.text
            liveRegion = LiveRegionMode.Polite
        }
    }) {
        val w = size.width
        val h = size.height
        val bottomGap = 8.dp.toPx()
        // Leave the top of the stage for combo, live feedback, score, tempo slider, and chord diagrams.
        val minTop = if (preview) 25.dp.toPx() else 176.dp.toPx().coerceAtMost(h * .48f)
        val maxBoard = if (preview) h * .84f else h * .62f
        val floor = minOf(strings * 24.dp.toPx(), maxBoard)
        var boardH = (h - bottomGap - minTop).coerceIn(floor, maxBoard)
        var boardTop = h - bottomGap - boardH
        if (boardTop < minTop) {
            boardTop = minTop
            boardH = (h - bottomGap - boardTop).coerceAtLeast(minOf(strings * 20.dp.toPx(), h * 0.42f))
        }
        val boardBottom = boardTop + boardH
        val inset = boardH * 0.045f
        val spacing = (boardH - 2 * inset) / strings
        fun sy(s: Int): Float {
            val c = s.coerceIn(1, strings)
            return boardTop + inset + (c - 1) * spacing + spacing / 2f
        }
        val gutterW = 28.dp.toPx()
        val nowU = playhead(w)
        val pps = scrollScale(w)
        fun u(t: Double) = nowU + ((t - songTime) * pps).toFloat()
        val tMin = songTime - nowU / pps - 0.6
        val tMax = songTime + (w - nowU) / pps + 0.6

        // Fretboard body (slightly darker on the played side left of the playhead)
        drawRect(Board, Offset(0f, boardTop), Size(w, boardH))
        drawRect(Color.Black.copy(alpha = 0.22f), Offset(gutterW, boardTop), Size((nowU - gutterW).coerceAtLeast(0f), boardH))
        drawRect(BoardLine, Offset(0f, boardTop), Size(w, 2.5f))
        drawRect(BoardLine, Offset(0f, boardBottom - 2.5f), Size(w, 2.5f))

        val chords = ArrayList<ChordMark>(8)
        var i = maxOf(0, Timing.firstAtOrAfter(times, tMin - 4.0))
        while (i < times.size && times[i] <= tMax) {
            val e = song.events[i]
            if (e.notes.size >= 2) {
                val dur = e.dur / speed
                val gap = times.getOrElse(i + 1) { times[i] + dur } - times[i]
                val span = maxOf(dur, 0.12).let { if (gap > 0.05) minOf(it, gap * 0.99) else it }
                val x0 = u(times[i])
                val x1 = u(times[i] + span)
                if (x1 > gutterW && x0 < w) {
                    val yTop = boardTop
                    val yBot = boardBottom
                    val j = judged[i]
                    val fill = j?.let(::scoredFill) ?: chordFill(e.chord, e.notes.first().midi)
                    chords += ChordMark(i, x0, x1, yTop, yBot, strumUp(e), fill, chordLabel(e), 1f, j, i == waitingIndex, e.notes)
                }
            }
            i++
        }

        // Beat & bar lines
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.5.dp.toPx()))
        var b = Timing.firstAtOrAfter(beatTimes, tMin)
        while (b < beatTimes.size && beatTimes[b] <= tMax) {
            val x = u(beatTimes[b])
            val bar = grid.beats[b].inBar == 0
            if (x > gutterW && x < w + 2f) {
                drawLine(
                    Color.White.copy(alpha = if (bar) 0.30f else 0.10f),
                    Offset(x, boardTop), Offset(x, boardBottom),
                    if (bar) 1.6.dp.toPx() else 1.dp.toPx(),
                )
                if (bar) {
                    drawLine(Tick, Offset(x, boardTop - 16.dp.toPx()), Offset(x, boardTop), 1.6.dp.toPx(), pathEffect = dash)
                    drawLine(Tick, Offset(x, boardBottom), Offset(x, boardBottom + 8.dp.toPx()), 1.6.dp.toPx(), pathEffect = dash)
                }
            }
            b++
        }

        // Solid chord slabs, clipped out of the left string-label gutter
        clipRect(gutterW, boardTop, w, boardBottom) {
            for (c in chords) drawChordSlab(c, nowU)
        }

        // Guitar strings: string 1 (high e, top) is thinnest; string 6 (low E, bottom) is thickest & bronze-wound.
        for (s in 1..strings) {
            val y = sy(s)
            val thick = (1.05f + (s - 1) * 0.30f).dp.toPx()
            val wound = s >= strings - 2
            val col = (if (wound) WoundString else PlainString).copy(alpha = 0.90f)
            drawLine(col, Offset(gutterW, y), Offset(w, y), thick)
        }

        // Vertical playhead / timing line + string target rings
        val waiting = waitingIndex != null
        val headColor = if (waiting) MuColors.cyan else MuColors.primary
        drawRect(
            Brush.horizontalGradient(
                listOf(Color.Transparent, headColor.copy(alpha = if (waiting) 0.30f else 0.16f), Color.Transparent),
                startX = nowU - 14.dp.toPx(),
                endX = nowU + 14.dp.toPx(),
            ),
            Offset(nowU - 14.dp.toPx(), boardTop),
            Size(28.dp.toPx(), boardH),
        )
        drawLine(headColor.copy(alpha = 0.95f), Offset(nowU, boardTop - 4.dp.toPx()), Offset(nowU, boardBottom + 4.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
        val ringR = (spacing * 0.24f).coerceIn(3.5.dp.toPx(), 7.dp.toPx())
        for (s in 1..strings) {
            val y = sy(s)
            drawCircle(Board, ringR, Offset(nowU, y))
            drawCircle(headColor.copy(alpha = 0.78f), ringR, Offset(nowU, y), style = Stroke(1.6.dp.toPx()))
        }

        // Draw the guide behind the capsules so the dots never obscure a fret.
        val nh = (spacing * 0.96f).coerceAtMost(46.dp.toPx())
        val ball = drawMelody(song, times, songTime, tMin, tMax, pps, ::u, ::sy, boardTop, nh)
        val headW = maxOf(nh * 1.15f, 30.dp.toPx())
        clipRect(gutterW, boardTop - 6.dp.toPx(), w, boardBottom + 6.dp.toPx()) {
            i = maxOf(0, Timing.firstAtOrAfter(times, tMin - 4.0))
            while (i < times.size && times[i] <= tMax) {
                val e = song.events[i]
                val n = e.notes.singleOrNull()
                if (n != null) {
                    val x0 = u(times[i])
                    val dur = e.dur / speed
                    // A quick change of string shouldn't squeeze the fret number.
                    // Only another note on this string or a full chord blocks it.
                    var width = maxOf(headW, (dur * pps).toFloat())
                    val margin = 2.dp.toPx()
                    for (next in i + 1 until times.size) {
                        val gap = ((times[next] - times[i]) * pps).toFloat() - margin
                        if (gap >= width) break
                        if (song.events[next].notes.singleOrNull()?.string == n.string || song.events[next].isChord) {
                            width = gap.coerceAtLeast(14.dp.toPx())
                            break
                        }
                        width = maxOf(headW, gap)
                    }
                    if (x0 + width > gutterW && x0 < w) {
                        drawFret(n, x0, sy(n.string), width, nh, headW, fretText[n.fret],
                            judged[i], i == waitingIndex, nowU)
                    }
                }
                i++
            }
            for (c in chords) {
                val layout = chordText[c.name] ?: continue
                drawChordName(c, layout)
                c.judgement?.let { j ->
                    val r = minOf(nh * 0.42f, (c.x1 - c.x0) * 0.30f)
                    val cx = (c.x0 + c.shear() + r + 4.dp.toPx()).coerceAtLeast(gutterW + r + 3.dp.toPx())
                    if (cx + r < c.x1) drawResultStamp(j, cx, boardTop + r + 6.dp.toPx(), r)
                }
            }
            if (ball != null) drawBall(ball, waiting)
        }

        // Left string-label gutter (nut column) + tuning labels + optional capo badge
        drawRect(BoardGutter, Offset(0f, boardTop), Size(gutterW, boardH))
        drawLine(Color.White.copy(alpha = 0.25f), Offset(gutterW, boardTop), Offset(gutterW, boardBottom), 2.dp.toPx())
        for (s in 1..strings) {
            val layout = stringLabels.getOrNull(s - 1) ?: continue
            val y = sy(s)
            val fit = minOf(1f, spacing * 1.15f / layout.size.height, gutterW * .92f / layout.size.width)
            withTransform({ scale(fit, fit, Offset(gutterW / 2f, y)) }) {
                drawText(layout, topLeft = Offset((gutterW - layout.size.width) / 2f, y - layout.size.height / 2f))
            }
        }


        val cardsBottom = if (cueText.isEmpty()) boardTop else boardTop - 17.dp.toPx()
        if (!preview) drawChordCards(chords, songTime, times, strings, cardTitle, fretNums, cardsBottom, nowU)
        // Labels sit over the destination fret. Never obscure its number or the result stamp.
        var right = gutterW
        i = Timing.firstAtOrAfter(times, tMin)
        while (i < times.size && times[i] <= tMax) {
            val cue = cues[i]
            if (cue != null) {
                val x = u(times[i]) + headW / 2
                val y = boardTop - 12.dp.toPx()
                val layout = cueText.getValue(cue.label)
                val half = layout.size.width / 2f + 5.dp.toPx()
                val left = x - half
                if (left > right && (latest == null || x > nowU + headW)) {
                    val prev = cue.from?.let { u(times[it]) + headW / 2 }
                    if (prev != null && left - prev > 8.dp.toPx()) {
                        val start = Offset(maxOf(prev, gutterW), y + 6.dp.toPx())
                        val end = Offset(left, y)
                        if (cue.slide) {
                            val down = cue.label.endsWith("↘")
                            drawLine(MuColors.cyan, if (down) start.copy(y = y - 5.dp.toPx()) else start,
                                if (down) end.copy(y = y + 5.dp.toPx()) else end, 2.dp.toPx(), StrokeCap.Round)
                        } else {
                            val arc = Path().apply {
                                moveTo(start.x, start.y)
                                quadraticTo((start.x + left) / 2, y - 12.dp.toPx(), left, y)
                            }
                            drawPath(arc, MuColors.cyan, style = Stroke(1.7.dp.toPx()))
                        }
                    }
                    val h0 = layout.size.height + 2.dp.toPx()
                    drawRoundRect(Color(0xF00C3945), Offset(left, y - h0 / 2), Size(half * 2, h0), CornerRadius(5.dp.toPx()))
                    drawText(layout, topLeft = Offset(x - layout.size.width / 2, y - layout.size.height / 2))
                    right = x + half
                }
            }
            i++
        }
        if (latest != null && resultText != null) drawResultLabel(latest, resultText, nowU, boardTop)
    }
}

private fun DrawScope.drawFret(
    note: SongNote, x: Float, y: Float, width: Float, height: Float, headWidth: Float,
    layout: TextLayoutResult?, judgement: Judgement?, waiting: Boolean, now: Float,
) {
    val top = y - height / 2
    val corner = CornerRadius(height / 2)
    val rect = Size(width, height)
    val start = Offset(x, top)
    val fill = judgement?.let(::scoredFill) ?: fretColor(note.fret)
    drawRoundRect(Color.Black.copy(alpha = 0.46f), start + Offset(0f, 2.dp.toPx()), rect, corner)
    if (fill == MissNote) {
        drawRoundRect(Color(0xFF491F2B), start, rect, corner)
        drawRoundRect(MissNote, start, rect, corner, style = Stroke(1.8.dp.toPx()))
    } else drawRoundRect(fill, start, rect, corner)
    clipRect(x, top, x + width, y) {
        drawRoundRect(Color.White.copy(alpha = 0.12f), start, rect, corner)
    }
    if (waiting) {
        drawRoundRect(Color.White, start, rect, corner, style = Stroke(3.dp.toPx()))
    } else if (judgement == null && now > x) {
        clipRect(x, top, minOf(now, x + width), top + height) {
            drawRoundRect(Color.Black.copy(alpha = 0.22f), start, rect, corner)
        }
    }
    val head = minOf(headWidth, width)
    if (layout != null) {
        val scale = minOf(height * 0.99f / layout.size.height, head * 0.82f / layout.size.width)
        withTransform({ translate(x + head / 2, y); scale(scale, scale, Offset.Zero) }) {
            val origin = Offset(-layout.size.width / 2f, -layout.size.height / 2f)
            drawText(layout, color = Color.Black.copy(alpha = 0.48f), topLeft = origin + Offset(0f, 1.3.dp.toPx()))
            drawText(layout, topLeft = origin)
        }
    }
    if (judgement != null) {
        val r = minOf(height * 0.37f, (width - head - 3.dp.toPx()) / 2)
        if (r >= 5.dp.toPx()) drawResultStamp(judgement, x + width - r - height * 0.13f, y, r)
    }
}

// Keep the latest result close to the playhead even after a short note has
// scrolled out of view. Chord diagrams use the space to the right of it.
private fun DrawScope.drawResultLabel(j: Judgement, text: TextLayoutResult, now: Float, boardTop: Float) {
    val h = text.size.height + 12.dp.toPx()
    val w = text.size.width + h + 16.dp.toPx()
    val scale = minOf(1f, (now - 12.dp.toPx()) / w, (boardTop - 10.dp.toPx()) / h)
    if (scale <= 0f) return
    val left = now - w * scale - 6.dp.toPx()
    val top = boardTop - h * scale - 8.dp.toPx()
    withTransform({ translate(left, top); scale(scale, scale, Offset.Zero) }) {
        val radius = CornerRadius(h / 2)
        drawRoundRect(Color.Black.copy(alpha = 0.18f), Offset(0f, 2.dp.toPx()), Size(w, h), radius)
        drawRoundRect(ResultInk, size = Size(w, h), cornerRadius = radius)
        drawResultStamp(j, h / 2, h / 2, h * 0.35f, inverted = true)
        drawText(text, topLeft = Offset(h, (h - text.size.height) / 2f))
    }
}

private fun DrawScope.drawResultStamp(j: Judgement, x: Float, y: Float, r: Float, inverted: Boolean = false) {
    val color = judgementColor(j)
    drawCircle(if (inverted) color else ResultInk, r, Offset(x, y))
    val ink = if (inverted) ResultInk else color
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
        drawLine(ink, Offset(x + x0 * r, y + y0 * r), Offset(x + x1 * r, y + y1 * r), r * 0.20f, StrokeCap.Round)
    }
    when (j.result) {
        NoteResult.ON_TIME, NoteResult.MATCHED -> {
            line(-0.50f, 0f, -0.13f, 0.36f)
            line(-0.13f, 0.36f, 0.52f, -0.36f)
        }
        NoteResult.EARLY, NoteResult.LATE -> {
            val dir = if (j.result == NoteResult.EARLY) -1f else 1f
            line(-0.5f, 0f, 0.5f, 0f)
            line(0.5f * dir, 0f, 0.08f * dir, -0.42f)
            line(0.5f * dir, 0f, 0.08f * dir, 0.42f)
        }
        NoteResult.WRONG, NoteResult.EXTRA, NoteResult.OCTAVE -> {
            line(0f, -0.5f, 0f, 0.04f)
            drawCircle(ink, 0.13f * r, Offset(x, y + 0.46f * r))
        }
        NoteResult.MISSED, NoteResult.SKIPPED -> {
            line(-0.4f, -0.4f, 0.4f, 0.4f)
            line(0.4f, -0.4f, -0.4f, 0.4f)
        }
    }
}

/** How far the top edge shifts right. The slab reads as lying on the board. */
private fun ChordMark.shear(): Float = (yBot - yTop).coerceAtLeast(1f) * 0.055f

/** Parallelogram across the board: the top edge leans right. */
private fun ChordMark.face(): Path {
    val h = (yBot - yTop).coerceAtLeast(1f)
    val shear = shear()
    val taper = minOf(h * 0.035f, (x1 - x0) * 0.05f)
    return Path().apply {
        moveTo(x0, yBot)
        lineTo(x1, yBot)
        lineTo(x1 + shear - taper, yTop)
        lineTo(x0 + shear + taper, yTop)
        close()
    }
}

private fun DrawScope.drawChordSlab(c: ChordMark, nowU: Float) {
    val face = c.face()
    val shear = c.shear()
    val depth = 2.5.dp.toPx()
    val side = Path().apply {
        moveTo(c.x0, c.yBot)
        lineTo(c.x0 + shear, c.yTop)
        lineTo(c.x0 + shear - depth, c.yTop)
        lineTo(c.x0 - depth, c.yBot)
        close()
    }
    // Down-strums brighten toward the low strings. Up-strums brighten toward the high ones.
    val deep = c.color.darken(0.10f)
    val lit = c.color.brighten(0.18f)
    val (top, bot) = if (c.up) lit to deep else deep to lit
    drawPath(side, c.color.darken(0.22f).copy(alpha = c.fade))
    drawPath(
        face,
        Brush.verticalGradient(
            listOf(top.copy(alpha = c.fade), bot.copy(alpha = c.fade)),
            startY = c.yTop,
            endY = c.yBot,
        ),
    )
    clipPath(face) {
        drawStrumTexture(c.x0 - 8f, c.x1 + shear + 8f, c.yTop, c.yBot, c.up, c.color, c.fade)
    }
    if (c.waiting) {
        drawPath(face, Color.White, style = Stroke(3.dp.toPx()))
    } else if (c.judgement != null) {
        drawPath(face, Color.White.copy(alpha = 0.5f), style = Stroke(1.5.dp.toPx()))
    }
    val playedTo = nowU.coerceIn(c.x0, c.x1)
    if (playedTo - c.x0 > 1f && !c.waiting && c.judgement == null) {
        clipRect(c.x0 - depth, c.yTop, playedTo, c.yBot) {
            drawPath(face, Color.Black.copy(alpha = 0.18f * c.fade))
        }
    }
}

/**
 * Wide chevron bands in a lighter shade of the chord itself. They stack down the block and fade along the strum.
 */
private fun DrawScope.drawStrumTexture(
    x0: Float, x1: Float, y0: Float, y1: Float, up: Boolean, color: Color, fade: Float,
) {
    val span = (y1 - y0).coerceAtLeast(1f)
    val width = (x1 - x0).coerceAtLeast(1f)
    val pitch = (span / 4.5f).coerceIn(36.dp.toPx(), 88.dp.toPx())
    val thick = pitch * 0.34f
    val period = (pitch * 1.9f).coerceAtMost(width.coerceAtLeast(1f))
    val amp = minOf(pitch * 0.62f, period * 0.34f)
    val sign = if (up) -1f else 1f
    val lit = color.brighten(0.55f)
    val step = (period / 2f).coerceAtLeast(1f)

    fun ridge(x: Float): Float {
        val p = ((x - x0) % period) / period
        val tri = if (p < 0.5f) p * 2f else (1f - p) * 2f
        return tri * amp * sign
    }

    var y = y0 - amp - thick
    while (y < y1 + amp) {
        val t = (((y + thick * 0.5f) - y0) / span).coerceIn(0f, 1f)
        val along = if (up) 1f - t else t
        val strength = along * along * 0.9f * fade
        if (strength > 0.045f) {
            val band = Color(
                red = color.red + (lit.red - color.red) * strength,
                green = color.green + (lit.green - color.green) * strength,
                blue = color.blue + (lit.blue - color.blue) * strength,
                alpha = fade,
            )
            val xs = ArrayList<Float>(8)
            xs.add(x0)
            var x = x0
            while (x + step < x1 - 0.5f) {
                x += step
                xs.add(x)
            }
            xs.add(x1)
            val path = Path()
            path.moveTo(xs[0], y + ridge(xs[0]))
            for (i in 1 until xs.size) path.lineTo(xs[i], y + ridge(xs[i]))
            for (i in xs.lastIndex downTo 0) path.lineTo(xs[i], y + thick + ridge(xs[i]))
            path.close()
            drawPath(path, band)
        }
        y += pitch
    }
}

private fun DrawScope.drawChordName(c: ChordMark, layout: TextLayoutResult) {
    val face = c.face()
    val h = (c.yBot - c.yTop).coerceAtLeast(1f)
    val shear = c.shear()
    val availH = h * 0.42f
    val availW = (c.x1 - c.x0) * 0.62f
    val sc = minOf(availH / layout.size.height, availW / layout.size.width).coerceIn(0.7f, 2.6f)
    val tx = c.x0 + shear * 0.45f + 18.dp.toPx()
    val ty = (c.yTop + c.yBot) / 2f
    val shadow = Offset(0f, 2.dp.toPx())
    clipPath(face) {
        withTransform({ translate(tx + shadow.x, ty + shadow.y); scale(sc, sc, Offset.Zero) }) {
            drawText(layout, color = Color.Black.copy(alpha = 0.28f * c.fade), topLeft = Offset(0f, -layout.size.height / 2f))
        }
        withTransform({ translate(tx, ty); scale(sc, sc, Offset.Zero) }) {
            drawText(layout, alpha = c.fade, topLeft = Offset(0f, -layout.size.height / 2f))
        }
    }
}

private val CardNavy = Color(0xFF203549)
private val CardGrid = Color(0xFF2A3246)
private val CardGridLine = Color(0xFF585A5F)

/**
 * Up to two shape cards above the board: the chord you're on (or about to play) and the next one.
 * Navy card, name on its own row, dark fretboard inset, open rings and mutes left of the nut/grid.
 */
private fun DrawScope.drawChordCards(
    chords: List<ChordMark>, songTime: Double, times: DoubleArray, stringCount: Int,
    titles: List<TextLayoutResult?>, frets: Map<Int, TextLayoutResult>, boardTop: Float, nowU: Float,
) {
    if (boardTop < 88.dp.toPx() || chords.isEmpty()) return
    val upcoming = chords.filter { c ->
        val start = times[c.index]
        start < songTime + HIGHWAY_LOOKAHEAD_SEC + 0.15 && c.x1 > nowU - 40f
    }.take(2)
    if (upcoming.isEmpty()) return
    // Clear the top HUD row (streak badge, feedback pill, tempo slider, score).
    val reservedTop = if (size.width < 594.dp.toPx()) 140.dp.toPx() else 70.dp.toPx()
    val aboveBoard = 8.dp.toPx()
    val avail = boardTop - reservedTop - aboveBoard
    if (avail < 56.dp.toPx()) return
    val cardH = avail.coerceAtMost(164.dp.toPx())
    val cardTop = boardTop - aboveBoard - cardH
    val cardW = cardH * 1.34f
    val safeL = nowU
    val safeR = size.width - 12.dp.toPx()
    val gap = 10.dp.toPx()
    var prevRight = safeL - gap
    for (c in upcoming) {
        var x = c.x0.coerceIn(safeL, (safeR - cardW).coerceAtLeast(safeL))
        if (x < prevRight + gap) x = prevRight + gap
        if (x + cardW > safeR) break
        val title = titles.getOrNull(c.index)
        drawChordCard(c, title, stringCount, frets, x, cardTop, cardW, cardH)
        prevRight = x + cardW
    }
}

private fun DrawScope.drawChordCard(
    c: ChordMark, title: TextLayoutResult?, stringCount: Int, frets: Map<Int, TextLayoutResult>,
    left: Float, top: Float, cw: Float, ch: Float,
) {
    val r = CornerRadius(16.dp.toPx())
    drawRoundRect(Color.Black.copy(alpha = 0.22f * c.fade), Offset(left, top + 3.dp.toPx()), Size(cw, ch), r)
    drawRoundRect(CardNavy.copy(alpha = c.fade), Offset(left, top), Size(cw, ch), r)
    if (c.waiting) {
        drawRoundRect(MuColors.cyan.copy(alpha = c.fade), Offset(left, top), Size(cw, ch), r, style = Stroke(2.5.dp.toPx()))
    } else if (c.judgement != null) {
        val border = c.color
        drawRoundRect(border.copy(alpha = border.alpha * c.fade), Offset(left, top), Size(cw, ch), r, style = Stroke(2.dp.toPx()))
    }

    val pad = 8.dp.toPx()
    val nameH = title?.size?.height?.toFloat() ?: 16.dp.toPx()
    if (title != null) {
        val maxW = cw - pad * 2f
        val sc = (maxW / title.size.width).coerceAtMost(1f)
        val nameY = top + 6.dp.toPx()
        withTransform({ translate(left + pad, nameY); scale(sc, sc, Offset.Zero) }) {
            drawText(title, alpha = c.fade)
        }
    }

    val gutter = 16.dp.toPx()
    val numH = 14.dp.toPx()
    val gridTop = top + 6.dp.toPx() + nameH + 4.dp.toPx()
    val gridBot = top + ch - 6.dp.toPx() - numH
    val nutX = left + pad + gutter
    val gridRight = left + cw - pad
    if (gridBot - gridTop < 16f || gridRight - nutX < 20f) return

    val gridR = CornerRadius(4.dp.toPx())
    drawRoundRect(CardGrid.copy(alpha = c.fade), Offset(nutX, gridTop), Size(gridRight - nutX, gridBot - gridTop), gridR)

    val fretCount = 5
    val maxFret = c.notes.maxOf { it.fret }
    val minPositive = c.notes.filter { it.fret > 0 }.minOfOrNull { it.fret } ?: 1
    // Always frame the fretted notes cleanly — even if the chord mixes open strings with high frets (> 5)!
    val startFret = when {
        maxFret <= fretCount -> 1
        maxFret - minPositive < fretCount -> minPositive
        else -> (maxFret - fretCount + 1).coerceAtLeast(1)
    }
    val colW = (gridRight - nutX) / fretCount
    val rowSpan = (stringCount - 1).coerceAtLeast(1)
    val insetY = (gridBot - gridTop) * 0.06f
    fun stringY(s: Int) = gridTop + insetY + (s - 1) * (gridBot - gridTop - 2f * insetY) / rowSpan

    val line = CardGridLine.copy(alpha = c.fade)
    for (s in 1..stringCount) {
        val y = stringY(s)
        drawLine(line, Offset(nutX, y), Offset(gridRight, y), 1.35.dp.toPx(), cap = StrokeCap.Butt)
    }
    for (f in 0..fretCount) {
        val x = nutX + f * colW
        val nut = f == 0 && startFret == 1
        drawLine(
            if (nut) Color.White.copy(alpha = c.fade) else line,
            Offset(x, gridTop), Offset(x, gridBot),
            if (nut) 3.2.dp.toPx() else 1.2.dp.toPx(),
            cap = StrokeCap.Butt,
        )
    }
    for (f in 0 until fretCount) {
        val label = frets[startFret + f] ?: continue
        val cx = nutX + (f + 0.5f) * colW
        val sc = (numH / label.size.height).coerceIn(0.8f, 1.15f)
        val numY = gridBot + 2.dp.toPx()
        withTransform({ translate(cx, numY); scale(sc, sc, Offset.Zero) }) {
            drawText(label, alpha = 0.95f * c.fade, topLeft = Offset(-label.size.width / 2f, 0f))
        }
    }

    val played = c.notes.associateBy { it.string }
    val stringGap = (gridBot - gridTop - 2f * insetY) / rowSpan
    val dotR = minOf(colW * 0.42f, stringGap * 0.52f).coerceAtLeast(4.dp.toPx())
    val markR = minOf(gutter * 0.32f, dotR * 0.72f)

    // Draw a barre bar if 2+ strings share the lowest fretted fret with no open strings in between
    val barreStrings = c.notes.filter { it.fret == minPositive && minPositive > 0 }.map { it.string }
    if (barreStrings.size >= 2 && c.notes.none { it.fret == 0 }) {
        val col = minPositive - startFret
        if (col in 0 until fretCount) {
            val cx = nutX + (col + 0.5f) * colW
            val yA = stringY(barreStrings.min())
            val yB = stringY(barreStrings.max())
            drawLine(fretColor(minPositive).copy(alpha = 0.85f * c.fade), Offset(cx, yA), Offset(cx, yB), dotR * 1.55f, cap = StrokeCap.Round)
        }
    }

    for (s in 1..stringCount) {
        val y = stringY(s)
        val n = played[s]
        val mx = nutX - gutter * 0.58f
        when {
            n == null -> drawMutedMark(mx, y, markR, c.fade)
            n.fret == 0 -> drawOpenMark(mx, y, markR, c.fade)
            else -> {
                val col = n.fret - startFret
                if (col in 0 until fretCount) {
                    val cx = nutX + (col + 0.5f) * colW
                    drawCircle(Color.Black.copy(alpha = 0.30f * c.fade), dotR, Offset(cx + 0.6.dp.toPx(), y + 1.1.dp.toPx()))
                    drawCircle(fretColor(n.fret).copy(alpha = c.fade), dotR, Offset(cx, y))
                }
            }
        }
    }
}

private fun DrawScope.drawOpenMark(cx: Float, cy: Float, r: Float, fade: Float) {
    drawCircle(Color.White.copy(alpha = 0.95f * fade), r, Offset(cx, cy), style = Stroke(1.4.dp.toPx()))
}

private fun DrawScope.drawMutedMark(cx: Float, cy: Float, r: Float, fade: Float) {
    val w = 1.6.dp.toPx()
    val col = Color.White.copy(alpha = 0.9f * fade)
    drawLine(col, Offset(cx - r, cy - r), Offset(cx + r, cy + r), w, cap = StrokeCap.Round)
    drawLine(col, Offset(cx - r, cy + r), Offset(cx + r, cy - r), w, cap = StrokeCap.Round)
}

/** Dotted arc across every event (single notes and chords). Travelled dots are white; upcoming dots are grey. */
private fun DrawScope.drawMelody(
    song: Song, times: DoubleArray, songTime: Double, tMin: Double, tMax: Double, pps: Float,
    u: (Double) -> Float, sy: (Int) -> Float, boardTop: Float, noteHeight: Float,
): Offset? {
    // Land at the upper edge so the ball doesn't cover the number on impact.
    fun nodeY(e: SongEvent) = if (e.notes.size == 1) sy(e.notes[0].string) - noteHeight / 2
        else e.notes.map { sy(it.string) }.average().toFloat()

    if (times.isEmpty()) return null
    val start = (Timing.firstAtOrAfter(times, tMin - 1.5) - 1).coerceAtLeast(0)
    val end = (Timing.firstAtOrAfter(times, tMax + 1.5) + 1).coerceAtMost(times.size)
    if (start >= end) return null

    val spacing = 7.5.dp.toPx()
    val dotR = 2.05.dp.toPx()
    var ball: Offset? = null

    // approach arc so the ball is already moving during the count-in, before the first note
    if (start == 0 && songTime < times[0]) {
        val t1 = times[0]
        val t0 = t1 - 1.15
        val y = nodeY(song.events[0])
        val lift = arcLift(1.15f, pps, boardTop, y)
        drawArc(u(t0), y, u(t1), y, lift, t0, t1, songTime, spacing, dotR)
        val s = ((songTime - t0) / (t1 - t0)).toFloat().coerceIn(0f, 1f)
        ball = bezier(u(t0), y, u(t1), y, lift, s)
    }

    for (idx in start until end - 1) {
        val t0 = times[idx]
        val t1 = times[idx + 1]
        if (t1 < tMin - 0.2 || t0 > tMax + 0.2) continue
        val y0 = nodeY(song.events[idx])
        val y1 = nodeY(song.events[idx + 1])
        val gap = (t1 - t0).toFloat().coerceAtLeast(0.05f)
        val lift = arcLift(gap, pps, boardTop, minOf(y0, y1))
        drawArc(u(t0), y0, u(t1), y1, lift, t0, t1, songTime, spacing, dotR)
        if (songTime in t0..t1) {
            val s = ((songTime - t0) / (t1 - t0)).toFloat().coerceIn(0f, 1f)
            ball = bezier(u(t0), y0, u(t1), y1, lift, s)
        }
    }
    if (ball == null && songTime >= times[end - 1]) {
        val last = end - 1
        ball = Offset(u(times[last]), nodeY(song.events[last]))
    }
    return ball
}

private fun DrawScope.drawBall(o: Offset, waiting: Boolean) {
    val ballR = 7.2.dp.toPx()
    val glow = if (waiting) MuColors.cyan else Color.White
    drawCircle(glow.copy(alpha = if (waiting) 0.45f else 0.28f), ballR * 1.8f, o)
    drawCircle(Color.Black.copy(alpha = 0.22f), ballR, o + Offset(0f, 2.dp.toPx()))
    drawCircle(glow, ballR, o)
}

private fun DrawScope.arcLift(gapSec: Float, pps: Float, boardTop: Float, y: Float): Float {
    val wanted = gapSec * pps * 0.36f
    val room = (y - boardTop + 26.dp.toPx()).coerceAtLeast(14.dp.toPx())
    val cap = minOf(boardTop * 0.55f, 88.dp.toPx())
    val hi = minOf(room, cap).coerceAtLeast(14.dp.toPx())
    return wanted.coerceIn(14.dp.toPx(), hi)
}

private fun bezier(x0: Float, y0: Float, x1: Float, y1: Float, lift: Float, t: Float): Offset {
    val cx = (x0 + x1) / 2f
    val cy = minOf(y0, y1) - lift
    val u = 1f - t
    return Offset(u * u * x0 + 2 * u * t * cx + t * t * x1, u * u * y0 + 2 * u * t * cy + t * t * y1)
}

private fun DrawScope.drawArc(
    x0: Float, y0: Float, x1: Float, y1: Float, lift: Float,
    t0: Double, t1: Double, now: Double, spacing: Float, dotR: Float,
) {
    val n = 28
    var px = x0
    var py = y0
    var carry = spacing * 0.5f
    for (step in 1..n) {
        val t = step / n.toFloat()
        val o = bezier(x0, y0, x1, y1, lift, t)
        val dx = o.x - px
        val dy = o.y - py
        val dist = hypot(dx, dy).coerceAtLeast(0.001f)
        var walked = 0f
        while (carry + (dist - walked) >= spacing) {
            val need = spacing - carry
            walked += need
            val f = walked / dist
            val dotT = (step - 1) / n.toFloat() + f / n
            val time = t0 + (t1 - t0) * dotT
            val past = time <= now + 0.02
            drawCircle(if (past) Color.White else FutureDot, if (past) dotR else dotR * 0.85f, Offset(px + dx * f, py + dy * f))
            carry = 0f
        }
        carry += dist - walked
        px = o.x
        py = o.y
    }
}

/** Time ↔ x inside the minimap capsule. Insets by half the height so ticks stay out of the rounded caps. */
internal fun minimapX(t: Double, width: Float, height: Float, end: Double): Float {
    val pad = height / 2f
    val inner = (width - 2 * pad).coerceAtLeast(1f)
    return pad + (t.coerceIn(0.0, end) / end * inner).toFloat()
}

internal fun minimapTime(x: Float, width: Float, height: Float, end: Double): Double {
    val pad = height / 2f
    val inner = (width - 2 * pad).coerceAtLeast(1f)
    return ((x - pad) / inner).coerceIn(0f, 1f) * end
}

/**
 * The whole song as one black capsule of coloured ticks, one per note, taller when the pitch is higher.
 * The stretch already played is dimmed. [times] are at practice speed.
 */
@Composable
fun SongMinimap(song: Song, times: DoubleArray, songTime: Double, endTime: Double, judged: Map<Int, Judgement>, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val end = maxOf(endTime, 1.0)
        val r = CornerRadius(h / 2f)
        drawRoundRect(Color(0xFF121212), cornerRadius = r)
        val padY = 3.5.dp.toPx()
        val innerH = (h - 2 * padY).coerceAtLeast(1f)
        fun x(t: Double) = minimapX(t, w, h, end)
        val nNotes = song.events.sumOf { it.notes.size }.coerceAtLeast(1)
        val innerW = (w - h).coerceAtLeast(1f)   // minimapX insets by half the height on each side
        val bw = (innerW / nNotes * 0.8f).coerceIn(1.3f, 3.5.dp.toPx())
        for (i in times.indices) {
            val e = song.events[i]
            val played = songTime >= 0 && times[i] < songTime
            val j = judged[i]
            val base = if (played && j == null) 0.34f else 1f
            e.notes.forEachIndexed { k, n ->
                val pitch = ((n.midi - 36) / 46f).coerceIn(0f, 1f)
                val bh = innerH * (0.30f + 0.70f * pitch)
                val c = j?.let(::judgementColor) ?: fretColor(n.fret)
                drawRoundRect(
                    c.copy(alpha = base),
                    Offset(x(times[i]) + k * bw * 0.45f, padY + (innerH - bh) / 2f),
                    Size(bw, bh),
                    CornerRadius(bw / 2f),
                )
            }
        }
        drawRoundRect(Color.White.copy(alpha = 0.16f), cornerRadius = r, style = Stroke(1.dp.toPx()))
    }
}
