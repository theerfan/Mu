package com.theerfan.mu.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.theerfan.mu.audio.BackingPrefs
import com.theerfan.mu.play.ProgressStore
import com.theerfan.mu.sing.VocalCurriculum
import com.theerfan.mu.sing.VocalExercise
import com.theerfan.mu.sing.VocalPrefs
import com.theerfan.mu.sing.VocalRange
import com.theerfan.mu.song.Arrangements
import com.theerfan.mu.song.SongEntry
import com.theerfan.mu.song.SongRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

enum class Instrument(val label: String) { GUITAR("Guitar"), SINGING("Singing"), PIANO("Piano") }

/** Colour for a 1–10 difficulty level: green, yellow, orange, red. */
fun levelColor(level: Int) = when { level <= 3 -> MuColors.primary; level <= 6 -> MuColors.star; level <= 8 -> MuColors.orange; else -> MuColors.wrong }

fun durationText(sec: Double) = "%d:%02d".format(sec.toInt() / 60, sec.toInt() % 60)

@Composable
fun HomeScreen(
    repo: SongRepository,
    version: Int,
    instrument: Instrument,
    onInstrument: (Instrument) -> Unit,
    onChanged: () -> Unit,
    onPlay: (String) -> Unit,
    onTuner: () -> Unit,
    onCalibrate: () -> Unit,
    onSearch: () -> Unit,
    onSing: (String) -> Unit,
    onVocalRange: () -> Unit,
    onPitchMirror: () -> Unit,
    onSearchVocal: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) resumeTick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    var allSongs by remember { mutableStateOf<List<SongEntry>>(emptyList()) }
    var levels by remember { mutableStateOf<Map<String, List<Int>>>(emptyMap()) }
    LaunchedEffect(version) {
        val (loaded, lvls) = withContext(Dispatchers.Default) {
            val list = repo.list()
            val map = list.filter { it.song.source != "songsterr-vocal" }
                .associate { e -> e.id to Arrangements.versions(e.song).map { it.profile.level } }
            list to map
        }
        allSongs = loaded
        levels = lvls
    }
    val guitarSongs = remember(allSongs) { allSongs.filter { it.song.source != "songsterr-vocal" } }
    val vocalSongs = remember(allSongs) { allSongs.filter { it.song.source == "songsterr-vocal" } }
    val progress = remember { ProgressStore(context) }
    val backingPrefs = remember { BackingPrefs(context) }
    val vocalPrefs = remember { VocalPrefs(context) }
    val openAudio = LocalOpenAudio.current
    val vocalRange = remember(resumeTick) { vocalPrefs.range() }
    val vocalRangeSet = remember(resumeTick) { vocalPrefs.rangeCalibrated }
    val streakDays = remember(resumeTick, version) { progress.streakDays() }
    val totalStars = remember(resumeTick, version) { progress.totalStars() }
    val lastId = remember(resumeTick, version) { progress.lastSongId }
    var help by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<SongEntry?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching { repo.importUri(uri) }
            .onSuccess { Toast.makeText(context, "Imported “${it.song.title}”", Toast.LENGTH_SHORT).show(); onChanged() }
            .onFailure { Toast.makeText(context, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    val importSong = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*")) }
    val featured = guitarSongs.firstOrNull { it.id == lastId } ?: guitarSongs.firstOrNull()

    MuScreen {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Header(streakDays, totalStars, onHelp = { help = true }) }
            item { InstrumentTabs(instrument, onInstrument) }
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (instrument == Instrument.GUITAR) {
                        QuickTool("Tuner", MuColors.cyan, Modifier.weight(1f), onTuner)
                        QuickTool("Calibrate", MuColors.star, Modifier.weight(1f), onCalibrate)
                    }
                    QuickTool("Audio", MuColors.primary, Modifier.weight(1f)) { openAudio?.invoke() }
                }
            }
            when (instrument) {
                Instrument.GUITAR -> {
                    item {
                        val hour = remember(resumeTick) { LocalTime.now().hour }
                        Column(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                            Text(when (hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; else -> "Good evening" },
                                color = MuColors.textDim, style = MaterialTheme.typography.titleMedium)
                            Text("Ready to play?", style = MaterialTheme.typography.headlineLarge, color = MuColors.text)
                        }
                    }
                    item { SearchEntry(onSearch) }
                    featured?.let { f -> item { FeaturedCard(f, progress.bestAny(f.id), resume = f.id == lastId, onPlay = { onPlay(f.id) }) } }
                    item { SectionHeader("Your songs", Modifier.padding(top = 14.dp), trailing = "${guitarSongs.size}") }
                    items(guitarSongs, key = { it.id }) { e -> SongRow(e, progress.bestAny(e.id), levels[e.id].orEmpty(), onClick = { onPlay(e.id) }, onDelete = { toDelete = e }) }
                    item { ImportTile(importSong) }
                }
                Instrument.SINGING -> {
                    item {
                        Column(Modifier.padding(top = 4.dp, bottom = 4.dp)) {
                            Text("Vocal coach", color = MuColors.pink, style = MaterialTheme.typography.titleMedium)
                            Text("Train your voice", style = MaterialTheme.typography.headlineLarge, color = MuColors.text)
                        }
                    }
                    item { VocalRangeHeroCard(vocalRange, vocalRangeSet, onRangeFinder = onVocalRange) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ToolTile("Pitch Mirror", "Live vocal graph", MuColors.pink to Color(0xFF8A1C4E), Modifier.weight(1f), onPitchMirror) {
                                MicGlyph(Modifier.size(28.dp), Color.White)
                            }
                            ToolTile("Vocal Songs", "Search Songsterr", MuColors.cyan to MuColors.accentLip, Modifier.weight(1f), onSearchVocal) {
                                Icon(Icons.Filled.Search, null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                    }
                    item { SectionHeader("Lessons & warmups", Modifier.padding(top = 10.dp), trailing = "${VocalCurriculum.all.size}") }
                    items(VocalCurriculum.all, key = { it.id }) { ex ->
                        VocalLessonRow(ex, progress.best(ex.id), onClick = { onSing(ex.id) })
                    }
                    if (vocalSongs.isNotEmpty()) {
                        item { SectionHeader("Your vocal songs", Modifier.padding(top = 10.dp), trailing = "${vocalSongs.size}") }
                        items(vocalSongs, key = { it.id }) { e ->
                            VocalImportedSongRow(e, progress.best("vocal:${e.id}"), onClick = { onSing("vocal:${e.id}") }, onDelete = { toDelete = e })
                        }
                    }
                }
                Instrument.PIANO -> {
                    item { PianoStubCard() }
                }
            }
        }
    }

    toDelete?.let { e ->
        MuDialog("Delete “${e.song.title}”?", "This removes the imported song and its best score from this phone.", "Delete",
            onConfirm = {
                repo.delete(e.id)
                progress.deleteSong(e.id)
                progress.deleteSong("vocal:${e.id}")
                backingPrefs.deleteSong(e.id)
                toDelete = null
                onChanged()
            }, onDismiss = { toDelete = null }, dismiss = "Cancel", danger = true)
    }
    if (help) MuDialog(
        "Getting songs in",
        "Mu plays song JSON files (schema 1).\n\n" +
            "On a computer: node importer/mu-import.mjs song.gp5 -o song.json (Guitar Pro 3-7, MusicXML, alphaTex), " +
            "then copy song.json to the phone and use “Import a song”, or share it to Mu from any app.\n\n" +
            "Check your input and output in Audio. Tap a string in Tuner to lock its pitch. Run Calibrate for each device pair.",
        "Got it", onConfirm = { help = false }, onDismiss = { help = false },
    )
}

