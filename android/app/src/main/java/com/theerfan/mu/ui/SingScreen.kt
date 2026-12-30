package com.theerfan.mu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.AudioSession
import com.theerfan.mu.audio.BackingPrefs
import com.theerfan.mu.audio.CalibrationStore
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.play.Notes
import com.theerfan.mu.play.ProgressStore
import com.theerfan.mu.play.reviewPosition
import com.theerfan.mu.play.Summary
import com.theerfan.mu.sing.CoachingTip
import com.theerfan.mu.sing.VocalCoach
import com.theerfan.mu.sing.VocalCurriculum
import com.theerfan.mu.sing.VocalExercise
import com.theerfan.mu.sing.VocalFrame
import com.theerfan.mu.sing.VocalPrefs
import com.theerfan.mu.sing.VocalSongAdapter
import com.theerfan.mu.sing.VocalSummary
import com.theerfan.mu.song.SongRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private enum class SingPhase { SETUP, SINGING, REVIEW, PAUSED, RESULTS }

private const val VOCAL_PREROLL_SEC = 3.0

@Composable
fun SingScreen(
    repo: SongRepository,
    exerciseId: String,
    hasMic: Boolean,
    requestMic: () -> Unit,
    onBack: () -> Unit,
    onRangeFinder: () -> Unit,
) {
    val exercise = remember(exerciseId) {
        VocalCurriculum.byId(exerciseId) ?: if (exerciseId.startsWith("vocal:")) {
            val rawId = exerciseId.removePrefix("vocal:")
            repo.get(rawId)?.let { VocalSongAdapter.fromSong(rawId, it) }
        } else null
    }
    when {
        exercise == null -> MuScreen { MuTopBar("Singing", onBack); Text("Could not load this vocal exercise.", Modifier.padding(20.dp), color = MuColors.textDim) }
        !hasMic -> MuScreen { MuTopBar(exercise.title, onBack); MicNeeded(requestMic) }
        else -> SingContent(exercise, onBack, onRangeFinder)
    }
}

