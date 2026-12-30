package com.theerfan.mu

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import androidx.compose.runtime.CompositionLocalProvider
import com.theerfan.mu.audio.AudioDevices
import com.theerfan.mu.ui.AudioDevicesScreen
import com.theerfan.mu.ui.LocalAudioDevices
import com.theerfan.mu.ui.LocalOpenAudio
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.lifecycleScope
import com.theerfan.mu.online.SharedLinks
import com.theerfan.mu.song.SongRepository
import com.theerfan.mu.ui.SearchScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.theerfan.mu.ui.CalibrationScreen
import com.theerfan.mu.ui.HomeScreen
import com.theerfan.mu.ui.Instrument
import com.theerfan.mu.ui.MuTheme
import com.theerfan.mu.ui.PitchMirrorScreen
import com.theerfan.mu.ui.PlayScreen
import com.theerfan.mu.ui.SingScreen
import com.theerfan.mu.ui.TunerScreen
import com.theerfan.mu.ui.VocalRangeScreen

class MainActivity : ComponentActivity() {
    private val devices by lazy { AudioDevices(this) }

    fun setLandscape(locked: Boolean) {
        getSharedPreferences("display", MODE_PRIVATE).edit().putBoolean("landscape", locked).apply()
        requestedOrientation = if (locked) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                               else ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
    }

    override fun onStart() { super.onStart(); devices.start() }
    override fun onStop() { devices.stop(); super.onStop() }

    private lateinit var repo: SongRepository
    /** Bumped when the song list changes (e.g. a shared file was imported). */
    private val libraryVersion = mutableIntStateOf(0)
    private val selectedInstrument = mutableStateOf(Instrument.GUITAR)

