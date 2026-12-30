package com.theerfan.mu.ui

import android.content.Intent
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.theerfan.mu.audio.AudioDecoder
import com.theerfan.mu.audio.AudioSession
import com.theerfan.mu.audio.BackingBuilder
import com.theerfan.mu.audio.BackingPrefs
import com.theerfan.mu.audio.BandMode
import com.theerfan.mu.audio.CalibrationStore
import com.theerfan.mu.audio.GuideMode
import com.theerfan.mu.audio.NativeAudio
import com.theerfan.mu.audio.SynthNotes
import com.theerfan.mu.play.Grade
import com.theerfan.mu.play.HitTiming
import com.theerfan.mu.play.Judgement
import com.theerfan.mu.play.Kind
import com.theerfan.mu.play.Notes
import com.theerfan.mu.play.Passage
import com.theerfan.mu.play.PassageResult
import com.theerfan.mu.play.PracticeBook
import com.theerfan.mu.play.ProgressStore
import com.theerfan.mu.play.Summary
import com.theerfan.mu.play.feedback
import com.theerfan.mu.play.points
import com.theerfan.mu.play.reviewJudgement
import com.theerfan.mu.play.reviewPosition
import com.theerfan.mu.play.stars
import com.theerfan.mu.play.summarize
import com.theerfan.mu.song.Arrangements
import com.theerfan.mu.song.Difficulty
import com.theerfan.mu.song.DifficultyProfile
import com.theerfan.mu.song.Song
import com.theerfan.mu.song.SongEvent
import com.theerfan.mu.song.SongRepository
import com.theerfan.mu.song.Timing
import com.theerfan.mu.song.Version
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Phase { SETUP, TUNING, PLAYING, REVIEW, PAUSED, RESULTS }

/** Backing tracks start this long before song time 0, so a recording's intro can play during the count-in. */
private const val BACKING_PREROLL_SEC = 4.0

@Composable
fun PlayScreen(repo: SongRepository, songId: String, hasMic: Boolean, requestMic: () -> Unit, onBack: () -> Unit, onCalibrate: () -> Unit) {
    val song = remember(songId) { repo.get(songId) }
    when {
        song == null -> MuScreen { MuTopBar("Song", onBack); Text("Could not load this song.", Modifier.padding(20.dp), color = MuColors.textDim) }
        !hasMic -> MuScreen { MuTopBar(song.title, onBack); MicNeeded(requestMic) }
        else -> PlayContent(song, songId, onBack, onCalibrate)
    }
}