@Composable
private fun SingContent(baseExercise: VocalExercise, onBack: () -> Unit, onRangeFinder: () -> Unit) {
    val context = LocalContext.current
    val vprefs = remember { VocalPrefs(context) }
    val progress = remember { ProgressStore(context) }
    val calStore = remember { CalibrationStore(context) }
    val (ready, error) = rememberAudio(true)
    val scope = rememberCoroutineScope()

    val userRange = remember(ready) { vprefs.range() }
    val autoShift = remember(baseExercise, userRange) { userRange.bestTransposeFor(baseExercise) }
    var transpose by remember(baseExercise) { mutableIntStateOf(autoShift) }
    val exercise = remember(baseExercise, transpose) { baseExercise.transposed(transpose) }

    var phase by remember { mutableStateOf(SingPhase.SETUP) }
    var speed by remember { mutableFloatStateOf(1f) }
    val mixPrefs = remember { BackingPrefs(context) }
    var clickVol by remember { mutableFloatStateOf(mixPrefs.metronome()) }
    var bandVol by remember { mutableFloatStateOf(vprefs.bandVolume()) }
    var guideVol by remember { mutableFloatStateOf(vprefs.guideVolume()) }
    var octaveFlexible by remember { mutableStateOf(vprefs.octaveFlexible()) }
    var waitMode by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf<String?>(null) }
    var resumeWaitIndex by remember { mutableStateOf<Int?>(null) }

    var songTime by remember { mutableDoubleStateOf(-3.0) }
    var pos by remember { mutableDoubleStateOf(0.0) }
    var runStart by remember { mutableDoubleStateOf(0.0) }
    var runId by remember { mutableIntStateOf(0) }
    var pauseTarget by remember { mutableStateOf<SingPhase?>(null) }
    var scrubbed by remember { mutableStateOf(false) }
    var waitingIndex by remember { mutableStateOf<Int?>(null) }
    var skipWaitRequested by remember { mutableStateOf(false) }
    var renderedKey by remember { mutableStateOf<List<Any?>?>(null) }
    var playJob by remember { mutableStateOf<Job?>(null) }

    val recordedFrames = remember { mutableStateListOf<VocalFrame>() }
    var summary by remember { mutableStateOf<VocalSummary?>(null) }
    var newBest by remember { mutableStateOf(false) }

    suspend fun ensureAudio(forSpeed: Float): Boolean {
        fun renderKey() = listOf(exercise.id, transpose, forSpeed, AudioSession.sampleRate)
        val key = renderKey()
        if (key == renderedKey) return true
        renderedKey = null
        val generation = NativeAudio.beginBacking()
        preparing = "Preparing piano guide…"
        val sp = forSpeed.toDouble()
        val res = runCatching {
            withContext(Dispatchers.Default) {
                val band = exercise.bandSynth(sp)
                val guide = exercise.guideSynth(sp)
                currentCoroutineContext().ensureActive()
                check(NativeAudio.renderBacking(
                    generation, band.t, band.dur, band.midi, band.vel, band.voice,
                    guide.t, guide.dur, guide.midi, guide.vel, guide.voice,
                    exercise.endTime / sp, VOCAL_PREROLL_SEC,
                    null, 0, sp, 0.0,
                ))
            }
        }
        currentCoroutineContext().ensureActive()
        preparing = null
        if (renderKey() != key || speed != forSpeed) return false
        if (res.isSuccess) renderedKey = key
        return res.isSuccess
    }

    fun startFrom(p100: Double, countInBeats: Int = 4, useSpeed: Float = speed) {
        playJob?.cancel()
        playJob = scope.launch {
            if (!ready) {
                if (phase == SingPhase.SINGING || phase == SingPhase.REVIEW) phase = SingPhase.PAUSED
                return@launch
            }
            if (!ensureAudio(useSpeed)) {
                android.widget.Toast.makeText(context, "Could not prepare audio at this speed", android.widget.Toast.LENGTH_LONG).show()
                if (phase == SingPhase.SINGING || phase == SingPhase.REVIEW) phase = SingPhase.PAUSED
                return@launch
            }
            speed = useSpeed
            val sp = useSpeed.toDouble()
            val t0 = (p100 / sp).coerceIn(0.0, exercise.endTime / sp)
            val beatSec = 60.0 / exercise.bpm / sp
            val clickTimes = DoubleArray(countInBeats) { t0 - (countInBeats - it) * beatSec }
            val accents = BooleanArray(countInBeats) { it == 0 }
            val leadIn = if (countInBeats > 0) countInBeats * beatSec + 0.35 else 0.05
            NativeAudio.setUserOffsetMs(calStore.effective(AudioSession.route))
            NativeAudio.setBackingGains(bandVol, guideVol)
            pauseTarget = null
            waitingIndex = null
            skipWaitRequested = false
            runStart = t0
            songTime = t0 - leadIn
            val muteBefore = if (t0 <= 0.05) -VOCAL_PREROLL_SEC else t0 - 0.02
            if (NativeAudio.startVocal(clickTimes, accents, leadIn - t0, clickVol * .5f, muteBefore, withBacking = true)) {
                // Leave the recorded trace intact throughout review. Replace the
                // replayed tail only once the new take has actually started.
                if (scrubbed && phase != SingPhase.SINGING) {
                    val kept = recordedFrames.filter { it.songTime < t0 }
                    recordedFrames.clear()
                    recordedFrames.addAll(kept)
                }
                phase = SingPhase.SINGING
                runId++
            } else {
                NativeAudio.stopAll()
                android.widget.Toast.makeText(context, "Playback failed. Check your audio connection.", android.widget.Toast.LENGTH_LONG).show()
                if (phase == SingPhase.SINGING || phase == SingPhase.REVIEW) phase = SingPhase.PAUSED
            }
        }
    }

    fun finishAndCoach() {
        playJob?.cancel()
        preparing = null
        NativeAudio.stopAll()
        waitingIndex = null
        val sp = speed.toDouble()
        // Normalize frame times back to 100% score time for analysis
        val normFrames = recordedFrames.map { it.copy(songTime = (it.songTime * sp).toFloat()) }
        val res = VocalCoach.analyzeSession(exercise.notes, normFrames, octaveFlexible)
        summary = res
        val scoreSummary = Summary(
            total = res.notesTotal, perfect = res.notesHit, good = 0, ok = 0, partial = 0,
            wrong = (res.notesTotal - res.notesHit).coerceAtLeast(0), miss = 0, extra = 0,
            score = res.scorePct * maxOf(1, res.notesTotal), maxScore = 100 * maxOf(1, res.notesTotal),
            bestStreak = res.notesHit, timing = null, chordHits = 0, chordTotal = 0,
        )
        newBest = !scrubbed && progress.record(exercise.id, scoreSummary)
        phase = SingPhase.RESULTS
    }

    LaunchedEffect(ready) {
        if (!ready) { playJob?.cancel(); preparing = null }
        if (!ready && phase == SingPhase.REVIEW) phase = SingPhase.PAUSED
        if (!ready && phase == SingPhase.SINGING) {
            pos = (maxOf(songTime, runStart) * speed).coerceIn(0.0, exercise.endTime)
            waitingIndex = null
            NativeAudio.stopAll()
            phase = SingPhase.PAUSED
        } else if (ready) {
            renderedKey = null
        }
    }

    LaunchedEffect(runId, ready) {
        if (!ready || phase != SingPhase.SINGING) return@LaunchedEffect
        val sp = speed.toDouble()
        val end = exercise.endTime / sp + 0.8
        val pollBuf = FloatArray(64 * VocalFrame.FLOATS)
        var nextWaitIdx = resumeWaitIndex ?: exercise.notes.indexOfFirst { !it.listenOnly && it.t / sp >= runStart - 0.05 }
        resumeWaitIndex = null
        if (nextWaitIdx < 0) nextWaitIdx = exercise.notes.size

        var outcome: String
        while (true) {
            withFrameNanos { }
            songTime = NativeAudio.songTime()
            val n = NativeAudio.pollVocal(pollBuf)
            if (n > 0) {
                val batch = VocalFrame.unpack(pollBuf, n)
                recordedFrames.addAll(batch)
                if (recordedFrames.size > 20_000) recordedFrames.subList(0, recordedFrames.size - 20_000).clear()
            }

            if (pauseTarget != null) { outcome = "pause"; break }

            // Vocal Wait Mode: pause at each singable note until the singer matches and holds it cleanly for ~0.28s
            if (waitMode && nextWaitIdx < exercise.notes.size) {
                while (nextWaitIdx < exercise.notes.size && exercise.notes[nextWaitIdx].listenOnly) nextWaitIdx++
                if (nextWaitIdx < exercise.notes.size) {
                    val target = exercise.notes[nextWaitIdx]
                    val targetT = target.t / sp
                    if (songTime >= targetT + 0.06) {
                        // Did the singer already hit it right on time?
                        val alreadyHit = recordedFrames.takeLast(12).count { f ->
                            f.songTime >= targetT - 0.08 && f.voiced &&
                                abs(VocalCoach.signedCentsError(f.midi, target.midi, octaveFlexible)) <= VocalCoach.IN_TUNE_CENTS
                        } >= 4
                        if (alreadyHit) {
                            nextWaitIdx++
                        } else {
                            // Hold at targetT, play a gentle reference tone, and listen continuously!
                            songTime = targetT
                            waitingIndex = nextWaitIdx
                            skipWaitRequested = false
                            NativeAudio.startVocal(DoubleArray(0), BooleanArray(0), 0.0, 0f, 0.0, withBacking = false)
                            NativeAudio.playTone(Notes.midiToHz(target.midi.toDouble()).toFloat(), 0.7f, 0.35f)
                            var holdFrames = 0
                            var waitOutcome: String? = null
                            while (true) {
                                withFrameNanos { }
                                if (pauseTarget != null) { waitOutcome = "pause"; break }
                                if (skipWaitRequested) { skipWaitRequested = false; waitOutcome = "resume"; break }
                                val wn = NativeAudio.pollVocal(pollBuf)
                                if (wn > 0) {
                                    val wBatch = VocalFrame.unpack(pollBuf, wn)
                                    for (wf in wBatch) {
                                        val pinned = wf.copy(songTime = targetT.toFloat())
                                        recordedFrames.add(pinned)
                                        if (recordedFrames.size > 20_000) recordedFrames.subList(0, 256).clear()
                                        if (wf.voiced && abs(VocalCoach.signedCentsError(wf.midi, target.midi, octaveFlexible)) <= VocalCoach.IN_TUNE_CENTS) {
                                            holdFrames++
                                            if (holdFrames >= 12) { waitOutcome = "resume"; break } // ~200 ms steady hold
                                        } else if (holdFrames > 0) {
                                            holdFrames = (holdFrames - 1).coerceAtLeast(0)
                                        }
                                    }
                                    if (waitOutcome != null) break
                                }
                            }
                            waitingIndex = null
                            if (waitOutcome == "pause") { outcome = "pause"; break }
                            nextWaitIdx++
                            if (nextWaitIdx >= exercise.notes.size) { outcome = "end"; break }
                            // Smoothly resume scrolling from just past this note
                            val resumeP100 = (target.t + minOf(target.dur * 0.5, 0.3)).coerceAtMost(exercise.endTime)
                            // A short note can still be inside the 50 ms seek tolerance. Never wait for it twice.
                            resumeWaitIndex = nextWaitIdx
                            startFrom(resumeP100, countInBeats = 0)
                            return@LaunchedEffect
                        }
                    }
                }
            }

            outcome = when {
                songTime > end -> "end"
                else -> continue
            }
            break
        }

        NativeAudio.stopAll()
        if (outcome == "end") finishAndCoach()
        else {
            pos = (maxOf(songTime, runStart) * sp).coerceIn(0.0, exercise.endTime)
            songTime = pos / speed
            phase = pauseTarget ?: SingPhase.PAUSED
            pauseTarget = null
        }
    }

    fun pause(destination: SingPhase) {
        if (phase == SingPhase.SINGING && preparing == null) {
            pauseTarget = destination
        } else {
            playJob?.cancel()
            preparing = null
            phase = destination
        }
    }
    BackHandler(enabled = phase == SingPhase.SINGING || phase == SingPhase.REVIEW) { pause(SingPhase.PAUSED) }
    BackHandler(enabled = phase == SingPhase.PAUSED) { finishAndCoach() }

    when (phase) {
        SingPhase.SETUP -> MuScreen {
            SingSetup(
                exercise = exercise,
                userRange = userRange,
                rangeCalibrated = vprefs.rangeCalibrated,
                transpose = transpose,
                onTranspose = { transpose = it.coerceIn(-18, 18); renderedKey = null },
                speed = speed,
                onSpeed = { speed = it },
                waitMode = waitMode,
                onWaitMode = { waitMode = it },
                octaveFlexible = octaveFlexible,
                onOctaveFlexible = { octaveFlexible = it; vprefs.setOctaveFlexible(it) },
                guideVol = guideVol,
                onGuideVol = { guideVol = it; vprefs.setGuideVolume(it) },
                best = progress.best(exercise.id),
                ready = ready,
                error = error,
                preparing = preparing,
                onHearFirst = {
                    val m = exercise.notes.firstOrNull()?.midi ?: 60
                    NativeAudio.playTone(Notes.midiToHz(m.toDouble()).toFloat(), 1.0f, 0.4f)
                },
                onRangeFinder = onRangeFinder,
                onStart = {
                    recordedFrames.clear()
                    scrubbed = false
                    summary = null
                    pos = 0.0
                    startFrom(0.0, countInBeats = 4)
                },
                onBack = onBack,
            )
        }
        SingPhase.SINGING, SingPhase.REVIEW, SingPhase.PAUSED -> {
            KeepScreenOn()
            val reviewing = phase == SingPhase.REVIEW
            val paused = phase != SingPhase.SINGING
            val shown = if (paused) pos / speed else songTime
            val activeNote = exercise.notes.firstOrNull { n ->
                val nt = n.t / speed; val nd = n.dur / speed
                shown >= nt - 0.05 && shown <= nt + nd + 0.05
            } ?: waitingIndex?.let { exercise.notes.getOrNull(it) }
            val latestFrame = recordedFrames.lastOrNull()?.takeIf { abs(shown - it.songTime) < 0.35 || waitingIndex != null }
            val cue = VocalCoach.liveCue(activeNote, latestFrame, octaveFlexible)
            val safe = WindowInsets.safeDrawing

            Box(Modifier.fillMaxSize().background(Color(0xFF0F1218))) {
                PitchLane(
                    notes = exercise.notes,
                    speed = speed.toDouble(),
                    songTime = shown,
                    frames = recordedFrames,
                    minMidi = exercise.minMidi,
                    maxMidi = exercise.maxMidi,
                    octaveFlexible = octaveFlexible,
                    waitingIndex = waitingIndex,
                    modifier = Modifier.fillMaxSize(),
                    onTap = when {
                        !paused -> ({ pause(SingPhase.REVIEW) })
                        reviewing && preparing == null -> ({ startFrom(pos, countInBeats = 0) })
                        else -> null
                    },
                    onScrubBy = if (reviewing && preparing == null) { delta ->
                        val next = reviewPosition(pos, delta, speed, exercise.endTime)
                        if (next != pos) scrubbed = true
                        pos = next
                    } else null,
                )

                // Count-in overlay
                if (!paused && preparing == null && waitingIndex == null && shown < runStart) {
                    val beatSec = 60.0 / exercise.bpm / speed
                    val n = ceil((runStart - shown) / beatSec).toInt().coerceAtLeast(1)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(if (n > 8) "…" else "$n", color = Color.White, fontSize = 84.sp, fontWeight = FontWeight.Black)
                    }
                }

                // Preparing overlay
                if (preparing != null && (!paused || reviewing)) {
                    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 3.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(preparing!!, color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                val toolbar = Modifier.fillMaxWidth()
                    .windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                if (reviewing) {
                    BoxWithConstraints(toolbar) {
                        ReviewHeader(shown, exercise.endTime / speed, { pause(SingPhase.PAUSED) }, compact = maxWidth < 540.dp)
                    }
                } else if (!paused) BoxWithConstraints(toolbar) {
                    val wide = maxWidth >= 680.dp
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (wide) Column(Modifier.weight(1f)) {
                            Text(exercise.title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${Notes.midiName(exercise.minMidi)}–${Notes.midiName(exercise.maxMidi)} · ${(speed * 100).roundToInt()}%", color = MuColors.textDim, fontSize = 11.sp)
                        }

                        // Live Vocal Coach Pill
                        val pillColor = when {
                            activeNote?.listenOnly == true -> MuColors.accent
                            cue.inTune -> MuColors.perfect
                            cue.close -> MuColors.ok
                            cue.direction != 0 -> MuColors.wrong
                            else -> MuColors.cyan
                        }
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(50))
                                .background(Color(0xEE141822))
                                .border(1.5.dp, pillColor.copy(alpha = 0.85f), RoundedCornerShape(50))
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(pillColor))
                            Spacer(Modifier.width(8.dp))
                            Text(cue.text, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }

                        if (waitingIndex != null && activeNote != null) {
                            Spacer(Modifier.width(8.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(MuColors.accent).clickable {
                                    NativeAudio.playTone(Notes.midiToHz(activeNote.midi.toDouble()).toFloat(), 0.8f, 0.4f)
                                }.padding(horizontal = 12.dp, vertical = 7.dp),
                            ) { Text("HEAR", color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp) }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(Color(0xCC2A3040)).clickable { skipWaitRequested = true }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            ) { Text("SKIP", color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp) }
                        }
                        if (wide) {
                            Spacer(Modifier.width(12.dp))
                            Text("${clock(shown)} / ${clock(exercise.endTime / speed)}", color = MuColors.textDim, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        PauseMenuButton({ pause(SingPhase.PAUSED) }, compact = !wide)
                    }
                }

                // Pause Overlay
                if (phase == SingPhase.PAUSED) {
                    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).padding(16.dp), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.widthIn(max = 460.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xF512151C))
                                .border(1.dp, MuColors.stroke, RoundedCornerShape(24.dp)).verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (error != null) Banner(error, MuColors.wrong, action = "Audio", onAction = LocalOpenAudio.current ?: {})
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Review", color = MuColors.cyan, fontWeight = FontWeight.Bold, modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp)).background(MuColors.surfaceHi)
                                        .clickable { pause(SingPhase.REVIEW) }.padding(horizontal = 14.dp, vertical = 9.dp))
                                    Text(exercise.title, color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                                }
                                ChunkyButton("Resume", { startFrom(pos, countInBeats = 2) }, Modifier.width(150.dp), icon = Icons.Filled.PlayArrow, height = 50.dp)
                            }
                            Column {
                                MixLevel("Backing", bandVol) { bandVol = it; vprefs.setBandVolume(it) }
                                MixLevel("Piano guide", guideVol) { guideVol = it; vprefs.setGuideVolume(it) }
                                MixLevel("Metronome", clickVol) { clickVol = it; mixPrefs.setMetronome(it) }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Wait Mode (hold until in tune)", color = MuColors.textDim, modifier = Modifier.weight(1f))
                                Switch(checked = waitMode, onCheckedChange = { waitMode = it })
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Octave-flexible matching", color = MuColors.textDim, modifier = Modifier.weight(1f))
                                Switch(checked = octaveFlexible, onCheckedChange = { octaveFlexible = it; vprefs.setOctaveFlexible(it) })
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(MuColors.surfaceHi).clickable {
                                    recordedFrames.clear(); scrubbed = false; pos = 0.0; startFrom(0.0, countInBeats = 4)
                                }.padding(horizontal = 14.dp, vertical = 10.dp)) { Text("RESTART", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(MuColors.surfaceHi).clickable { finishAndCoach() }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)) { Text("COACH REPORT", color = MuColors.cyan, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                                Spacer(Modifier.weight(1f))
                                Box(Modifier.clip(RoundedCornerShape(12.dp)).clickable { NativeAudio.stopAll(); onBack() }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)) { Text("QUIT", color = MuColors.wrong, fontWeight = FontWeight.Bold, fontSize = 13.sp) }
                            }
                        }
                    }
                }
            }
        }
        SingPhase.RESULTS -> MuScreen {
            SingResults(
                exercise = exercise,
                summary = summary,
                newBest = newBest,
                onRetry = { phase = SingPhase.SETUP },
                onBack = onBack,
            )
        }
    }
}