/** Looks like a search field; opens the online search. */
@Composable
private fun SearchEntry(onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MuColors.surface).border(1.dp, MuColors.stroke, RoundedCornerShape(18.dp))
        .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, null, tint = MuColors.textDim)
        Spacer(Modifier.width(12.dp))
        Text("Search songs and tabs online", color = MuColors.textMuted, modifier = Modifier.weight(1f))
        Pill("Songsterr · Classtab", MuColors.textMuted)
    }
}

@Composable
private fun QuickTool(label: String, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Row(modifier.height(50.dp).clip(RoundedCornerShape(16.dp)).background(tint.copy(alpha = 0.13f))
        .clickable(onClick = onClick), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (label == "Audio") { WaveGlyph(Modifier.size(20.dp), tint); Spacer(Modifier.width(6.dp)) }
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = tint)
    }
}

@Composable
private fun Header(streak: Int, stars: Int, onHelp: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(listOf(MuColors.primary, MuColors.cyan))),
            contentAlignment = Alignment.Center) { Text("μ", color = MuColors.onPrimary, fontSize = 24.sp, fontWeight = FontWeight.Black) }
        Spacer(Modifier.width(10.dp))
        Text("Mu", style = MaterialTheme.typography.titleLarge, color = MuColors.text, modifier = Modifier.weight(1f))
        Pill(if (streak > 0) "$streak day${if (streak == 1) "" else "s"}" else "No streak", color = if (streak > 0) MuColors.orange else MuColors.textMuted,
            background = MuColors.orange.copy(alpha = if (streak > 0) 0.16f else 0.06f), icon = FlameIcon)
        Spacer(Modifier.width(8.dp))
        Pill("$stars", color = MuColors.star, background = MuColors.star.copy(alpha = 0.14f), icon = Icons.Filled.Star)
        Spacer(Modifier.width(8.dp))
        RoundIconButton(Icons.Filled.Info, "Help", onHelp, size = 38.dp)
    }
}

