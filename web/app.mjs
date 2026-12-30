import etude from '../importer/samples/chord_etude.json';
import exercise1 from '../importer/samples/exercise1.json';
import exercise2 from '../importer/samples/exercise2.json';
import { prepare, importFile, textTab, pcs, noteName, standard, lowerBound, at, clamp } from './song.mjs';
import { Audio } from './audio.mjs';
import { soundCheck } from './sound-check.mjs';
import { devicePanel } from './devices.mjs';
import { recordingSong, waveform } from './recording.mjs';
import { icon } from './icons.mjs';
import { passages, review, practicePanel } from './practice.mjs';
import { cover, draw } from './chart.mjs';
import { noteResult, timingSummary } from './feedback.mjs';

const $ = (id) => document.getElementById(id);
const pressed = (id, value) => $(id).setAttribute('aria-pressed', String(value));
const time = (t) =>
  Math.floor(Math.max(0, t) / 60) + ':' + String(Math.floor(Math.max(0, t)) % 60).padStart(2, '0');
const numeric = (id) => clamp(Number($(id).value), Number($(id).min), Number($(id).max));
const library = [exercise1, etude, exercise2].map((s) => prepare(s));
const audio = new Audio(),
  core = audio.core;
const state = {
  song: null,
  pos: 0,
  speed: 1,
  zoom: 1,
  voice: false,
  shift: 0,
  wait: false,
  guide: true,
  click: false,
  loop: null,
  marks: new Map(),
  recent: null,
  trace: [],
};
let run = null,
  recording = null,
  positionAt,
  connecting = false,
  pendingPlay = 0;
let reviewing = false;
let drag = false,
  tunerOwnsMic = false,
  lastPitchTime = -Infinity,
  micRequest = 0,
  loadRequest = 0;
const rail = $('seek').parentElement;
const check = soundCheck(audio, modal, warn);
const devices = devicePanel(audio, { modal, startMic, stopMic, pause, warn, check });
let targetMidi = null;
let parts = [], drill = null, lastLoop = null;