@Composable
private fun SingSetup(
    exercise: VocalExercise,
    userRange: com.theerfan.mu.sing.VocalRange,
    rangeCalibrated: Boolean,
    transpose: Int,
    onTranspose: (Int) -> Unit,
    speed: Float,
    onSpeed: (Float) -> Unit,
    waitMode: Boolean,
    onWaitMode: (Boolean) -> Unit,
    octaveFlexible: Boolean,
    onOctaveFlexible: (Boolean) -> Unit,
    guideVol: Float,
    onGuideVol: (Float) -> Unit,
    best: ProgressStore.Best?,
    ready: Boolean,
    error: String?,
    preparing: String?,
    onHearFirst: () -> Unit,
    onRangeFinder: () -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    MuTopBar("", onBack)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(exercise.title, size = 84.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Pill(exercise.category.label.uppercase(), MuColors.pink, MuColors.pink.copy(alpha = 0.16f))
                Spacer(Modifier.height(6.dp))
                Text(exercise.title, style = MaterialTheme.typography.headlineSmall, color = MuColors.text)
                Text(exercise.subtitle, color = MuColors.textDim, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Lv ${exercise.level}", levelColor(exercise.level), levelColor(exercise.level).copy(alpha = 0.14f))
                    Pill(durationText(exercise.endTime))
                    best?.let { Pill("Best ${it.pct}%", MuColors.star, MuColors.star.copy(alpha = 0.14f)) }
                }
            }
        }

        if (exercise.coachingFocus.isNotEmpty()) {
            MuCard(Modifier.fillMaxWidth()) {
                Text("COACH'S FOCUS", style = OverlineStyle.copy(color = MuColors.cyan))
                Spacer(Modifier.height(4.dp))
                Text(exercise.coachingFocus, color = MuColors.textDim, style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (!rangeCalibrated) {
            Banner("Set your vocal range once so every lesson automatically fits your voice.", MuColors.pink, action = "Find range", onAction = onRangeFinder)
        }

        // Key & Range Fit Card
        val fits = userRange.fits(exercise)
        MuCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("KEY & VOCAL RANGE", style = OverlineStyle)
                    Text("${Notes.midiName(exercise.minMidi)} – ${Notes.midiName(exercise.maxMidi)}", style = MaterialTheme.typography.titleLarge, color = MuColors.text)
                    Text(
                        if (fits) "Fits your ${userRange.voiceTypeLabel} range (${userRange.label}) ✓"
                        else "Outside your ${userRange.label} range — transpose to fit comfortably",
                        color = if (fits) MuColors.primary else MuColors.ok,
                        fontSize = 12.sp,
                    )
                }
                Box(Modifier.clip(RoundedCornerShape(12.dp)).background(MuColors.accent.copy(alpha = 0.2f))
                    .border(1.dp, MuColors.accent.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .clickable(enabled = ready, onClick = onHearFirst).padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("HEAR NOTE", color = MuColors.accent, fontWeight = FontWeight.Black, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Transpose", color = MuColors.textDim, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable { onTranspose(transpose - 1) }, contentAlignment = Alignment.Center) {
                    Text("−", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                }
                Text(if (transpose == 0) "0 st" else "%+d st".format(transpose), color = Color.White, fontWeight = FontWeight.Black)
                Box(Modifier.size(36.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable { onTranspose(transpose + 1) }, contentAlignment = Alignment.Center) {
                    Text("+", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                }
            }
        }

        // Tempo & Practice Options
        MuCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tempo", style = MaterialTheme.typography.titleMedium, color = MuColors.text, modifier = Modifier.weight(1f))
                Text("${(speed * 100).roundToInt()}%", color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 20.sp)
            }
            Slider(value = speed, onValueChange = { onSpeed((it * 20).roundToInt() / 20f) }, valueRange = 0.6f..1.25f, steps = 12,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = MuColors.pink, inactiveTrackColor = Color(0x22FFFFFF)))
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Piano guide volume", color = MuColors.textDim, modifier = Modifier.width(132.dp), fontSize = 13.sp)
                Slider(value = guideVol, onValueChange = onGuideVol, modifier = Modifier.weight(1f), valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = MuColors.cyan, inactiveTrackColor = Color(0x22FFFFFF)))
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Wait Mode", style = MaterialTheme.typography.titleSmall, color = MuColors.text)
                    Text("Pauses on each note and plays a reference tone until you match it", color = MuColors.textMuted, fontSize = 12.sp)
                }
                Switch(checked = waitMode, onCheckedChange = onWaitMode, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MuColors.cyan))
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Octave-flexible", style = MaterialTheme.typography.titleSmall, color = MuColors.text)
                    Text("Accept singing in any comfortable octave", color = MuColors.textMuted, fontSize = 12.sp)
                }
                Switch(checked = octaveFlexible, onCheckedChange = onOctaveFlexible, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = MuColors.primary))
            }
        }

        if (error != null) Banner(error, MuColors.wrong)
        ChunkyButton(
            text = preparing ?: if (ready) "Start Singing" else if (error != null) "Check audio" else "Starting audio…",
            onClick = onStart,
            modifier = Modifier.fillMaxWidth(),
            color = MuColors.pink,
            lip = Color(0xFFB3326A),
            textColor = Color.White,
            icon = Icons.Filled.PlayArrow,
            enabled = ready && preparing == null,
            height = 64.dp,
        )
    }
}

