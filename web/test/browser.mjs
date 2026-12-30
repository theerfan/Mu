// Open the actual portable artifact over file://. No live mic or external music.
import assert from 'node:assert/strict';
import { chromium, webkit, firefox } from 'playwright';
import { fileURLToPath } from 'node:url';
const browserName = process.env.BROWSER || 'chrome';
const browser = await { webkit, chromium, chrome: chromium, firefox }[browserName].launch(
  browserName === 'chrome' ? { channel: 'chrome' } : {},
);
const page = await browser.newPage({ viewport: { width: 1260, height: 790 } });
page.setDefaultTimeout(6000);
const errors = [];
page.on('pageerror', (e) => errors.push(e.message));
page.on('request', (r) => {
  if (/^https?:/.test(r.url())) errors.push('Unexpected request ' + r.url());
});
await page.addInitScript(() => {
  // Inject a synthetic E2 through a real MediaStream and AudioWorklet. The input is opt-in.
  window.requests = 0;
  // Inspect the mono signal before the muted monitor. A stereo output with
  // one empty side would lose half its level when downmixed by the analyser.
  const connect = AudioNode.prototype.connect;
  AudioNode.prototype.connect = function (destination, ...args) {
    if (this instanceof AudioWorkletNode) {
      window.guitarMeter = this.context.createAnalyser();
      connect.call(this, window.guitarMeter);
      window.monitor = destination;
    }
    return connect.call(this, destination, ...args);
  };
  Object.defineProperty(navigator, 'mediaDevices', {
    value: {
      async enumerateDevices() {
        return [{ kind: 'audioinput', deviceId: 'test-guitar', label: 'Test guitar' }];
      },
      async getUserMedia({ audio }) {
        window.inputRequest = audio.deviceId?.exact;
        window.requests++;
        if (window.deny) throw new DOMException('Denied', 'NotAllowedError');
        const context = (window.signal = new AudioContext({ sampleRate: 48000 }));
        await context.resume();
        const destination = context.createMediaStreamDestination();
        const osc = context.createOscillator();
        osc.frequency.value = 82.407;
        if (audio.deviceId?.exact === 'test-guitar') {
          const stereo = context.createChannelMerger(2), gain = context.createGain();
          window.testGain = gain.gain;
          gain.gain.value = 0.05;
          osc.connect(gain).connect(stereo, 0, 1);
          stereo.connect(destination);
        } else osc.connect(destination);
        osc.start();
        const track = destination.stream.getAudioTracks()[0];
        if (audio.deviceId?.exact) Object.defineProperty(track, 'getSettings', {
          value: () => ({ deviceId: audio.deviceId.exact }),
        });
        window.testStream = destination.stream;
        return destination.stream;
      },
    },
  });
});
const click = (id) => page.locator('#' + id).click();
const text = (id) => page.locator('#' + id).textContent();
const wait = (id, expected) =>
  page.waitForFunction(
    ([id, expected]) => document.getElementById(id).textContent.includes(expected),
    [id, expected],
  );
