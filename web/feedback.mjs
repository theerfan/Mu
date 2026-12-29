// Kind and grade are the numeric values from the shared PlayAnalyzer.
export function noteResult(kind, grade, dt, chord = false, untimed = false, detected = null) {
  if (untimed) return kind === 0 ? { text: 'Matched', icon: '✓' } : { text: 'Skipped', icon: '×', color: '#bbc2cf' };
  if (kind === 1) return { text: 'Octave off', icon: '!', color: '#ffce62' };
  if (kind === 2) return { text: chord ? 'Wrong chord' : detected === -1 ? 'No clear pitch' : 'Wrong note', icon: '!' };
  if (kind === 3) return { text: 'Missed', icon: '×' };
  if (grade === 0) return { text: 'On time', icon: '✓' };
  const ms = Math.round(Math.abs(dt)) + ' ms';
  return dt < 0 ? { text: 'Early · ' + ms, icon: '←' } : { text: 'Late · ' + ms, icon: '→' };
}

// Direction and distance are independent. Opposite errors can have zero net offset.
export function timingSummary(marks) {
  const timed = [...marks.values()].filter((m) => m.correct && Number.isFinite(m.offset));
  if (!timed.length) return '';
  const early = timed.filter((m) => m.offset < -40).length;
  const late = timed.filter((m) => m.offset > 40).length;
  const distance = timed.reduce((total, m) => total + Math.abs(m.offset), 0) / timed.length;
  return early + ' early · ' + (timed.length - early - late) + ' on time · ' + late + ' late. ' +
    'Average distance from beat ' + Math.round(distance) + ' ms.';
}
