// Ergänzt beim Build die Datenschutzseite um die Tageswerte und den Stand von Linked. Aufruf: node datenschutz.mjs <datenschutz.html>
import { readFileSync, writeFileSync } from 'node:fs';
const f = process.argv[2], marke = '<h2>Speicherort</h2>', s = readFileSync(f, 'utf8');
if (!s.includes(marke)) throw new Error('Marke fehlt');
const text = [
  'Nur wenn du es in der jeweiligen App einschaltest, kommen Tageswerte der letzten 30 Tage in dein Konto.',
  '<b>Silence</b> schickt deine Bildschirmzeit, deine gesperrte Zeit, die Zahl der abgefangenen Öffnungen und die Zeiten, zu denen eine Sperre lief. App-Namen schickt es nicht.',
  '<b>Heart Beat</b> schickt deine Schritte, dein Schrittziel, aktive Kalorien und die Zeiten deiner Trainings. Schaltest du die Lebensstil-Übersicht ein, kommen Punkte, Puls-Alter und die Wochenschnitte von Schlaf, Ruhepuls, Bildschirmzeit, Sperrzeit, Kalorienbilanz und Gewohnheiten dazu. Das sind Gesundheitsdaten, deshalb fragt die App vorher ausdrücklich nach deiner Einwilligung (Art. 9 Abs. 2 a DSGVO). Einzelne Tagebuch-Antworten, Gewicht und Orte schickt sie nicht. Umgekehrt holt Heart Beat nach der Anmeldung deine eigenen Tageswerte aus Silence auf dein Handy.',
  'Ohne Lebensstil-Übersicht rechnet das Dashboard aus Bildschirmzeit und Bewegung zwei grobe Werte für Körper und Psyche aus. Hast du die Bewertung in Heart Beat ausgeschaltet, zeigt es keine. Das passiert in deinem Browser, die Werte werden nicht gespeichert und sind keine Diagnose.',
  'Die Tageswerte liegen bei Neon in Frankfurt und sind nur nach der Anmeldung in deinem Konto sichtbar. Tage, die älter als 31 Tage sind, löschen wir. Schaltest du es in einer App aus, sind die Werte dieser App sofort weg. Löschst du dein Konto, sind alle Tage weg (Einwilligung, Art. 6 Abs. 1 a DSGVO).',
].map(p => `<p>${p}</p>`).join('');
const linked = '<h2>Linked ohne Konto</h2><p>Text und Dateien werden auf deinem Gerät verschlüsselt und so bei Neon in Frankfurt gespeichert. Den Schlüssel und den Satz bekommen wir nicht. Eine gemeinsame Sitzung bleibt, solange ihr sie benutzt. Nach 7 Tagen ohne Nutzung wird alles automatisch gelöscht, eine leere Sitzung nach 12 Stunden, mit „Alles löschen“ alles sofort. Ältere Links zu einzelnen Sendungen enden nach 12 Stunden.</p><p>Dein Browser merkt sich die Sitzung und die Sprache des Satzes in seinem lokalen Speicher, damit du beim nächsten Mal weitermachen kannst. Mit „Neue Sitzung“ vergisst er sie. Bist du im Konto angemeldet und hast dort eine Sprache gewählt, fragt Linked diese ab. Gegen Missbrauch zählen wir Anfragen und belegten Speicher pro IP-Adresse, höchstens 12 Stunden lang und nur im Arbeitsspeicher (Art. 6 Abs. 1 b und f DSGVO).</p>';
const alt = /<h2>Linked ohne Konto<\/h2>.*?(?=<h2>)/s;
if (!alt.test(s)) throw new Error('Abschnitt Linked fehlt');
writeFileSync(f, s.replace(alt, linked).replace(marke, '<h2>Tageswerte im Dashboard</h2>' + text + marke).replace(/Stand: \d+\. Dezember 2026/, 'Stand: 30. Dezember 2026'));
