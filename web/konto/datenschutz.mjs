// Ergänzt beim Build die Datenschutzseite um die Tageswerte. Aufruf: node datenschutz.mjs <datenschutz.html>
import { readFileSync, writeFileSync } from 'node:fs';
const f = process.argv[2], marke = '<h2>Speicherort</h2>', s = readFileSync(f, 'utf8');
if (!s.includes(marke)) throw new Error('Marke fehlt');
writeFileSync(f, s.replace(marke, '<h2>Tageswerte im Dashboard</h2><p>Nur wenn du es in Silence einschaltest, schickt die App für jeden der letzten 30 Tage deine Bildschirmzeit, deine gesperrte Zeit, die Zahl der abgefangenen Öffnungen und die Zeiten, zu denen eine Sperre lief. App-Namen schickt sie nicht. Die Werte liegen bei Neon in Frankfurt und sind nur nach der Anmeldung in deinem Konto sichtbar. Tage, die älter als 31 Tage sind, löschen wir. Schaltest du es aus oder löschst du dein Konto, sind alle Tage sofort weg (Einwilligung, Art. 6 Abs. 1 a DSGVO).</p>' + marke).replace(/Stand: \d+\. Dezember 2026/, 'Stand: 23. Dezember 2026'));
