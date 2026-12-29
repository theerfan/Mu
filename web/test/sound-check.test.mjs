import test from 'node:test';
import assert from 'node:assert/strict';
import { diagnose } from '../sound-check.mjs';

test('distinguish missing, unclear and clipped input from repeated click bleed', () => {
  const x = new Float32Array(7500);
  assert.match(diagnose(x, 1000, []).result, /No clear signal/);
  x[4200] = 0.2;
  assert.match(diagnose(x, 1000, []).result, /pitch unclear/);
  x[4200] = 1;
  assert.match(diagnose(x, 1000, []).result, /Clipping/);
  x[1340] = x[1800] = 0.06;
  assert.equal(diagnose(x, 1000, []).bleed, false);
  x[3350] = 0.06;
  assert.equal(diagnose(x, 1000, []).bleed, true);
});
