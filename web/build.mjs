import { build } from 'esbuild';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

process.chdir(fileURLToPath(new URL('..', import.meta.url)));
const bundle = await build({
  entryPoints: ['web/app.mjs'],
  write: false,
  bundle: true,
  minify: true,
  format: 'iife',
  target: ['safari16', 'chrome104', 'firefox106'],
  loader: { '.wasm': 'base64', '.worklet': 'text' },
  legalComments: 'inline',
});
const html = readFileSync('web/index.html', 'utf8')
  .replace('/* CSS */', () => readFileSync('web/style.css', 'utf8'))
  .replace('/* JS */', () => bundle.outputFiles[0].text.replace(/<\/script/gi, '<\\/script'));
writeFileSync('dist/Mu.html', html);
console.log('Created dist/Mu.html');
