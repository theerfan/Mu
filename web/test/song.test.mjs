import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { at, importFile, prepare, textTab } from '../song.mjs';
const samples = (name) => readFileSync(new URL('../../importer/samples/' + name, import.meta.url));
const note = { string: 1, fret: 0, midi: 64 };
const simple = { events: [{ t: 0, notes: [note] }] };

test('minimal Mu chart leaves time for its final attack', () => {
  const song = prepare(simple);
  assert.ok(song.end > 0);
  assert.equal(song.beats[0].beat, 0);
});
test('tempo and bar both change at an imported millisecond boundary', () => {
  const s = prepare(JSON.parse(samples('exercise1.json')));
  const pos = s.sections[1].t;
  assert.equal(at(s.map, pos).bpm, 120);
  assert.equal(at(s.beats, pos).bar, 2);
  assert.equal(at(s.beats, pos - 0.001).bar, 1);
});
test('non-quarter meters and mid-song signature changes affect the beat grid', () => {
  const s = prepare({
    ...simple,
    duration: 2.5,
    timeSig: [
      { bar: 0, num: 6, den: 8 },
      { bar: 1, num: 2, den: 4 },
    ],
  });
  assert.deepEqual(
    s.beats.map((b) => b.t),
    [0, 0.25, 0.5, 0.75, 1, 1.25, 1.5, 2],
  );
  assert.equal(s.beats[6].beat, 0);
});
test('unsorted simultaneous attacks merge into a single target', () => {
  const s = prepare({
    events: [{ t: 1, notes: [note] }, ...simple.events, { t: 1, notes: [{ string: 2, fret: 2, midi: 61 }] }],
  });
  assert.equal(s.events.length, 2);
  assert.deepEqual(
    s.events[1].notes.map((n) => n.midi),
    [61, 64],
  );
});
test('invalid timing, strings and empty charts fail with a message', () => {
  for (const s of [
    {},
    { events: [] },
    { ...simple, timeSig: [{ num: 0, den: 4 }] },
    { ...simple, tempoMap: [{ beat: 0, bpm: 0 }] },
    { ...simple, duration: Infinity },
    { events: [{ t: -1, notes: [note] }] },
    { events: [{ t: 0, notes: [{ ...note, string: 8 }] }] },
  ])
    assert.throws(() => prepare(s));
});
const lines =
  'e|--------|--0-----|\nB|--------|--1-----|\nG|--------|--0-----|\nD|0-2h4---|--2-----|\nA|0-------|--3-----|\nD|0--7b9--|--------|';
test('plain text accepts a bare system and detects drop D', () => {
  const s = textTab(lines);
  assert.deepEqual(s.tuning, [38, 45, 50, 55, 59, 64]);
  assert.equal(s.events[0].notes[0].midi, 38);
  assert.equal(s.events.at(-1).notes.length, 5);
});
test('plain text respects capo, bar length, chords and technique marks', () => {
  const s = textTab('100 bpm   capo 2   Time: 3/4\n[Intro]\n  D5         C\n' + lines);
  assert.equal(s.capo, 2);
  assert.equal(s.events[0].notes[0].midi, 40);
  assert.equal(s.sections[0].name, 'Intro');
  assert.equal(s.events[0].chord, 'D5');
  assert.equal(s.events.at(-1).chord, 'C');
  assert.equal(s.events.length, 5);
  assert.equal(s.events[2].tech[0].type, 'bend');
  assert.equal(s.events[3].tech[0], 'hammer');
  assert.ok(Math.abs(s.end - 3.6) < 1e-5);
});
test('binary and text score readers agree with the importer fixtures', async () => {
  for (const name of [
    'exercise1.gp',
    'exercise1.tex',
    'exercise2.musicxml',
    'exercise2.gp3',
    'exercise2.gp4',
    'exercise2.gp5',
  ]) {
    const [s] = await importFile(new File([samples(name)], name));
    const ref = prepare(JSON.parse(samples(name.split('.')[0] + '.json')));
    assert.deepEqual(s.events, ref.events, name);
  }
});
