// Webseite im echten Browser, mit der echten CSP. API und Speicher laufen lokal und werden unter den echten Adressen eingehängt.
// Aufruf: node test/web.mjs [Ordner für Bilder]
import http from 'node:http';
import { Readable } from 'node:stream';
import { readFileSync, existsSync, mkdirSync } from 'node:fs';
import { createRequire } from 'node:module';
import { PGlite } from '@electric-sql/pglite';
import { createApp } from '../src/handler.mjs';
import { createStore } from '../src/s3.mjs';
import { fakeS3 } from './fake-s3.mjs';
const require = createRequire(import.meta.url);
let pw; try { pw = require('playwright'); } catch { pw = require('/opt/node22/lib/node_modules/playwright'); }
const shots = process.argv[2]; if (shots) mkdirSync(shots, { recursive: true });
const API = 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech';
const S3 = 'https://br-rapid-wildflower-bgysk6mq.storage.c-9.eu-central-1.aws.neon.tech';
const db = new PGlite(); await db.exec(readFileSync(new URL('../schema.sql', import.meta.url), 'utf8'));
const s3 = await fakeS3();
const app = createApp(db, { html: 'x', store: createStore({ endpoint: s3.url, region: 'eu-central-1', accessKeyId: 'k', secretAccessKey: 's', bucket: 'drops' }) });
// Echter Server, weil Playwright laufende Antworten (Live-Verbindung) nicht nachbilden kann.
const api = http.createServer(async (q, r) => {
  const ac = new AbortController(); r.on('close', () => ac.abort());
  const chunks = []; for await (const c of q) chunks.push(c);
  const out = await app.fetch(new Request('http://x' + q.url, { method: q.method, headers: q.headers, body: ['GET', 'HEAD'].includes(q.method) ? undefined : Buffer.concat(chunks), signal: ac.signal }));
  r.writeHead(out.status, Object.fromEntries(out.headers));
  if (out.body) Readable.fromWeb(out.body).on('error', () => {}).pipe(r); else r.end();
});
await new Promise((r) => api.listen(0, r));
const mime = { html: 'text/html; charset=utf-8', js: 'text/javascript', css: 'text/css', svg: 'image/svg+xml', woff2: 'font/woff2' };
let kontoSprache = null;
const srv = http.createServer((q, r) => {
  let p = q.url.split('?')[0]; if (p === '/link' || p === '/link/d') p = '/link.html';
  if (p === '/auth/get-session') { r.writeHead(200, { 'set-auth-jwt': 'x.y.z' }); return r.end('{}'); }
  if (p === '/rest/rpc/sprache') { r.writeHead(200, { 'Content-Type': 'application/json' }); return r.end(JSON.stringify(kontoSprache)); }
  const f = new URL('../../web' + p, import.meta.url);
  if (!existsSync(f)) { r.writeHead(404); return r.end(); }
  let data = readFileSync(f);
  if (/\.(html|js)$/.test(p)) data = data.toString().replaceAll(API, 'http://127.0.0.1:' + api.address().port).replaceAll(S3, s3.url);
  r.writeHead(200, { 'Content-Type': mime[p.split('.').pop()] }); r.end(data);
});
await new Promise((r) => srv.listen(0, r));
const URL0 = 'http://localhost:' + srv.address().port;
const browser = await pw.chromium.launch();
const problems = [];
async function open(opt, path = '/link') {
  const ctx = await browser.newContext({ locale: 'de-DE', timezoneId: 'Europe/Berlin', ...opt });
  const page = await ctx.newPage();
  page.on('console', (m) => { if (m.type() === 'error' && !/404|409|INTERNET_DISCONNECTED/.test(m.text())) problems.push(m.text()); });
  page.on('pageerror', (e) => problems.push(String(e)));
  await page.goto(URL0 + path);
  return page;
}
let fails = 0;
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) fails++; };
const snap = async (p, n, full) => { if (!shots) return; await p.evaluate(() => { const w = document.getElementById('where'); if (w) w.textContent = 'vici-studios.vercel.app/link'; }); await p.screenshot({ path: `${shots}/${n}.png`, fullPage: !!full }); };
const D = { viewport: { width: 1280, height: 800 } }, M = { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, hasTouch: true };

const text = async (p, id) => (await p.textContent('#' + id)).replaceAll('\u00a0', ' ');
const hat = async (p, f, arg, m) => ok(await p.waitForFunction(f, arg, { timeout: 8000 }).then(() => true, () => false), m);
const steht = (p, want, m) => hat(p, (w) => document.getElementById('text').value === w, want, m);
const info = (p, want, m) => hat(p, (w) => document.getElementById('sendInfo').textContent.includes(w), want, m);

