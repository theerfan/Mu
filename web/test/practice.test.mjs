import test from 'node:test';
import assert from 'node:assert/strict';
import { passages, review } from '../practice.mjs';
import { prepare } from '../song.mjs';

test('two-bar review keeps original chart positions, lead-in, adjacent bar and earlier take', () => {
  const song = prepare({
    duration: 12, timeSig: [{ bar: 0, num: 6, den: 8 }, { bar: 2, num: 3, den: 4 }],
    tempoMap: [{ beat: 0, bpm: 120 }, { beat: 6, bpm: 90 }],
    events: [0, 1.5, 3, 5, 7, 9, 11].map((t) => ({ t, notes: [{string: 6, fret: 0, midi: 40}] })),
  });
  const parts = passages(song);
  assert.deepEqual(parts[1], {first: 2, until: 4, before: 1.5, t: 3, end: 7, after: 9, label: 'Bars 3–4'});
  assert.equal(parts.at(-1).label, 'Bar 7');
  const miss = { miss: true, correct: false, offset: 0 };
  review(parts, new Map([[2, miss], [3, miss]]), 1);
  const [p] = review(parts, new Map([[2, {correct: true, offset: -80}], [3, {correct: true, offset: 80}]]), .85);
  assert.equal(p.previous.missed, 2);
  assert.equal(p.latest.speed, 85);
  assert.equal(p.latest.distance, 80);
  assert.equal(p.latest.late, 1);
  assert.equal(p.latest.early, 1);
  review(parts, new Map([[2, {correct: false}], [3, {correct:true}]]), 1);
  assert.equal(p.latest.distance, null);
  assert.equal(p.latest.skipped, 1);
});

test('technique cues keep bend distances and slide direction', () => {
  const song = prepare({events: [1, 3, 2, 2].map((fret, i) => ({
    t: i, notes: [{ string: 6, fret, midi: 40 + fret }], tech: [[], ['hammer'], ['slide'], [{type:'bend', semitones:2}]][i],
  }))});
  assert.deepEqual(song.events.map((e) => e.cue), [undefined, 'H', 'Slide ↘', 'Bend +2']);
  assert.equal(song.events[2].slideFrom, 1);
});