@Composable
private fun PlayContent(base: Song, songId: String, onBack: () -> Unit, onCalibrate: () -> Unit) {
    val context = LocalContext.current
    val versions = remember(base) { Arrangements.versions(base) }
    var versionIdx by rememberSaveable { mutableIntStateOf(versions.lastIndex) }
    val version = versions[versionIdx]
    val song = version.song
    val (ready, error) = rememberAudio(true)
    var phase by remember { mutableStateOf(Phase.SETUP) }
    var speed by rememberSaveable { mutableFloatStateOf(1f) }
    var clickThrough by rememberSaveable { mutableStateOf(true) }
    var waitMode by rememberSaveable { mutableStateOf(false) }
    var autoSpeedUp by rememberSaveable { mutableStateOf(false) }   // optional, OFF by default
    var songTime by remember { mutableDoubleStateOf(-10.0) }
    val judged = remember { mutableStateMapOf<Int, Judgement>() }
    var extraCount by remember { mutableIntStateOf(0) }
    var last by remember { mutableStateOf<Judgement?>(null) }
    // Expire by elapsed time even when Wait mode stops the song clock.
    LaunchedEffect(last) {
        if (last != null) {
            delay(1400)
            last = null
        }
    }
    var streak by remember { mutableIntStateOf(0) }
    var summary by remember { mutableStateOf<Summary?>(null) }
    var finished by remember { mutableStateOf(false) }
    var newBest by remember { mutableStateOf(false) }
    var runId by remember { mutableIntStateOf(0) }
    val store = remember { CalibrationStore(context) }
    val progress = remember { ProgressStore(context) }
    val route = remember(runId, ready) { AudioSession.route }
    val calibrated = store.tap(route) != null || store.loopback(route) != null

    // backing: band (synth or a recording), guide (your part), chosen per song
    val scope = rememberCoroutineScope()
    val bprefs = remember { BackingPrefs(context) }
    var bandMode by remember { mutableStateOf(bprefs.band(songId)) }
    var guideMode by remember { mutableStateOf(bprefs.guide(songId)) }
    var bandVol by remember { mutableFloatStateOf(bprefs.volume(songId)) }
    var guideVol by remember { mutableFloatStateOf(bprefs.guideVolume(songId)) }
    var clickVol by remember { mutableFloatStateOf(bprefs.metronome()) }
    // Monitoring is opt-in for this song and connection only. Keep it live
    // while paused so the guitarist can set the level before resuming.
    val generation = AudioSession.generation
    val inSong = phase == Phase.PLAYING || phase == Phase.REVIEW || phase == Phase.PAUSED
    val canMonitor = ready && route.canMonitor && inSong
    var monitorVol by remember(generation, canMonitor) { mutableFloatStateOf(0f) }
    DisposableEffect(generation, canMonitor) {
        onDispose {
            if (canMonitor && generation == AudioSession.generation) NativeAudio.setMonitorGain(0f)
        }
    }
    var recStart by remember { mutableFloatStateOf(bprefs.recStart(songId)) }
    var recName by remember { mutableStateOf(bprefs.recordingName(songId)) }
    var recPcm by remember { mutableStateOf<AudioDecoder.Pcm?>(null) }
    var preparing by remember { mutableStateOf<String?>(null) }
    var backingError by remember { mutableStateOf<String?>(null) }
    var struggle by remember { mutableFloatStateOf(0f) }
    var renderedKey by remember { mutableStateOf<List<Any?>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null } ?: "Recording"
            bprefs.setRecording(songId, uri, name); recName = name; recPcm = null; renderedKey = null; backingError = null
            bandMode = BandMode.RECORDING; bprefs.set(songId, band = BandMode.RECORDING)
        }
    }

    val times = remember(speed, song) { Timing.expected(song, speed.toDouble()).times }
    val grid = remember(song) { Timing.grid(song) }
    val book = remember(song) { PracticeBook(song, grid) }
    var reviews by remember(song) { mutableStateOf<List<PassageResult>>(emptyList()) }
    var focus by remember(song) { mutableStateOf<Passage?>(null) }
    val beats = remember(grid, speed) { DoubleArray(grid.times.size) { grid.times[it] / speed } }
    var countdown by remember { mutableStateOf<Timing.Countdown?>(null) }
    fun shortCount(pos: Double) = maxOf(2, grid.at(pos).count / 2)

    // ---- the run: positions are score seconds (100 % tempo) so they survive tempo changes
    var pos by remember { mutableDoubleStateOf(0.0) }                 // where the next run starts / where we paused
    var runStart by remember { mutableDoubleStateOf(0.0) }            // practice seconds where the current run begins
    var segBase by remember { mutableIntStateOf(0) }                  // first event index loaded into the scorer
    var segEnd by remember { mutableIntStateOf(0) }                   // exclusive end event index loaded into the scorer
    var loop by remember { mutableStateOf<ClosedFloatingPointRange<Double>?>(null) }
    var practice by remember { mutableStateOf(false) }                // seeked, looped, or wait mode
    var pauseTarget by remember { mutableStateOf<Phase?>(null) }
    var seekTo by remember { mutableStateOf<Double?>(null) }          // a seek made while playing, applied when the run stops
    var restartAt by remember { mutableStateOf<Double?>(null) }       // tempo/reconnect changed while playing: resume here
    var pendingSpeed by remember { mutableStateOf<Float?>(null) }     // applied cleanly once current run exits
    var playJob by remember { mutableStateOf<Job?>(null) }

    // Wait Mode & transient status toast state
    var waitingIndex by remember { mutableStateOf<Int?>(null) }
    var waitHint by remember { mutableStateOf<String?>(null) }
    var skipRequested by remember { mutableStateOf(false) }
    var statusToast by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var statusToastUntilMs by remember { mutableStateOf(0L) }

    fun showToast(msg: String, color: Color, durationMs: Long = 2600L) {
        statusToast = msg to color
        statusToastUntilMs = System.currentTimeMillis() + durationMs
    }

    fun guideGain() = when (guideMode) {
        GuideMode.OFF -> 0f
        GuideMode.ALWAYS -> guideVol
        GuideMode.AUTO -> guideVol * struggle.coerceIn(0f, 1f)
    }
    fun bandGain() = if (bandMode == BandMode.OFF) 0f else bandVol

    /** Renders the backing for the given tempo/version/settings unless already done. False = can't play. */
    suspend fun ensureBacking(forSpeed: Float): Boolean {
        val mode = bandMode
        val offset = recStart
        val cached = recPcm
        val source = if (mode == BandMode.RECORDING) bprefs.recording(songId) else null
        fun renderKey() = listOf(forSpeed, versionIdx, bandMode, recStart, recName, AudioSession.sampleRate)
        val key = renderKey()
        if (key == renderedKey) return true
        renderedKey = null
        val generation = NativeAudio.beginBacking()
        val sp = forSpeed.toDouble()
        preparing = if (bandMode == BandMode.RECORDING && recPcm == null) "Loading recording…" else "Preparing backing…"
        backingError = null
        val result = runCatching {
            withContext(Dispatchers.Default) {
                val pcm = if (mode == BandMode.RECORDING) cached ?: source?.let { AudioDecoder.decode(context, it) } else null
                currentCoroutineContext().ensureActive()
                val band = if (mode == BandMode.SYNTH || (mode == BandMode.RECORDING && pcm == null)) BackingBuilder.band(base, sp) else SynthNotes.of(emptyList())
                val guide = BackingBuilder.guide(song, sp)
                check(NativeAudio.renderBacking(generation, band.t, band.dur, band.midi, band.vel, band.voice, guide.t, guide.dur, guide.midi, guide.vel, guide.voice,
                    grid.end / sp, BACKING_PREROLL_SEC, pcm?.samples, pcm?.rate ?: 0, sp, offset.toDouble())) { "Audio connection changed" }
                pcm
            }
        }
        currentCoroutineContext().ensureActive()
        preparing = null
        if (key != renderKey() || (mode == BandMode.RECORDING && source != bprefs.recording(songId))) return false
        result.onSuccess { if (it != null) recPcm = it; renderedKey = key }
            .onFailure { backingError = "Backing unavailable: ${it.message}"; NativeAudio.setBackingGains(0f, 0f) }
        return result.isSuccess
    }

    /** Starts a run at score position [p100] (loop end or song end stops it) after [countIn] clicks. */
    fun playFrom(p100: Double, countIn: Int = grid.at(p100).count, fromOverride: Int? = null, useSpeed: Float = speed) {
        playJob?.cancel()
        val previousSpeed = speed
        pos = p100
        playJob = scope.launch {
            if (!ready) {
                if (phase == Phase.PLAYING || phase == Phase.REVIEW) phase = Phase.PAUSED
                return@launch
            }
            if (!ensureBacking(useSpeed) || speed != previousSpeed || pos != p100) {
                pendingSpeed = null
                restartAt = null
                if (phase == Phase.PLAYING || phase == Phase.REVIEW) phase = Phase.PAUSED
                return@launch
            }
            speed = useSpeed
            val sp = useSpeed.toDouble()
            val curLoop = loop
            val t0 = (p100 / sp).coerceIn(0.0, grid.end / sp)
            val exp = Timing.expected(song, sp)
            // Backing and the fretboard include lead-in/context bars. The scorer never sees those targets.
            val limit = focus?.until ?: curLoop?.let { Timing.loopEndIndex(exp.times, it.endInclusive / sp) } ?: exp.times.size
            val from = (fromOverride ?: Timing.firstAtOrAfter(exp.times, t0 - 0.0005 / sp)).coerceIn(focus?.first ?: 0, limit)
            val to = limit
            val n0 = exp.counts.take(from).sum()
            val n1 = n0 + exp.counts.slice(from until to).sum()
            NativeAudio.loadSong(exp.times.copyOfRange(from, to), exp.counts.copyOfRange(from, to), exp.midis.copyOfRange(n0, n1))
            segBase = from
            segEnd = to
            val clicks = Timing.clicksFrom(grid, sp, t0, countIn, clickThrough, curLoop?.endInclusive)
            countdown = clicks.countdown
            NativeAudio.setUserOffsetMs(store.effective(AudioSession.route))
            NativeAudio.setBackingGains(bandGain(), guideGain())
            pauseTarget = null; seekTo = null; restartAt = null; pendingSpeed = null
            waitingIndex = null; waitHint = null; skipRequested = false
            runStart = t0
            songTime = t0 - clicks.leadInSec
            // Mute backing before t0 during seek/loop count-ins so the previous bar doesn't bleed into the count-in.
            val muteBefore = if (t0 <= 0.05) -BACKING_PREROLL_SEC else t0 - 0.02
            // The scorer gets a short tail to evaluate the final attack. Silence the next bar during it.
            val muteAfter = curLoop?.let { it.endInclusive / sp } ?: -1.0
            if (NativeAudio.startPlay(clicks.times, clicks.accents, clicks.leadInSec - t0, .5f * clickVol, muteBefore, muteAfter)) {
                if (fromOverride == null) {
                    // A rewind starts a fresh pass. Never pre-colour an upcoming
                    // target or let an old hit skip it in Wait mode.
                    last = null
                    val replayed = judged.keys.filter { it in from until to }
                    if (replayed.isNotEmpty()) {
                        streak = 0
                        extraCount = 0
                        replayed.forEach { judged.remove(it) }
                    }
                }
                phase = Phase.PLAYING
                runId++
            } else {
                NativeAudio.stopAll()
                backingError = "Playback failed. Check your audio connection and try again."
                if (phase == Phase.PLAYING || phase == Phase.REVIEW) phase = Phase.PAUSED
            }
        }
    }

    fun resetStats() {
        judged.clear(); extraCount = 0; last = null; streak = 0
        summary = null; newBest = false; struggle = 0f; waitingIndex = null; waitHint = null
    }

    fun startSong() {
        resetStats()
        practice = waitMode
        loop = null
        focus = null
        pos = 0.0
        phase = Phase.SETUP
        playFrom(0.0)
    }

    fun finishRun(completed: Boolean) {
        playJob?.cancel()
        preparing = null
        NativeAudio.stopAll()
        waitingIndex = null; waitHint = null
        reviews = book.record(judged, speed)
        val isCleanFull = !practice && !waitMode && completed
        val s = if (isCleanFull) summarize(judged.values.toList(), times.size) { song.events[it].isChord }.copy(extra = extraCount)
        else {
            // Practice / Wait / looped / early-stopped run: score deduplicated judged events
            val idx = judged.keys.sorted()
            val remap = idx.withIndex().associate { (k, v) -> v to k }
            val js = idx.map { i -> judged.getValue(i).copy(index = remap.getValue(i)) }
            summarize(js, idx.size) { song.events[idx[it]].isChord }.copy(extra = extraCount)
        }
        finished = isCleanFull
        if (finished) newBest = progress.record(version.progressKey(songId), s)
        summary = s
        phase = Phase.RESULTS
    }

    fun changeSpeed(v: Float) {
        val nv = v.coerceIn(0.4f, 1.5f)
        if (abs(nv - (pendingSpeed ?: speed)) < 0.005f) return
        if (phase == Phase.PLAYING) {
            if (preparing != null) {
                pendingSpeed = nv
                playFrom(pos, countIn = shortCount(pos), useSpeed = nv)
            } else {
                pendingSpeed = nv
                restartAt = maxOf(songTime, runStart) * speed   // applied cleanly once current run loop exits
            }
        } else {
            speed = nv
            songTime = pos / nv
        }
    }

    fun seek(position: Double, delta: Double = 0.0) {
        val p = reviewPosition(position, delta, speed, grid.end, loop)
        if (phase != Phase.PLAYING && p == pos) return
        practice = true
        if (phase == Phase.PLAYING) {
            seekTo = p
            pauseTarget = null
        } else {
            pos = p
            songTime = p / speed
        }
    }

    // Pause cleanly when app goes to background (`ready` drops to false) so audio lifecycle stays consistent.
    LaunchedEffect(ready) {
        if (!ready) { playJob?.cancel(); preparing = null; pendingSpeed = null; restartAt = null }
        if (!ready && phase == Phase.REVIEW) phase = Phase.PAUSED
        if (!ready && phase == Phase.PLAYING) {
            val sp = speed.toDouble()
            pos = (maxOf(songTime, runStart) * sp).coerceIn(0.0, grid.end)
            waitingIndex = null; waitHint = null
            NativeAudio.stopAll()
            phase = Phase.PAUSED
        } else if (ready) {
            renderedKey = null  // ensure backing is valid for the current engine instance
        }
    }

    LaunchedEffect(runId, ready) {
        if (!ready || phase != Phase.PLAYING) return@LaunchedEffect
        val buf = FloatArray(64 * Judgement.FLOATS)
        val waitBuf = FloatArray(7)
        val sp = speed.toDouble(); val tt = times; val base0 = segBase; val endIdx = segEnd
        val curLoop = loop
        val end = grid.end / sp + 1.6
        val loopEnd = curLoop?.let { it.endInclusive / sp }

        fun recordJudgement(j: Judgement) {
            if (j.kind == Kind.EXTRA && focus?.let { songTime * sp < it.start || songTime * sp >= it.end } == true) return
            if (j.kind == Kind.EXTRA) extraCount++
            if (j.kind != Kind.EXTRA && j.index >= 0) judged[j.index] = j
            // Incidental noise should not displace feedback on a scored target.
            if (j.kind != Kind.EXTRA || last == null || last?.kind == Kind.EXTRA) last = j
            streak = if (j.kind == Kind.HIT) streak + 1 else if (j.kind == Kind.EXTRA) streak else 0
            struggle = when (j.kind) {
                Kind.MISS, Kind.WRONG -> struggle + 0.34f
                Kind.HIT -> struggle - 0.25f
                else -> struggle
            }.coerceIn(0f, 1.2f)
        }

        fun apply(js: List<Judgement>, dueBefore: Double = Double.MAX_VALUE) {
            for (j0 in js) {
                // Wait mode never grades a partial, timeout or incidental attack.
                if (waitMode && j0.kind != Kind.HIT) continue
                val j = if (j0.index >= 0) j0.copy(index = j0.index + base0, untimed = waitMode) else j0
                if (j.kind != Kind.EXTRA && j.index >= 0 && tt.getOrElse(j.index) { 0.0 } >= dueBefore) continue
                recordJudgement(j)
            }
        }

        var sentGuide = -1f
        var nextWaitIdx = base0
        var outcome: String
        var waitResumeNextIdx: Int? = null
        var handedToWait = false

        while (true) {
            withFrameNanos { }
            songTime = NativeAudio.songTime()
            val n = NativeAudio.poll(buf)
            if (n > 0) apply(Judgement.unpack(buf, n))
            struggle *= 0.997f
            val g = guideGain()
            if (abs(g - sentGuide) > 0.01f) { NativeAudio.setBackingGains(bandGain(), g); sentGuide = g }

            if (pauseTarget != null || seekTo != null) { outcome = "pause"; break }
            // Wait Mode: if the next unjudged event reaches the playhead without already being hit, pause and listen for it!
            if (waitMode) {
                while (nextWaitIdx < endIdx && judged[nextWaitIdx]?.kind == Kind.HIT) {
                    nextWaitIdx++
                }
                if (nextWaitIdx < endIdx && songTime >= tt[nextWaitIdx] + 0.05) {
                    val idx = nextWaitIdx
                    val targetEvent = song.events[idx]
                    val targetMidis = targetEvent.notes.map { it.midi }.toIntArray()
                    val prevMidis = if (idx > 0) song.events[idx - 1].notes.map { it.midi } else emptyList()
                    val requireAttack = prevMidis == targetMidis.toList()

                    songTime = tt[idx]
                    // Drain any in-flight judgements before switching to Wait Mode
                    val pn = NativeAudio.poll(buf)
                    if (pn > 0) apply(Judgement.unpack(buf, pn), dueBefore = tt[idx] + 0.01)
                    if (judged[idx]?.kind == Kind.HIT) {
                        nextWaitIdx++
                        continue
                    }

                    handedToWait = true
                    waitingIndex = idx
                    waitHint = waitPrompt(targetEvent)
                    skipRequested = false
                    NativeAudio.startWait(targetMidis, requireAttack)

                    var lastSeq = -1f
                    var waitDoneOutcome: String? = null
                    while (true) {
                        withFrameNanos { }
                        if (pauseTarget != null || seekTo != null) { waitDoneOutcome = "pause"; break }
                        if (restartAt != null) { waitDoneOutcome = "tempo"; break }
                        if (skipRequested) {
                            skipRequested = false
                            recordJudgement(Judgement(Kind.MISS, Grade.NONE, idx, 0f, tt[idx].toFloat(), -1, 0f, -1f, -1, -1, untimed = true))
                            waitDoneOutcome = "wait_advance"
                            break
                        }
                        if (NativeAudio.pollWait(waitBuf)) {
                            val seq = waitBuf[6]
                            if (seq != lastSeq) {
                                lastSeq = seq
                                val matched = waitBuf[0] > 0.5f
                                val heard = waitBuf[1] > 0.5f
                                val detMidi = waitBuf[2].toInt()
                                val cents = waitBuf[3]
                                val missPc = waitBuf[4].toInt()
                                val extraPc = waitBuf[5].toInt()
                                if (matched) {
                                    recordJudgement(Judgement(Kind.HIT, Grade.PERFECT, idx, 0f, tt[idx].toFloat(), detMidi, cents, 1f, -1, -1, untimed = true))
                                    waitDoneOutcome = "wait_advance"
                                    break
                                } else if (heard) {
                                    waitHint = waitMismatchHint(targetEvent, detMidi, missPc, extraPc)
                                }
                            }
                        }
                    }
                    waitingIndex = null
                    waitHint = null
                    if (waitDoneOutcome == "wait_advance") {
                        val nextIdx = idx + 1
                        if (curLoop != null && nextIdx >= endIdx) { outcome = "loop"; break }
                        if (nextIdx >= song.events.size) { outcome = "end"; break }
                        waitResumeNextIdx = nextIdx
                        outcome = "wait_resume"
                        break
                    } else {
                        outcome = waitDoneOutcome ?: "pause"
                        break
                    }
                }
            }

            outcome = when {
                restartAt != null -> "tempo"
                loopEnd != null && songTime > loopEnd + 0.45 -> "loop"
                songTime > end -> "end"
                else -> continue
            }
            break
        }

        // The timed scorer still considers the Wait target outstanding. Its finish() would
        // overwrite the final successful match with a Miss at the end of a song or loop.
        if (!handedToWait) {
            val fin = FloatArray(4096 * Judgement.FLOATS)
            val stoppedAt = songTime
            apply(Judgement.unpack(fin, NativeAudio.finishPlay(fin)), if (outcome == "end" || outcome == "loop") Double.MAX_VALUE else stoppedAt)
        }
        NativeAudio.stopAll()

        // The last Wait target has no scrolling tail to show its result.
        if (handedToWait && (outcome == "end" || outcome == "loop")) delay(700)
        if (pauseTarget != null || seekTo != null) outcome = "pause"
        when (outcome) {
            "end" -> finishRun(completed = true)
            "wait_resume" -> {
                val nextIdx = waitResumeNextIdx ?: segEnd
                val prevT = song.events[(nextIdx - 1).coerceAtLeast(0)].t
                playFrom(prevT, countIn = 0, fromOverride = nextIdx)
            }
            "loop" -> {
                val activeLoop = loop
                if (activeLoop == null || focus != null) {
                    finishRun(completed = false)
                } else {
                    practice = true
                    // In Wait mode base0 advances after every match. Score and reset the whole loop.
                    val loopFirst = Timing.firstAtOrAfter(tt, (activeLoop.start - 0.0005) / sp).coerceAtMost(endIdx)
                    reviews = book.record(judged, speed, loopFirst, endIdx)
                    var nextSpeed = speed
                    // Optional Auto Speed-Up: only when user explicitly toggled it ON, and only on clean loops (>= 85%).
                    if (autoSpeedUp && speed < 0.995f && endIdx > loopFirst) {
                        val count = endIdx - loopFirst
                        val hits = (loopFirst until endIdx).count { judged[it]?.kind == Kind.HIT }
                        val acc = hits.toFloat() / count
                        if (acc >= 0.85f) {
                            nextSpeed = (((speed + 0.05f) * 20f).roundToInt() / 20f).coerceAtMost(1f)
                            showToast("Clean loop (${(acc * 100).roundToInt()}%)! Speeding up to ${(nextSpeed * 100).roundToInt()}%", MuColors.primary)
                        }
                    }
                    playFrom(activeLoop.start, countIn = shortCount(activeLoop.start), useSpeed = nextSpeed)
                }
            }
            "tempo" -> {
                val targetPos = restartAt ?: (maxOf(songTime, runStart) * sp).coerceIn(0.0, grid.end)
                val targetSpeed = pendingSpeed ?: speed
                playFrom(targetPos, countIn = shortCount(targetPos), useSpeed = targetSpeed)
            }
            else -> {
                val destination = pauseTarget ?: Phase.PAUSED
                val jump = seekTo
                pos = jump ?: reviewPosition(maxOf(songTime, runStart) * sp, 0.0, speed, grid.end, loop)
                songTime = pos / speed
                seekTo = null
                pauseTarget = null
                restartAt = null
                pendingSpeed = null
                if (jump != null) playFrom(pos, countIn = 1) else phase = destination
            }
        }
    }

    // Only the running scorer drains its in-flight judgements. Switching between
    // the menu and the frozen fretboard must never finish or start a second run.
    fun pausePlaying(destination: Phase) {
        if (preparing != null) {
            playJob?.cancel()
            preparing = null
            restartAt = null
            pendingSpeed = null
        } else if (phase == Phase.PLAYING) {
            seekTo = null
            pauseTarget = destination
            return
        }
        phase = destination
    }

    fun resume() {
        if (preparing == null) {
            if (phase == Phase.REVIEW) playFrom(pos, countIn = 0) else playFrom(pos)
        }
    }

    BackHandler(enabled = phase == Phase.PLAYING || phase == Phase.REVIEW) { pausePlaying(Phase.PAUSED) }
    BackHandler(enabled = phase == Phase.PAUSED) {
        if (judged.isEmpty()) {
            playJob?.cancel()
            preparing = null
            NativeAudio.stopAll()
            phase = Phase.SETUP
        } else finishRun(completed = false)
    }

    fun closeTuner() {
        if (ready) NativeAudio.stopAll()
        phase = Phase.SETUP
    }
    BackHandler(enabled = phase == Phase.TUNING) { closeTuner() }
    when (phase) {
        Phase.TUNING -> TunerScreen(true, {}, ::closeTuner, song, ready to error)
        Phase.SETUP -> MuScreen {
            Setup(
                song = song, versions = versions, selected = versionIdx, onSelect = { versionIdx = it },
                bests = versions.map { progress.best(it.progressKey(songId)) },
                speed = speed, onSpeed = { speed = it },
                clickThrough = clickThrough, onClick = { clickThrough = it },
                clickVol = clickVol, onClickVol = { clickVol = it; bprefs.setMetronome(it) },
                waitMode = waitMode, onWaitMode = { waitMode = it },
                autoSpeedUp = autoSpeedUp, onAutoSpeedUp = { autoSpeedUp = it },
                ready = ready, error = error ?: backingError,
                speakerTip = clickThrough && clickVol > 0f && route.speaker && bandMode == BandMode.OFF && guideMode == GuideMode.OFF,
                calibrated = calibrated, routeLabel = when {
                    route.sparkDirect -> "Spark GO · USB"
                    route.loopback -> "Mic → Speaker"
                    else -> route.label
                },
                onBack = onBack, onCalibrate = onCalibrate, onTune = { phase = Phase.TUNING },
                onStart = ::startSong,
                preparing = preparing,
                backing = {
                    BackingCard(bandMode, { bandMode = it; bprefs.set(songId, band = it) }, guideMode, { guideMode = it; bprefs.set(songId, guide = it) },
                        bandVol, { bandVol = it; bprefs.set(songId, volume = it) }, recName, { picker.launch(arrayOf("audio/*")) },
                        recStart, { recStart = it; bprefs.set(songId, recStart = it) }, hasParts = base.backing?.parts?.isNotEmpty() == true,
                        speaker = route.speaker)
                },
                overview = { SongMinimap(song, times, -1.0, grid.end / speed, emptyMap(), it) },
            ) { mod ->
                Box(mod) {
                    StageBackground(0, 0f, Modifier.matchParentSize())
                    Highway(song, speed.toDouble(), times, beats, grid, (times.firstOrNull() ?: 0.0) - 0.15, emptyMap(), Modifier.matchParentSize(), preview = true)
                }
            }
        }
        Phase.PLAYING, Phase.REVIEW, Phase.PAUSED -> {
            KeepScreenOn()
            val reviewing = phase == Phase.REVIEW
            val paused = phase != Phase.PLAYING
            val shown = if (paused) pos / speed else songTime
            val result = if (reviewing) reviewJudgement(times, shown, judged) else last
            val reviewTap = { if (reviewing) resume() else pausePlaying(Phase.REVIEW) }
            // Deduplicated live HUD score & mistakes so looping never inflates numbers
            val liveScore by remember { derivedStateOf { judged.values.sumOf { points(it) } } }
            val liveMistakes by remember {
                derivedStateOf { judged.values.count { !it.untimed && (it.kind == Kind.MISS || it.kind == Kind.WRONG) } }
            }
            val nowMs = System.currentTimeMillis()
            val activeToast = statusToast?.takeIf { nowMs < statusToastUntilMs }
            val liveBanner: Pair<String, Color>? = when {
                reviewing -> result?.takeIf { it.kind == Kind.WRONG || it.kind == Kind.PARTIAL }?.let {
                    feedback(it, song.events.getOrNull(it.index)?.notes?.map { note -> note.midi }) to judgementColor(it)
                }
                focus != null && shown * speed < focus!!.start -> "Lead-in · ${focus!!.label} next" to MuColors.cyan
                focus != null && shown * speed >= focus!!.end -> "Play through · score complete" to MuColors.primary
                activeToast != null -> activeToast
                waitingIndex != null && waitHint != null -> (waitHint!! to MuColors.cyan)
                last?.kind == Kind.WRONG || last?.kind == Kind.PARTIAL -> {
                    val lj = last!!
                    feedback(lj, song.events.getOrNull(lj.index)?.notes?.map { it.midi }) to judgementColor(lj)
                }
                else -> null
            }
            Playing(
                song = song, speed = pendingSpeed ?: speed, onSpeed = { changeSpeed(it) },
                songTime = shown, runStart = runStart, countdown = countdown, paused = paused, preparing = preparing,
                reviewing = reviewing, bar = Timing.firstAtOrAfter(grid.bars, pos + .0005),
                score = liveScore, streak = streak, mistakes = liveMistakes, struggle = struggle,
                waitMode = waitMode, isWaiting = waitingIndex != null, onSkipWait = { skipRequested = true },
                liveFeedback = liveBanner,
                onMenu = { pausePlaying(Phase.PAUSED) }, onTransport = if (paused) ::resume else reviewTap,
                minimap = {
                    ScrubMinimap(song, times, shown, grid.end / speed, judged, loop?.let { l -> l.start / speed..l.endInclusive / speed },
                        reviewing = reviewing, onSeek = { seek(it * speed) },
                        onLoop = { l ->
                            focus = null
                            loop = l?.let { it.start * speed..it.endInclusive * speed }
                            if (l != null) practice = true
                            if (phase != Phase.PLAYING) {
                                loop?.let { pos = pos.coerceIn(it.start, it.endInclusive) }
                                songTime = pos / speed
                            }
                        },
                        onCommit = {
                            if (phase != Phase.PLAYING) return@ScrubMinimap
                            val here = loop?.let { songTime.coerceIn(it.start / speed, it.endInclusive / speed) } ?: songTime
                            seek(here * speed)
                        },
                        modifier = it)
                },
                pausePanel = {
                    PausePanel(
                        song = song, grid = grid, pos = pos, speed = speed, onSpeed = { changeSpeed(it) },
                        waitMode = waitMode, onWaitMode = { waitMode = it; if (it) practice = true },
                        autoSpeedUp = autoSpeedUp, onAutoSpeedUp = { autoSpeedUp = it },
                        loop = loop, onLoop = { l -> focus = null; loop = l; if (l != null) { practice = true; pos = l.start; songTime = pos / speed } },
                        mix = {
                            Column {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("MIX", style = OverlineStyle, modifier = Modifier.weight(1f))
                                    LocalOpenAudio.current?.let { open ->
                                        TextButton(onClick = open) {
                                            WaveGlyph(Modifier.size(18.dp), MuColors.primary)
                                            Spacer(Modifier.width(6.dp))
                                            Text(if (route.sparkDirect) "Spark GO · Audio" else "Audio", color = MuColors.primary)
                                        }
                                    }
                                }
                                MixLevel("Backing", bandGain()) {
                                    if (bandMode == BandMode.OFF && it > 0f) bandMode = BandMode.SYNTH
                                    bandVol = it
                                    bprefs.set(songId, band = bandMode, volume = it)
                                }
                                MixLevel("My guitar", monitorVol, enabled = canMonitor, tint = MuColors.cyan) {
                                    if (canMonitor && generation == AudioSession.generation) {
                                        monitorVol = it
                                        NativeAudio.setMonitorGain(it)
                                    }
                                }
                                MixLevel(if (guideMode == GuideMode.AUTO && guideVol > 0f) "Guide (auto)" else "Note guide",
                                    if (guideMode == GuideMode.OFF) 0f else guideVol) {
                                    if (guideMode == GuideMode.OFF && it > 0f) guideMode = GuideMode.ALWAYS
                                    guideVol = it
                                    bprefs.set(songId, guide = guideMode, guideVolume = it)
                                }
                                MixLevel("Metronome", clickVol) { clickVol = it; bprefs.setMetronome(it) }
                                Text(when {
                                    !canMonitor -> "My guitar needs a USB or wired input and headphones."
                                    route.sparkDirect -> "My guitar adds USB monitoring. For direct sound only, turn it off and use the Spark GO knob."
                                    else -> "My guitar sends your live input to headphones. Leave it off if your amp already plays it."
                                }, color = MuColors.textDim, fontSize = 13.sp, lineHeight = 17.sp)
                            }
                        },
                        onResume = ::resume, onReview = { pausePlaying(Phase.REVIEW) },
                        onRestart = { resetStats(); practice = loop != null || waitMode; pos = loop?.start ?: 0.0; playFrom(pos) },
                        onFinish = if (judged.isEmpty()) null else ({ finishRun(completed = false) }), onQuit = onBack, preparing = preparing, audioError = error ?: backingError,
                    )
                },
            ) {
                Highway(song, speed.toDouble(), times, beats, grid, shown, judged, it,
                    waitingIndex = waitingIndex, latest = result,
                    onTap = if (reviewing && preparing != null) null else reviewTap,
                    onScrubBy = if (reviewing && preparing == null) { delta ->
                        seek(pos, delta)
                    } else null)
            }
        }
        Phase.RESULTS -> MuScreen {
            Results(summary, finished, practice, newBest, ready && preparing == null,
                onRetry = ::startSong, onSetup = { phase = Phase.SETUP }, onBack = onBack) {
                PracticeCard(reviews, focus, ready, preparing, error ?: backingError) { part, tempo, context ->
                    resetStats()
                    focus = part
                    practice = true
                    loop = part.window(context)
                    phase = Phase.PAUSED
                    playFrom(part.before, useSpeed = tempo)
                }
            }
        }
    }
}