@Composable
private fun FeaturedCard(e: SongEntry, best: ProgressStore.Best?, resume: Boolean, onPlay: () -> Unit) {
    val song = e.song
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF1C1E21), Color(0xFF0E2A1A), Color(0xFF125A33))))) {
        // Decorative lanes with a few notes flying in, like a mini highway.
        Canvas(Modifier.matchParentSize()) {
            val laneGap = size.height / 9f
            for (s in 0 until 6) {
                val y = laneGap * (1.4f + s)
                drawLine(Color.White.copy(alpha = 0.10f), Offset(size.width * 0.6f, y), Offset(size.width, y), strokeWidth = 1.5f + s * 0.5f)
            }
            val notes = listOf(0.76f to 1, 0.84f to 3, 0.93f to 0, 0.97f to 4, 0.88f to 5)
            for ((x, s) in notes) {
                val c = MuColors.strings[s]; val r = laneGap * 0.36f
                drawRoundRect(c.copy(alpha = 0.55f), Offset(size.width * x - r, laneGap * (1.4f + s) - r * 0.8f), Size(r * 2, r * 1.6f), CornerRadius(r))
            }
        }
        Column(Modifier.padding(20.dp)) {
            Pill(if (resume) "CONTINUE PLAYING" else "START HERE", color = Color.White, background = Color(0x33FFFFFF))
            Spacer(Modifier.height(14.dp))
            Text(song.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.7f))
            Text(song.artist.ifEmpty { "Mu originals" }, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stars(best?.stars ?: 0, size = 22.dp, empty = Color(0x40FFFFFF))
                Spacer(Modifier.width(10.dp))
                Text(best?.let { "Best ${it.pct}%" } ?: "Not played yet", color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.height(18.dp))
            ChunkyButton(if (resume) "Play again" else "Play", onPlay, Modifier.fillMaxWidth(), icon = Icons.Filled.PlayArrow)
        }
    }
}

@Composable
private fun ToolTile(title: String, subtitle: String, colors: Pair<Color, Color>, modifier: Modifier, onClick: () -> Unit, alert: Boolean = false, glyph: @Composable () -> Unit) {
    MuCard(modifier, onClick = onClick, padding = 16.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(colors.first, colors.second))),
                contentAlignment = Alignment.Center) { glyph() }
            Spacer(Modifier.weight(1f))
            if (alert) Box(Modifier.size(10.dp).clip(CircleShape).background(MuColors.orange))
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = MuColors.text)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (alert) MuColors.orange else MuColors.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SongRow(e: SongEntry, best: ProgressStore.Best?, levels: List<Int>, onClick: () -> Unit, onDelete: () -> Unit) {
    val song = e.song
    MuCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 12.dp, shape = RoundedCornerShape(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(song.title, size = 64.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, color = MuColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist.ifEmpty { if (e.bundled) "Mu originals" else "Imported" }, color = MuColors.textMuted, fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val lo = levels.minOrNull() ?: 1; val hi = levels.maxOrNull() ?: lo
                    LevelBars((hi + 1) / 2)
                    Pill(if (lo == hi) "Lv $hi" else "Lv $lo–$hi", levelColor(hi), levelColor(hi).copy(alpha = 0.14f))
                    Pill(durationText(song.endTime))
                    if (song.capo > 0) Pill("Capo ${song.capo}", MuColors.cyan, MuColors.cyan.copy(alpha = 0.14f))
                    if (!song.isStandardTuning) Pill(song.tuningLabel, MuColors.orange, MuColors.orange.copy(alpha = 0.14f))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Stars(best?.stars ?: 0, size = 16.dp)
                Spacer(Modifier.height(4.dp))
                Text(best?.let { "${it.pct}%" } ?: "New", color = if (best != null) MuColors.text else MuColors.primary, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
            if (!e.bundled) {
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Delete, "Delete", tint = MuColors.textMuted, modifier = Modifier.size(20.dp))
                }
            } else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MuColors.textMuted)
        }
    }
}

