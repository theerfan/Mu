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
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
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

enum class Instrument(val label: String) { GUITAR("Guitar"), SINGING("Singing") }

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

    val practice: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (instrument == Instrument.GUITAR) {
                featured?.let { f ->
                    FeaturedCard(f, progress.bestAny(f.id), f.id == lastId) { onPlay(f.id) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickTool("Tuner", MuColors.cyan, Modifier.weight(1f), onTuner) { GaugeGlyph(Modifier.size(22.dp), MuColors.cyan) }
                    QuickTool("Calibrate", MuColors.star, Modifier.weight(1f), onCalibrate) { TempoGlyph(Modifier.size(21.dp), MuColors.star) }
                }
            } else {
                VocalRangeHeroCard(vocalRange, vocalRangeSet, onRangeFinder = onVocalRange)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickTool("Pitch mirror", MuColors.pink, Modifier.weight(1f), onPitchMirror) { MicGlyph(Modifier.size(20.dp), MuColors.pink) }
                    QuickTool("Find songs", MuColors.cyan, Modifier.weight(1f), onSearchVocal) { Icon(Icons.Filled.Search, null, tint = MuColors.cyan) }
                }
            }
        }
    }
    val library: LazyListScope.() -> Unit = {
        when (instrument) {
            Instrument.GUITAR -> {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuickTool("Search songs & tabs", MuColors.textDim, Modifier.weight(1f), onSearch) {
                            Icon(Icons.Filled.Search, null, tint = MuColors.textDim, modifier = Modifier.size(21.dp))
                        }
                        QuickTool("Import", MuColors.primary, Modifier, importSong) {
                            Icon(Icons.Filled.Add, null, tint = MuColors.primary, modifier = Modifier.size(21.dp))
                        }
                    }
                }
                item { SectionHeader("Your songs", Modifier.padding(top = 4.dp), trailing = "${guitarSongs.size}") }
                items(guitarSongs, key = { it.id }) { e ->
                    SongRow(e, progress.bestAny(e.id), levels[e.id].orEmpty(), { onPlay(e.id) }, { toDelete = e })
                }
            }
            Instrument.SINGING -> {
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
        }
    }
    MuScreen {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            val wide = maxWidth >= 600.dp
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Header(streakDays, totalStars, instrument, onInstrument, wide, { help = true })
                key(instrument) {
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(Modifier.weight(.88f).verticalScroll(rememberScrollState()).padding(bottom = 14.dp)) { practice() }
                            LazyColumn(Modifier.weight(1.12f), contentPadding = PaddingValues(bottom = 18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp), content = library)
                        }
                    } else {
                        LazyColumn(contentPadding = PaddingValues(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            item { practice() }
                            library()
                        }
                    }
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
        "Getting started",
        "Search for songs and tabs, or choose Import to open a Mu song file (.json).\n\n" +
            "On a computer: node importer/mu-import.mjs song.gp5 -o song.json (Guitar Pro 3-7, MusicXML, alphaTex), " +
            "then copy song.json to the phone and tap Import, or share it to Mu from any app.\n\n" +
            "Check your input and output in Audio. Tap a string in Tuner to lock its pitch. Run Calibrate for each device pair.",
        "Got it", onConfirm = { help = false }, onDismiss = { help = false },
    )
}

@Composable
private fun QuickTool(label: String, tint: Color, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Row(modifier.height(48.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = .1f))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Header(streak: Int, stars: Int, instrument: Instrument, onSelect: (Instrument) -> Unit, wide: Boolean, onHelp: () -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (h in listOf(10, 21, 30, 17, 9)) {
                    Box(Modifier.width(4.dp).height(h.dp).clip(CircleShape).background(MuColors.primary))
                }
            }
            Text("Mu", fontWeight = FontWeight.Black, color = MuColors.text, fontSize = 25.sp)
            if (wide) InstrumentTabs(instrument, onSelect, Modifier.width(196.dp))
            Spacer(Modifier.weight(1f))
            if (wide) ProgressBadges(streak, stars)
            val devices = LocalAudioDevices.current
            val plan = devices.plan
            val label = when {
                plan.route == null -> "Check audio"
                devices.direct -> "Spark GO"
                plan.route.input?.usb == true -> "USB audio"
                else -> "Audio"
            }
            val color = if (plan.route == null) MuColors.star else MuColors.primary
            LocalOpenAudio.current?.let { open ->
                QuickTool(label, color, Modifier, open) { WaveGlyph(Modifier.size(19.dp), color) }
            }
            RoundIconButton(Icons.Filled.Info, "Help", onHelp)
        }
        if (!wide) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                InstrumentTabs(instrument, onSelect, Modifier.weight(1f))
                ProgressBadges(streak, stars)
            }
        }
    }
}