@Composable
private fun SingResults(
    exercise: VocalExercise,
    summary: VocalSummary?,
    newBest: Boolean,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    MuTopBar("", onBack)
    if (summary == null) { Text("No vocal recording captured.", Modifier.padding(20.dp), color = MuColors.textDim); return }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            when (summary.stars) { 3 -> "Nailed it!"; 2 -> "Great singing!"; 1 -> "Good progress!"; else -> "Keep warming up!" },
            style = MaterialTheme.typography.displaySmall, color = MuColors.text, textAlign = TextAlign.Center,
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 0 until 3) {
                val a = remember { Animatable(0f) }
                LaunchedEffect(summary) { delay(200L + 260L * i); a.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow)) }
                val lit = i < summary.stars
                Icon(Icons.Filled.Star, null, tint = if (lit) MuColors.star else Color(0xFF2A2C30),
                    modifier = Modifier.padding(bottom = if (i == 1) 16.dp else 0.dp).size(if (i == 1) 84.dp else 64.dp).scale(if (lit) a.value else 1f))
            }
        }
        val animScore = remember { Animatable(0f) }
        LaunchedEffect(summary) { animScore.animateTo(summary.scorePct.toFloat(), tween(1100)) }
        Text("${animScore.value.roundToInt()}%", color = MuColors.text, fontSize = 54.sp, fontWeight = FontWeight.Black)
        Text("${summary.notesHit} of ${summary.notesTotal} notes matched · ${exercise.title}", color = MuColors.textMuted, fontSize = 13.sp)
        if (newBest) Pill("NEW PERSONAL BEST", MuColors.star, MuColors.star.copy(alpha = 0.16f), icon = Icons.Filled.Star)

        // 4 vocal sub-scores
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Pitch", "${summary.pitchAccuracyPct}%", Modifier.weight(1f), MuColors.primary)
            StatTile("Stability", "${summary.stabilityPct}%", Modifier.weight(1f), MuColors.cyan)
        }
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile("Timing", "${summary.timingPct}%", Modifier.weight(1f), MuColors.star)
            StatTile("Breath", "${summary.breathPct}%", Modifier.weight(1f), MuColors.pink)
        }

        // Pitch bias scale (FLAT <-> SHARP)
        summary.meanBiasCents?.let { bias ->
            val verdict = when { abs(bias) < 15 -> "Right on pitch center"; bias < 0 -> "Tendency to sing flat"; else -> "Tendency to sing sharp" }
            val col = when { abs(bias) < 15 -> MuColors.perfect; abs(bias) < 35 -> MuColors.ok; else -> MuColors.wrong }
            MuCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("INTONATION CENTER", style = OverlineStyle)
                        Text(verdict, style = MaterialTheme.typography.titleMedium, color = MuColors.text)
                    }
                    Text("%+.0f¢".format(bias), color = col, fontSize = 22.sp, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.height(12.dp))
                Canvas(Modifier.fillMaxWidth().height(26.dp)) {
                    val y = size.height / 2f; val cx = size.width / 2f
                    drawRoundRect(Color(0x1AFFFFFF), Offset(0f, y - 4f), Size(size.width, 8f), CornerRadius(4f))
                    drawRoundRect(MuColors.perfect.copy(alpha = 0.35f), Offset(cx - size.width * 20f / 160f, y - 4f), Size(size.width * 40f / 160f, 8f), CornerRadius(4f))
                    drawLine(Color.White.copy(alpha = 0.6f), Offset(cx, 2f), Offset(cx, size.height - 2f), 2f)
                    val mx = cx + (bias.coerceIn(-80f, 80f) / 80f) * cx
                    drawCircle(col, 10f, Offset(mx, y)); drawCircle(Color.White, 4f, Offset(mx, y))
                }
                Row(Modifier.fillMaxWidth()) {
                    Text("FLAT (LOW)", style = OverlineStyle, modifier = Modifier.weight(1f))
                    Text("SHARP (HIGH)", style = OverlineStyle)
                }
            }
        }

        // Coach's Feedback cards ("What am I doing wrong & what to do")
        if (summary.coachingTips.isNotEmpty()) {
            SectionHeader("Vocal Coach Feedback")
            for (tip in summary.coachingTips) {
                CoachingTipCard(tip)
            }
        }

        ChunkyButton("Sing again", onRetry, Modifier.fillMaxWidth(), color = MuColors.pink, lip = Color(0xFFB3326A), textColor = Color.White, icon = Icons.Filled.Refresh, height = 60.dp)
        ChunkyButton("Back to singing", onBack, Modifier.fillMaxWidth(), color = MuColors.accent, lip = MuColors.accentLip, textColor = Color.White, height = 56.dp)
    }
}

@Composable
private fun CoachingTipCard(tip: CoachingTip) {
    val accent = if (tip.positive) MuColors.primary else MuColors.orange
    MuCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                if (tip.positive) Icon(Icons.Filled.Check, null, tint = accent, modifier = Modifier.size(16.dp))
                else Text("!", color = accent, fontWeight = FontWeight.Black, fontSize = 15.sp)
            }
            Spacer(Modifier.width(10.dp))
            Text(tip.title, style = MaterialTheme.typography.titleMedium, color = accent)
        }
        Spacer(Modifier.height(6.dp))
        Text(tip.detail, color = MuColors.textDim, style = MaterialTheme.typography.bodyMedium)
    }
}
