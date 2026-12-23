import http from 'node:http';
import { readFileSync } from 'node:fs';
import { Readable } from 'node:stream';
import { PGlite } from '@electric-sql/pglite';
import { createApp } from '../src/handler.mjs';
import * as core from '../src/core.mjs';
import { createStore } from '../src/s3.mjs';
import { fakeS3 } from './fake-s3.mjs';

const db = new PGlite();
await db.exec(readFileSync(new URL('../schema.sql', import.meta.url), 'utf8'));
const s3 = await fakeS3();
const store = createStore({ endpoint: s3.url, region: 'eu-central-1', accessKeyId: 'k', secretAccessKey: 's', bucket: 'drops' });
const app = createApp(db, { html: '<html>x</html>', pollMs: 400, store });
const app2 = createApp(db, { html: 'x', pollMs: 400 }); // zweites Isolate, gleiche DB

const server = http.createServer(async (req, res) => {
  const ac = new AbortController();
  res.on('close', () => ac.abort());
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const r = new Request('http://x' + req.url, { method: req.method, headers: req.headers, body: ['GET', 'HEAD'].includes(req.method) ? undefined : Buffer.concat(chunks), signal: ac.signal });
  const out = await (req.headers['x-iso'] === '2' ? app2 : app).fetch(r);
  res.writeHead(out.status, Object.fromEntries(out.headers));
  if (out.body) Readable.fromWeb(out.body).pipe(res); else res.end();
});
await new Promise((r) => server.listen(0, r));
const BASE = 'http://127.0.0.1:' + server.address().port;

let fails = 0;
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) fails++; };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// Schlüssel
const k = await core.generateKey();
ok(/^([A-Z2-9]{4}-){6}[A-Z2-9]{4}$/.test(k.text), 'Schlüsselformat ' + k.text);
const back = await core.parseKey(k.text.toLowerCase().replace(/-/g, ' '));
ok(back && core.b64u.enc(back) === core.b64u.enc(k.bytes), 'Schlüssel parse (Kleinschreibung, Leerzeichen)');
const typo = k.text.slice(0, 5) + (k.text[5] === 'A' ? 'B' : 'A') + k.text.slice(6);
ok((await core.parseKey(typo)) === null, 'Tippfehler wird erkannt');

const A = await core.deriveKeys(k.bytes);
const B = await core.deriveKeys(k.bytes);
const other = await core.deriveKeys((await core.generateKey()).bytes);
ok(A.token === B.token && A.token.length === 43, 'gleiches Token auf beiden Geräten');

// Auth
let r = await fetch(BASE + '/v1/send', { method: 'POST', body: '{}' });
ok(r.status === 401, 'ohne Token 401');
r = await fetch(BASE + '/v1/stream', { headers: { Authorization: 'Bearer abc' } });
ok(r.status === 401, 'falsches Token 401');

// Streams: B (gleiches Konto), C (fremdes Konto)
const gotB = [], gotC = [];
const acB = new AbortController(), acC = new AbortController();
core.readEvents(BASE, B.token, 'latest', (e) => { if (e.event !== 'hello') gotB.push(e); }, acB.signal).catch(() => {});
core.readEvents(BASE, other.token, 'latest', (e) => { if (e.event !== 'hello') gotC.push(e); }, acC.signal).catch(() => {});
await sleep(400);

const blob = await core.encrypt(A.aes, { v: 1, t: 'text', d: 'Hallo https://example.com äöü', n: 'Pixel', ts: 1 });
const t0 = Date.now();
await core.sendBlob(BASE, A.token, 'deviceA0000000001', blob);
for (let i = 0; i < 40 && gotB.length < 1; i++) await sleep(50);
ok(gotB.length === 1, 'B empfängt (' + (Date.now() - t0) + ' ms)');
const msg = await core.decrypt(B.aes, gotB[0].data.b);
ok(msg.d === 'Hallo https://example.com äöü' && gotB[0].data.s === 'deviceA0000000001', 'Entschlüsselung und Sender');
await sleep(500);
ok(gotC.length === 0, 'fremdes Konto empfängt nichts');
let threw = false;
try { await core.decrypt(other.aes, gotB[0].data.b); } catch { threw = true; }
ok(threw, 'fremder Schlüssel kann nicht entschlüsseln');

// Backlog / Reconnect mit since
const gotB2 = [];
const acB2 = new AbortController();
core.readEvents(BASE, B.token, '0', (e) => { if (e.event !== 'hello') gotB2.push(e); }, acB2.signal).catch(() => {});
await sleep(600);
ok(gotB2.length === 1, 'Backlog über since=0');


