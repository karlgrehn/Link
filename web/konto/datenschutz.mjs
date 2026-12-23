// Ergänzt beim Build die Datenschutzseite um die Tageswerte. Aufruf: node datenschutz.mjs <datenschutz.html>
import { readFileSync, writeFileSync } from 'node:fs';
const f = process.argv[2], marke = '<h2>Speicherort</h2>', s = readFileSync(f, 'utf8');
if (!s.includes(marke)) throw new Error('Marke fehlt');
const text = [
  'Nur wenn du es in der jeweiligen App einschaltest, kommen Tageswerte der letzten 30 Tage in dein Konto.',
  '<b>Silence</b> schickt deine Bildschirmzeit, deine gesperrte Zeit, die Zahl der abgefangenen Öffnungen und die Zeiten, zu denen eine Sperre lief. App-Namen schickt es nicht.',
  '<b>Heart Beat</b> schickt deine Schritte, dein Schrittziel, aktive Kalorien und die Zeiten deiner Trainings. Das sind Gesundheitsdaten, deshalb fragt die App vorher ausdrücklich nach deiner Einwilligung (Art. 9 Abs. 2 a DSGVO). Schlaf, Puls, Gewicht und Orte schickt sie nicht.',
  'Aus Bildschirmzeit und Bewegung rechnet das Dashboard zwei grobe Werte für Körper und Psyche aus. Das passiert in deinem Browser, die Werte werden nicht gespeichert und sind keine Diagnose.',
  'Die Tageswerte liegen bei Neon in Frankfurt und sind nur nach der Anmeldung in deinem Konto sichtbar. Tage, die älter als 31 Tage sind, löschen wir. Schaltest du es in einer App aus, sind die Werte dieser App sofort weg. Löschst du dein Konto, sind alle Tage weg (Einwilligung, Art. 6 Abs. 1 a DSGVO).',
].map(p => `<p>${p}</p>`).join('');
writeFileSync(f, s.replace(marke, '<h2>Tageswerte im Dashboard</h2>' + text + marke).replace(/Stand: \d+\. Dezember 2026/, 'Stand: 23. Dezember 2026'));