private fun waitPrompt(e: SongEvent): String = if (e.isChord) {
    "Play ${Difficulty.chordSymbol(e.chord ?: Difficulty.chordName(e))}"
} else {
    val n = e.notes.first()
    "Play ${Notes.midiName(n.midi)} (string ${n.string}, fret ${n.fret})"
}

private fun waitMismatchHint(e: SongEvent, detMidi: Int, missPc: Int, extraPc: Int): String = if (e.isChord) {
    val name = Difficulty.chordSymbol(e.chord ?: Difficulty.chordName(e))
    val parts = buildList {
        if (missPc >= 0) add("missing ${Notes.pcName(missPc)}")
        if (extraPc >= 0) add("extra ${Notes.pcName(extraPc)}")
    }
    if (parts.isNotEmpty()) "$name · ${parts.joinToString(", ")}" else "Strum $name cleanly"
} else {
    val want = e.notes.first().midi
    if (detMidi >= 0) "Heard ${Notes.midiName(detMidi)} · want ${Notes.midiName(want)}"
    else "Play ${Notes.midiName(want)}"
}

// ---------------------------------------------------------------- setup

@Composable
private fun ColumnScope.Setup(
    song: Song, versions: List<Version>, selected: Int, onSelect: (Int) -> Unit, bests: List<ProgressStore.Best?>,
    speed: Float, onSpeed: (Float) -> Unit, clickThrough: Boolean, onClick: (Boolean) -> Unit,
    clickVol: Float, onClickVol: (Float) -> Unit,
    waitMode: Boolean, onWaitMode: (Boolean) -> Unit, autoSpeedUp: Boolean, onAutoSpeedUp: (Boolean) -> Unit,
    ready: Boolean, error: String?, speakerTip: Boolean, calibrated: Boolean, routeLabel: String,
    onBack: () -> Unit, onCalibrate: () -> Unit, onTune: () -> Unit, onStart: () -> Unit, preparing: String?, backing: @Composable () -> Unit,
    overview: @Composable (Modifier) -> Unit,
    preview: @Composable (Modifier) -> Unit,
) {
    var panel by rememberSaveable { mutableStateOf("Preview") }
    MuTopBar("Practice", onBack) {
        TextButton(onClick = onTune, enabled = preparing == null) {
            Text("Tune", color = MuColors.cyan, fontWeight = FontWeight.Bold)
        }
    }
    val controls = @Composable { compact: Boolean ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(song.title, size = if (compact) 46.dp else 56.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = MuColors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!compact) Text("${song.artist.ifBlank { "Mu originals" }}  ·  ${durationText(song.endTime)}", color = MuColors.textDim, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val tuning = listOfNotNull(durationText(song.endTime).takeIf { compact }, song.tuningLabel, "Capo ${song.capo}".takeIf { song.capo > 0 }, "${song.events.size} notes")
                Text(tuning.joinToString("  ·  "), color = if (song.requiresSetupNote) MuColors.cyan else MuColors.textDim, fontSize = 13.sp)
            }
        }
        VersionPicker(versions, selected, bests, onSelect)
        MuCard(Modifier.fillMaxWidth(), padding = if (compact) 7.dp else 10.dp, shape = RoundedCornerShape(18.dp)) {
            val slider = @Composable { mod: Modifier ->
                StudioSlider(speed, { onSpeed((it * 20).roundToInt() / 20f) }, "Tempo", mod.height(39.dp), range = .4f..1.5f, steps = 21)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!compact) Text("Tempo", color = MuColors.text, fontWeight = FontWeight.Bold)
                Text("${(song.tempoMap.first().bpm * speed).roundToInt()} bpm", color = MuColors.textDim, fontSize = 13.sp)
                if (compact) slider(Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                Text("${(speed * 100).roundToInt()}%", color = MuColors.primary, fontSize = 19.sp, fontWeight = FontWeight.Black)
            }
            if (!compact) slider(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in listOf(.5f, .75f, .9f, 1f)) {
                    val sel = abs(speed - p) < .01f
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (sel) MuColors.primary.copy(.17f) else Color(0x14FFFFFF))
                        .clickable { onSpeed(p) }.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text("${(p * 100).roundToInt()}%", color = if (sel) MuColors.primary else MuColors.textDim, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                }
            }
        }
    }
    val tabs = @Composable { Segmented(listOf("Preview", "Backing", "Options"), panel, { it }) { panel = it } }
    val options = @Composable { compact: Boolean ->
        when (panel) {
            "Preview" -> {
                preview(Modifier.fillMaxWidth().height(if (compact) 120.dp else 146.dp).clip(RoundedCornerShape(16.dp)))
                overview(Modifier.fillMaxWidth().height(32.dp))
                if (song.requiresSetupNote) {
                    val parts = buildList {
                        if (!song.isStandardTuning) add("Tune to ${song.tuningLabel} (${song.stringLabels().reversed().joinToString(" ")})")
                        if (song.capo > 0) add("Place a capo on fret ${song.capo}")
                    }
                    Banner(parts.joinToString(" · "), MuColors.cyan)
                }
                Text(versions[selected].level.blurb, color = MuColors.textDim, fontSize = 13.sp, lineHeight = 16.sp)
                HardnessCard(versions[selected].profile)
            }
            "Backing" -> backing()
            "Options" -> {
                MuCard(Modifier.fillMaxWidth(), padding = 14.dp, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PracticeToggle("Auto speed-up", "Add 5% after a clean loop (85% or better)", autoSpeedUp, onAutoSpeedUp)
                    PracticeToggle("Metronome", "Keep time after the count-in", clickThrough, onClick)
                    MixLevel(if (clickThrough) "Beat volume" else "Count-in", clickVol, onLevel = onClickVol)
                    if (speakerTip) Banner("Use headphones to keep clicks out of the mic.", MuColors.cyan)
                    TextButton(onClick = onCalibrate) { Text(if (calibrated) "Recalibrate timing" else "Calibrate timing") }
                }
            }
        }
    }
    val openAudio = LocalOpenAudio.current
    val checkAudio = !ready && error != null && openAudio != null
    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
        val wide = maxWidth >= 600.dp
        val compact = maxHeight < 331.dp
        val start = @Composable {
            ChunkyButton(preparing ?: if (ready) "Start" else if (checkAudio) "Check audio" else "Starting audio…",
                if (checkAudio) openAudio ?: onStart else onStart, Modifier.fillMaxWidth(),
                icon = Icons.Filled.PlayArrow, enabled = (ready || checkAudio) && preparing == null, height = 50.dp)
        }
        Column {
            if (wide) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    PracticePane(Modifier.weight(.94f)) { controls(compact) }
                    Column(Modifier.weight(1.06f)) {
                        // Keep the selector accessible after scrolling through an option's details.
                        tabs()
                        Spacer(Modifier.height(8.dp))
                        key(panel) { PracticePane(Modifier.fillMaxWidth()) { options(compact) } }
                    }
                }
            } else {
                PracticePane(Modifier.weight(1f)) {
                    controls(false)
                    PracticeToggle("Wait Mode", "Wait for each correct note or chord", waitMode, onWaitMode)
                    tabs()
                    options(false)
                    if (ready && !calibrated) Banner("Calibrate timing for $routeLabel.", MuColors.star, action = "Calibrate", onAction = onCalibrate)
                }
            }
            if (error != null) Banner(error, MuColors.wrong)
            Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (wide) {
                    Box(Modifier.weight(.94f)) { PracticeToggle("Wait Mode", "Wait for each correct note or chord", waitMode, onWaitMode) }
                    Row(Modifier.weight(1.06f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (ready) {
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable(onClick = onCalibrate).padding(vertical = 4.dp)) {
                                Text(routeLabel, color = MuColors.textDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (calibrated) "Calibrated" else "Calibrate timing", fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                    color = if (calibrated) MuColors.primary else MuColors.star)
                            }
                        }
                        Box(Modifier.weight(1.25f)) { start() }
                    }
                } else start()
            }
        }
    }
}