// Cross-Isolate: Stream auf Isolate 2, Senden über Isolate 1
const gotX = [];
const acX = new AbortController();
(async () => {
  const res = await fetch(BASE + '/v1/stream?since=latest', { headers: { Authorization: 'Bearer ' + B.token, 'x-iso': '2' }, signal: acX.signal });
  const reader = res.body.getReader(); const dec = new TextDecoder(); let buf = '';
  for (;;) { const { value, done } = await reader.read(); if (done) return; buf += dec.decode(value, { stream: true }); if (buf.includes('"s":"crossiso')) { gotX.push(1); } }
})().catch(() => {});
await sleep(400);
await core.sendBlob(BASE, A.token, 'crossiso00000001', blob);
for (let i = 0; i < 40 && gotX.length < 1; i++) await sleep(50);
ok(gotX.length >= 1, 'Cross-Isolate-Zustellung über Sicherheitsnetz');
acX.abort();

// Validierung
r = await fetch(BASE + '/v1/send', { method: 'POST', headers: { Authorization: 'Bearer ' + A.token }, body: JSON.stringify({ s: 'x', b: '<script>' }) });
ok(r.status === 400, 'ungültiger Blob 400');
r = await fetch(BASE + '/v1/send', { method: 'POST', headers: { Authorization: 'Bearer ' + A.token }, body: JSON.stringify({ s: 'x', b: 'A'.repeat(200001) }) });
ok(r.status === 400, 'zu großer Blob 400');

// Alle eigenen Nachrichten löschen (Datenschutz)
r = await fetch(BASE + '/v1/messages', { method: 'DELETE' });
ok(r.status === 401, 'Löschen ohne Token 401');
r = await fetch(BASE + '/v1/messages', { method: 'OPTIONS' });
ok(r.status === 204 && r.headers.get('access-control-allow-origin') === '*', 'Löschen-Preflight ok');
await core.sendBlob(BASE, A.token, 'deviceA0000000001', blob);
let cntBefore = (await db.query('select count(*)::int as n from messages')).rows[0].n;
ok(cntBefore > 0, 'Nachricht vor dem Löschen vorhanden');
r = await fetch(BASE + '/v1/messages', { method: 'DELETE', headers: { Authorization: 'Bearer ' + A.token } });
const delBody = await r.json();
ok(r.status === 200 && delBody.ok === true, 'Löschen bestätigt');
const stillA = (await db.query('select count(*)::int as n from messages')).rows[0].n;
ok(stillA === 0, 'Eigene Nachrichten wirklich gelöscht (' + stillA + ')');

// Aufräumen auf 100
for (let i = 0; i < 105; i++) { if (i % 50 === 0) await sleep(100); await core.sendBlob(BASE, A.token, 'd1', blob).catch(() => {}); }
await sleep(300);
const cnt = (await db.query('select count(*)::int as n from messages')).rows[0].n;
ok(cnt <= 101, 'Aufbewahrung begrenzt (' + cnt + ')');

// Rate-Limit
let limited = false;
for (let i = 0; i < 70; i++) { r = await fetch(BASE + '/v1/send', { method: 'POST', headers: { Authorization: 'Bearer ' + A.token }, body: JSON.stringify({ s: 'd', b: blob }) }); if (r.status === 429) { limited = true; break; } }
ok(limited, 'Rate-Limit greift');

// Drops (Teilen in der Nähe)
const dblob = 'A'.repeat(40);
let rd = await fetch(BASE + '/v1/drop', { method: 'POST', body: JSON.stringify({ b: dblob }) });
const did = (await rd.json()).id;
ok(rd.status === 200 && /^[A-Za-z0-9_-]{16}$/.test(did) && rd.headers.get('access-control-allow-origin') === '*', 'Drop angelegt');
rd = await fetch(BASE + '/v1/drop/' + did);
ok((await rd.json()).b === dblob, 'Drop lesbar');
await db.query("update drops set created_at = now() - interval '13 hours'");
rd = await fetch(BASE + '/v1/drop/' + did);
ok(rd.status === 404, 'Drop nach 12 h weg');
rd = await fetch(BASE + '/v1/key', { method: 'POST' });
ok(rd.status === 401, 'Schlüssel ohne Konto verweigert');

