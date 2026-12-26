// Erzeugt aus shared/words.txt (Englisch) und shared/words-de.txt (Deutsch) die Wortlisten für Web, Desktop und Android
// und kopiert web/link/core.js in die Desktop-App.
// Aufruf: node tools/words.mjs   (mit --check nur prüfen)
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
const root = new URL('../', import.meta.url);
const want = { wer: 128, tut: 128, was: 256, wo: 128 };
// Dieselbe Umschrift wie fold() in core.js und Phrase.fold in Drop.kt.
const fold = (s) => s.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss');
const read = (f) => readFileSync(new URL(f, root), 'utf8');
const src = { en: read('shared/words.txt'), de: read('shared/words-de.txt') };
// Eine Zeile je Rolle: „wer Der Pirat,Der Bär“. Es zählt das letzte Wort. „klein“ sind Füllwörter, die beim Eintippen egal sind.
const parse = (text) => Object.fromEntries(text.trim().split('\n').map((l) => { const i = l.indexOf(' '), k = l.slice(0, i); return [k, l.slice(i + 1).split(k === 'klein' ? ' ' : ',')]; }));
const small = new Set(Object.values(src).flatMap((t) => parse(t).klein));
const js = ['// Erzeugt von tools/words.mjs, nicht von Hand ändern.\nglobalThis.LINKED_WORDS = {'];
let bad = false;
for (const [lang, text] of Object.entries(src)) {
  const lists = parse(text);
  for (const [k, n] of Object.entries(want)) {
    const w = (lists[k] || []).map((x) => fold(x.split(' ').at(-1)));
    const dup = w.filter((x, i) => w.indexOf(x) !== i);
    if (w.length !== n || dup.length || w.some((x) => !/^[a-z]+$/.test(x) || small.has(x)) || (lists[k] || []).some((x) => x.split(' ').slice(0, -1).some((y) => !small.has(fold(y))))) { bad = true; console.error(`${lang} ${k}: ${w.length} statt ${n}`, dup, w.filter((x) => small.has(x))); }
  }
  js.push(`  ${lang}: {${Object.entries(lists).map(([k, w]) => `\n    ${k}: '${w.join(',')}'.split(',')`).join(',')}\n  },`);
}
if (bad) process.exit(1);
js.push('};\n');
const out = {
  'web/link/words.js': js.join('\n'), 'desktop/words.js': js.join('\n'), 'desktop/core.js': read('web/link/core.js'),
  'android/app/src/main/assets/words.txt': src.en, 'android/app/src/main/assets/words-de.txt': src.de,
};
for (const [f, t] of Object.entries(out)) {
  const u = new URL(f, root);
  if (process.argv.includes('--check')) { if (readFileSync(u, 'utf8') !== t) { console.error('veraltet: ' + f); process.exit(1); } }
  else { mkdirSync(new URL('./', u), { recursive: true }); writeFileSync(u, t); }
}
console.log('Wortlisten ok');
