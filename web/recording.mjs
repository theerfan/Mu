import { clamp } from './song.mjs';

export async function recordingSong(file) {
  // Keep the original File for native, pitch-preserving playback. Retain only peaks
  // for the canvas, at a much lower resolution than the decoded preview.
  const ctx = new OfflineAudioContext(1, 1, 8000);
  const buffer = await ctx.decodeAudioData(await file.arrayBuffer());
  const end = buffer.duration;
  if (!end) throw Error('This recording has no audio.');
  const peaks = new Float32Array(Math.ceil(end * 100));
  for (let channel = 0; channel < buffer.numberOfChannels; channel++) {
    const data = buffer.getChannelData(channel);
    for (let i = 0; i < data.length; i++) {
      const bin = Math.floor(i / 80);
      peaks[bin] = Math.max(peaks[bin], Math.abs(data[i]));
    }
  }
  const peak = peaks.reduce((a, b) => Math.max(a, b), 0.001);
  return {
    file,
    peaks,
    peak,
    end,
    title: file.name.replace(/\.[^.]+$/, ''),
    track: 'Recording',
    sections: [{ t: 0, end, name: 'Full recording' }],
    events: [],
    backing: [],
  };
}

export function waveform(canvas, { song, pos, zoom, loop }) {
  const ctx = canvas.getContext('2d');
  const w = canvas.clientWidth,
    h = canvas.clientHeight;
  const ratio = Math.min(devicePixelRatio, 3);
  const width = Math.round(w * ratio),
    height = Math.round(h * ratio);
  if (canvas.width !== width || canvas.height !== height) {
    canvas.width = width;
    canvas.height = height;
  }
  ctx.setTransform(ratio, 0, 0, ratio, 0, 0);
  ctx.clearRect(0, 0, w, h);
  const span = Math.min(song.end, Math.max(w / 35, 12) / zoom);
  const start = clamp(pos - 0.25 * span, 0, song.end - span);
  const px = (t) => ((t - start) * w) / span;
  if (loop) {
    ctx.fillStyle = '#63f69c16';
    ctx.fillRect(px(loop.t), 0, px(loop.end) - px(loop.t), h);
  }
  ctx.font = '12px -apple-system, sans-serif';
  const tick = span / w < 0.01 ? 0.5 : span / w < 0.02 ? 1 : span / w < 0.045 ? 2 : 5;
  for (let t = Math.ceil(start / tick) * tick; t < start + span; t += tick) {
    ctx.fillStyle = '#2b3137';
    ctx.fillRect(px(t), 0, 1, h);
    ctx.fillStyle = '#9fa8b3';
    ctx.fillText(t + 's', px(t) + 6, 22);
  }
  for (let x = 0; x < w; x += 3) {
    const first = Math.floor(100 * (start + (span * x) / w));
    const last = Math.ceil(100 * (start + (span * (x + 3)) / w));
    let amp = 0;
    for (let i = first; i < last && i < song.peaks.length; i++) amp = Math.max(amp, song.peaks[i]);
    const size = Math.max(1, (h * 0.76 * amp) / song.peak);
    ctx.fillStyle = x < px(pos) ? '#68f29a' : '#73988f';
    ctx.fillRect(x, (h - size) / 2, 2, size);
  }
  ctx.fillStyle = '#edfff2';
  ctx.fillRect(clamp(px(pos), 0, w - 2), 0, 2, h);
  return (x) => start + (x * span) / w;
}
