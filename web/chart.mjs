import { lowerBound, noteName, pcs, clamp } from './song.mjs';

const green = '#68f29a';
const frets = ['#868d98', '#ef762a', '#b44bd5', '#eda008', '#e6527b', '#239fe1'];
const fretColor = (n) => frets[n > 0 ? 1 + ((n - 1) % (frets.length - 1)) : 0];
const scoredFill = (mark) => mark.result?.color ?? (mark.correct ? green : '#ff7a79');
const stampColor = (mark) =>
  mark.result?.icon === '←' || mark.result?.icon === '→' ? '#ffce62' : scoredFill(mark);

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
  const head = inset + (voice ? clamp(w * 0.094, 28, 140) : clamp(w * 0.22, 72, 245));
  const pps = clamp((w - head) / 7.25, 105, 230) * zoom;
  const from = pos - (head - inset) / pps,
    to = pos + (w - head) / pps;
  const x = (t) => head + (t - pos) * pps;
  const top = voice ? Math.min(62, h * 0.19) : clamp(h * 0.2, 42, 68),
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
  function stamp(mark, x, y, radius) {
    box(x - radius, y - radius, 2 * radius, 2 * radius, radius, '#151922');
    text(mark.result.icon, x, y + 1, stampColor(mark), radius * 1.5, 800);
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
      line(inset, py, w, py, i >= song.tuning.length - 3 ? '#b09c77' : '#959ca5', 1 + i * 0.25);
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
  const targets = [];
  const start = Math.max(0, lowerBound(song.events, from - 4) - 1);
  for (let i = start; i < song.events.length; i++) {
    const ev = song.events[i],
      px = x(ev.t);
    if (px > w + 22) break;
    const active = Math.abs(px - head) < 6;
    const mark = marks.get(i);
    const result = mark ? scoredFill(mark) : null;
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
    const tag = ev.cue || ev.chord;
    if (tag && (!state.recent || px > head + 26)) {
      const label = tag.slice(0, 12);
      const center = px + Math.min(18, gap * 0.46);
      const font = ev.cue ? 12 : 15;
      ctx.font = '700 ' + font + 'px -apple-system, BlinkMacSystemFont, sans-serif';
      const width = Math.ceil(ctx.measureText(label).width) + 8;
      const left = Math.max(center - width / 2, lastLabel + 3);
      if (left <= center - 3) {
        const cy = top * 0.46;
        if (ev.cue) {
          box(left, cy - 10, width, 20, 6, '#10373e');
          line(center, cy + 10, center, y(ev.notes[0].string - 1) - gap * 0.43, '#73e4fa77', 1.3);
        }
        text(label, left + width / 2, cy, ev.cue ? '#8defff' : '#f3f6fc', font, 700);
        lastLabel = left + width;
      }
    }
    if (ev.slideFrom != null) {
      const row = y(ev.notes[0].string - 1) - Math.min(gap * 0.55, 24);
      const rise = ev.cue.endsWith('↗') ? 6 : -6;
      line(x(ev.slideFrom) + 18, row + rise, px, row - rise, '#73e4fa', 2.5);
    }
    for (const n of ev.notes) {
      const col = result || fretColor(n.fret);
      const row = y(n.string - 1);
      const size = clamp(gap * 0.92, 12, narrow ? 34 : 42);
      const headWidth = size + (n.fret > 9 ? 8 : 0);
      let width = Math.max(headWidth, ev.dur * pps - 3);
      for (let j = i + 1; j < song.events.length; j++) {
        const next = song.events[j];
        const available = (next.t - ev.t) * pps - 3;
        if (available >= width) break;
        if (next.notes.some((other) => other.string === n.string)) {
          width = Math.max(14, available);
          break;
        }
        width = Math.max(headWidth, available);
      }
      const cap = Math.min(headWidth, width);
      const left = px, y0 = row - size / 2;
      if (left + width < inset || left >= w) continue;
      targets.push({ left, right: left + width, top: y0, bottom: y0 + size, t: ev.t });
      if (active) box(left - 2, y0 - 2, width + 4, size + 4, size / 2 + 2, '#fafcff');
      box(left, y0, width, size, size / 2, col);
      ctx.save();
      ctx.beginPath();
      ctx.rect(left, y0, width, size / 2);
      ctx.clip();
      box(left, y0, width, size, size / 2, '#ffffff24');
      ctx.restore();
      const font = Math.min(size * 0.74, cap * (n.fret > 9 ? 0.66 : 1.05));
      text(n.fret, left + cap / 2, row + 2, '#00000075', font, 750);
      text(n.fret, left + cap / 2, row + 0.5, 'white', font, 750);
      const radius = Math.min(size * 0.38, (width - cap - 4) / 2);
      if (mark?.result && radius >= 6) stamp(mark, left + width - radius - 4, row, radius);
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
        text(i === 0 && m >= 64 ? pc.toLowerCase() : pc, inset / 2, y(i), i >= song.tuning.length - 3 ? '#e5cfa0' : '#d8dce2', narrow ? 15 : 17, 680);
      });
  if (!voice && state.recent) {
    const { result } = state.recent;
    const font = narrow ? 13 : 16;
    ctx.font = '750 ' + font + 'px -apple-system, BlinkMacSystemFont, sans-serif';
    const width = ctx.measureText(result.text).width + 46;
    const left = Math.max(4, head - width - 5);
    const cy = Math.min(24, top * 0.42);
    box(left, cy - 15, width, 30, 15, '#222a35');
    stamp(state.recent, left + 16, cy, 12);
    text(result.text, left + 32, cy + 1, 'white', font, 750, 'left');
  }
  // The back half of a sustained fret still belongs to that fret, even when
  // another note starts closer to the pointer on a different string.
  return (cursorX, cursorY) => {
    // Drags follow chart time continuously, without snapping to a fret.
    if (cursorY == null) return pos + (cursorX - head) / pps;
    for (let i = targets.length - 1; i >= 0; i--) {
      const box = targets[i];
      if (cursorX >= inset && cursorX >= box.left && cursorX <= box.right &&
          cursorY >= box.top && cursorY <= box.bottom) return box.t;
    }
    return pos + (cursorX - head) / pps;
  };
}
