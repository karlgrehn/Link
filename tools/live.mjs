// Kleines Werkzeug gegen den echten Server, mit dem Code der Webseite.
//   node tools/live.mjs send "Text"       -> Link einer einzelnen Sendung (mit einer Testdatei von 1,5 MB)
//   node tools/live.mjs live "satz ..."   -> tritt einer Sitzung bei und nimmt Befehle von der Eingabe an
//   node tools/live.mjs selbsttest        -> zwei Geräte gegen den echten Server
//   node tools/live.mjs neu "Text"        -> neue Sitzung, gibt den Satz aus, dann Befehle wie oben
import { createInterface } from 'node:readline';
import '../server/test/xhr.mjs';
import '../web/link/words.js';
import '../web/link/core.js';
const [, , cmd, arg] = process.argv, L = globalThis.Linked;
let room;
const file = () => new File([new Uint8Array(1500000).map((_, i) => i * 31)], 'Test-Datei.bin');
const until = async (f) => { for (let i = 0; !f(); i++) { if (i > 600) { console.log('zu lange gewartet:', JSON.stringify(room?.state?.d), room?.rev, room?.people, room?.problem); process.exit(1); } await new Promise((r) => setTimeout(r, 50)); } };
if (cmd === 'send') { console.log((await L.send({ text: arg, files: [file()], origin: 'https://vici-studios.vercel.app' })).url); process.exit(); }
if (cmd === 'selbsttest') {
  // Ein Gerät legt an, ein zweites kommt mit dem Satz dazu und ändert, danach ist alles gelöscht.
  const a = new L.Room({ lang: 'de' }), b = await a.ready.then(() => L.redeem(a.phrase)).then((r) => new L.Room({ key: r.raw, lang: 'de' }));
  a.setText('Probe'); await until(() => b.state.d === 'Probe');
  b.setText('Probe zurück'); await until(() => a.state.d === 'Probe zurück');
  await a.addFiles([file()]); await until(() => b.state.f.length === 1);
  if ((await b.download(b.state.f[0])).size !== 1500000) throw new Error('Datei unvollständig');
  await a.wipe(); console.log('echter Server ok:', a.phrase);
  // Kontosprache: ohne Anmeldung abgelehnt, aber erreichbar (404 hieße, die Schnittstelle kennt sie nicht)
  for (const fn of ['me', 'sprache', 'set_sprache']) {
    const r = await fetch('https://vici-studios.vercel.app/rest/rpc/' + fn, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: fn === 'set_sprache' ? '{"p_sprache":null}' : '{}' });
    console.log(fn, r.status, (await r.text()).slice(0, 160));
    if (r.ok || r.status === 404 || r.status >= 500) throw new Error('Konto-Schnittstelle: ' + fn);
  }
  process.exit();
}
room = new L.Room({ key: cmd === 'live' ? (await L.redeem(L.readPhrase(arg).phrase)).raw : null, lang: 'de' });
if (cmd === 'neu') { room.setText(arg); await room.ready; await room.flush(); }
await until(() => room.online && room.loaded);
console.log(cmd === 'live' ? 'da' : room.phrase);
for await (const line of createInterface({ input: process.stdin })) {
  const [, what, rest] = /^(\w+) ?(.*)$/.exec(line);
  if (what === 'warte') { await until(() => room.state.d === rest); console.log('ok'); }
  if (what === 'vorn') room.setText(rest + room.state.d);
  if (what === 'datei') { await room.addFiles([file()]); console.log('ok'); }
  if (what === 'dateien') { await until(() => room.state.f.length === Number(rest)); console.log('ok'); }
  if (what === 'loeschen') { await room.wipe(); console.log('ok'); }
  if (what === 'ende') { await room.flush(); process.exit(); }
}
process.exit(); // sonst hält die offene Verbindung den Prozess am Leben