@Composable
private fun PracticePane(modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        content()
    }
}

@Composable
private fun PracticeToggle(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, color = MuColors.text, fontSize = 15.sp)
            Text(hint, color = MuColors.textDim, fontSize = 12.sp, lineHeight = 15.sp)
        }
        Switch(checked, onChange, colors = SwitchDefaults.colors(checkedThumbColor = MuColors.onPrimary, checkedTrackColor = MuColors.primary,
            uncheckedThumbColor = MuColors.textMuted, uncheckedTrackColor = MuColors.surfaceHi, uncheckedBorderColor = MuColors.stroke))
    }
}

@Composable
private fun VersionPicker(versions: List<Version>, selected: Int, bests: List<ProgressStore.Best?>, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        versions.forEachIndexed { i, v ->
            val sel = i == selected
            val c = levelColor(v.profile.level)
            val shape = RoundedCornerShape(13.dp)
            Column(Modifier.weight(1f).fillMaxHeight().clip(shape)
                .background(if (sel) c.copy(alpha = .13f) else MuColors.surface)
                .border(1.dp, if (sel) c else MuColors.stroke, shape)
                .clickable { onSelect(i) }.padding(vertical = 7.dp, horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(v.level.title, color = if (sel) c else MuColors.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val best = bests[i]?.pct
                Text(if (best == null) "Level ${v.profile.level}" else "Lv ${v.profile.level} · $best%", color = MuColors.textDim, fontSize = 12.sp)
            }
        }
    }
}

/** Level badge plus each difficulty factor with a 5-step meter and a plain explanation. */
@Composable
private fun HardnessCard(p: DifficultyProfile) {
    val c = levelColor(p.level)
    MuCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(54.dp).clip(CircleShape).background(c.copy(alpha = 0.15f)).border(2.dp, c, CircleShape), contentAlignment = Alignment.Center) {
                Text("${p.level}", color = c, fontSize = 24.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("WHAT MAKES IT HARD", style = OverlineStyle)
                Text("${p.label} · level ${p.level} of 10", style = MaterialTheme.typography.titleMedium, color = MuColors.text)
            }
        }
        Spacer(Modifier.height(10.dp))
        for (f in p.factors()) Column(Modifier.padding(vertical = 7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(f.title, style = MaterialTheme.typography.titleSmall, color = MuColors.text, modifier = Modifier.weight(1f))
                Meter(f.amount)
            }
            Spacer(Modifier.height(2.dp))
            Text(f.detail, color = MuColors.textDim, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Meter(amount: Float) {
    val lit = if (amount <= 0f) 0 else (amount * 5).roundToInt().coerceIn(1, 5)
    val c = levelColor(lit * 2)
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 0 until 5) Box(Modifier.size(width = 16.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(if (i < lit) c else Color(0x1FFFFFFF)))
    }
}

/** Band (off / synth / your recording) with volume and alignment, and the guide mode. */
@Composable
private fun BackingCard(
    band: BandMode, onBand: (BandMode) -> Unit, guide: GuideMode, onGuide: (GuideMode) -> Unit, volume: Float, onVolume: (Float) -> Unit,
    recName: String?, onPick: () -> Unit, recStart: Float, onRecStart: (Float) -> Unit, hasParts: Boolean, speaker: Boolean,
) {
    MuCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(MuColors.primary) { WaveGlyph(Modifier.size(22.dp), Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Backing", style = MaterialTheme.typography.titleMedium, color = MuColors.text)
                Text(when (band) {
                    BandMode.OFF -> "Just you and the metronome"
                    BandMode.SYNTH -> if (hasParts) "The song's other instruments, synthesised" else "Bass and drums generated from the tab"
                    BandMode.RECORDING -> recName ?: "Pick an audio file of the song"
                }, color = MuColors.textMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(12.dp))
        Segmented(BandMode.entries, band, { it.label }, onBand)
        if (band == BandMode.RECORDING) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Song starts at", color = MuColors.textDim, modifier = Modifier.weight(1f))
                Nudge("−") { onRecStart(((recStart - 0.1f) * 10).roundToInt() / 10f) }
                Text("%.1f s".format(recStart), color = MuColors.text, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 10.dp))
                Nudge("+") { onRecStart(((recStart + 0.1f) * 10).roundToInt() / 10f) }
            }
            StudioSlider(recStart.coerceIn(-5f, 60f), { onRecStart((it * 10).roundToInt() / 10f) },
                "Recording start", Modifier.fillMaxWidth(), range = -5f..60f)
            Text("Where the first note of the tab falls in the recording. The recording slows down with the tempo, keeping its pitch.",
                color = MuColors.textMuted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0x14FFFFFF)).clickable(onClick = onPick).padding(horizontal = 14.dp, vertical = 9.dp)) {
                Text(if (recName == null) "CHOOSE AUDIO FILE" else "CHANGE FILE", color = MuColors.primary, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
        }
        if (band != BandMode.OFF) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Volume", color = MuColors.textDim, modifier = Modifier.width(72.dp))
                StudioSlider(volume, onVolume, "Backing volume", Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("GUIDE", style = OverlineStyle)
        Spacer(Modifier.height(6.dp))
        Segmented(GuideMode.entries, guide, { if (it == GuideMode.AUTO) "Auto" else it.label }, onGuide)
        Spacer(Modifier.height(6.dp))
        Text("Auto plays your part softly after misses and fades out as you catch up.",
            color = MuColors.textMuted, fontSize = 12.sp)
        if (speaker && (band != BandMode.OFF || guide != GuideMode.OFF)) {
            Spacer(Modifier.height(10.dp))
            Banner("On the phone speaker the mic hears the backing too. Use headphones for fair scoring.", MuColors.ok)
        }
    }
}

@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x10FFFFFF)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (o in options) {
            val sel = o == selected
            Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (sel) MuColors.surfaceHi else Color.Transparent)
                .clickable { onSelect(o) }.padding(vertical = 9.dp, horizontal = 4.dp), contentAlignment = Alignment.Center) {
                Text(label(o), color = if (sel) MuColors.text else MuColors.textMuted, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun Nudge(label: String, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(CircleShape).background(MuColors.surfaceHi).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 18.sp)
    }
}