const fill = (id, v) => page.locator('#' + id).fill(String(v));
const close = () => page.keyboard.press('Escape');
const file = async (name) => {
  await click('import');
  await page
    .locator('#file')
    .setInputFiles(fileURLToPath(new URL('../../importer/samples/' + name, import.meta.url)));
  await page.waitForSelector('#openDlg', { state: 'hidden' });
};
try {
  await page.goto(new URL('../../dist/Mu.html', import.meta.url).href);
  await wait('title', 'Exercise 1');
  // Near the end of a sustained low E, the next note is closer in time.
  const { width, height } = await page.locator('#chart').boundingBox();
  const head = 64 + Math.min(width * 0.22, 245);
  const pps = Math.max(105, Math.min(230, (width - head) / 7.25));
  await click('next');
  await click('prev');
  await page.locator('#chart').click({ position: { x: head + 0.52 * pps, y: height - 32 } });
  assert.equal(await page.locator('#seek').inputValue(), '0');
  await click('settings');
  assert.equal(await page.locator('#monitorVol').isDisabled(), true);
  await fill('volume', 0.55);
  assert.equal(await page.locator('#volume + output').textContent(), '55%');
  for (const [id, level] of [['bandVol', 12], ['guideVol', 0], ['beatVol', 15]]) {
    await fill(id, level);
    assert.equal(await page.locator('#' + id + ' + output').textContent(), level ? level + '%' : 'Off');
  }
  await page.locator('#count').selectOption('0');
  await click('done');
  await click('click');
  await click('play');
  await page.waitForFunction(() => +document.querySelector('#seek').value > 0.24);
  await click('chart');
  const frozen = +(await page.locator('#seek').inputValue());
  assert.ok(frozen >= 0.24);
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Play');
  const rect = await page.locator('#chart').boundingBox();
  const x = rect.x + rect.width / 2, y = rect.y + rect.height / 2;
  await page.mouse.move(x, y);
  await page.mouse.down();
  await page.mouse.move(x - 100, y, { steps: 5 });
  await page.mouse.up();
  const forward = +(await page.locator('#seek').inputValue());
  assert.ok(forward > frozen + 0.3);
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Play');
  await page.mouse.down();
  await page.mouse.move(x, y, { steps: 5 });
  await page.mouse.up();
  assert.ok(Math.abs(+(await page.locator('#seek').inputValue()) - frozen) < 0.002);
  await click('chart');
  await page.waitForFunction((t) => +document.querySelector('#seek').value > t + 0.15, frozen);
  await click('pauseMenu');
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Play');
  assert.ok(await page.locator('#settingsDlg').isVisible());
  await click('done');
  await click('chart');
  await page.waitForFunction(() => document.querySelector('#play').getAttribute('aria-label') === 'Pause');
  console.log('PASS tap to pause, scrub in both directions, resume and open mixer');
  await click('slower');
  await wait('speed', '95%');
  await page.keyboard.press('Space');
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Play');
  await click('speed');
  await page.locator('#sections button').nth(1).click();
  await wait('bpm', '120 BPM');
  await click('loopSection');
  assert.equal(await page.locator('#loop').getAttribute('aria-pressed'), 'true');
  await click('clearLoop');
  await click('next');
  assert.equal(await page.locator('#seek').inputValue(), '6.333');
  await click('loop');
  await click('byBar');
  await fill('firstBar', 3);
  await fill('lastBar', 2);
  assert.ok(await page.locator('#applyLoop').isDisabled());
  await fill('lastBar', 3);
  await click('applyLoop');
  assert.equal(await page.locator('#seek').inputValue(), '5.333');
  await click('loop');
  assert.equal(await page.locator('#lastBar').inputValue(), '3');
  await click('byTime');
  await fill('a', 5.333);
  await fill('b', 5.85);
  await click('applyLoop');
  await click('play');
  await page.waitForTimeout(1250);
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Pause');
  assert.ok(+(await page.locator('#seek').inputValue()) <= 5.85);
  await click('clearLoop');
  await page.waitForFunction(() => +document.querySelector('#seek').value > 6.1);
  await click('play');
  assert.equal(await page.evaluate(() => window.requests), 0);
  console.log('PASS playback, speed, section, steps and loop without mic');
  await file('exercise2.gp5');
  await wait('title', 'Exercise 2');
  await file('exercise1.tex');
  await wait('title', 'Exercise 1');
  await file('exercise2.musicxml');
  await wait('title', 'Exercise 2');
  await file('chord_etude.json');
  await wait('title', 'Chord Etude');
  await click('import');
  await fill('tab', 'no tab');
  await click('paste');
  assert.match(await page.locator('#openDlg .error').textContent(), /No notes/);
  await fill('tab', 'e|--------|\nB|--------|\nG|--------|\nD|--------|\nA|--------|\nE|0-------|');
  await fill('pasteTitle', 'Single note');
  await fill('pasteTempo', 240);
  await click('paste');
  await wait('title', 'Single note');
  await page.setViewportSize({ width: 375, height: 800 });
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 375);
  assert.ok(await page.locator('#import svg').isVisible());
  await click('sing');
  await click('play');
  await page.waitForSelector('#resultsDlg');
  await close();
  await click('guitar');
  console.log('PASS local formats, bad input, mobile and singing playback');
  await page.evaluate(() => (window.deny = true));
  await click('mic');
  await wait('alert', 'blocked');
  await page.evaluate(() => (window.deny = false));
  await click('tuner');
  await click('tuneMic');
  await wait('pitch', 'E2');
  await page.getByRole('button', {name: 'String 1 E4'}).click();
  await wait('target', '329.6 Hz');
  await page.waitForFunction(() => document.querySelector('#needle').style.left === '0%');
  await page.getByRole('button', {name: 'String 6 E2'}).click();
  await wait('target', '82.4 Hz');
  await wait('pitch', 'E2');
  await page.getByRole('button', {name:'Auto', exact:true}).click();
  await wait('target', 'nearest note');
  await close();
  await wait('mic', 'Mic off');
  await click('wait');
  await wait('mic', 'Mic on');
  await click('play');
  await wait('feedback', 'Matched');
  await wait('stats', '1 of 1');
  assert.ok(await page.locator('#timingStats').isHidden());
  await page.locator('#practice .primary').click();
  await page.waitForSelector('#resultsDlg');
  await wait('practice', 'Previous');
  assert.match(await text('stats'), /1 of 1/);
  await close();
  await click('sing');
  await click('play');
  await page.waitForSelector('#resultsDlg');
  assert.match(await text('stats'), /1 of 1/);
  await close();
  await click('wait');
  await click('play');
  await page.waitForSelector('#resultsDlg');
  assert.match(await text('stats'), /1 of 1/);
  await close();
  await click('guitar');
  await click('play');
  await wait('feedback', 'Missed');
  await page.waitForSelector('#resultsDlg');
  assert.match(await text('stats'), /0 of 1/); // sustained tone without a new attack
  await close();
  await click('mic');
  await wait('mic', 'Mic off');
  console.log('PASS denied mic, live tuner, locked strings, Wait, vocal tracking and onset scoring');
  await click('devices');
  await page.locator('#inputDevice').selectOption('test-guitar');
  await click('enableInput');
  await wait('mic', 'Mic on');
  assert.equal(await page.evaluate(() => window.inputRequest), 'test-guitar');
  await wait('peak', 'dBFS');
  await page.locator('#boost').fill('10');
  await wait('gain', '+10 dB');
  await page.waitForFunction(() => {
    const samples = new Float32Array(window.guitarMeter.fftSize);
    window.guitarMeter.getFloatTimeDomainData(samples);
    return Math.abs(Math.max(...samples) - 0.05) < 0.002 && window.monitor.gain.value === 0;
  });
  await click('soundCheck');
  await page.evaluate(() => {
    const t = window.signal.currentTime;
    window.testGain.setValueAtTime(0, t);
    window.testGain.setValueAtTime(0.05, t + 4.8);
  });
  await click('checkStart');
  await page.waitForSelector('#checkPlay', { timeout: 12000 });
  await wait('checkStatus', 'E2');
  await wait('checkBleed', 'No repeated');
  await click('checkPlay');
  await wait('checkPlay', 'Stop');
  await close();
  await page.waitForFunction(() => document.querySelector('#checkPlay').hidden);
  console.log('PASS guided input capture, pitch report, replay and close');
  await click('tuner');
  await wait('pitch', 'E2');
  await page.evaluate(() => window.testStream.getAudioTracks()[0].dispatchEvent(new Event('ended')));
  await wait('cents', 'Input off');
  assert.equal(await text('pitch'), '—');
  await close();
  await wait('mic', 'Mic off');
  console.log('PASS interface selection, detection gain, input meter and right-channel E2');
  await click('import');
  await fill('tab', 'Capo 2\ne|--------|\nB|--------|\nG|--------|\nD|--------|\nA|--------|\nD|0-------|');
  await click('paste');
  await click('tuner');
  await wait('retune', 'string 6');
  await wait('target', '82.4 Hz');
  await click('capoCheck');
  await wait('target', '73.4 Hz');
  await close();
  console.log('PASS Drop D automatic target and capo toggle');
  await page.setViewportSize({ width: 1120, height: 740 });
  const wav = fileURLToPath(new URL('../../dsp/test/wavs/sequence_E2_A2_G3_E4.wav', import.meta.url));
  await click('import');
  await page.locator('#file').setInputFiles(wav);
  await wait('title', 'sequence');
  await click('tuner');
  await wait('tuning', 'E2');
  await close();
  await click('slower');
  await click('loop');
  assert.ok(await page.locator('#barRange').isHidden());
  await fill('a', 0.3);
  await fill('b', 0.95);
  await click('applyLoop');
  await click('play');
  await page.waitForFunction(() => +document.querySelector('#seek').value > 0.51);
  await page.waitForTimeout(900);
  assert.equal(await page.locator('#play').getAttribute('aria-label'), 'Pause');
  assert.ok(+(await page.locator('#seek').inputValue()) <= 0.96);
  await click('play');
  await click('library');
  await page.locator('#songsDlg .list button').nth(1).click();
  await click('settings');
  await click('setupTab');
  await page.locator('#recording').setInputFiles(wav);
  await click('done');
  await click('play');
  await page.waitForSelector('#resultsDlg');
  console.log('PASS audio-only looping and attached backing');
  assert.deepEqual(errors, []);
  console.log('PASS', browserName, 'offline');
} catch (e) {
  console.error(errors, (await page.locator('body').innerText()).slice(0, 900));
  throw e;
} finally {
  await browser.close();
}
