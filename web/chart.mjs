import { lowerBound, noteName, pcs, clamp } from './song.mjs';

const colors = ['#ff738a', '#ffac63', '#ffdc60', '#68e69a', '#62bdff', '#b794ff', '#ef8fe7', '#77dedc'];
const green = '#68f29a';
export function cover(el, index) {
  // A stack of offset rings, with a different ink for each exercise.
  const ink = [green, '#ffb26c', '#87bdff', '#bf92ff'][index % 4];
  let rings = '';
  for (let i = 0; i < 33; i++)
    rings +=
      '<ellipse cx="' +
      (69 - i * 0.9) +
      '" cy="' +
      (15 + i * 2.2) +
      '" rx="' +
      (24 + i * 0.62) +
      '" ry="' +
      (11 + i * 0.9) +
      '" transform="rotate(-32 50 50)"/>';
  el.innerHTML =
    '<svg viewBox="0 0 100 100" width="100%" height="100%"><rect width="100" height="100" fill="' +
    ink +
    '"/><rect width="100" height="100" fill="#001513" opacity=".86"/><g fill="none" stroke="' +
    ink +
    '" stroke-width="1.2">' +
    rings +
    '</g></svg>';
}

export function draw(canvas, state) {
  const { song, pos, voice, shift, zoom, marks, trace, loop } = state;
  const ctx = canvas.getContext('2d');
  const w = canvas.clientWidth,
    h = canvas.clientHeight;
  const scale = Math.min(3, devicePixelRatio || 1);
  if (canvas.width !== Math.round(w * scale) || canvas.height !== Math.round(h * scale)) {
    canvas.width = Math.round(w * scale);
    canvas.height = Math.round(h * scale);
  }
  ctx.setTransform(scale, 0, 0, scale, 0, 0);
  ctx.clearRect(0, 0, w, h);
  const narrow = w < 600;
  const inset = narrow ? 39 : 64;
  const head = inset + clamp(w * 0.094, 28, 140);
  const pps = clamp((w - head) / 7.25, 105, 230) * zoom;
  const from = pos - (head - inset) / pps,
    to = pos + (w - head) / pps;
  const x = (t) => head + (t - pos) * pps;
  const top = Math.min(62, h * 0.19),
    bottom = h - Math.min(32, h * 0.095);
  const gap = (bottom - top) / Math.max(1, song.tuning.length - 1);
  const y = (i) => (song.tuning.length === 1 ? h / 2 : top + i * gap);
  const line = (x1, y1, x2, y2, color, width = 1) => {
    ctx.strokeStyle = color;
    ctx.lineWidth = width;
    ctx.beginPath();
    ctx.moveTo(x1, y1);
    ctx.lineTo(x2, y2);
    ctx.stroke();
  };
  function text(str, x, y, color, size = 13, weight = 600, align = 'center') {
    ctx.font = weight + ' ' + size + 'px -apple-system, BlinkMacSystemFont, sans-serif';
    ctx.textAlign = align;
    ctx.textBaseline = 'middle';
    ctx.fillStyle = color;
    ctx.fillText(str, x, y);
  }
  function box(x, y, w, h, r, color) {
    ctx.beginPath();
    ctx.roundRect(x, y, w, h, r);
    ctx.fillStyle = color;
    ctx.fill();
  }
  if (loop) {
    ctx.fillStyle = '#62ee9010';
    ctx.fillRect(x(loop.t), 0, (loop.end - loop.t) * pps, h);
  }
  let labelX = -70;
  for (let i = lowerBound(song.beats, from); i < song.beats.length; i++) {
    const beat = song.beats[i];
    if (beat.t > to) break;
    const px = Math.round(x(beat.t)) + 0.5;
    line(px, 0, px, h, beat.beat === 0 ? '#353a42' : '#22272e');
    if (beat.beat === 0 && px - labelX > 42 && top > 48) {
      text(beat.bar + 1, px + 17, 12, '#828a94', 12, 500);
      labelX = px;
    }
  }
  if (!voice)
    for (let i = 0; i < song.tuning.length; i++) {
      const py = Math.round(y(i)) + 0.5;
      line(inset, py, w, py, colors[i] + '57', 1 + i * 0.17);
    }
  const low = song.low + shift - 1,
    high = song.high + shift + 1;
  const py = (n) => bottom - ((n - low) * (bottom - top)) / (high - low);
  if (voice)
    for (let n = low; n <= high; n++) {
      if (n % 12 !== 0 && py(n) - py(n + 1) < 16 && n % 12 !== 7) continue;
      line(inset, py(n), w, py(n), n % 12 === 0 ? '#45525a' : '#252d34');
    }
  ctx.save();
  ctx.beginPath();
  ctx.rect(inset, 0, w - inset, h);
  ctx.clip();
  const glow = ctx.createLinearGradient(head - 35, 0, head + 35, 0);
  glow.addColorStop(0, '#68f29a00');
  glow.addColorStop(0.5, '#68f29a20');
  glow.addColorStop(1, '#68f29a00');
  ctx.fillStyle = glow;
  ctx.fillRect(head - 35, 0, 70, h);
  line(head, 0, head, h, green, 2);
  ctx.beginPath();
  ctx.moveTo(head - 7, 0);
  ctx.lineTo(head, 9);
  ctx.lineTo(head + 7, 0);
  ctx.fillStyle = green;
  ctx.fill();
  let lastLabel = -80;
  const start = Math.max(0, lowerBound(song.events, from - 0.3) - 1);
  for (let i = start; i < song.events.length; i++) {
    const ev = song.events[i],
      px = x(ev.t);
    if (px > w + 22) break;
    const active = Math.abs(px - head) < 6;
    const mark = marks.get(i);
    const result = mark === undefined ? null : mark ? green : '#ff7a79';
    const future = ev.t >= pos - 0.04;
    ctx.globalAlpha = future || result ? 1 : 0.38;
    if (voice) {
      const width = Math.max(8, ev.dur * pps - 4);
      const row = py(ev.pitch + shift);
      const size = clamp((bottom - top) / (high - low), 10, 27);
      box(px, row - size / 2, width, size, 5, result || (active ? green : '#87b9fe'));
      if (width > 35 && size >= 14) text(noteName(ev.pitch + shift), px + 6, row, '#08222a', 12, 700, 'left');
      continue;
    }
    const tag =
      ev.chord ||
      { hammer: 'H', pull: 'P', bend: 'Bend', slide: 'Slide', palm_mute: 'P.M.' }[
        ev.tech[0]?.type ?? ev.tech[0]
      ];
    if (tag && px - lastLabel > 38) {
      text(tag.slice(0, 12), px, top * 0.55, ev.chord ? '#f3f6fc' : '#abb4c1', ev.chord ? 16 : 11, 650);
      lastLabel = px;
    }
    for (const n of ev.notes) {
      const col = result || colors[n.string - 1],
        row = y(n.string - 1);
      const size = clamp(gap * 0.66, 16, narrow ? 27 : 33);
      const width = size + (n.fret > 9 ? 8 : 0);
      const len = Math.max(0, ev.dur * pps - 9);
      if (len > width / 2) {
        box(px, row - 4, len, 8, 4, col + '30');
        line(px, row, px + len - 2, row, col + 'a8', 1.5);
      }
      if (active) box(px - width / 2 - 3, row - size / 2 - 3, width + 6, size + 6, 10, '#fafcff');
      box(px - width / 2, row - size / 2, width, size, 7, col);
      text(n.fret, px, row + 1, '#10151b', Math.max(12, size * 0.57), 760);
    }
  }
  ctx.globalAlpha = 1;
  if (voice) {
    let prev;
    for (const [t, midi] of trace) {
      if (midi >= 0 && prev && t - prev[0] < 0.09 && t >= prev[0])
        line(x(prev[0]), py(prev[1]), x(t), py(midi), '#44e5ff', 3);
      prev = midi >= 0 ? [t, midi] : null;
    }
  }
  ctx.restore();
  ctx.fillStyle = '#161a1f';
  ctx.fillRect(0, 0, inset, h);
  line(inset, 0, inset, h, '#2c3137');
  if (voice) {
    for (let n = low; n <= high; n++) {
      if (py(n) - py(n + 1) >= 16 || n % 12 === 0 || n % 12 === 7)
        text(noteName(n), inset / 2, py(n), '#b4c0ce', 11);
    }
  } else
    song.tuning
      .slice()
      .reverse()
      .forEach((m, i) => {
        const pc = pcs[m % 12];
        text(i === 0 && m >= 64 ? pc.toLowerCase() : pc, inset / 2, y(i), colors[i], narrow ? 15 : 17, 680);
      });
  return (cursorX) => pos + (cursorX - head) / pps;
}
