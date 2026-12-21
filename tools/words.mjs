// Erzeugt aus shared/words.txt die Wortlisten für Web, Desktop und Android und kopiert web/link/core.js in die Desktop-App.
// Aufruf: node tools/words.mjs   (mit --check nur prüfen)
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
const root = new URL('../', import.meta.url);
const src = readFileSync(new URL('shared/words.txt', root), 'utf8');
const lists = Object.fromEntries(src.trim().split('\n').map((l) => { const [k, ...w] = l.split(' '); return [k, w]; }));
const want = { adj: 128, noun: 256, verb: 128, prep: 8 };
let bad = false;
for (const [k, n] of Object.entries(want)) {
  const w = lists[k] || [];
  const dup = w.filter((x, i) => w.indexOf(x) !== i);
  if (w.length !== n || dup.length || w.some((x) => !/^[a-z]+$/.test(x))) { bad = true; console.error(`${k}: ${w.length} statt ${n}`, dup); }
}
if (bad) process.exit(1);
const js = `// Erzeugt von tools/words.mjs, nicht von Hand ändern.\nglobalThis.LINKED_WORDS = {${Object.entries(lists).map(([k, w]) => `\n  ${k}: '${w.join(' ')}'.split(' ')`).join(',')}\n};\n`;
const out = { 'web/link/words.js': js, 'desktop/words.js': js, 'android/app/src/main/assets/words.txt': src, 'desktop/core.js': readFileSync(new URL('web/link/core.js', root), 'utf8') };
for (const [f, t] of Object.entries(out)) {
  const u = new URL(f, root);
  if (process.argv.includes('--check')) { if (readFileSync(u, 'utf8') !== t) { console.error('veraltet: ' + f); process.exit(1); } }
  else { mkdirSync(new URL('./', u), { recursive: true }); writeFileSync(u, t); }
}
console.log('Wortlisten ok');
