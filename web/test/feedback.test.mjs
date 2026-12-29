import test from 'node:test';
import assert from 'node:assert/strict';
import { noteResult, timingSummary } from '../feedback.mjs';

test('note labels use the scorer grade and signed offsets', () => {
  assert.deepEqual(noteResult(0, 0, -12), { text: 'On time', icon: '✓' });
  assert.deepEqual(noteResult(0, 1, -46.6), { text: 'Early · 47 ms', icon: '←' });
  assert.deepEqual(noteResult(0, 2, 112.2), { text: 'Late · 112 ms', icon: '→' });
});

test('wrong notes, misses and Wait mode never claim a timed hit', () => {
  assert.equal(noteResult(1, 0, 0).text, 'Octave off');
  assert.equal(noteResult(2, 0, 0).text, 'Wrong note');
  assert.equal(noteResult(2, 0, 0, true).text, 'Wrong chord');
  assert.equal(noteResult(2, 0, 0, false, false, -1).text, 'No clear pitch');
  assert.equal(noteResult(3, 3, 0).text, 'Missed');
  assert.equal(noteResult(0, 0, 0, false, true).text, 'Matched');
  assert.equal(noteResult(3, 3, 0, false, true).text, 'Skipped');
});

test('timing report excludes misses and untimed matches and keeps opposite errors', () => {
  const marks = new Map([[1, { correct: true }], [2, { correct: false, offset: 12 }]]);
  assert.equal(timingSummary(marks), '');
  marks.set(3, { correct: true, offset: -80 });
  marks.set(4, { correct: true, offset: 80 });
  marks.set(5, { correct: true, offset: -40 });
  assert.equal(timingSummary(marks), '1 early · 1 on time · 1 late. Average distance from beat 67 ms.');
});