function warn(message = '') {
  const dlg = document.querySelector('dialog[open] .error');
  if (dlg) dlg.textContent = message;
  else {
    $('alert').hidden = !message;
    $('alert').firstElementChild.textContent = message;
  }
}
function feedback(message = '', bad = false) {
  $('feedback').textContent = message;
  $('feedback').classList.toggle('bad', bad);
}
let resultTimer;
function mark(i, correct, result, offset, miss = false) {
  state.hits += Number(correct) - Number(state.marks.get(i)?.correct ?? false);
  const mark = { correct, result, offset, miss };
  state.marks.set(i, mark);
  if (result && !state.voice) {
    state.recent = mark;
    clearTimeout(resultTimer);
    resultTimer = setTimeout(() => {
      state.recent = null;
      if (run?.held || !run) render();
    }, 1400);
  }
  showScore();
}
function showScore() {
  $('score').hidden = !state.marks.size;
  $('score').textContent = state.hits + ' / ' + state.marks.size;
}
function setReview(active) {
  reviewing = active;
  $('chart').classList.toggle('reviewing', active);
  feedback(active ? 'Paused · Drag to review · Tap to resume' : '');
}
function clearScore() {
  setReview(false);
  state.hits = 0;
  state.marks.clear();
  state.recent = null;
  clearTimeout(resultTimer);
  state.trace.length = 0;
  showScore();
}
function render() {
  const { song, pos, speed } = state;
  const section = at(song.sections, pos);
  if (song.file) {
    $('bar').textContent = pos.toFixed(2) + ' s';
  } else {
    const beat = at(song.beats, pos);
    $('bar').textContent = 'Bar ' + (beat.bar + 1) + ' / ' + (song.beats.at(-1).bar + 1);
    $('meter').textContent = beat.num + '/' + beat.den;
    $('bpm').textContent = Math.round(at(song.map, pos).bpm * speed) + ' BPM';
  }
  if ($('section').textContent !== section.name) $('section').textContent = section.name;
  if (!drag) $('seek').value = Math.max(0, pos);
  rail.style.setProperty('--value', clamp(pos / song.end, 0, 1) * 100 + '%');
  $('elapsed').textContent = time(pos);
  $('speed').textContent = Math.round(speed * 100) + '%';
  $('slower').disabled = speed <= 0.4;
  $('faster').disabled = speed >= 1.5;
  $('zoomIn').disabled = state.zoom >= 3;
  $('zoomOut').disabled = state.zoom <= 0.5;
  for (const b of $('sections').children)
    b.setAttribute('aria-pressed', String(+b.dataset.start === section.t));
  if (reviewing && !song.file && !state.voice) {
    const i = lowerBound(song.events, pos + 0.0005) - 1;
    const mark = state.marks.get(i);
    state.recent = mark?.result && pos - song.events[i].t <= 1 ? mark : null;
  }
  positionAt = song.file ? waveform($('chart'), state) : draw($('chart'), state);
}
function pressPlay(playing) {
  icon($('play'), playing ? 'pause' : 'play');
  $('play').setAttribute('aria-label', playing ? 'Pause' : 'Play');
  $('play').title = (playing ? 'Pause' : 'Play') + ' (Space)';
}
function removeRecording() {
  if (recording) {
    audio.useRecording(null);
    recording.onerror = null;
    recording.pause();
    URL.revokeObjectURL(recording.src);
    recording = null;
  }
  $('recording').value = '';
  $('recStart').value = 0;
  $('removeRecording').hidden = true;
}
function choose(song) {
  muteMonitor();
  pause();
  removeRecording();
  clearScore();
  warn();
  state.song = song;
  parts = song.file ? [] : passages(song);
  state.pos = 0;
  state.shift = 0;
  $('transpose').value = 0;
  document.body.classList.toggle('audioOnly', !!song.file);
  for (const [id, label] of [
    ['prev', 'Previous'],
    ['next', 'Next'],
  ]) {
    $(id).title = label + (song.file ? ' 5 seconds' : ' note');
    $(id).setAttribute('aria-label', $(id).title);
  }
  $('stepHint').textContent = song.file ? 'Skip 5 seconds' : 'Step through notes';
  if (song.file) {
    stopMic();
    attach(song.file);
  }
  song.low = song.events.reduce((m, e) => Math.min(m, e.pitch), 127);
  song.high = song.events.reduce((m, e) => Math.max(m, e.pitch), 0);
  if (song.high - song.low < 6) {
    song.low -= 3;
    song.high += 3;
  }
  cover($('cover'), library.indexOf(song));
  $('title').textContent = song.title;
  $('track').textContent = song.artist ? song.artist + ' · ' + song.track : song.track;
  const tuning = song.file
    ? ''
    : song.tuning.join() === standard.join()
      ? 'Standard'
      : song.tuning.map((x) => pcs[x % 12]).join(' ');
  $('setup').textContent = song.file ? 'Audio only' : tuning + (song.capo ? ' · Capo ' + song.capo : '');
  $('setup').title = $('setup').textContent;
  $('track').title = $('track').textContent;
  $('bandRow').hidden = !song.backing.length;
  $('seek').max = song.end;
  $('duration').textContent = time(song.end);
  $('sections').replaceChildren();
  $('ticks').replaceChildren();
  for (const s of song.sections) {
    const b = document.createElement('button');
    b.textContent = s.name;
    b.dataset.start = s.t;
    b.onclick = () => {
      if (state.loop) applyLoop(s);
      else seek(s.t);
    };
    $('sections').append(b);
    if (s.t > 0) {
      const tick = document.createElement('i');
      tick.style.left = (s.t / song.end) * 100 + '%';
      $('ticks').append(tick);
    }
  }
  setLoop(null);
  render();
}
function setLoop(range) {
  drill = lastLoop = null;
  state.loop = range;
  pressed('loop', !!range);
  $('clearLoop').hidden = !range;
  $('loopSection').hidden = !!range;
  $('clearLoop').title = range ? time(range.t) + ' – ' + time(range.end) : '';
  rail.style.setProperty('--a', range ? (range.t / state.song.end) * 100 + '%' : '0%');
  rail.style.setProperty('--b', range ? (range.end / state.song.end) * 100 + '%' : '0%');
}
function startTime() {
  return state.loop?.t ?? 0;
}
function endTime() {
  return state.loop?.end ?? state.song.end;
}
function clock() {
  return state.song.file ? recording.currentTime : (audio.now - audio.outputDelay - run.origin) * state.speed;
}
function pause() {
  pendingPlay++;
  if (run && !run.held && (!state.song.file || recording)) state.pos = clamp(clock(), run.start, endTime());
  if (run) cancelAnimationFrame(run.frame);
  run = null;
  audio.stop();
  recording?.pause();
  $('skip').hidden = true;
  pressPlay(false);
  if (state.song) render();
}
function pauseToReview() {
  clearTimeout(resultTimer);
  setReview(true);
  pause();
}
function seek(t, resume = !!run, lead = false) {
  pause();
  state.pos = clamp(t, startTime(), endTime());
  clearScore();
  render();
  if (resume) play(lead);
}
function preview(event, when, group = 'guide') {
  const gain = group === 'guide' ? numeric('guideVol') / 100 : 1;
  if (state.voice) audio.note(event.pitch + state.shift, event.dur / state.speed, 3, when, gain, group);
  else
    event.notes.forEach((n, k) =>
      audio.note(
        n.midi,
        Math.max(0.18, event.dur / state.speed),
        0,
        when + 0.011 * k,
        .96 * gain / Math.sqrt(event.notes.length),
        group,
      ),
    );
}
function step(delta) {
  if (state.song.file) {
    const dest = state.pos + delta * 5;
    seek(dest, !!run && dest < endTime());
    return;
  }
  if (run?.held && delta > 0) {
    advance(false);
    return;
  }
  const ev = state.song.events;
  const i = delta > 0 ? lowerBound(ev, state.pos + 0.005) : lowerBound(ev, state.pos - 0.005) - 1;
  const e = ev[i];
  if (e && e.t >= startTime() && e.t < endTime()) jump(e);
  else seek(delta > 0 ? endTime() : startTime(), false);
}
async function jump(event) {
  seek(event.t, false);
  try {
    await audio.enable();
    if (!run) preview(event, audio.now, 'preview');
  } catch (e) {
    warn(e.message);
  }
}
function resetChart() {
  const { events } = state.song;
  core.beginChart();
  if (!state.voice && !state.wait) {
    for (let i = run.base; i < run.to; i++) {
      const event = events[i];
      audio.write(event.notes.map((n) => n.midi));
      core.attack(event.t / state.speed, event.notes.length);
    }
    core.startChart();
  }
}
async function play(lead = true) {
  if (run) return;
  const token = ++pendingPlay;
  try {
    await audio.enable();
    audio.master.gain.value = +$('volume').value;
    if (token !== pendingPlay) return;
    audio.band.gain.value = state.song.file ? 1 : numeric('bandVol') / 100;
    audio.useRecording(recording);
    if (state.song.file && !recording) throw Error('Select a playable recording.');
    if (state.wait && !audio.mic) throw Error('Enable the mic to use Wait mode.');
    if (state.pos >= endTime() - 0.001 || state.pos < startTime()) state.pos = startTime();
    const { pos, song, speed } = state;
    if (song.file) {
      setReview(false);
      recording.currentTime = pos;
      recording.volume = 1;
      recording.preservesPitch = true;
      recording.playbackRate = speed;
      run = { start: pos };
      pressPlay(true);
      await recording.play();
      if (token === pendingPlay) run.frame = requestAnimationFrame(frame);
      return;
    }
    const first = lowerBound(song.events, pos - 0.0005),
      last = lowerBound(song.events, endTime() - 1e-6),
      to = drill?.until ?? last,
      base = Math.min(to, Math.max(first, drill?.first ?? 0));
    if (state.wait && base >= to) throw Error('No targets left in this passage. Restart or change the loop.');
    if (pos === startTime()) clearScore();
    else if (reviewing) {
      // Keep every mark visible during review. Replace only replayed notes.
      for (const [i, mark] of state.marks) {
        if (i < base || i >= to) continue;
        state.hits -= Number(mark.correct);
        state.marks.delete(i);
      }
      state.trace = state.trace.filter(([t]) => t < pos);
      state.recent = null;
      setReview(false);
      showScore();
    }
    const beat = at(song.beats, pos),
      length = ((60 / at(song.map, pos).bpm) * 4) / beat.den / speed;
    const count = lead && !state.wait ? +$('count').value : 0;
    audio.stop();
    run = {
      base,
      to,
      next: state.wait ? base : first,
      guideEnd: last,
      beat: lowerBound(song.beats, pos - 0.001),
      band: lowerBound(song.backing, pos - 0.001),
      start: pos,
      held: false,
      firstBeat: length,
      count,
      recordingStarted: false,
      hits: 0,
    };
    if (audio.mic) resetChart();
    const when = audio.now + (audio.mic && !count ? 0.16 : 0.065) + count * length;
    run.origin = when - pos / speed;
    for (let i = 0; i < count; i++) audio.click(when - (count - i) * length, i === 0, 'count', numeric('beatVol') / 200);
    pressPlay(true);
    feedback();
    if (state.wait) hold();
    else {
      schedule();
      run.frame = requestAnimationFrame(frame);
    }
  } catch (e) {
    if (token === pendingPlay) {
      pause();
      warn(e.message);
    }
  }
}
function schedule() {
  if (!run || run.held) return;
  const { song, speed } = state;
  const t = (audio.now - run.origin) * speed;
  const limit = Math.min(t + 0.16 * speed, endTime());
  const when = (v) => run.origin + v.t / speed;
  while (run.next < run.guideEnd && song.events[run.next].t < limit) {
    const ev = song.events[run.next++];
    if (state.guide && ev.t >= t - 0.05) preview(ev, when(ev));
  }
  while (run.beat < song.beats.length && song.beats[run.beat].t < limit) {
    const beat = song.beats[run.beat++];
    if (state.click && beat.t >= t - 0.05) audio.click(when(beat), beat.beat === 0, 'click', numeric('beatVol') / 200);
  }
  while (run.band < song.backing.length && song.backing[run.band].t < limit) {
    const b = song.backing[run.band++];
    if (!recording && $('band').checked && b.t >= t - 0.05)
      audio.note(b.midi, b.dur / speed, b.voice, when(b), b.vel, 'band');
  }
  if (recording && t >= run.start && t < endTime()) {
    const expected = t + Number($('recStart').value);
    if (!run.recordingStarted) {
      run.recordingStarted = true;
      recording.currentTime = expected;
      recording.playbackRate = speed;
      recording.preservesPitch = true;
      recording.volume = 1;
      recording.play().catch((e) => {
        if (e.name !== 'AbortError') warn('Recording could not play. ' + e.message);
      });
    } else if (!recording.paused && Math.abs(recording.currentTime - expected) > 0.12)
      recording.currentTime = expected;
  }
}
function frame() {
  if (!run || run.held) return;
  if (state.song.file && !recording) {
    run = null;
    pressPlay(false);
    return;
  }
  const t = clock();
  state.pos = Math.min(t, endTime());
  if (state.song.file) {
    render();
    if (recording.ended || t >= endTime()) complete();
    else run.frame = requestAnimationFrame(frame);
    return;
  }
  if (t < run.start) {
    // Audio startup has a short buffer even with the count-in disabled.
    const left = Math.ceil((run.start - t) / state.speed / run.firstBeat);
    if (run.count) feedback('Count in · ' + Math.min(left, run.count));
    run.counting = true;
  } else if (run.counting) {
    feedback();
    run.counting = false;
  }
  if (drill && t >= run.start && t < drill.t && !state.recent) {
    feedback('Lead-in · ' + drill.label + ' next');
    run.leading = true;
  } else if (run.leading) {
    run.leading = false;
    if (!state.recent) feedback();
  }
  if (drill && t >= drill.end) feedback('Play through · score complete');
  schedule();
  render();
  if (t >= endTime() + (audio.mic && !state.voice ? 0.32 * state.speed : 0)) {
    if (audio.mic && !state.voice) {
      let n;
      do {
        n = core.finish();
        judge(n);
      } while (n === 64);
    }
    complete();
  } else run.frame = requestAnimationFrame(frame);
}
function complete() {
  pause();
  state.pos = startTime();
  render();
  const done = drill;
  const results = state.voice || !state.marks.size ? [] : review(parts, state.marks, state.speed);
  const take = { hits: state.hits, total: state.marks.size, timing: timingSummary(state.marks), results, done };
  if (done) {
    setLoop(null);
    state.pos = 0;
    render();
  } else if (state.loop) {
    if (results.length) lastLoop = take;
    play(false);
    return;
  }
  showResults(take);
}
function showResults({ hits, total, timing, results, done }) {
  $('again').textContent = done ? 'Play whole song' : 'Play again';
  $('stats').textContent = total
    ? hits + ' of ' + total + ' targets matched (' + Math.round((hits / total) * 100) + '%).'
    : state.song.title + ' · ' + time(state.song.end);
  $('timingStats').textContent = timing;
  $('timingStats').hidden = !timing;
  $('resultsDlg').showModal();
  practicePanel($('practice'), results, done, (part, speed, context) => {
    $('resultsDlg').close();
    state.speed = speed;
    setLoop({ t: part.before, end: context ? part.after : part.end });
    drill = part;
    seek(part.before, true, true);
  });
}
function hold() {
  const ev = state.song.events[run.next];
  state.pos = ev.t;
  run.held = true;
  run.since = audio.now;
  run.hits = 0;
  const notes = ev.notes.map((n) => n.midi);
  const prev = state.song.events[run.next - 1];
  if (!state.voice) {
    audio.write(notes);
    core.target(notes.length, run.next > run.base && prev.notes.map((n) => n.midi).join() === notes.join());
  }
  feedback(
    state.voice
      ? 'Sing ' + noteName(ev.pitch + state.shift)
      : 'Play ' + (ev.chord || notes.map(noteName).join(' ')),
  );
  $('skip').hidden = false;
  render();
}
function advance(ok) {
  if (!run?.held || run.finishing) return;
  mark(run.next, ok, noteResult(ok ? 0 : 3, 0, 0, false, true));
  if (++run.next < run.to) return hold();
  if (state.voice) return complete();
  // Show the last match or skip before opening the summary or repeating.
  const finished = run;
  run.finishing = true;
  $('skip').hidden = true;
  feedback(state.recent.result.text);
  render();
  setTimeout(() => {
    if (run === finished) complete();
  }, 700);
}
function mismatch(midi, missing, extra, notes) {
  if (notes.length === 1) return midi < 0 ? 'No clear pitch' : 'Heard ' + noteName(midi) + ' · want ' + noteName(notes[0].midi);
  if (midi >= 0) return 'Heard ' + noteName(midi);
  return (
    [missing >= 0 ? 'Missing ' + pcs[missing] : '', extra >= 0 ? 'Extra ' + pcs[extra] : '']
      .filter(Boolean)
      .join(' · ') || 'Try that chord again'
  );
}
function judge(n) {
  const rows = audio.rows(n);
  for (let k = 0; k < n; k++) {
    const [index, kind, grade, dt, midi, missing, extra] = rows.subarray(k * 8, k * 8 + 7);
    if (index < 0) continue;
    const i = run.base + index;
    const notes = state.song.events[i].notes;
    const result = noteResult(kind, grade, dt, notes.length > 1, false, midi);
    mark(i, kind === 0, result, dt, kind === 3);
    feedback(kind === 2 ? mismatch(midi, missing, extra, notes) : result.text, kind !== 0);
  }
}
function micBlock(block) {
  devices.meter(block);
  const { samples, time } = block;
  audio.write(samples);
  if ($('checkDlg').open) return check.feed(block);
  if ($('tuneDlg').open) {
    const freq = core.tune(samples.length);
    if (freq < 0) return;
    if (freq) lastPitchTime = time;
    else if (time - lastPitchTime < 0.15) return;
    const midi = freq ? 69 + 12 * Math.log2(freq / 440) : 0,
      deviation = 100 * (midi - (targetMidi ?? Math.round(midi))),
      cents = Math.round(deviation);
    $('pitch').textContent = freq ? noteName(Math.round(midi)) : '—';
    $('cents').textContent = freq
      ? freq.toFixed(1) + ' Hz · ' + (cents > 0 ? '+' : '') + cents + ' cents'
      : 'Play one string';
    $('needle').style.left = (freq ? clamp(50 + cents, 0, 100) : 50) + '%';
    $('pitch').style.color = freq && Math.abs(deviation) <= 5 ? 'var(--green)' : '';
    return;
  }
  if (!run || run.finishing || state.song.file) return;
  const t = time - run.origin - audio.outputDelay - numeric('offset') / 1000;
  if (run.held && time < run.since) return;
  if (!state.voice) {
    if (!run.held) judge(core.score(samples.length, t));
    else if (core.listen(samples.length)) {
      const [matched, midi, missing, extra] = audio.rows(1);
      if (matched) advance(true);
      else if (time > run.since + 0.18) feedback(mismatch(midi, missing, extra, state.song.events[run.next].notes), true);
    }
    return;
  }
  const count = core.sing(samples.length, t),
    rows = audio.rows(count);
  for (let i = 0; i < count; i++) {
    const [s, midi] = rows.subarray(i * 8, i * 8 + 2);
    const pos = s * state.speed;
    const ev = run.held ? state.song.events[run.next] : at(state.song.events, pos);
    const cents = Math.round((midi - ev.pitch - state.shift) * 100);
    const good = midi >= 0 && Math.abs(cents) <= 50;
    if (run.held) {
      run.hits = good ? run.hits + 1 : 0;
      if (run.hits >= 12) {
        advance(true);
        return;
      }
      if (midi >= 0)
        feedback(
          'Sing ' +
            noteName(ev.pitch + state.shift) +
            ' · ' +
            (good ? 'Hold' : cents > 0 ? 'Lower' : 'Higher'),
          !good,
        );
    } else {
      state.trace.push([pos, midi]);
      if (state.trace.length > 650) state.trace.shift();
      if (pos < Math.max(run.start, ev.t) || pos >= endTime() || pos > ev.t + Math.max(ev.dur, 0.12))
        continue;
      const index = lowerBound(state.song.events, ev.t);
      if (run.vocalIndex !== index) {
        run.vocalIndex = index;
        run.hits = 0;
        mark(index, false);
      }
      run.hits = good ? run.hits + 1 : 0;
      if (
        run.hits >= Math.min(6, Math.max(1, Math.floor((ev.dur / state.speed) * 30))) &&
        !state.marks.get(index)?.correct
      )
        mark(index, true);
      if (midi >= 0)
        feedback(
          noteName(Math.round(midi)) + ' · ' + (good ? 'In tune' : cents > 0 ? 'Sharp' : 'Flat'),
          !good,
        );
    }
  }
}