@Composable
private fun IconBadge(color: Color, content: @Composable () -> Unit) {
    Box(Modifier.size(42.dp).clip(RoundedCornerShape(13.dp)).background(Brush.linearGradient(listOf(color, color.copy(alpha = 0.6f)))),
        contentAlignment = Alignment.Center) { content() }
}

// ---------------------------------------------------------------- playing

private val StreakSteps = intArrayOf(0, 5, 10, 20, 35)

/** Progress toward the next streak milestone (honest streak indicator — no fake multiplier). */
private fun streakFill(streak: Int): Float {
    var tier = 0
    for (i in StreakSteps.indices) if (streak >= StreakSteps[i]) tier = i
    if (tier >= StreakSteps.lastIndex) return 1f
    return ((streak - StreakSteps[tier]).toFloat() / (StreakSteps[tier + 1] - StreakSteps[tier])).coerceIn(0f, 1f)
}

@Composable
private fun Playing(
    song: Song, speed: Float, onSpeed: (Float) -> Unit, songTime: Double, runStart: Double, countdown: Timing.Countdown?, paused: Boolean, preparing: String?,
    score: Int, streak: Int, mistakes: Int, struggle: Float,
    waitMode: Boolean, isWaiting: Boolean, onSkipWait: () -> Unit,
    liveFeedback: Pair<String, Color>?,
    reviewing: Boolean, bar: Int, onMenu: () -> Unit, onTransport: () -> Unit, minimap: @Composable (Modifier) -> Unit, pausePanel: @Composable () -> Unit,
    highway: @Composable (Modifier) -> Unit,
) {
    val safe = WindowInsets.safeDrawing
    Box(Modifier.fillMaxSize()) {
        StageBackground(streak, struggle, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) stage@{
                if (paused && !reviewing) {
                    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(vertical = 4.dp), contentAlignment = Alignment.Center) { pausePanel() }
                    return@stage
                }
                highway(Modifier.fillMaxSize())
                if (preparing != null) Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), color = Color.White, strokeWidth = 3.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(preparing, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                BoxWithConstraints(Modifier.fillMaxWidth()
                    .windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 12.dp, vertical = 6.dp)) {
                    if (reviewing) {
                        val compact = maxWidth < 540.dp
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ReviewHeader(songTime * speed, song.endTime, onMenu, compact, bar)
                            if (liveFeedback != null) Text(liveFeedback.first, color = liveFeedback.second,
                                fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        return@BoxWithConstraints
                    }
                    val stacked = maxWidth < 585.dp
                    val showWait = waitMode && maxWidth >= (if (song.capo == 0) 354.dp else 450.dp)
                    val showSpeed = maxWidth >= 354.dp || song.capo == 0
                    val compactMenu = maxWidth < 795.dp
                    val fullSlider = maxWidth >= 870.dp
                    val showTempo = maxWidth >= 740.dp || (stacked && maxWidth >= 422.dp && song.capo == 0)
                    val prompt = @Composable {
                        if (preparing == null && !isWaiting && songTime < runStart && countdown != null) {
                            CountIn(countdown, songTime)
                        } else if (liveFeedback != null && (isWaiting || songTime >= runStart)) {
                            LivePrompt(liveFeedback, isWaiting, onSkipWait)
                        }
                    }
                    Column {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StreakBadge(streak)
                            if (showWait) Pill("WAIT", MuColors.cyan, Color(0xCC121418))
                            if (song.capo > 0) Pill("CAPO ${song.capo}", MuColors.star, Color(0xCC121418))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (!stacked) prompt()
                            }
                            if (showTempo) TempoSlider(speed, onSpeed, compact = !fullSlider)
                            else if (showSpeed) Text("${(speed * 100).roundToInt()}%", color = MuColors.textDim, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            ScoreReadout(score, mistakes)
                            PauseMenuButton(onMenu, compact = compactMenu)
                        }
                        if (stacked) Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) { prompt() }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(safe.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(start = 4.dp, end = 14.dp, top = 2.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = !paused || preparing == null,
                    onClickLabel = if (paused) "Resume" else "Pause to review", onClick = onTransport),
                    contentAlignment = Alignment.Center) {
                    if (paused) Icon(Icons.Filled.PlayArrow, "Resume", tint = MuColors.primary)
                    else Text(clock(songTime * speed), color = MuColors.textDim, fontSize = 12.sp, maxLines = 1)
                }
                minimap(Modifier.weight(1f).height(40.dp))
            }
        }
    }
}

