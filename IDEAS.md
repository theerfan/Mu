# Mu feature ideas

These seven proposals came out of a review of [Mu v0.2.32](https://github.com/theerfan/Mu/tree/v0.2.32) with Gemini Neon. They're saved for future discussion. No work is scheduled.

**Start by combining** one-tap retries, take replay and audio health monitoring (1, 2 and 5). Together they let a player hear what happened, check whether Mu received the guitar signal and try the passage again. Memory mode and practice history (3 and 4) would come next.

## 1. One-tap mistake practice

After pausing and dragging back to a mistake, tap **Retry this part** on the frozen fretboard. Mu would start one bar before the difficult change, slow the passage down and repeat it hands-free. Only the selected passage would count toward the result.

After two clean passes, gradually increase the tempo toward 100%. Keep **Done** within reach to return to the song. This would bring the retry tools from Results directly into review.

## 2. Hear exactly how you played

Extend Sound Check's replay capability to song practice. With the player's permission, keep the last few seconds of guitar input in memory. While paused, offer three ways to listen.

- **My take** plays the guitar signal Mu received.
- **Reference** plays the chart's note guide for the same passage.
- **Both** plays them together, aligned in time so early or late attacks are easy to hear.

Keep the clip local and discard it when the session ends.

## 3. Memory mode

Gradually remove cues as the player learns a passage. Keep the tempo steady while reducing visual help so the player can tell what made the passage harder.

| Stage | What the player sees or hears |
| --- | --- |
| Learning | All notes and fret numbers |
| Familiar | Fret numbers gradually fade |
| Memorizing | Chord names and rhythm only |
| Performing | Backing track and section names, with the scrolling tab hidden |

Mu would keep listening and scoring throughout. After repeated mistakes, briefly reveal just the troublesome notes. The goal is to play the song from memory.

## 4. Persistent practice history

Mu currently keeps detailed passage results only while the arrangement is open. Save the passage, arrangement, tempo and recent accuracy locally on Android so the next session can start with a useful warm-up. Keep browser history session-only.

For example, the home screen could offer a choice like this.

> **Continue practicing**\
> Chorus · Bars 24–28\
> Last attempt · 78% accuracy at 85% speed\
> **Warm up** · **Play entire song**

Occasionally revisit older passages to find out what still needs practice.

## 5. Audio health monitoring

With headphones connected to a Spark GO, a player can hear the guitar directly from the amp even when Mu receives no USB audio.

- Show the active input and a live guitar level meter in the pause mixer.
- During playback, distinguish a quiet signal from a stalled audio stream or a disconnected USB device.
- Flag confirmed interruptions and exclude affected notes from scoring and automatic tempo changes.

A missed note alone cannot establish that the connection failed. Keep uncertain cases separate from confirmed audio interruptions.

## 6. Individual instrument mixer

For songs with separate backing parts, give drums, bass, rhythm guitar, lead guitar and other available instruments their own volume and mute controls. A player could mute the part they're learning and play it with the rest of the band.

A single mixed recording would keep its existing backing volume control.

## 7. Hands-free controls

Let players map keyboard shortcuts or a compatible Bluetooth foot pedal to pause and resume, retry the last passage, change tempo and toggle a loop. Keep the Spark GO connected over USB for guitar and headphone audio.
