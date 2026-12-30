# Mu for Android (debug MVP)

Kotlin + Jetpack Compose UI, NDK/CMake native audio on Oboe, and the shared C++ core (`../dsp` + `../core`).
minSdk 26 (Android 8.0), target/compile 35, ABIs arm64-v8a + x86_64.

## Build
```
# JDK 17+ and an Android SDK with: platforms;android-35 build-tools;35.0.0 ndk;27.2.12479018 cmake;3.22.1
ANDROID_HOME=/path/to/sdk ./build_apk.sh      # JVM unit tests + debug APK -> ../dist/mu-debug.apk
```
Every push to `main` starts the Android workflow. It runs native and Android tests and publishes a versioned APK.
Open the [latest release](https://github.com/theerfan/Mu/releases/latest) and select `mu-v0.2.<run number>.apk` under **Assets**.
All builds, CI and local, sign with the committed `app/debug.keystore`, so a new APK installs over the
old one (an APK from before this change needs one uninstall).

## Install (sideload)
* USB: enable Developer options → USB debugging, then `adb install -r dist/mu-debug.apk`.
* Without a computer: copy `mu-debug.apk` to the phone (Drive, USB, …), open it from Files, and allow
  "Install unknown apps" for that app when Android asks.
* On first launch, grant microphone access.

## First run

1. Open **Audio**. Select input and output independently. **Auto** prefers USB. **Use USB only** keeps recording and playback on USB. If Mu cannot open both, it stays silent. Choose **Android default** for normal system routing. Use **Test output** to check the headphones.
2. Play one string. Check that the input meter moves. For stereo interfaces use the channel with the clean guitar signal, or let Auto choose the stronger channel. Raise **Detection gain** for quiet inputs. Lower it if the meter clips. Live monitoring starts off. You can replay the short clip captured by **Sound check**.
3. In **Tuner**, tap a peg to lock that string, including E2 or E4. Tap **Hear** to play a reference tone. **Auto** follows the closest standard open string. The green zone is within five cents. When a fading note becomes hard to measure, **Last reading** briefly shows the last reliable value in gray. Pick the string again for a fresh reading.
4. Use **Calibrate** for each input and output pair. With headphones use **Tap-along**. Count four clicks, then strum muted strings on the next 16. Speaker-to-mic loopback is available only when the built-in mic and speaker are active.
5. Pick a song, set the tempo (40–150 %), toggle the metronome and press **Start**.

Watch the label above the playhead. Correct notes turn green. A check means on time, and arrows show early (←) or late (→) with the offset in milliseconds. A red × means missed and a red ! means wrong pitch. In Wait mode the label shows **Matched** or **Skipped**.

The whole app follows rotation. Switch on **Audio → Keep landscape** to stay sideways across screens, either side up.

## Pause and mix

Tap the fretboard to freeze the song with your results still visible. Drag the notes right to rewind or left to move ahead.
For a longer jump, use the timeline at the bottom. Releasing a drag leaves playback paused. Tap the fretboard again to
play from that spot without a count-in. Replayed notes get graded again. The singing lane uses the same tap and drag gestures.

Tap **Ⅱ Menu** at the top right or press Back to open the full pause menu. Choose **Review** to return to the frozen
chart, or **Resume** for a count-in. In landscape, the mixer is beside Resume. In portrait, it sits below Resume.

- **Backing** adjusts the band or your imported recording. It starts at 25% for songs without a saved level.
- **My guitar** sends a live copy of the selected external input to USB or wired headphones. Play while paused to set it. It starts off for each new session and resets if the route changes. Detection gain only affects the analyzer.
- **Note guide** controls the synthesized guitar part. **Guide (auto)** sets how loud it gets when you fall behind. Mu saves backing and guide levels per song.
- **Metronome** controls the count-in and the optional beat during the song. Turn it down to Off for a visual countdown. This level also applies to singing exercises. Calibration and Sound check use their own test levels.

For the Spark GO, start with **My guitar** off and lower **Backing** first. The [GO’s Guitar Volume knob](https://help.positivegrid.com/hc/en-us/articles/13744445585933-USB-Audio-with-Spark-GO) controls the direct signal in headphones. If you need another copy from Mu, raise **My guitar** gradually. The USB round trip can add a short echo.

## Sound check

Open **Audio → Sound check**. Confirm the input, output and calibration status. Wear headphones and mute
the strings through five quiet clicks. When the prompt turns green, pick one open string and let it ring.
Tap **Hear input** to replay the 7.5 seconds of detector input through the selected output. The clip stays
in memory until you retry, leave the check or lose the connection. Regular practice does not record takes.

A repeated series of peaks at a consistent delay suggests playback bleed. Try a lower playback volume
and compare a clean amp preset. The noise level is measured before the clicks. Decay shows how far the
level fell in one second, when the recording extends that far beyond the peak.

## Spark GO USB on Android (experimental)

Positive Grid [supports computer USB audio and excludes Android](https://help.positivegrid.com/hc/en-us/articles/29251470632973-USB-Recording). Mu includes an experimental alternative for phones with USB host support. The app needs the Spark GO USB device to appear on the Android USB bus. The separate MIDI device cannot carry guitar audio.

1. Disconnect Spark GO Audio from Bluetooth, power on the GO, connect it to the phone with a data cable and plug headphones into the amp.
2. Open **Audio**. If Android already offers Spark GO USB input and output, try selecting both. If either port is missing, tap **Connect Spark GO** and allow USB access. You can tap it before connecting the cable. Keep Audio open while the GO starts up. Tap **Use Android audio** to release it.
3. Look for a clear change on the input meter while picking an open string. Test the output, then tune and run tap-along calibration. If the amp goes away, reconnect and grant permission as needed. Direct mode does not use the phone speaker.

When the GO is plugged in, Android may offer to open Mu for the audio device. Accepting grants access for this connection. After unplugging, Android can ask again. If direct USB is saved, open **Audio** and tap **Reconnect Spark GO** or **Retry**. Leave Audio open while you plug in the amp. Mu waits for the audio device and asks for access if needed. If an authorized GO takes a moment to start streaming, Mu tries twice more. Direct mode stays silent on disconnect.

**USB devices** counts devices Android exposes to apps. **Android audio** counts USB ports available to the system audio service. Direct USB can still work with zero Android inputs. **Auto** and **USB only** can use a single authorized GO directly if Android lacks one or both ports. This does not override an explicit input or output choice.

* **Spark GO USB · 10d6:0211** is the audio device. If asked, tap **Allow USB access** after reconnecting.
* **Spark GO MIDI · 295d:0212** alone means the phone has detected the control interface. Give the amp time to start. If the audio device never appears, disconnect Bluetooth audio and reconnect the powered amp.
* **No USB devices visible** means Android returned an empty USB list. [Unlock the phone before reconnecting](https://www.samsung.com/us/support/troubleshoot/TSG10005233/). If needed, [restart the GO](https://help.positivegrid.com/hc/en-us/articles/45070554755341-No-Sound-Troubleshooting-for-Spark-GO) with USB unplugged. Hold Power/Pair alone for over 10 seconds until it turns off, release it and turn it on again. Check whether the same cable and powered GO appear on a computer. If the phone has a USB host (OTG) switch, check that too.
* **Copy USB details** copies the phone model, Android version, USB IDs, ports, permission state, recent changes in the USB list and any current error to the clipboard. It leaves out recordings and serial numbers.

This is an app-only USB streaming implementation. It checks the configuration for the observed 10d6:0211 audio device and uses its UAC1 stereo playback and mono capture endpoints at 44.1 kHz. It does not install anything into Android or change firmware. It may fail if the phone cannot enumerate the GO, the USB interfaces cannot be claimed, or a firmware version exposes a different format. Descriptor and synthetic PCM tests run on the host. Live duplex streaming still needs validation on physical Android hardware.

## Songs
**Online search** (home screen → *Search songs & tabs*): searches Songsterr (band songs; pick your guitar
part, and the drums, bass, vocal melody and up to two other guitars become the synth band) and Classtab (~4000 free
classical tabs in plain text). Results are converted on the phone (`online/Online.kt`, `song/AsciiTab.kt`) and saved
with your songs, so they work offline afterwards. Songsterr is used through its unofficial web API: it can change or
block clients at any time, and it's for personal practice only. You can also *Share* a Songsterr/Classtab link or any
plain-text tab to Mu.

**Versions**: every song gets *Basics* (bass note on chord changes, notes on the beat), *Simplified* (3-string shapes
from the real voicing, fast runs thinned) and *Full*, each with a 1–10 level and a "what makes it hard" breakdown
(speed, chord types, change rate, notes at once, fretboard range, techniques) — `song/Arrangement.kt`.

**Backing** (per song, on the setup screen): *Band* = the song's own other instruments when it has them, else a
generated bass + drum groove; *Recording* = an audio file you pick (decoded on the phone, slowed with the tempo
without changing pitch; set where the first tab note falls in it); *Guide* = your part played softly, either always or
only after you miss notes. Rendered by the C++ synth in `core/src/synth.cpp`. On the phone speaker the mic hears it
too, so use headphones for fair scoring.

Bundled (all self-authored): *Mu Chord Etude* (open strings, open chords incl. C/Cmaj7, mixed bars; written by
`importer/samples/make_chord_etude.py`), *Mu Exercise 1* and *2* (the importer test pieces).

Your own songs: convert Guitar Pro (.gp3–.gp7/.gpx), MusicXML or alphaTex on a computer with the importer, then
get the JSON onto the phone:
```
cd importer && npm install
node mu-import.mjs song.gp5 --list          # list tracks
node mu-import.mjs song.gp5 --track 1 -o song.json
```
On the phone either tap **Import** beside search, or *Share* / *Open with* the JSON from any app (Files,
Drive, a chat app) and pick Mu. Imported songs live in app storage; delete them with the bin icon.

## Play screen
Choose a version and tempo in setup. **Backing** controls the band and note guide. **Options** includes the metronome, count-in volume and automatic speed increases in loops.

Tap **Tune** in setup to use the chart’s open strings. If a capo is specified, put it on first.
The tuner adjusts the targets for that fret. Tap **Capo** to check the strings with the capo off.
On six-string charts, changed strings have a gold ring. A single change selects that string automatically.
The home tuner stays in standard tuning.

**Practice this part** on the results screen suggests a passage using missed notes, pitch and timing.
Select a tile to inspect that passage. If you hit fewer than three quarters of the targets above 75% tempo,
Mu suggests a slower retry and keeps the previous speed available. Choose **In context** for full speed with the adjacent bars. The previous bar
leads you in when available. Only the selected bars count. Mu keeps the last two attempts per passage
while the arrangement is open, including completed loops.

On the fretboard, **H** means hammer-on, **P** means pull-off, and **P.M.** means palm mute.
A slide points toward the destination fret. Bend amounts are in semitones. These are playing instructions.
Mu grades pitch and timing without trying to verify your fingering.

Use the timeline below the pause panel to jump to a note or drag
from either end to set a loop. The bar loop starts at the current bar and includes up to four bars, following meter
and tempo changes. You can also choose a named section. Change speed from 40% to 150% in setup or during play.

The results show early, on-time and late hits, plus the average distance from the beat. A note within 40 ms
counts as on time. Wait mode shows matches and skips separately. Seeking, looping and Wait mode count as
practice and leave personal bests unchanged. Open **Audio** from pause or results to check the input without losing your place.
Returning from Audio resets software guitar monitoring to off.

## How it works
```
Oboe output callback (audio thread, drives the clock)
  ├─ reads the mic stream non-blocking (same callback, full duplex) → SPSC float ring (128 k samples)
  └─ synthesises metronome/count-in clicks from a double-buffered schedule (output frame numbers)
Analysis thread (std::thread)
  ├─ maps input frames → output-timeline frames (AAudio timestamps of both streams; fallback: callback pairing)
  ├─ song time = (output frame − song start frame)/sr − calibrated offset
  └─ mode: Tuner (YIN + multi-cycle correlation) | Calibrate (onset collector) | Play (mucore::PlayAnalyzer) → SPSC judgement queue
UI (Compose, every frame): song time from the output timestamp, polls judgements over JNI
```
* Audio callback: no allocation, locks, logging or JNI; only ring writes, atomics and click synthesis.
  All analyzers preallocate; `core/test/test_core.cpp` checks `PlayAnalyzer::process` makes 0 allocations.
* Standard audio uses Oboe, tries unprocessed capture and requests low latency. Explicit device selections use shared streams. Mu checks device IDs and attempts to turn off automatic gain, noise suppression and echo cancellation. Stereo outputs carry the practice mix on both sides.
* Direct Spark GO mode uses the same mixer and analyzers with Android's USB file descriptor and a native isochronous transfer thread. Ten 1 ms USB packets per block carry 441 playback frames. Input packet lengths are checked and aligned to the playback clock.
* Scoring (`core/src/practice.cpp`): onset → nearest unmatched expected event within ±130 ms. Single notes: YIN
  (median of 3 frames, 40 ms after the attack): exact = hit, ±12/24 = octave (half points), else wrong. Chords:
  `gdsp::ChordVerifier` strict mode on 60 ms–0.8 s after the onset with the pre-onset spectrum subtracted; its
  weakest expected pitch class and strongest extra pitch class become "missing"/"extra" feedback. Events with no
  onset become misses after the timing window and detection grace period. Extra attacks carry no penalty.
* The C++ core (`core/`, `dsp/`) has no Android dependencies, so an iOS shell only needs its own audio I/O and UI.

## Tests
* `core/`: `cmake -S core -B core/build && cmake --build core/build && core/build/mucore_tests` — SPSC queue
  across threads, calibration math, tuner, and an end-to-end play-along on synthetic plucks/strums at 44.1 and
  48 kHz (hit, late, early, wrong note, miss, octave, C vs Cmaj7 both ways with missing/extra B), 0 allocations.
* `android/`: `./gradlew testDebugUnitTest` — song parsing/validation of all bundled songs, tempo map → beats,
  clicks and tempo scaling, judgement unpacking, summary/streak/score maths, feedback texts, tuner maths.
* `dsp/test/run_tests.sh` — DSP synthetic tests.

## Known gaps
* Checked app launch, a complete timed run and stepping through Wait mode with Skip on an API 36
  emulator with host audio disabled. Real microphone input, audio routing, latency and effect disabling still need device tests.
* Text tabs use approximate rhythm. Timing comes from column spacing within each bar.
* With the phone speaker, the mic hears the metronome; clicks can register as extra/wrong onsets. Use headphones or
  turn the in-song metronome off. Same for tap-along calibration.
* The highway is Compose Canvas (fine at 60 fps for these songs); a GPU renderer would be needed only for very
  dense songs.
* Techniques (bends, slides, hammer-ons) are shown nowhere and scored like plain notes; legato notes without an
  attack are often missed by the onset detector.
* Chord scoring needs the exact voicing from the tab (strict mode); songs with chord names only would need
  `strict = false`.