@Composable
private fun StreakBadge(streak: Int, modifier: Modifier = Modifier) {
    val fill = streakFill(streak)
    Column(
        modifier.width(74.dp).clip(RoundedCornerShape(16.dp)).background(Color(0x99213231)).padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$streak", color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp)
        Text("STREAK", color = MuColors.primary, fontWeight = FontWeight.ExtraBold, fontSize = 8.sp, letterSpacing = 1.sp)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(Color(0xFF11191B))) {
            if (fill > 0f) Box(Modifier.fillMaxWidth(fill).height(4.dp).clip(RoundedCornerShape(50)).background(MuColors.primary))
        }
    }
}

/** Tempo, live, beside the score. The new speed applies when the finger lifts, so a drag doesn't restart audio every tick. */
@Composable
private fun TempoSlider(speed: Float, onSpeed: (Float) -> Unit, compact: Boolean) {
    val commit by rememberUpdatedState(onSpeed)
    var dragging by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(speed) }
    val shown = if (dragging) drag else speed
    val minV = 0.4f
    val maxV = 1.5f
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${(shown * 100).roundToInt()}%",
            color = Color.White,
            fontWeight = FontWeight.Black,
            fontSize = 15.sp,
            style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.28f), Offset(0f, 1f), 3f)),
        )
        Spacer(Modifier.width(8.dp))
        Canvas(
            Modifier.width(if (compact) 86.dp else 136.dp).height(42.dp).pointerInput(Unit) {
                fun at(x: Float): Float {
                    val pad = 12.dp.toPx()
                    val t = ((x - pad) / (size.width - pad * 2f)).coerceIn(0f, 1f)
                    return (((minV + t * (maxV - minV)) * 20f).roundToInt() / 20f).coerceIn(minV, maxV)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    dragging = true
                    drag = at(down.position.x)
                    down.consume()
                    var released = false
                    while (!released) {
                        val event = awaitPointerEvent()
                        for (change in event.changes) {
                            if (!change.pressed) released = true
                            else {
                                drag = at(change.position.x)
                                change.consume()
                            }
                        }
                    }
                    commit(drag)
                    dragging = false
                }
            },
        ) {
            val pad = 12.dp.toPx()
            val cy = size.height / 2f
            val t = ((shown - minV) / (maxV - minV)).coerceIn(0f, 1f)
            val x = pad + t * (size.width - pad * 2f)
            val trackH = 7.dp.toPx()
            val radius = CornerRadius(trackH / 2f, trackH / 2f)
            drawRoundRect(Color.White.copy(alpha = 0.45f), Offset(pad, cy - trackH / 2f), Size(size.width - pad * 2f, trackH), radius)
            if (x > pad + 1f) {
                drawRoundRect(MuColors.primary, Offset(pad, cy - trackH / 2f), Size(x - pad, trackH), radius)
            }
            val knob = 11.dp.toPx()
            drawCircle(Color.Black.copy(alpha = 0.22f), knob, Offset(x, cy + 1.2.dp.toPx()))
            drawCircle(Color.White, knob, Offset(x, cy))
            drawCircle(MuColors.primary, 4.5.dp.toPx(), Offset(x, cy))
        }
    }
}