// Teilen ohne Konto: Merksatz und Dateien, mit genau dem Code der Webseite
globalThis.LINKED_API = BASE;
await import('../../web/link/words.js');
await import('./xhr.mjs');
await import('../../web/link/core.js');
const L = globalThis.Linked;
const big = new Uint8Array(2 * 1024 * 1024 + 77).map((_, i) => i * 31);
const files = [new File([big], 'a/b ü.bin'), new File([], 'leer.txt', { type: 'text/plain' }), new File([big.slice(0, 1024 * 1024)], 'genau.html', { type: 'text/html' })];
let last = 0;
const sent = await L.send({ text: 'dazu', files, origin: 'https://x', onProgress: (p) => { last = p; } });
ok(sent.phrase.split(' ').length === 7 && last === 1, 'gesendet: ' + sent.phrase);
ok(!sent.phrase.split(' ').some((w) => w.length > 3 && sent.url.toLowerCase().includes(w)), 'Merksatz steht nicht in der Adresse');
const got = await L.open(await L.redeem(L.readPhrase('  ' + sent.phrase.toUpperCase().replace(/ /g, ', ') + '. ').phrase));
ok(got.text === 'dazu' && got.files.length === 3 && got.files[0].name === 'a_b ü.bin', 'über Merksatz geöffnet');
const viaUrl = await L.open(L.parseUrl(sent.url));
const eq = async (blob, want) => Buffer.compare(Buffer.from(await blob.arrayBuffer()), Buffer.from(want)) === 0;
ok(await eq(await L.download(viaUrl.files[0]), big) && await eq(await L.download(viaUrl.files[1]), []) && await eq(await L.download(viaUrl.files[2]), big.slice(0, 1024 * 1024)), 'Dateien kommen unverändert an');
ok((await L.download(viaUrl.files[2])).type === 'application/octet-stream', 'HTML verliert seinen Typ');
const o0 = s3.objects.get(`/drops/${sent.id}/0`);
ok(!Buffer.from(o0).includes(Buffer.from(big.slice(0, 64))), 'Server sieht nur Verschlüsseltes');
s3.objects.set(`/drops/${sent.id}/0`, o0.subarray(0, 1024 * 1024 + 16));
ok(await L.download(viaUrl.files[0]).then(() => false, (e) => e.code === 'key'), 'gekürzte Datei fällt auf');
const row = JSON.stringify((await db.query('select * from phrases')).rows) + JSON.stringify((await db.query('select * from drops')).rows);
ok(!sent.phrase.split(' ').filter((w) => w.length > 4).some((w) => row.includes(w)), 'Datenbank kennt den Satz nicht');
const w0 = sent.phrase.split(' ');
ok(L.readPhrase(w0.slice(1).join(' ')).error && L.readPhrase(w0.with(1, 'xxxxxx').join(' ')).error, 'falscher Satz wird erklärt');
ok(L.readPhrase('quiet foxs paint golden lapms near rivers').phrase === 'quiet foxes paint golden lamps near rivers', 'Tippfehler werden korrigiert');
ok(await L.redeem(L.makePhrase()).then(() => false, (e) => e.code === 'gone'), 'erfundener Satz findet nichts');
ok(await L.remove({ id: sent.id, del: 'A'.repeat(24) }).then(() => false, (e) => e.code === 'gone'), 'fremdes Löschen verweigert');
await L.remove(sent);
ok(s3.objects.size === 0 && await L.redeem(sent.phrase).then(() => false, (e) => e.code === 'gone'), 'sofort löschen räumt alles weg');
rd = await fetch(BASE + '/v1/drop', { method: 'POST', body: JSON.stringify({ b: dblob, sizes: [106_000_000] }) });
ok(rd.status === 413, 'über 100 MB abgelehnt');
const s2 = await L.send({ files: [new File(['x'], 'x')], origin: 'https://x' });
await db.query("update drops set created_at = now() - interval '13 hours'");
rd = await fetch(BASE + '/v1/sweep', { method: 'POST' });
ok(rd.status === 200 && s3.objects.size === 0 && (await db.query('select count(*)::int as n from phrases')).rows[0].n === 0, 'Aufräumen löscht Dateien und Sätze');
let pl = false;
for (let i = 0; i < 25; i++) { const x = await fetch(BASE + '/v1/phrase', { method: 'POST', body: JSON.stringify({ l: 'A'.repeat(43) }) }); if (x.status === 429) { pl = true; break; } }
ok(pl, 'Raten wird gebremst');
const von = (xff, pfad, body) => fetch(BASE + pfad, { method: 'POST', headers: { 'x-forwarded-for': xff }, body: JSON.stringify(body) }).then((x) => x.status);
ok(await von('9.9.9.1', '/v1/phrase', { l: 'A'.repeat(43) }) === 404, 'andere Absender sind davon nicht betroffen');
let gefaelscht = 0;
for (let i = 0; i < 230; i++) if (await von(`8.8.${i}.1, 7.7.7.7`, '/v1/phrase', { l: 'A'.repeat(43) }) === 429) gefaelscht++;
ok(gefaelscht >= 30, 'wechselnde gefälschte Absender werden trotzdem gebremst');
const reserviert = [];
for (let i = 0; i < 11; i++) reserviert.push(await von('6.6.6.6', '/v1/drop', { b: dblob, sizes: [100_000_000] }));
ok(reserviert.slice(0, 10).every((x) => x === 200) && reserviert[10] === 429, 'ein Absender kann den Speicher nicht allein belegen');
ok(await von('6.6.6.7', '/v1/drop', { b: dblob, sizes: [100] }) === 200, 'andere können weiter senden');
const viele = [], halt = new AbortController();
for (let i = 0; i < 31; i++) viele.push((await fetch(BASE + '/v1/stream', { signal: halt.signal, headers: { 'x-forwarded-for': '5.5.5.5', Authorization: 'Bearer ' + String(i).padStart(43, 'x') } })).status);
halt.abort();
ok(viele.slice(0, 30).every((x) => x === 200) && viele[30] === 503, 'ein Absender kann nicht alle Verbindungen belegen');

acB.abort(); acC.abort(); acB2.abort();
server.close(); s3.close();
console.log(fails ? fails + ' FEHLER' : 'ALLES OK');
process.exit(fails ? 1 : 0);