const a = await open(D), b = await open(M);
const satz = await text(a, 'sentence');
ok(/^D(er|ie|as) \S+ \S+ \S+ (im|in|am|auf|beim)( de[rm])? \S+$/.test(satz), 'deutscher Satz steht sofort da: ' + satz);
ok(await a.locator('#qr svg').count() === 1, 'Code steht sofort da');
await info(a, 'Nur dieses Gerät', 'eigene Sitzung verbunden');
await snap(a, 'desktop-start'); await snap(a, 'desktop-ganz', true); await snap(b, 'mobil-start');
ok(await a.evaluate(() => document.getElementById('invite').getBoundingClientRect().bottom <= innerHeight + 1), 'am Computer alles auf einem Bildschirm');
ok(await b.evaluate(() => document.querySelector('.strip').getBoundingClientRect().bottom <= innerHeight + 1) && await b.locator('#short').textContent() !== '', 'am Handy Satz und Knopf ohne Scrollen');
await b.click('#toInvite');
const teil = satz.split(' ');
await b.fill('#phrase', teil.slice(0, 3).join(' ') + ' ');
ok(await text(b, 'recvInfo') === 'Womit oder mit wem?', 'hilft beim Tippen');
await b.fill('#phrase', teil.slice(0, 2).join(' ') + ' xqzzy '); ok((await text(b, 'recvInfo')).startsWith('„xqzzy“ passt nicht'), 'nennt das falsche Wort sofort'); await b.fill('#phrase', ''); await snap(b, 'mobil-verbinden');
await b.fill('#phrase', teil.slice(0, 3).join(' ')); await b.click('#redeem .main'); ok((await text(b, 'recvInfo')).includes('noch nicht fertig'), 'zu kurzer Satz wird erklärt');
await b.fill('#phrase', satz.toLowerCase().replace(/ü/g, 'ue').replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ß/g, 'ss')); await b.click('#redeem .main');
await info(b, '2 Geräte verbunden', 'Handy verbindet sich mit dem Satz, bevor etwas eingegeben ist'); await info(a, '2 Geräte verbunden', 'Computer merkt es');
ok(await text(b, 'sentence') === satz, 'beide zeigen denselben Satz');
await a.locator('#text').pressSequentially('Einkauf: Milch'); await steht(b, 'Einkauf: Milch', 'Tippen erscheint live auf dem Handy');
await b.locator('#text').focus(); await b.keyboard.press('Control+End'); await b.keyboard.type(', Brot'); await steht(a, 'Einkauf: Milch, Brot', 'und zurück');
// Beide tippen gleichzeitig: einer vorn, einer hinten. Der Cursor darf nicht springen.
await a.evaluate(() => document.getElementById('text').setSelectionRange(0, 0));
await Promise.all([a.keyboard.type('Heute ', { delay: 90 }), b.keyboard.type(' und Eier', { delay: 70 })]);
await steht(a, 'Heute Einkauf: Milch, Brot und Eier', 'gleichzeitig tippen geht'); await steht(b, 'Heute Einkauf: Milch, Brot und Eier', 'auf beiden gleich');
await a.setInputFiles('#file', [{ name: 'Urlaub.jpg', mimeType: 'image/jpeg', buffer: Buffer.alloc(1_500_000, 7) }, { name: 'Notizen.txt', mimeType: 'text/plain', buffer: Buffer.from('äöü') }]);
await hat(b, () => document.querySelectorAll('#files li').length === 2 && document.querySelectorAll('#files li button').length === 4, null, 'Dateien erscheinen auf dem Handy');
await hat(a, () => document.querySelectorAll('#files li button').length === 4 && !document.getElementById('sendInfo').textContent.includes('hochgeladen'), null, 'Hochladen fertig');
await snap(a, 'desktop-gemeinsam'); await snap(b, 'mobil-gemeinsam');
const [dl] = await Promise.all([b.waitForEvent('download'), b.click('#files li:nth-child(2) button:first-of-type')]);
ok(dl.suggestedFilename() === 'Notizen.txt' && readFileSync(await dl.path(), 'utf8') === 'äöü', 'Datei geladen');
await b.click('#files li:nth-child(1) button:last-of-type'); await hat(a, () => document.querySelectorAll('#files li').length === 1, null, 'Datei entfernen gilt für alle');
ok(!a.url().includes('#') && !teil.some((w) => w.length > 3 && a.url().includes(w)), 'Satz und Schlüssel nicht in der Adresszeile');
await a.reload(); await steht(a, 'Heute Einkauf: Milch, Brot und Eier', 'nach dem Neuladen dieselbe Sitzung'); ok(await text(a, 'sentence') === satz, 'derselbe Satz');
await a.click('#toOpts'); await snap(a, 'desktop-einstellungen'); await a.click('[data-lang=en]'); await a.click('#closeOpts'); await hat(a, () => /^The /.test(document.getElementById('sentence').textContent), null, 'umschalten auf Englisch');
const en = await text(a, 'sentence'); await info(a, '2 Geräte', 'noch verbunden');
const url = await a.evaluate(() => { let u; navigator.clipboard.writeText = async (t) => { u = t; }; document.getElementById('copyUrl').click(); return u; });
ok(!satz.split(' ').concat(en.split(' ')).some((w) => w.length > 3 && url.includes(w)), 'Satz nicht aus dem Link ablesbar');
const c = await open({ ...D, timezoneId: 'America/New_York', locale: 'en-US' });
ok(/^The /.test(await text(c, 'sentence')), 'in New York zuerst Englisch');
await c.fill('#text', 'meins'); await info(c, 'Nur dieses', 'eigene Sitzung'); await c.waitForTimeout(600);
await c.fill('#phrase', en); await c.click('#redeem .main'); await steht(c, 'Heute Einkauf: Milch, Brot und Eier', 'auch der englische Satz führt hin');
await c.click('#toOpts'); await c.click('#back'); await steht(c, 'meins', 'zurück zur eigenen Sitzung');
await c.fill('#phrase', url); await c.click('#redeem .main'); await steht(c, 'Heute Einkauf: Milch, Brot und Eier', 'Link statt Wörter eingefügt geht auch');
const l = await open(M, url.slice(url.indexOf('/link'))); await steht(l, 'Heute Einkauf: Milch, Brot und Eier', 'Link oder Code öffnet die Sitzung'); ok(!l.url().includes('#'), 'Schlüssel verschwindet aus der Adresse');
await info(a, '4 Geräte', 'vier Geräte verbunden');
await b.context().setOffline(true); await b.locator('#text').fill('offline getippt'); await info(b, 'Keine Verbindung', 'ohne Netz wird es erklärt');
await b.context().setOffline(false); await steht(a, 'offline getippt', 'wird nachgereicht');
await l.click('#toOpts'); await snap(l, 'mobil-einstellungen'); await l.click('#showShort'); ok(await l.locator('#short').isHidden(), 'Satz lässt sich ausblenden'); await l.click('#fresh'); await hat(l, (s) => document.getElementById('sentence').textContent.replaceAll('\u00a0', ' ') !== s, satz, 'neue Sitzung'); ok(await l.inputValue('#text') === '' && await l.locator('#back').isHidden(), 'alte Sitzung vergessen');
await b.click('#toOpts'); await b.click('#wipe'); ok(await b.inputValue('#text') !== '', 'Löschen fragt nach'); await b.click('#wipe');
await info(b, 'Alles gelöscht', 'alles löschen'); await info(a, 'auf einem anderen Gerät gelöscht', 'andere erfahren es');
await b.click('#toInvite'); await b.fill('#phrase', satz); await b.click('#redeem .main'); await hat(b, () => document.getElementById('recvInfo').textContent.startsWith('Nicht gefunden'), null, 'alter Satz geht nicht mehr');
// Sprache aus dem Konto
const k = await open(D); kontoSprache = 'en';
await k.evaluate(() => localStorage.setItem('vici-sprache', '""')); await k.reload();
await hat(k, () => /^The /.test(document.getElementById('sentence').textContent), null, 'Sprache aus dem Konto geht vor Standort');
// Alte Links einzelner Sendungen bleiben gültig
await k.addScriptTag({ url: '/link/core.js' }).catch(() => {});
const alt = await k.evaluate(async () => (await Linked.send({ text: 'WLAN: gast-2026', files: [new File(['x'], 'x.txt')], origin: '' })).url);
const g = await open(M, alt); await hat(g, () => document.getElementById('gotText').textContent === 'WLAN: gast-2026' && document.querySelectorAll('#gotFiles li').length === 1, null, 'alter Link öffnet sich noch');
await g.click('#got .low a'); await hat(g, () => document.getElementById('sentence').textContent.startsWith('D'), null, 'von dort zur eigenen Sitzung');
ok(problems.length === 0, 'keine Fehler in der Konsole ' + problems.join(' | '));
const e = await open(D, '/link/d#' + 'A'.repeat(16) + '.' + 'A'.repeat(43)); await hat(e, () => document.getElementById('h-got').textContent === 'Nicht verfügbar', null, 'abgelaufener Link wird erklärt');
const e2 = await open(D, '/link/d#' + 'A'.repeat(43)); await info(e2, 'gibt es nicht mehr', 'abgelaufene Sitzung wird erklärt');
const dark = await open({ ...M, colorScheme: 'dark' }); await dark.waitForTimeout(500); await snap(dark, 'mobil-dunkel');
let breit = true; for (const p of [a, b, k]) breit &&= await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth);
ok(breit, 'nichts läuft seitlich über');
await browser.close(); srv.close(); api.close(); s3.close();
console.log(fails ? fails + ' FEHLER' : 'ALLES OK'); process.exit(fails ? 1 : 0);
