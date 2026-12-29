#!/usr/bin/env node
// mu-import: Guitar Pro (gp3/gp4/gp5/gpx/gp7-8 .gp) / MusicXML / alphaTex -> Mu song JSON (schema 1).
// Parsing is done by alphaTab (@coderline/alphatab); this file maps alphaTab's model to our schema.
// usage: node mu-import.mjs <input> [-o out.json] [--track N] [--list]
import fs from 'node:fs';
import path from 'node:path';
import { readScore, musicXmlLegatoMarks, scoreToSong } from './score.mjs';
export { scoreToSong };

export function loadScore(file) {
  return readScore(file, new Uint8Array(fs.readFileSync(file)));
}

function sourceOf(file) {
  const e = path.extname(file).toLowerCase().slice(1);
  return { gp: 'gp7', musicxml: 'musicxml', xml: 'musicxml', mxl: 'musicxml', tex: 'alphatex' }[e] ?? e;
}

if (import.meta.url === `file://${process.argv[1]}` || process.argv[1]?.endsWith('mu-import.mjs')) {
  const args = process.argv.slice(2);
  if (!args.length || args.includes('-h')) {
    console.error('usage: node mu-import.mjs <input.gp|gpx|gp5|gp4|gp3|musicxml|xml|mxl|tex> [-o out.json] [--track N] [--list]');
    process.exit(2);
  }
  const input = args[0]; let out = null, track = null;
  for (let i = 1; i < args.length; i++) {
    if (args[i] === '-o') out = args[++i];
    else if (args[i] === '--track') track = parseInt(args[++i], 10);
  }
  const score = loadScore(input);
  if (args.includes('--list')) {
    score.tracks.forEach((t, i) => console.log(`${i}: ${t.name} strings=${t.staves[0]?.tuning?.length ?? 0}`));
    process.exit(0);
  }
  const src = sourceOf(input);
  const xmlMarks = src === 'musicxml' && !/\.mxl$/i.test(input) ? musicXmlLegatoMarks(fs.readFileSync(input, 'utf8')) : null;
  const json = JSON.stringify(scoreToSong(score, { track, source: src, xmlMarks }), null, 1);
  if (out) fs.writeFileSync(out, json + '\n'); else process.stdout.write(json + '\n');
}