@Composable
private fun ScoreReadout(score: Int, mistakes: Int, modifier: Modifier = Modifier) {
    val shadow = Shadow(Color.Black.copy(alpha = 0.28f), Offset(0f, 1f), 3f)
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text("%,d".format(score), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black, style = TextStyle(shadow = shadow))
        Text(
            if (mistakes == 1) "1 mistake" else "$mistakes mistakes",
            color = if (mistakes == 0) Color.White.copy(alpha = 0.85f) else Color(0xFFFFD6DC),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(shadow = shadow),
        )
    }
}

@Composable
private fun CountIn(countdown: Timing.Countdown, songTime: Double) {
    val remaining = countdown.remaining(songTime)
    val n = ceil(remaining).toInt().coerceAtLeast(1)
    val frac = (remaining - (n - 1)).toFloat().coerceIn(0f, 1f)   // 1 right on the click, → 0
    Ring(frac, MuColors.primary, Modifier.size(52.dp), stroke = 3.dp) {
        Text("$n", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black, modifier = Modifier.scale(.92f + .15f * frac))
    }
}

@Composable
private fun LivePrompt(feedback: Pair<String, Color>, waiting: Boolean, onSkip: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val shape = RoundedCornerShape(16.dp)
        Text(feedback.first, color = MuColors.text, fontWeight = FontWeight.Bold,
            fontSize = 15.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f, fill = false).clip(shape).background(Color(0xEC121418))
                .border(1.dp, feedback.second, shape).padding(horizontal = 12.dp, vertical = 7.dp))
        if (waiting) TextButton(onClick = onSkip) { Text("Skip", color = MuColors.cyan, fontWeight = FontWeight.Bold) }
    }
}

