import { lowerBound } from './song.mjs';

// Partition on actual downbeats. Rounded chart timestamps can precede a downbeat by half a millisecond.
export function passages(song) {
  const bars = song.beats.filter((b) => !b.beat).map((b) => b.t);
  const boundary = (i) => i >= bars.length ? song.events.length : lowerBound(song.events, bars[i] - 0.0005);
  const parts = [];
  for (let i = 0; i < bars.length; i += 2) {
    const first = boundary(i), until = boundary(i + 2);
    if (first >= until) continue;
    parts.push({
      first, until, t: bars[i], end: bars[i + 2] ?? song.end,
      before: bars[i - 1] ?? 0, after: bars[i + 3] ?? song.end,
      label: i + 1 === bars.length ? 'Bar ' + (i + 1) : 'Bars ' + (i + 1) + '–' + (i + 2),
    });
  }
  return parts;
}

export function review(parts, marks, speed) {
  for (const p of parts) {
    let total = 0, hits = 0, early = 0, late = 0, missed = 0, wrong = 0, skipped = 0, distance = 0, timed = 0;
    for (let i = p.first; i < p.until; i++) {
      const m = marks.get(i);
      if (!m) continue;
      total++;
      if (m.correct) {
        hits++;
        if (Number.isFinite(m.offset)) {
          timed++;
          distance += Math.abs(m.offset);
          if (m.offset < -40) early++;
          if (m.offset > 40) late++;
        }
      } else if (!Number.isFinite(m.offset)) skipped++;
      else if (m.miss) missed++;
      else wrong++;
    }
    if (!total) continue;
    const errors = missed + skipped + wrong;
    const issues = errors + early + late;
    p.previous = p.latest;
    p.latest = { speed: Math.round(speed * 100), total, hits, early, late, missed, wrong, skipped,
      distance: timed ? Math.round(distance / timed) : null, issues, errors };
    p.priority = (errors + 0.55 * (early + late)) / (total + 2) * (p.previous?.issues ? 1.5 : 1);
  }
  return parts.filter((p) => p.latest);
}

export function practicePanel(panel, parts, focus, retry) {
  panel.replaceChildren();
  panel.hidden = !parts.length;
  if (!parts.length) return;
  const title = document.createElement('h3');
  const strip = document.createElement('div');
  strip.className = 'passages';
  const detail = document.createElement('p');
  const comparison = document.createElement('div');
  comparison.className = 'comparison';
  const action = document.createElement('button');
  action.className = 'primary wide';
  const options = document.createElement('div');
  options.className = 'comparison';
  const slow = document.createElement('button'), context = document.createElement('button');
  options.append(slow, context);
  panel.append(title, strip, detail, comparison, action, options);
  const suggested = parts.reduce((x, y) => x.priority >= y.priority ? x : y);
  const take = (label, a) => {
    const el = document.createElement('span');
    el.textContent = label + ' · ' + a.speed + '% · ' + a.hits + '/' + a.total + (a.distance == null ? '' : ' · ' + a.distance + ' ms off');
    return el;
  };
  const select = (p) => {
    const a = p.latest;
    title.textContent = (p === suggested && a.issues ? 'Practice this part' : 'By passage') + ' · ' + p.label;
    const details = [[a.early, 'early'], [a.late, 'late'], [a.wrong, 'wrong pitch'], [a.missed, 'missed'], [a.skipped, 'skipped']];
    detail.textContent = details.filter(([n]) => n).map(([n, text]) => n + ' ' + text).join(' · ') || 'All targets matched';
    if (p.t > 0) detail.textContent += '. One lead-in bar, unscored.';
    comparison.replaceChildren();
    if (p.previous) comparison.append(take('Previous', p.previous));
    comparison.append(take('Latest', a));
    const slower = Math.max(40, a.speed - 15);
    const speed = a.speed > 75 && a.hits * 4 < a.total * 3 ? Math.max(75, slower) : a.speed;
    const alternate = speed === a.speed ? slower : a.speed;
    action.textContent = 'Practice ' + p.label.toLowerCase() + ' at ' + speed + '%';
    action.onclick = () => retry(p, speed / 100, false);
    slow.hidden = alternate === speed;
    slow.textContent = (alternate < speed ? 'Slow to ' : 'Retry at ') + alternate + '%';
    slow.onclick = () => retry(p, alternate / 100, false);
    context.textContent = 'In context · 100%';
    context.onclick = () => retry(p, 1, true);
    for (const [i, b] of Array.from(strip.children).entries())
      b.setAttribute('aria-pressed', String(parts[i] === p));
    const choice = strip.querySelector('[aria-pressed=true]');
    strip.scrollLeft = choice.offsetLeft - strip.offsetLeft - (strip.clientWidth - choice.clientWidth) / 2;
  };
  for (const p of parts) {
    const b = document.createElement('button');
    b.textContent = p.label + ' · ' + p.latest.hits + '/' + p.latest.total;
    b.className = p.latest.errors ? 'miss' : p.latest.issues ? 'off' : 'hit';
    b.onclick = () => select(p);
    strip.append(b);
  }
  select(parts.includes(focus) ? focus : suggested);
}
