// Kind and grade are the numeric values from the shared PlayAnalyzer.
export function noteResult(kind, grade, dt, chord = false, untimed = false) {
  if (untimed) return kind === 0 ? { text: 'Matched', icon: '✓' } : { text: 'Skipped', icon: '×', color: '#bbc2cf' };
  if (kind === 1) return { text: 'Octave off', icon: '!', color: '#ffce62' };
  if (kind === 2) return { text: chord ? 'Wrong chord' : 'Wrong note', icon: '!' };
  if (kind === 3) return { text: 'Missed', icon: '×' };
  if (grade === 0) return { text: 'On time', icon: '✓' };
  const ms = Math.round(Math.abs(dt)) + ' ms';
  return dt < 0 ? { text: 'Early · ' + ms, icon: '←' } : { text: 'Late · ' + ms, icon: '→' };
}