/** Five ascending bars, the first `level` lit. */
@Composable
fun LevelBars(level: Int, modifier: Modifier = Modifier) {
    val color = levelColor(level * 2)
    Row(modifier.height(14.dp).padding(end = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        for (i in 1..5) Box(Modifier.width(4.dp).height((4 + i * 2).dp).clip(RoundedCornerShape(2.dp)).background(if (i <= level) color else Color(0x26FFFFFF)))
    }
}

@Composable
private fun ImportTile(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(top = 4.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick)) {
        Canvas(Modifier.matchParentSize()) {
            drawRoundRect(MuColors.textMuted, cornerRadius = CornerRadius(22.dp.toPx()),
                style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))))
        }
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(MuColors.accent.copy(alpha = 0.2f)).border(1.dp, MuColors.accent.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center) { Icon(Icons.Filled.Add, null, tint = MuColors.accent) }
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Import a song", style = MaterialTheme.typography.titleMedium, color = MuColors.text)
                Text("Song JSON from the Guitar Pro / MusicXML importer", color = MuColors.textMuted, fontSize = 13.sp)
            }
        }
    }
}

/** 3-tab top switcher: Guitar, Singing, Piano (stub). */
@Composable
private fun InstrumentTabs(selected: Instrument, onSelect: (Instrument) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MuColors.surface)
            .border(1.dp, MuColors.stroke, RoundedCornerShape(18.dp)).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (inst in Instrument.entries) {
            val sel = inst == selected
            val activeCol = when (inst) {
                Instrument.GUITAR -> MuColors.primary
                Instrument.SINGING -> MuColors.pink
                Instrument.PIANO -> MuColors.accent
            }
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .background(if (sel) activeCol.copy(alpha = 0.22f) else Color.Transparent)
                    .border(if (sel) 1.dp else 0.dp, if (sel) activeCol.copy(alpha = 0.65f) else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickable { onSelect(inst) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        inst.label,
                        color = if (sel) activeCol else MuColors.textDim,
                        fontWeight = FontWeight.Black,
                        fontSize = 14.sp,
                    )
                    if (inst == Instrument.PIANO) {
                        Text("SOON", color = MuColors.textMuted, fontWeight = FontWeight.Black, fontSize = 9.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun VocalRangeHeroCard(range: VocalRange, calibrated: Boolean, onRangeFinder: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF281826), Color(0xFF3E1838), Color(0xFF7D245A))))
            .clickable(onClick = onRangeFinder)
            .padding(20.dp),
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Pill(if (calibrated) "YOUR VOCAL RANGE" else "STEP 1 · SET RANGE", Color.White, Color(0x33FFFFFF))
                Spacer(Modifier.weight(1f))
                Text(if (calibrated) "Edit →" else "Measure →", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))
            Text("${range.voiceTypeLabel} · ${range.label}", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Black)
            Text(
                if (calibrated) "Every lesson & warmup auto-transposes into your comfortable voice."
                else "Tap to sing your lowest & highest note so lessons fit your voice effortlessly.",
                color = Color.White.copy(alpha = 0.82f),
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun VocalLessonRow(ex: VocalExercise, best: ProgressStore.Best?, onClick: () -> Unit) {
    MuCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 14.dp, shape = RoundedCornerShape(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(ex.title, size = 58.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(ex.title, style = MaterialTheme.typography.titleMedium, color = MuColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(ex.subtitle, color = MuColors.textMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(ex.category.label, MuColors.pink, MuColors.pink.copy(alpha = 0.14f))
                    Pill("Lv ${ex.level}", levelColor(ex.level), levelColor(ex.level).copy(alpha = 0.14f))
                    Pill(durationText(ex.endTime))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Stars(best?.stars ?: 0, size = 16.dp)
                Spacer(Modifier.height(4.dp))
                Text(best?.let { "${it.pct}%" } ?: "Start", color = if (best != null) MuColors.text else MuColors.pink, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MuColors.textMuted)
        }
    }
}

@Composable
private fun VocalImportedSongRow(e: SongEntry, best: ProgressStore.Best?, onClick: () -> Unit, onDelete: () -> Unit) {
    val song = e.song
    MuCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 12.dp, shape = RoundedCornerShape(22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SongCover(song.title, size = 56.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, style = MaterialTheme.typography.titleMedium, color = MuColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist.ifEmpty { "Vocal track" }, color = MuColors.textMuted, fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Vocals", MuColors.pink, MuColors.pink.copy(alpha = 0.14f))
                    Pill(durationText(song.endTime))
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Stars(best?.stars ?: 0, size = 16.dp)
                Spacer(Modifier.height(4.dp))
                Text(best?.let { "${it.pct}%" } ?: "Sing", color = if (best != null) MuColors.text else MuColors.pink, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Delete, "Delete", tint = MuColors.textMuted, modifier = Modifier.size(20.dp))
            }
        }
    }
}