function syncMic() {
  devices.sync();
  const live = audio.mic;
  pressed('mic', live);
  icon($('mic').firstElementChild, live ? 'mic' : 'micOff');
  $('mic').lastElementChild.textContent = live ? 'Mic on' : 'Mic off';
  $('tuneMic').hidden = live;
  if (!live) state.wait = false;
  pressed('wait', state.wait);
}
function stopMic() {
  muteMonitor();
  if ($('checkDlg').open) check.close();
  micRequest++;
  if (audio.mic && run) pause();
  audio.disconnect();
  core.resetTuner();
  if ($('tuneDlg').open) {
    lastPitchTime = -Infinity;
    $('pitch').textContent = '—';
    $('pitch').style.color = '';
    $('cents').textContent = 'Input off';
    $('needle').style.left = '50%';
  }
  syncMic();
}
async function startMic() {
  if (audio.mic || connecting) return audio.mic;
  const request = ++micRequest;
  connecting = true;
  $('enableInput').disabled = $('inputDevice').disabled = $('mic').disabled = $('wait').disabled = $('tuneMic').disabled = true;
  warn();
  try {
    await audio.connect(micBlock, () => {
      stopMic();
      warn('The microphone disconnected.');
    });
    if (document.hidden || request !== micRequest) stopMic();
  } catch (e) {
    warn(
      e.name === 'NotAllowedError'
        ? 'Mic access is blocked. Allow it in browser settings or play without it.'
        : e.name === 'NotFoundError' || e.name === 'OverconstrainedError'
          ? 'No matching audio input. Check the USB connection and choose an available input in Audio.'
          : e.message,
    );
  } finally {
    connecting = false;
    $('enableInput').disabled = $('inputDevice').disabled = $('mic').disabled = $('wait').disabled = $('tuneMic').disabled = false;
    syncMic();
  }
  return audio.mic;
}
function modal(id) {
  if (id !== 'settingsDlg') muteMonitor();
  pause();
  document.querySelector('dialog[open]')?.close();
  warn();
  const dialog = $(id);
  const error = dialog.querySelector('.error');
  if (error) error.textContent = '';
  dialog.showModal();
}
function list(id, items, label, detail, chooseItem, active) {
  const el = $(id).querySelector('.list');
  el.replaceChildren();
  for (const item of items) {
    const b = document.createElement('button'),
      small = document.createElement('small');
    b.textContent = label(item);
    small.textContent = detail(item);
    b.append(small);
    b.setAttribute('aria-pressed', String(item === active));
    b.onclick = () => {
      $(id).close();
      chooseItem(item);
    };
    el.append(b);
  }
}
function songs(tracks = library) {
  $('songsDlg').querySelector('h2').textContent = tracks === library ? 'Choose a song' : 'Choose a track';
  list(
    'songsDlg',
    tracks,
    (s) => s.title,
    (s) => s.track + ' · ' + time(s.end),
    choose,
    state.song,
  );
  modal('songsDlg');
}
// Use the chart's actual downbeats, including meter and tempo changes. The
// last bar is inclusive, with a shortened final bar ending at the song end.
function barLoop() {
  const first = $('firstBar').valueAsNumber, last = $('lastBar').valueAsNumber;
  const bars = state.song.beats.filter((b) => b.beat === 0);
  if (!Number.isInteger(first) || !Number.isInteger(last) || first < 1 || last < first || last > bars.length) return null;
  const end = bars[last]?.t ?? state.song.end;
  // Imported timestamps may be rounded to milliseconds at a bar boundary.
  const next = state.song.events[lowerBound(state.song.events, end - 0.0005)];
  return { t: bars[first - 1].t, end: next && next.t < end ? next.t : end };
}
function updateBars() {
  const range = barLoop();
  $('barPreview').textContent = range
    ? time(range.t) + ' – ' + time(range.end) + ' · ' + (range.end - range.t).toFixed(1) + ' s'
    : 'Choose a range within bars 1–' + $('lastBar').max + '.';
  $('applyLoop').disabled = !range;
}
function loopUnits(bars) {
  $('barRange').hidden = !bars;
  $('timeRange').hidden = bars;
  pressed('byBar', bars);
  pressed('byTime', !bars);
  $('applyLoop').disabled = false;
  if (bars) updateBars();
}
$('byBar').onclick = () => loopUnits(true);
$('byTime').onclick = () => loopUnits(false);
$('firstBar').oninput = $('lastBar').oninput = updateBars;
function openLoop() {
  const section = at(state.song.sections, state.pos);
  modal('loopDlg');
  const range = state.loop ?? section;
  $('a').value = range.t.toFixed(3);
  $('b').value = range.end.toFixed(3);
  if (state.song.file) loopUnits(false);
  else {
    const beats = state.song.beats;
    $('firstBar').max = $('lastBar').max = beats.at(-1).bar + 1;
    $('firstBar').value = at(beats, range.t).bar + 1;
    $('lastBar').value = at(beats, range.end - 0.0011).bar + 1;
    const bars = barLoop();
    // Preserve partial-bar selections until the user explicitly switches units.
    loopUnits(!!bars && Math.abs(bars.t - range.t) < 0.001 && Math.abs(bars.end - range.end) < 0.001);
  }
  $('unloop').hidden = !state.loop;
  $('reviewLoop').hidden = !lastLoop || state.voice;
  list(
    'loopDlg',
    state.song.sections,
    (s) => s.name,
    (s) => time(s.t) + ' – ' + time(s.end),
    (s) => applyLoop(s),
    state.loop,
  );
}
function applyLoop(s) {
  if (
    s &&
    (!(s.t >= 0 && s.t < s.end && s.end <= state.song.end + 0.0005) ||
      (!state.song.file &&
        lowerBound(state.song.events, s.t - 0.001) >= lowerBound(state.song.events, s.end - 1e-6)))
  ) {
    warn(
      state.song.file
        ? 'Select a range within the recording.'
        : 'Select a range within the song that includes at least one note.',
    );
    return;
  }
  const resume = !!run;
  if (resume) pause(); // Replace both the scheduled audio and the old scoring boundary.
  $('loopDlg').close();
  setLoop(s);
  if (s || resume) seek(s?.t ?? state.pos, resume);
  else render();
}
async function loadFile(file) {
  if (!file) return;
  const request = ++loadRequest;
  modal('openDlg');
  $('choose').disabled = true;
  try {
    const isAudio =
      file.type.startsWith('audio/') || /\.(mp3|ogg|wav|aac|m4a|flac|opus|aiff)$/i.test(file.name);
    const tracks = isAudio ? [await recordingSong(file)] : await importFile(file);
    if (request !== loadRequest || !$('openDlg').open) return;
    library.unshift(...tracks);
    $('openDlg').close();
    if (tracks.length > 1) songs(tracks);
    else choose(tracks[0]);
  } catch (e) {
    if (request === loadRequest && $('openDlg').open) warn('Could not open that file. ' + e.message);
  } finally {
    $('choose').disabled = false;
    $('file').value = '';
  }
}
document.querySelectorAll('[data-icon]').forEach((el) => icon(el, el.dataset.icon));
document.querySelectorAll('dialog').forEach((d) => {
  const close = document.createElement('button');
  icon(close, 'close');
  close.className = 'close';
  close.setAttribute('aria-label', 'Close');
  close.onclick = () => d.close();
  d.append(close);
  d.onclick = (e) => {
    if (e.target === d && !d.matches(':hover')) d.close();
  };
});
$('alert').lastElementChild.onclick = () => warn();
$('library').onclick = () => songs();
$('import').onclick = $('another').onclick = () => modal('openDlg');
$('choose').onclick = () => $('file').click();
$('file').onchange = () => loadFile($('file').files[0]);
$('paste').onclick = () => {
  try {
    const song = textTab($('tab').value, $('pasteTitle').value || 'Pasted tab', +$('pasteTempo').value);
    library.unshift(song);
    $('openDlg').close();
    choose(song);
  } catch (e) {
    warn(e.message);
  }
};
window.ondragover = (e) => {
  e.preventDefault();
  $('drop').hidden = false;
};
window.ondragleave = (e) => {
  if (!e.relatedTarget) $('drop').hidden = true;
};
window.ondrop = (e) => {
  e.preventDefault();
  $('drop').hidden = true;
  loadFile(e.dataTransfer.files[0]);
};
$('play').onclick = () => (run ? pause() : play());
$('restart').onclick = () => seek(startTime(), !!run, true);
$('again').onclick = () => {
  $('resultsDlg').close();
  seek(startTime(), true, true);
};
$('next').onclick = () => step(1);
$('prev').onclick = () => step(-1);
$('skip').onclick = () => advance(false);
$('seek').oninput = () => {
  if (!drag) {
    drag = run ? 'resume' : 'pause';
    pause();
    if (!reviewing) clearScore();
  }
  state.pos = clamp(+$('seek').value, startTime(), endTime());
  render();
};
$('seek').onchange = () => {
  const resume = drag === 'resume';
  drag = false;
  render();
  if (resume) play(false);
};
const chart = $('chart');
let pointer = null;
let dragged = false;
chart.onpointerdown = (e) => {
  if (!e.isPrimary || e.button !== 0) return;
  dragged = false;
  pointer = { id: e.pointerId, x: e.clientX, secondsPerPixel: positionAt(1) - positionAt(0) };
  chart.setPointerCapture(e.pointerId);
};
chart.onpointermove = (e) => {
  if (pointer?.id !== e.pointerId) return;
  const dx = e.clientX - pointer.x;
  if (!dragged && Math.abs(dx) < 6) return;
  if (!dragged) pauseToReview();
  dragged = true;
  pointer.x = e.clientX;
  state.pos = clamp(state.pos - dx * pointer.secondsPerPixel, startTime(), endTime());
  render();
};
chart.onpointerup = chart.onpointercancel = chart.onlostpointercapture = (e) => {
  if (pointer?.id === e.pointerId) pointer = null;
};
chart.onclick = (e) => {
  if (dragged) return;
  if (run) return pauseToReview();
  if (reviewing) return play(false);
  const rect = chart.getBoundingClientRect();
  const t = positionAt(e.clientX - rect.left, e.clientY - rect.top);
  if (state.song.file) {
    seek(t);
    return;
  }
  const ev = state.song.events;
  const i = lowerBound(ev, t);
  const event = i === 0 || (i < ev.length && ev[i].t - t < t - ev[i - 1].t) ? ev[i] : ev[i - 1];
  if (event.t >= startTime() && event.t < endTime()) jump(event);
};
$('mic').onclick = async () => {
  if (audio.mic) stopMic();
  else {
    pause();
    if (await startMic()) {
      pause();
      feedback('Mic ready · Use headphones');
    }
  }
  if (!audio.mic) {
    clearScore();
    render();
  }
};
$('wait').onclick = async () => {
  pause();
  if (!state.wait && !(await startMic())) return;
  pause();
  state.wait = !state.wait;
  syncMic();
  clearScore();
  render();
  if (state.wait) feedback('Press play to start note by note');
};
$('tuner').onclick = () => {
  modal('tuneDlg');
  tunerOwnsMic = !audio.mic;
  const open = state.song.tuning ?? standard;
  const changed = open.length === standard.length ? open.map((m, i) => m === standard[i] ? -1 : i).filter(i => i >= 0) : [];
  $('retune').textContent = changed.length ? 'Retune ' + changed.map(i => 'string ' + (open.length - i)).join(' · ') : '';
  const capo = state.song.capo ?? 0;
  $('capoCheck').hidden = !capo;
  let capoOn = true;
  $('capoCheck').onclick = () => {
    capoOn = !capoOn;
    buildTargets([...$('tuning').children].findIndex(b => b.getAttribute('aria-pressed') === 'true'));
  };
  function buildTargets(selection) {
    $('capoCheck').textContent = capoOn ? 'Capo ' + capo : 'Capo off';
    pressed('capoCheck', capoOn);
    const strings = open.map(m => m + (capoOn ? capo : 0));
    const choices = [null, ...strings].map((midi, index) => {
      const b = document.createElement('button');
      b.className = 'outline';
      b.textContent = midi == null ? 'Auto' : noteName(midi);
      if (changed.includes(index - 1)) b.classList.add('retune');
      if (index) b.setAttribute('aria-label', 'String ' + (strings.length + 1 - index) + ' ' + noteName(midi));
      b.onclick = () => {
        core.resetTuner();
        lastPitchTime = -Infinity;
        targetMidi = midi;
        for (const button of choices) button.setAttribute('aria-pressed', String(b === button));
        $('pitch').textContent = '—';
        $('pitch').style.color = '';
        $('cents').textContent = 'Play one string';
        $('needle').style.left = '50%';
        $('reference').hidden = !index;
        $('target').textContent = index
          ? 'String ' + (strings.length + 1 - index) + ' · ' + noteName(midi) + ' · ' +
            (440 * 2 ** ((midi - 69) / 12)).toFixed(1) + ' Hz'
          : 'Auto · nearest note';
      };
      return b;
    });
    $('tuning').replaceChildren(...choices);
    choices[selection].click();
  }
  buildTargets(changed.length === 1 ? changed[0] + 1 : 0);
  syncMic();
};
$('reference').onclick = async () => {
  try {
    await audio.enable();
    if (targetMidi != null) audio.note(targetMidi, 0.9, 0, audio.now, 0.2, 'reference');
  } catch (e) {
    warn(e.message);
  }
};
$('tuneMic').onclick = startMic;
$('tuneDlg').onclose = () => {
  audio.stop('reference');
  if (tunerOwnsMic) stopMic();
};
$('guide').onclick = () => {
  pressed('guide', (state.guide = !state.guide));
  if (!state.guide) audio.stop('guide');
};
$('click').onclick = () => {
  pressed('click', (state.click = !state.click));
  if (!state.click) audio.stop('click');
};
$('loop').onclick = openLoop;
$('loopSection').onclick = () => applyLoop(at(state.song.sections, state.pos));
$('reviewLoop').onclick = () => {
  if (!lastLoop) return;
  $('loopDlg').close();
  showResults(lastLoop);
};
$('clearLoop').onclick = $('unloop').onclick = () => applyLoop(null);
$('markA').onclick = () => ($('a').value = Math.max(0, state.pos).toFixed(3));
$('markB').onclick = () => ($('b').value = Math.max(0, state.pos).toFixed(3));
$('applyLoop').onclick = () => {
  const range = $('barRange').hidden ? { t: $('a').valueAsNumber, end: $('b').valueAsNumber } : barLoop();
  if (range) applyLoop(range);
};
for (const id of ['guitar', 'sing'])
  $(id).onclick = () => {
    pause();
    clearScore();
    if (drill) setLoop(null);
    muteMonitor();
    state.voice = id === 'sing';
    pressed('sing', state.voice);
    pressed('guitar', !state.voice);
    render();
  };
