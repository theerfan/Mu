import { readScore, scoreToSong, musicXmlLegatoMarks } from '../importer/score.mjs';

export const pcs = ['C', 'C♯', 'D', 'E♭', 'E', 'F', 'F♯', 'G', 'A♭', 'A', 'B♭', 'B'];
export const noteName = (n) => pcs[n % 12] + (Math.floor(n / 12) - 1);
export const standard = [40, 45, 50, 55, 59, 64];
export const clamp = (x, lo, hi) => Math.min(hi, Math.max(lo, x));
export function lowerBound(array, t) {
  let lo = 0,
    hi = array.length;
  while (lo < hi) {
    const mid = (lo + hi) >>> 1;
    if (array[mid].t < t) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}
export function at(array, t) {
  return array[Math.max(0, lowerBound(array, t + 0.000501) - 1)];
}
const check = (test, message) => {
  if (!test) throw Error(message);
};
const integer = (n, a, b) => Number.isInteger(n) && n >= a && n <= b;
const seconds = (t) => Number.isFinite(t) && t >= 0 && t <= 86400;
const label = (v, fallback = '') => (typeof v === 'string' && v.trim() ? v.trim().slice(0, 160) : fallback);

function timing(song, end) {
  const tempos = song.tempoMap ?? [{ beat: 0, bpm: 120 }];
  check(
    Array.isArray(tempos) &&
      tempos.length &&
      tempos.every(
        (p) =>
          Number.isFinite(p?.beat) && p.beat >= 0 && Number.isFinite(p.bpm) && p.bpm > 0 && p.bpm <= 1000,
      ),
    'Invalid tempo map.',
  );
  const map = tempos.map(({ beat, bpm }) => ({ beat, bpm })).sort((a, b) => a.beat - b.beat);
  if (map[0].beat > 0) map.unshift({ beat: 0, bpm: map[0].bpm });
  map.forEach((p, i) => {
    const prev = map[i - 1];
    p.t = i ? prev.t + ((p.beat - prev.beat) * 60) / prev.bpm : 0;
  });
  const signatures = song.timeSig ?? [];
  check(Array.isArray(signatures), 'Invalid time signatures.');
  const changes = new Map();
  for (const sig of signatures) {
    check(
      integer(sig?.bar ?? 0, 0, 100000) && integer(sig?.num, 1, 64) && integer(sig.den, 1, 64),
      'Invalid time signature.',
    );
    changes.set(sig.bar ?? 0, sig);
  }
  const beats = [];
  let sig = { num: 4, den: 4 },
    q = 0,
    k = 0;
  for (let bar = 0; ; bar++) {
    sig = changes.get(bar) ?? sig;
    for (let beat = 0; beat < sig.num; beat++) {
      while (k + 1 < map.length && map[k + 1].beat <= q) k++;
      const p = map[k],
        t = p.t + ((q - p.beat) * 60) / p.bpm;
      if (t >= end - 0.0005 && beats.length) return { map, beats };
      check(beats.length < 100000, 'This chart has too many beats.');
      beats.push({ t, bar, beat, num: sig.num, den: sig.den });
      q += 4 / sig.den;
    }
  }
}

export function addCues(events, source) {
  const last = new Map(), outgoing = new Set();
  const slideOut = /^(gp[3-8x]?|musicxml|xml|mxl|tex)$/i.test(source);
  for (const e of events) {
    const n = e.notes.length === 1 ? e.notes[0] : null;
    const prev = last.get(n?.string);
    const tech = [...e.tech, ...e.notes.flatMap((note) => Array.isArray(note.tech) ? note.tech : [])];
    const names = tech.map((t) => t?.type ?? t);
    const incoming = e.notes.map((note) => outgoing.delete(note.string)).some(Boolean);
    if (slideOut && names.includes('slide') && n) outgoing.add(n.string);
    if (names.includes('bend')) {
      const amount = Number(tech.find((t) => t?.type === 'bend')?.semitones);
      e.cue = amount > 0 && amount <= 24 ? 'Bend +' + amount : 'Bend';
    } else if (names.includes('hammer')) e.cue = 'H';
    else if (names.includes('pull')) e.cue = 'P';
    else if (incoming || (!slideOut && names.includes('slide'))) {
      e.cue = 'Slide';
      if (prev && e.t - prev.t <= 2.5) {
        e.cue += n.fret > prev.fret ? ' ↗' : ' ↘';
        e.slideFrom = prev.t;
      }
    } else if (names.includes('palm_mute')) e.cue = 'P.M.';
    for (const note of e.notes) last.set(note.string, { t: e.t, fret: note.fret });
  }
}

export function prepare(song, fallback = 'Untitled') {
  check(
    song && (song.schema ?? 1) === 1 && Array.isArray(song.events) && song.events.length,
    'Choose a Mu song with notes.',
  );
  const tuning = song.tuning ?? standard,
    capo = song.capo ?? 0;
  check(
    Array.isArray(tuning) &&
      integer(tuning.length, 1, 8) &&
      tuning.every((n) => integer(n, 0, 127)) &&
      integer(capo, 0, 24),
    'Expected a tuning with 1–8 strings and a valid capo.',
  );
  const events = [];
  let end = song.duration ?? 0;
  check(seconds(end), 'Invalid song duration.');
  for (const e of [...song.events].sort((a, b) => a?.t - b?.t)) {
    check(
      seconds(e?.t) && seconds(e.dur ?? 0) && Array.isArray(e.notes) && e.notes.length,
      'Invalid note timing or empty event.',
    );
    const dur = e.dur ?? 0;
    let event = events.at(-1);
    if (!event || e.t !== event.t) {
      event = { t: e.t, dur, notes: [], chord: label(e.chord), tech: [] };
      events.push(event);
    }
    event.dur = Math.max(event.dur, dur);
    if (Array.isArray(e.tech)) event.tech.push(...e.tech);
    for (const n of e.notes) {
      check(
        integer(n?.string, 1, tuning.length) && integer(n.fret, 0, 99) && integer(n.midi, 0, 127),
        'Invalid string, fret or pitch.',
      );
      if (!event.notes.some((v) => v.string === n.string)) event.notes.push(n);
    }
    event.notes.sort((a, b) => b.string - a.string);
    event.pitch = Math.max(...event.notes.map((n) => n.midi));
    end = Math.max(end, event.t + event.dur);
  }
  addCues(events, song.source);
  if (events.at(-1).t >= end - 0.001) end += 0.5;
  const { map, beats } = timing(song, end);
  const sections = (Array.isArray(song.sections) ? song.sections : [])
    .filter((s) => seconds(s?.start) && s.start < end)
    .map((s) => ({ t: s.start, name: label(s.name, 'Section'), end: s.end }))
    .sort((a, b) => a.t - b.t);
  if (!sections.length || sections[0].t > 0)
    sections.unshift({ t: 0, name: sections.length ? 'Start' : 'Full song' });
  sections.forEach((s, i) => {
    const next = sections[i + 1]?.t ?? end;
    s.end = seconds(s.end) && s.end > s.t ? Math.min(next, s.end) : next;
  });
  const backing = [];
  for (const part of song.backing?.parts ?? []) {
    const voice = ['guitar', 'bass', 'drums', 'keys'].indexOf(part.kind);
    for (const [t, dur, midi, vel = 0.8] of part.notes) {
      if (seconds(t) && seconds(dur) && integer(midi, 0, 127) && Number.isFinite(vel))
        backing.push({ t, dur, midi, vel: clamp(vel, 0, 1), voice: Math.max(0, voice) });
    }
  }
  backing.sort((a, b) => a.t - b.t);
  return {
    title: label(song.title, fallback),
    artist: label(song.artist),
    track: label(song.track, 'Guitar'),
    tuning,
    capo,
    events,
    end,
    beats,
    map,
    sections,
    backing,
  };
}

// Plain-text tabs have no precise durations. Interpolate columns within each written bar.
export function textTab(text, title = 'Pasted tab', defaultBpm = 80) {
  const bpm = Number(
    text.match(/(\d{1,3})\s*bpm/i)?.[1] ?? text.match(/tempo\s*[:=]?\s*(\d{1,3})/i)?.[1] ?? defaultBpm,
  );
  const capo = Number(text.match(/capo\s*(?:on|at|:)?\s*(\d{1,2})/i)?.[1] ?? 0);
  const sig = text.match(/time(?:\s*signature)?\s*[:=]?\s*(\d+)\s*\/\s*(\d+)/i);
  const num = Number(sig?.[1] ?? 4),
    den = Number(sig?.[2] ?? 4);
  check(
    bpm > 0 && bpm <= 1000 && integer(num, 1, 64) && integer(den, 1, 64),
    'Check the tempo and time signature.',
  );
  const barSec = ((60 / bpm) * num * 4) / den;
  const lines = text.replaceAll('\t', '    ').split(/\r?\n/);
  const rows = lines.map((line) => {
    const m = line.trim().match(/^([a-g][b#]?)?\s*([|:\d-][\d|:hpbrtsv/\\~x*().<>^=+ -]*)$/i);
    return m && m[2].includes('-') && (/[|\d]/.test(m[2]) || /^-{4,}$/.test(m[2])) ? m : null;
  });
  let tuning,
    bar = 0;
  const events = [],
    sections = [];
  for (let i = 0; i < rows.length;) {
    if (!rows[i]) {
      i++;
      continue;
    }
    let j = i;
    while (rows[j]) j++;
    const count = j - i > 8 && (j - i) % 6 === 0 ? 6 : j - i;
    if (count < 4 || count > 8 || (tuning && tuning.length !== count)) {
      i = j;
      continue;
    }
    const system = rows.slice(i, i + count);
    const heading = lines
      .slice(Math.max(0, i - 3), i)
      .reverse()
      .find((l) => /^\s*\[?(intro|verse|chorus|bridge|solo|riff|outro|part|theme)\b/i.test(l));
    if (heading) sections.push({ name: heading.replace(/[\[\]:]/g, '').trim(), start: bar * barSec });
    const chords = lines[i - 1]?.trim().split(/\s+/) ?? [];
    const markers =
      chords.length &&
      chords.every((c) => /^[A-G][#b]?(?:m|maj|min|dim|aug|sus|add)?\d*(?:\/[A-G][#b]?)?$/.test(c))
        ? [...lines[i - 1].matchAll(/\S+/g)]
        : [];
    const offset = lines[i].indexOf(system[0][2]);
    i += count;
    if (!tuning) {
      const base = {
        4: [28, 33, 38, 43],
        5: [23, 28, 33, 38, 43],
        6: standard,
        7: [35, ...standard],
        8: [30, 35, ...standard],
      }[count];
      tuning = base.map((m, k) => {
        const s = system[count - k - 1][1];
        if (!s) return k === 0 && count === 6 && /drop[ -]*d/i.test(text) ? 38 : m;
        const pc = 'C D EF G A B'.indexOf(s[0].toUpperCase()) + (s[1] === '#' ? 1 : s[1] === 'b' ? -1 : 0);
        return m + ((pc - m + 150) % 12) - 6;
      });
    }
    const grid = system.map((r) => r[2].replaceAll(':', '|'));
    const width = Math.max(...grid.map((s) => s.length));
    const cuts = [-1];
    for (let c = 0; c < width; c++) if (grid.filter((row) => row[c] === '|').length > count / 2) cuts.push(c);
    cuts.push(width);
    const columns = [];
    for (let b = 1; b < cuts.length; b++) {
      const a = cuts[b - 1] + 1,
        z = cuts[b];
      if (z <= a) continue;
      const byColumn = new Map();
      grid.forEach((line, k) => {
        for (const m of line.slice(a, z).matchAll(/(\d{1,2})(?:b(\d{1,2}))?/g)) {
          const c = a + m.index,
            fret = Number(m[1]);
          const ev = byColumn.get(c) ?? { t: barSec * (bar + (c - a) / (z - a)), notes: [], tech: [] };
          ev.notes.push({ string: k + 1, fret, midi: tuning[count - k - 1] + capo + fret });
          const tech = { h: 'hammer', p: 'pull', s: 'slide', '/': 'slide', '\\': 'slide' }[line[c - 1]];
          if (tech) ev.tech.push(tech);
          if (m[2]) ev.tech.push({ type: 'bend', semitones: Number(m[2]) - fret });
          byColumn.set(c, ev);
        }
      });
      for (const [c, ev] of byColumn) {
        columns.push({ c, ev });
        events.push(ev);
      }
      bar++;
    }
    for (const marker of markers) {
      const col = marker.index - offset;
      const closest = columns.reduce(
        (best, v) => (!best || Math.abs(v.c - col) < Math.abs(best.c - col) ? v : best),
        null,
      );
      if (closest && Math.abs(closest.c - col) <= 6) closest.ev.chord = marker[0];
    }
  }
  check(events.length, 'No notes found. Paste 4–8 aligned tab lines with fret numbers.');
  events.sort((a, b) => a.t - b.t);
  events.forEach((e, i) => (e.dur = Math.min(120 / bpm, (events[i + 1]?.t ?? bar * barSec) - e.t)));
  return prepare({
    title,
    tuning,
    capo,
    events,
    duration: bar * barSec,
    tempoMap: [{ beat: 0, bpm }],
    timeSig: [{ bar: 0, num, den }],
    sections,
  });
}

export async function importFile(file) {
  check(file.size <= 20000000, 'Choose a score under 20 MB.');
  const title = file.name.replace(/\.[^.]+$/, '');
  const ext = file.name.split('.').at(-1).toLowerCase();
  if (ext === 'json') return [prepare(JSON.parse(await file.text()), title)];
  if (['txt', 'tab'].includes(ext)) return [textTab(await file.text(), title)];
  const data = new Uint8Array(await file.arrayBuffer());
  const score = readScore(file.name, data);
  const xmlMarks = ['xml', 'musicxml'].includes(ext)
    ? musicXmlLegatoMarks(new TextDecoder().decode(data))
    : null;
  const tracks = [];
  for (const [track, tr] of score.tracks.entries()) {
    if (!tr.staves.some((s) => s.tuning?.length && !s.isPercussion)) continue;
    const song = scoreToSong(score, { track, source: ext, xmlMarks });
    if (song.events.length) tracks.push(prepare(song, title));
  }
  check(tracks.length, 'No playable tablature. Choose a stringed part with fret and string numbers.');
  return tracks;
}