    private val micGranted = mutableStateOf(false)
    private val micPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micGranted.value = granted
        if (!granted) Toast.makeText(this, "Mu needs the microphone to hear your guitar", Toast.LENGTH_LONG).show()
    }

    fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    fun requestMic() = micPermission.launch(Manifest.permission.RECORD_AUDIO)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.Transparent.toArgb()), SystemBarStyle.dark(Color.Transparent.toArgb()))
        super.onCreate(savedInstanceState)
        setLandscape(getSharedPreferences("display", MODE_PRIVATE).getBoolean("landscape", false))
        hideSystemBars()
        repo = SongRepository(applicationContext)
        micGranted.value = hasMic()
        if (!micGranted.value) requestMic()
        handleIntent(intent)
        setContent {
            MuTheme {
                val nav = rememberNavController()
                CompositionLocalProvider(
                    LocalAudioDevices provides devices,
                    LocalOpenAudio provides { nav.navigate("audio") { launchSingleTop = true } },
                ) {
                    NavHost(
                        nav, startDestination = "home",
                        enterTransition = { slideIntoContainer(SlideDirection.Start, tween(280)) + fadeIn(tween(280)) },
                        exitTransition = { fadeOut(tween(200)) },
                        popEnterTransition = { fadeIn(tween(200)) },
                        popExitTransition = { slideOutOfContainer(SlideDirection.End, tween(260)) + fadeOut(tween(260)) },
                    ) {
                        // A dialog pauses the underlying entry (releasing its audio) but keeps the
                        // current run, loop and review in composition until the player comes back.
                        dialog("audio", dialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                            val view = LocalView.current
                            DisposableEffect(view) {
                                (view.parent as? DialogWindowProvider)?.window?.let { hideSystemBars(it) }
                                onDispose { hideSystemBars() }
                            }
                            AudioDevicesScreen(micGranted.value, ::requestMic, onBack = { nav.popBackStack() },
                                landscape = requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
                                onLandscape = ::setLandscape)
                        }
                        composable("home") {
                            HomeScreen(
                                repo = repo,
                                version = libraryVersion.intValue,
                                instrument = selectedInstrument.value,
                                onInstrument = { selectedInstrument.value = it },
                                onChanged = { libraryVersion.intValue++ },
                                onPlay = { id -> nav.navigate("play/" + Uri.encode(id)) },
                                onTuner = { nav.navigate("tuner") },
                                onCalibrate = { nav.navigate("calibrate") },
                                onSearch = { nav.navigate("search") },
                                onSing = { id -> nav.navigate("sing/" + Uri.encode(id)) },
                                onVocalRange = { nav.navigate("vocal-range") },
                                onPitchMirror = { nav.navigate("pitch-mirror") },
                                onSearchVocal = { nav.navigate("search-vocal") },
                            )
                        }
                        composable("search") {
                            SearchScreen(repo, onBack = { nav.popBackStack() }, onChanged = { libraryVersion.intValue++ },
                                onOpen = { id -> nav.navigate("play/" + Uri.encode(id)) { popUpTo("home") } })
                        }
                        composable("search-vocal") {
                            SearchScreen(repo, onBack = { nav.popBackStack() }, onChanged = { libraryVersion.intValue++ },
                                onOpen = { id -> nav.navigate("sing/" + Uri.encode("vocal:$id")) { popUpTo("home") } },
                                vocalMode = true)
                        }
                        composable("tuner") { TunerScreen(hasMic = micGranted.value, requestMic = ::requestMic, onBack = { nav.popBackStack() }) }
                        composable("calibrate") { CalibrationScreen(hasMic = micGranted.value, requestMic = ::requestMic, onBack = { nav.popBackStack() }) }
                        composable("vocal-range") { VocalRangeScreen(hasMic = micGranted.value, requestMic = ::requestMic, onBack = { nav.popBackStack() }) }
                        composable("pitch-mirror") { PitchMirrorScreen(hasMic = micGranted.value, requestMic = ::requestMic, onBack = { nav.popBackStack() }) }
                        composable("sing/{id}") { entry ->
                            val id = Uri.decode(entry.arguments?.getString("id") ?: "")
                            SingScreen(
                                repo = repo, exerciseId = id, hasMic = micGranted.value, requestMic = ::requestMic,
                                onBack = { nav.popBackStack() }, onRangeFinder = { nav.navigate("vocal-range") },
                            )
                        }
                        composable("play/{id}") { entry ->
                            val id = Uri.decode(entry.arguments?.getString("id") ?: "")
                            PlayScreen(repo = repo, songId = id, hasMic = micGranted.value, requestMic = ::requestMic,
                                onBack = { nav.popBackStack() }, onCalibrate = { nav.navigate("calibrate") })
                        }
                    }
                }
            }
        }
    }

    /** Real full screen: no status or navigation bar; a swipe from the edge shows them briefly. */
    private fun hideSystemBars(window: android.view.Window = this.window) {
        if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        micGranted.value = hasMic()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // On a cold launch onStart already scans. On a warm launch recheck the
        // system inventory and grants without trusting the incoming device extra.
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) devices.refresh()
        else handleIntent(intent)
    }

    /** Import a song JSON shared to the app (ACTION_SEND) or opened with it (ACTION_VIEW). */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val result = runCatching {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_STREAM)
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    when {
                        uri != null -> repo.importUri(uri)
                        text != null -> SharedLinks.find(text)?.let { importLink(it); return } ?: repo.importAny(text, intent.getStringExtra(Intent.EXTRA_SUBJECT))
                        else -> return
                    }
                }
                Intent.ACTION_VIEW -> repo.importUri(intent.data ?: return)
                else -> return
            }
        }
        result.onSuccess { Toast.makeText(this, "Imported “${it.song.title}”", Toast.LENGTH_SHORT).show(); libraryVersion.intValue++ }
            .onFailure { Toast.makeText(this, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
        setIntent(Intent(Intent.ACTION_MAIN))
    }

    /** A shared Songsterr/Classtab link: download and convert in the background. */
    private fun importLink(link: SharedLinks.Link) {
        Toast.makeText(this, "Downloading tab…", Toast.LENGTH_SHORT).show()
        setIntent(Intent(Intent.ACTION_MAIN))
        lifecycleScope.launch {
            withContext(Dispatchers.IO) { runCatching { repo.save(SharedLinks.download(link)) } }
                .onSuccess { Toast.makeText(this@MainActivity, "Imported “${it.song.title}”", Toast.LENGTH_SHORT).show(); libraryVersion.intValue++ }
                .onFailure { Toast.makeText(this@MainActivity, "Import failed: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }
}