@Composable
private fun ProgressBadges(streak: Int, stars: Int) {
    if (streak > 0) Pill("$streak", color = MuColors.orange, icon = FlameIcon)
    if (stars > 0) Pill("$stars", color = MuColors.star, icon = Icons.Filled.Star)
}

@Composable
private fun FeaturedCard(e: SongEntry, best: ProgressStore.Best?, resume: Boolean, onPlay: () -> Unit) {
    val song = e.song
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().clip(shape)
        .background(Brush.linearGradient(listOf(Color(0xFF18382E), Color(0xFF10231F), Color(0xFF14543D))))
        .border(1.dp, MuColors.primary.copy(alpha = .16f), shape)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val ink = Brush.horizontalGradient(listOf(Color.Transparent, MuColors.primary.copy(alpha = .7f)), w * .52f, w)
            val path = Path()
            for (n in 0..22) {
                val t = n / 22f
                path.reset()
                path.moveTo(w * .5f, h * (.2f + t * .5f))
                path.cubicTo(.73f*w, h * (1.45f - t), .78f*w, h * (-.75f + t * 1.15f), w*1.1f, h * (.59f + t * .3f))
                drawPath(path, ink, style = Stroke(1.dp.toPx()))
            }
        }
        Column(Modifier.padding(18.dp)) {
            Text(if (resume) "LAST PLAYED" else "START HERE", style = OverlineStyle, color = MuColors.primary)
            Spacer(Modifier.height(8.dp))
            Text(song.title, color = MuColors.text, fontSize = 25.sp, lineHeight = 28.sp, fontWeight = FontWeight.Black,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(.84f))
            Text(song.artist.ifBlank { if (e.bundled) "Mu originals" else "Imported" }, color = Color(0xFFCAE2D6),
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(.75f))
            Spacer(Modifier.height(10.dp))
            val info = listOfNotNull(durationText(song.endTime), song.tuningLabel, "Capo ${song.capo}".takeIf { song.capo > 0 },
                best?.let { "Best ${it.pct}%" })
            Text(info.joinToString("   ·   "), color = Color(0xFFE0F4E8), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(16.dp))
            ChunkyButton(if (resume) "Play again" else "Play", onPlay, Modifier.fillMaxWidth(), icon = Icons.Filled.PlayArrow, height = 48.dp)
        }
    }
}

@Composable
private fun SongRow(e: SongEntry, best: ProgressStore.Best?, levels: List<Int>, onClick: () -> Unit, onDelete: () -> Unit) {
    val song = e.song
    MuCard(Modifier.fillMaxWidth(), onClick = onClick, padding = 11.dp, shape = RoundedCornerShape(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SongCover(song.title, size = 50.dp)
            Column(Modifier.weight(1f)) {
                Text(song.title, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MuColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist.ifBlank { if (e.bundled) "Mu originals" else "Imported" }, color = MuColors.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val lo = levels.minOrNull() ?: 1
                val hi = levels.maxOrNull() ?: lo
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(if (lo == hi) "Lv $hi" else "Lv $lo–$hi", color = levelColor(hi), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    val info = listOfNotNull(durationText(song.endTime), song.tuningLabel.takeUnless { song.isStandardTuning },
                        "Capo ${song.capo}".takeIf { song.capo > 0 })
                    Text(info.joinToString("  ·  "), color = MuColors.textDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            best?.let {
                Column(horizontalAlignment = Alignment.End) {
                    Stars(it.stars, size = 15.dp)
                    Text("${it.pct}%", color = MuColors.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            if (!e.bundled) RoundIconButton(Icons.Filled.Delete, "Delete ${song.title}", onDelete, tint = MuColors.textMuted, color = Color.Transparent)
            else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MuColors.textMuted)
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
private fun InstrumentTabs(selected: Instrument, onSelect: (Instrument) -> Unit, modifier: Modifier) {
    Row(modifier.clip(RoundedCornerShape(14.dp)).background(MuColors.surfaceHi).padding(3.dp)) {
        for (inst in Instrument.entries) {
            val active = inst == selected
            val tint = if (inst == Instrument.GUITAR) MuColors.primary else MuColors.pink
            Box(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(12.dp))
                .background(if (active) tint.copy(alpha = .15f) else Color.Transparent)
                .selectable(active, role = Role.Tab) { onSelect(inst) }, contentAlignment = Alignment.Center) {
                Text(inst.label, color = if (active) tint else MuColors.textDim, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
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