for (const [id, delta] of [
  ['slower', -1],
  ['faster', 1],
  ['speed', 0],
])
  $(id).onclick = () => {
    const resume = !!run;
    pause();
    state.speed = delta ? clamp(Math.round(state.speed * 20 + delta) / 20, 0.4, 1.5) : 1;
    seek(state.pos, resume);
  };
for (const [id, delta] of [
  ['zoomIn', 1],
  ['zoomOut', -1],
])
  $(id).onclick = () => {
    state.zoom = clamp(state.zoom + 0.25 * delta, 0.5, 3);
    render();
  };
$('help').onclick = () => modal('helpDlg');
function muteMonitor() {
  audio.setMonitor(0);
  $('monitorVol').value = 0;
  $('monitorVol').nextElementSibling.textContent = 'Off';
}
function canMonitor() {
  const input = audio.stream?.getAudioTracks()[0];
  const output = $('outputDevice').selectedOptions[0];
  return !state.voice && state.song && !state.song.file && audio.inputId && input?.readyState === 'live' &&
    /USB|Spark GO|interface|guitar|line in/i.test(input.label) && audio.outputId && output?.value === audio.outputId &&
    /USB|Spark GO|interface|headphone|headset/i.test(output.textContent) &&
    audio.ctx?.sinkId === audio.outputId && audio.output.gain.value > 0;
}
for (const range of $('practiceMix').querySelectorAll('input')) {
  range.oninput = () => {
    range.nextElementSibling.textContent = +range.value ? range.value + '%' : 'Off';
    if (range.id === 'monitorVol') {
      if (canMonitor()) audio.setMonitor(+range.value / 100);
      else muteMonitor();
    }
  };
  range.oninput();
}
function showMix(mix) {
  $('mixPanel').hidden = !mix;
  $('setupPanel').hidden = mix;
  pressed('mixTab', mix);
  pressed('setupTab', !mix);
}
$('mixTab').onclick = () => showMix(true);
$('setupTab').onclick = () => showMix(false);
$('pauseMenu').onclick = () => {
  if (run) pauseToReview();
  $('settings').click();
};
$('settings').onclick = () => {
  showMix(true);
  $('monitorRow').hidden = $('monitorHelp').hidden = state.voice;
  $('monitorVol').disabled = !canMonitor();
  if ($('monitorVol').disabled) muteMonitor();
  $('monitorHelp').textContent = $('monitorVol').disabled
    ? 'For My guitar, enable input and select a USB instrument input and headphone output in Audio.'
    : 'My guitar adds a live copy. Leave it off if you hear your guitar through the amp already.';
  $('transposeRow').hidden = !state.voice || !!state.song.file;
  modal('settingsDlg');
};
$('volume').oninput = () => {
  const percent = Math.round(+$('volume').value * 100);
  $('volume').nextElementSibling.textContent = percent ? percent + '%' : 'Off';
  if (audio.master) audio.master.gain.value = +$('volume').value;
};
$('transpose').onchange = () => {
  state.shift = Math.round(numeric('transpose'));
  $('transpose').value = state.shift;
  clearScore();
  render();
};
$('done').onclick = () => $('settingsDlg').close();
$('recording').onchange = () => {
  const file = $('recording').files[0];
  if (!file) return;
  attach(file);
};
function attach(file) {
  if (recording) {
    audio.useRecording(null);
    recording.onerror = null;
    URL.revokeObjectURL(recording.src);
  }
  recording = new window.Audio(URL.createObjectURL(file));
  recording.onerror = () => {
    pause();
    removeRecording();
    warn('This browser could not decode the recording.');
  };
  $('removeRecording').hidden = false;
}
$('removeRecording').onclick = removeRecording;
$('full').onclick = async () => {
  if (document.fullscreenElement) {
    await document.exitFullscreen();
    return;
  }
  if (document.body.classList.toggle('focus')) {
    try {
      await document.documentElement.requestFullscreen?.();
    } catch {
      /* focus layout still works */
    }
  }
};
document.onfullscreenchange = () => document.body.classList.toggle('focus', !!document.fullscreenElement);
document.onkeydown = (e) => {
  if (document.querySelector('dialog[open]') || e.metaKey || e.ctrlKey || e.altKey) return;
  if (e.key === 'Escape') document.body.classList.remove('focus');
  const id = { Space: 'play', ArrowLeft: 'prev', ArrowRight: 'next', KeyL: 'loop' }[e.code];
  if (!id || (e.target.matches('input') && e.code !== 'Space')) return;
  e.preventDefault();
  if (!e.repeat || id === 'next' || id === 'prev') $(id).click();
};
document.onvisibilitychange = () => {
  if (document.hidden) {
    pause();
    stopMic();
  }
};
window.onpagehide = () => {
  pause();
  stopMic();
};
new ResizeObserver(() => render()).observe($('chart'));
choose(library[0]);
