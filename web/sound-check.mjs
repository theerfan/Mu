import { noteName } from './song.mjs';

const clicks = [1.3, 1.76, 2.33, 2.74, 3.31];
const pluck = 4, duration = 7.5;
const db = (x) => Math.round(20 * Math.log10(Math.max(x, 0.00001)));
const median = (xs) => xs.sort((a, b) => a - b)[Math.floor(xs.length / 2)];

export function diagnose(samples, rate, pitches) {
  const rms = [];
  let peak = 0;
  for (let k = 0; k < duration * 100; k++) {
    let sum = 0;
    const a = Math.round(k * rate / 100), b = Math.round((k + 1) * rate / 100);
    for (let i = a; i < b; i++) {
      sum += samples[i] ** 2;
      if (k >= pluck * 100) peak = Math.max(peak, Math.abs(samples[i]));
    }
    rms.push(Math.sqrt(sum / (b - a)));
  }
  const noise = median(rms.slice(20, 110));
  let bleed = false;
  for (let lag = -4; lag <= 22 && !bleed; lag++) {
    const matches = clicks.filter((click) => {
      const i = Math.round(click * 100) + lag;
      const before = rms.slice(i - 9, i - 3).reduce((a, v) => a + v, 0) / 6;
      return Math.max(...rms.slice(i, i + 4)) > Math.max(0.00035, noise * 4, before * 3);
    });
    bleed = matches.length >= 3;
  }
  const level = Math.max(...rms.slice(pluck * 100));
  const pick = rms.indexOf(level, pluck * 100);
  const voiced = pitches.filter(([i, hz]) => i >= pick - 12 && i < pick + 115 && rms[i] > noise * 1.6 &&
    hz >= 35 && hz <= 1500).map(([, hz]) => hz);
  const mid = median(voiced);
  const reliable = voiced.filter((v) => Math.abs(v - mid) <= mid * 0.03).length >= Math.max(3, voiced.length / 2);
  const result = peak >= 0.994 ? 'Clipping. Lower detection gain or amp output.'
    : peak < 0.001 ? 'No clear signal. Check the selected input and channel.'
    : level < Math.max(0.0004, noise * 2.5) ? 'No distinct pick. Mute the strings through all five clicks.'
    : !reliable ? 'Heard a pick, pitch unclear. Try a clean preset and play one string.'
    : noteName(Math.round(69 + 12 * Math.log2(mid / 440))) + ' · ' + mid.toFixed(1) + ' Hz';
  const decay = pick + 105 <= rms.length && level > 0.0004
    ? ' · Decay ' + (db(level) - db(rms.slice(pick + 95, pick + 105).reduce((a, b) => a + b, 0) / 10)) + ' dB in 1 s' : '';
  return { result, bleed, levels: 'Noise ' + db(noise) + ' dBFS · Peak ' + db(peak) + ' dBFS' + decay };
}

export function soundCheck(audio, modal, warn) {
  const $ = (id) => document.getElementById(id);
  const dlg = $('checkDlg');
  let clip, pitches, start, capturing = false, timer, generation = 0;
  function reset() {
    generation++;
    clearInterval(timer);
    audio.stop('check');
    capturing = false;
    if (clip) clip.getChannelData(0).fill(0);
    clip = pitches = null;
    $('checkPlay').hidden = true;
    $('checkPlay').textContent = 'Hear input';
    $('checkStart').disabled = false;
    $('checkMeter').hidden = true;
    $('checkLevels').textContent = $('checkBleed').textContent = '';
  }
  function close() {
    reset();
    dlg.close();
  }
  $('soundCheck').onclick = () => {
    modal('checkDlg');
    $('checkStatus').textContent = 'Mute the strings through five clicks. Pick one open string at the prompt.';
    $('checkRoute').textContent = $('inputName').textContent + ' → ' +
      ($('outputDevice').selectedOptions[0]?.textContent || 'System output') + ' · Offset ' + $('offset').value + ' ms';
  };
  $('checkStart').onclick = async () => {
    reset();
    const id = generation;
    $('checkStart').disabled = true;
    try {
      await audio.enable();
      if (id !== generation || !dlg.open) return;
      if (!audio.mic) throw Error('Enable the input in Audio first.');
      const rate = audio.ctx.sampleRate;
      clip = audio.ctx.createBuffer(1, Math.round(duration * rate), rate);
      pitches = [];
      start = audio.now + 0.25;
      capturing = true;
      audio.core.resetTuner();
      for (const t of clicks) audio.click(start + t, true, 'check', 0.13);
      $('checkMeter').hidden = false;
      timer = setInterval(() => {
        const t = audio.now - start - audio.outputDelay;
        $('checkMeter').value = Math.max(0, t);
        $('checkStatus').textContent = t < pluck ? 'Mute the strings · ' + Math.ceil(pluck - Math.max(t, 0)) + ' s'
          : 'Pick one open string and let it ring';
        if (t >= duration + 0.25) {
          clearInterval(timer);
          capturing = false;
          const stats = diagnose(clip.getChannelData(0), rate, pitches);
          $('checkStatus').textContent = stats.result;
          $('checkLevels').textContent = stats.levels;
          $('checkBleed').textContent = stats.bleed ? 'Possible playback bleed. Lower playback volume and check the headphone route.' : 'No repeated click peaks detected.';
          $('checkMeter').hidden = true;
          $('checkStart').disabled = false;
          $('checkPlay').hidden = false;
        }
      }, 50);
    } catch (e) { reset(); warn(e.message); }
  };
  $('checkPlay').onclick = () => {
    if (!clip || capturing) return;
    const stop = () => {
      clearInterval(timer);
      audio.stop('check');
      $('checkPlay').textContent = 'Hear input';
      $('checkMeter').hidden = true;
    };
    if (!$('checkMeter').hidden) return stop();
    const when = audio.now;
    audio.playBuffer(clip, when, 0.65, 'check');
    $('checkPlay').textContent = 'Stop';
    $('checkMeter').hidden = false;
    timer = setInterval(() => {
      $('checkMeter').value = audio.now - when;
      if (audio.now >= when + duration) stop();
    }, 40);
  };
  dlg.onclose = reset;
  function feed({ samples, time }) {
    if (!capturing || !dlg.open) return;
    const t = time - start - audio.outputDelay;
    const index = Math.round(t * clip.sampleRate);
    const first = Math.max(-index, 0), last = Math.min(samples.length, clip.length - index);
    if (last <= first) return;
    clip.copyToChannel(samples.subarray(first, last), 0, index + first);
    if (t >= pluck) {
      const hz = audio.core.tune(samples.length);
      if (hz > 0) pitches.push([Math.floor(100 * t), hz]);
    }
  }
  return { feed, close };
}
