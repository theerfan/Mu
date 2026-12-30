# Mu in the browser

Open **Mu.html** in a current desktop browser. You can copy just that file to another computer. The score reader, the WebAssembly audio engine and three Mu exercises are embedded. After the build, no server or network connection is required.

## Start practicing

- Press **Space** or the green play button to try the first exercise. Click the title to choose another exercise or a track you imported this session.
- **Import song** accepts Guitar Pro, MusicXML with string and fret information, alphaTex, Mu JSON, plain-text tabs and browser-decodable recordings. You can also drop a file onto the player. Pick a track if the score has several playable stringed parts.
- For guitar, play the fret number when it meets the green line. The high string is on top. Use the arrow keys to step through notes. Before playing, click a note to hear it.
- Tap the moving chart to pause and keep the results visible. Drag right to rewind or left to move ahead. Tap again to resume from there. The pause button at the top right opens the mixer.
- For singing, select **Singing**. The target follows the highest note of each event in the chosen part. Use the settings button to shift the key. With the mic enabled, the blue line shows your pitch.
- Use **−** and **+** by the percentage to change speed from 40% to 150%. Click the percentage for normal speed. The buttons above the chart change horizontal zoom.
- Select **Loop section** to repeat the current section. Press **L** for a custom range. Choose the first and last bars to include or switch to **Seconds** for precise cuts. Audio-only recordings use seconds. Click a section name below the chart to jump there.
- To practice by ear, drop a recording in the player. Click the waveform to seek, or use the arrow keys to skip five seconds. The browser handles decoding and pitch preservation. Audio alone provides no note targets or scoring.
- To play a recording **with** a chart, load the chart first, open **Practice settings → Timing & recording**, attach the recording and enter the time of the chart’s first beat in that recording. This replaces any embedded Mu backing parts. Turn off **Guide** to mute the synthesized lead.

## USB guitar and headphones

Open **Audio → Enable input** and allow microphone access. Choose your guitar interface as input and, if available, output. If the browser lists only the default output, choose the amp in system sound settings. **Test output** plays a short note. The guide, clicks, reference tones and imported recordings all use the same output. Plug headphones into your interface for direct guitar monitoring.

Open **Practice settings** to pause and mix the backing, note guide and metronome. A silent metronome keeps the visual count-in. **My guitar** adds a live copy of the selected channel before detection gain. It starts off and needs an explicitly selected external instrument input and headphone output that the browser can identify. If you already hear your guitar from the amp, leave it off to avoid an echo. On [Spark GO](https://help.positivegrid.com/hc/en-us/articles/13744445585933-USB-Audio-with-Spark-GO), the Guitar Volume knob sets the direct guitar level.

Play a string and check the input meter. Select a specific channel if another channel carries effects or playback. Raise detection gain for quiet signals and lower it for clipping. Open **Tuner** and choose a string to lock it. The targets follow the current chart’s tuning and capo. **Auto** uses chromatic tuning. Six-string charts highlight the strings to retune. Use the capo toggle to check an open string before fitting the capo.

With input enabled, open **Audio → Sound check**. Mute the strings through the quiet clicks, then pick once when prompted. **Hear input** replays 7.5 seconds of detector input through the current output. Closing the check discards the clip. The check flags possible bleed only after repeated peaks at a consistent delay.

For Spark GO, choose **Spark GO USB**. [Bluetooth playback takes priority over USB](https://help.positivegrid.com/hc/en-us/articles/13744507508237-Digital-Audio-Input-Priority-Bluetooth-Audio-USB-Audio). If macOS 26 shows the GO only under outputs, check [Positive Grid’s firmware guidance](https://help.positivegrid.com/hc/en-us/articles/43767974444941-How-to-Fix-Spark-GO-USB-Audio-Input-Issue-on-macOS-26).

## Microphone and session data

The mic is optional. **Mic off** turns on live feedback when clicked. **Wait mode** holds each target until you match it or skip. The tuner uses one string at a time. Wear headphones to prevent the guide from registering as your performance. If attacks consistently register late, increase the mic offset in settings.

On the fretboard, correct notes turn green. The label above the playhead shows on time (✓), early (←) or late (→) with the timing offset in milliseconds. A red × means missed and a red ! means wrong pitch. In Wait mode the label shows **Matched** or **Skipped**. The timing summary counts only correct, timed guitar notes. It shows how far you were from the beat on average, so early and late notes cannot cancel each other out.

Review the two-bar tiles after playing guitar with input enabled. The highlighted passage favors repeated problems. Pick a tile to retry or play in context at full speed. If you hit fewer than three quarters of the targets above 75% tempo, Mu suggests a slower retry and keeps the previous speed available. The timed exercise includes the preceding bar if available. Only the selected bars are scored. While looping, open **Loop → Review last loop** to compare attempts. The comparison resets when you change charts.

**H**, **P** and **P.M.** mark hammer-ons, pull-offs and palm muting. Bend distances are in semitones. Technique labels are instructions, and scoring still uses pitch and timing.

Before playing, click anywhere on a fret’s visible length to jump to its start. Clear a loop while playing to continue past its previous end.

Mic input is analyzed locally. Switching away pauses playback and releases the mic. Reloading closes the current session and clears its imports and results. Mu does not upload files or store practice history.

If your browser blocks local microphone access, try Chrome, or serve the build on the loopback interface from the repository root.

```sh
python3 -m http.server 8080 --bind 127.0.0.1 --directory dist
```

Open [Mu on localhost](http://127.0.0.1:8080/Mu.html) and grant microphone access if desired. Stop the server with Control-C.

## Scope

This version focuses on song practice. Online catalog search, the Android lesson library, alternate difficulty arrangements and automatic latency calibration are outside this build. Text tabs estimate rhythm from spacing, bar lines and the supplied tempo. Repeats follow written order. The browser shares the Android note and chord detectors, which can miss quiet attacks or confuse similar chords. Playback of large recordings requires enough memory to decode the file for its waveform.

## Rebuild from source

Use Node 22 or later, npm and the [WASI SDK](https://github.com/WebAssembly/wasi-sdk/releases) for your host. Tested with Node 24 and WASI SDK 35. From the repository root, run

```sh
npm ci --prefix importer
npm ci --prefix web
WASI_SDK_PATH=/path/to/unpacked-wasi-sdk npm --prefix web run build
```

The result is `dist/Mu.html`. The intermediate `dist/engine.wasm` is only used when bundling. The HTML in the source directory is a template. For JS or CSS changes after the first build, run `node web/build.mjs`.

The WebAssembly bridge compiles the project’s C++ practice, synth, vocal and DSP sources. The browser and CLI share [score.mjs](../importer/score.mjs) and [alphaTab 1.8.4](https://github.com/CoderLine/alphaTab) under MPL 2.0.

## Tests

```sh
npm --prefix importer test
npm --prefix web test
npm --prefix web run smoke                # installed Google Chrome
cd web
npx playwright install firefox webkit
BROWSER=firefox npm run smoke
BROWSER=webkit npm run smoke
```

Browser checks open the built file directly. They exercise imports, playback, looping, recording playback and mic denial. A synthetic E2 signal goes through a MediaStream and AudioWorklet for the tuner, Wait mode and vocal tests. The tests reject unexpected HTTP requests and page exceptions. Physical input, output and latency need separate hardware testing.