// ---------------------------------------------------------------- results

@Composable
private fun Results(
    s: Summary?, finished: Boolean, practice: Boolean, newBest: Boolean, ready: Boolean,
    onRetry: () -> Unit, onSetup: () -> Unit, onBack: () -> Unit, review: @Composable () -> Unit,
) {
    MuTopBar(if (practice) "Practice results" else if (finished) "Song results" else "Partial results", onBack)
    if (s == null || s.total == 0) {
        Text("No notes scored yet", Modifier.padding(20.dp), color = MuColors.textDim)
        ChunkyButton("Song setup", onSetup, Modifier.fillMaxWidth().padding(16.dp))
        return
    }
    val earned = stars(s.score, s.maxScore)
    val scorecard = @Composable {
        MuCard(Modifier.fillMaxWidth(), padding = 16.dp, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Ring(s.accuracyPct / 100f, MuColors.primary, Modifier.size(88.dp), stroke = 7.dp) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("%.0f%%".format(s.accuracyPct), color = MuColors.text, fontWeight = FontWeight.Black, fontSize = 22.sp)
                        Text("Accuracy", fontSize = 12.sp, color = MuColors.textDim)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Stars(earned, size = 26.dp)
                    Text("%,d".format(s.score), color = MuColors.text, fontSize = 32.sp, fontWeight = FontWeight.Black)
                    Text("of %,d points".format(s.maxScore), color = MuColors.textDim, fontSize = 13.sp)
                }
            }
            if (newBest) Pill("Personal best", MuColors.star, MuColors.star.copy(alpha = .16f), icon = Icons.Filled.Star)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ResultStat("Hits", "${s.hits}/${s.total}")
                if (s.chordTotal > 0) ResultStat("Clean chords", "${s.chordHits}/${s.chordTotal}")
                ResultStat("Best streak", "${s.bestStreak}")
            }
            s.timing?.let {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${it.early} early", color = MuColors.textDim, fontSize = 13.sp)
                    Text("${it.onTime} on time", color = MuColors.primary, fontSize = 13.sp)
                    Text("${it.late} late", color = MuColors.textDim, fontSize = 13.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChunkyButton("Song setup", onSetup, Modifier.weight(1f), color = MuColors.surfaceHi, lip = MuColors.surface, textColor = MuColors.text, height = 48.dp)
            ChunkyButton("Play again", onRetry, Modifier.weight(1f), icon = Icons.Filled.Refresh, height = 48.dp, enabled = ready)
        }
        if (s.miss == s.total) LocalOpenAudio.current?.let { open ->
            Banner("All notes missed. Check your input level.", MuColors.cyan, action = "Audio", onAction = open)
        }
    }
    val details = @Composable {
        review()
        s.timing?.let { TimingCard(it) }
        Breakdown(s)
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (maxWidth >= 600.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PracticePane(Modifier.weight(.88f)) { scorecard() }
                PracticePane(Modifier.weight(1.12f)) { details() }
            }
        } else PracticePane(Modifier.fillMaxWidth()) { scorecard(); details() }
    }
}

@Composable
private fun ResultStat(label: String, value: String) {
    Column {
        Text(label, fontSize = 12.sp, color = MuColors.textDim)
        Text(value, fontSize = 17.sp, color = MuColors.text, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Breakdown(s: Summary) {
    MuCard(Modifier.fillMaxWidth()) {
        Text("BREAKDOWN", style = OverlineStyle)
        Spacer(Modifier.height(12.dp))
        val parts = listOf(
            Triple("Perfect", s.perfect, MuColors.perfect), Triple("Good", s.good, MuColors.good), Triple("OK", s.ok, MuColors.ok),
            Triple("Octave off", s.partial, MuColors.partial), Triple("Wrong / unclear", s.wrong, MuColors.wrong), Triple("Missed", s.miss, MuColors.miss),
            Triple("Matched in Wait", s.matched, MuColors.perfect), Triple("Skipped", s.skipped, MuColors.textMuted),
        ).filter { it.second > 0 }
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(Color(0x14FFFFFF))) {
            for ((_, n, c) in parts) Box(Modifier.weight(n.toFloat()).fillMaxSize().background(c))
        }
        Spacer(Modifier.height(12.dp))
        for ((label, n, c) in parts) Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(c))
            Spacer(Modifier.width(10.dp))
            Text(label, color = MuColors.textDim, modifier = Modifier.weight(1f))
            Text("$n", color = MuColors.text, fontWeight = FontWeight.Black)
        }
        if (s.extra > 0) Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            Spacer(Modifier.width(20.dp))
            Text("Extra notes (no penalty)", color = MuColors.textMuted, modifier = Modifier.weight(1f))
            Text("${s.extra}", color = MuColors.textMuted, fontWeight = FontWeight.Bold)
        }
    }
}

/** Keep direction separate from accuracy. Early and late hits can average to zero. */
@Composable
private fun TimingCard(stats: HitTiming) {
    val meanMs = stats.meanMs
    val color = when { stats.meanDistanceMs <= 15 -> MuColors.perfect; stats.meanDistanceMs <= 40 -> MuColors.ok; else -> MuColors.partial }
    MuCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("TIMING · CORRECT NOTES", style = OverlineStyle)
                Text("Average distance from beat", style = MaterialTheme.typography.titleMedium, color = MuColors.text)
            }
            Text("${stats.meanDistanceMs.roundToInt()} ms", color = color, fontSize = 22.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(14.dp))
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val y = size.height / 2; val cx = size.width / 2
            drawRoundRect(Color(0x1AFFFFFF), Offset(0f, y - 4f), Size(size.width, 8f), CornerRadius(4f))
            drawRoundRect(MuColors.perfect.copy(alpha = 0.35f), Offset(cx - size.width * 40f / 260f, y - 4f), Size(size.width * 80f / 260f, 8f), CornerRadius(4f))
            drawLine(Color.White.copy(alpha = 0.6f), Offset(cx, 2f), Offset(cx, size.height - 2f), strokeWidth = 2f)
            val mx = cx + (meanMs.coerceIn(-130f, 130f) / 130f) * cx
            drawCircle(color, 10f, Offset(mx, y)); drawCircle(Color.White, 4f, Offset(mx, y))
        }
        Row(Modifier.fillMaxWidth()) {
            Text("${stats.early} early", color = MuColors.textDim, modifier = Modifier.weight(1f))
            Text("${stats.onTime} on time", color = MuColors.primary)
            Text("${stats.late} late", color = MuColors.textDim, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
    }
}
