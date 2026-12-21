// Webseite im echten Browser, mit der echten CSP. API und Speicher laufen lokal und werden unter den echten Adressen eingehängt.
// Aufruf: node test/web.mjs [Ordner für Bilder]
import http from 'node:http';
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
const app = createApp(db, { html: 'x', store: createStore({ endpoint: S3, region: 'eu-central-1', accessKeyId: 'k', secretAccessKey: 's', bucket: 'drops' }) });
const mime = { html: 'text/html; charset=utf-8', js: 'text/javascript', css: 'text/css', svg: 'image/svg+xml', woff2: 'font/woff2' };
const srv = http.createServer((q, r) => {
  let p = q.url.split('?')[0]; if (p === '/link' || p === '/link/d') p = '/link.html';
  const f = new URL('../../web' + p, import.meta.url);
  if (!existsSync(f)) { r.writeHead(404); return r.end(); }
  r.writeHead(200, { 'Content-Type': mime[p.split('.').pop()] }); r.end(readFileSync(f));
});
await new Promise((r) => srv.listen(0, r));
const URL0 = 'http://localhost:' + srv.address().port;
const browser = await pw.chromium.launch();
const problems = [];
async function open(opt, path = '/link') {
  const ctx = await browser.newContext({ locale: 'de-DE', ...opt });
  await ctx.route((u) => u.origin === API, async (route) => {
    const q = route.request();
    const r = await app.fetch(new Request(q.url(), { method: q.method(), headers: q.headers(), body: q.postDataBuffer() || undefined }));
    await route.fulfill({ status: r.status, headers: Object.fromEntries(r.headers), body: Buffer.from(await r.arrayBuffer()) });
  });
  await ctx.route((u) => u.origin === S3, async (route) => {
    const q = route.request(), u = new URL(q.url());
    if (q.method() === 'PUT') s3.objects.set(decodeURIComponent(u.pathname), q.postDataBuffer());
    const o = s3.objects.get(decodeURIComponent(u.pathname));
    await route.fulfill({ status: o ? 200 : 404, headers: { 'Access-Control-Allow-Origin': '*', 'Access-Control-Allow-Headers': '*' }, body: q.method() === 'GET' ? o : '' });
  });
  const page = await ctx.newPage();
  page.on('console', (m) => { if (m.type() === 'error') problems.push(m.text()); });
  page.on('pageerror', (e) => problems.push(String(e)));
  await page.goto(URL0 + path);
  return page;
}
let fails = 0;
const ok = (c, m) => { console.log((c ? 'PASS ' : 'FAIL ') + m); if (!c) fails++; };
const snap = async (p, n, full) => { if (shots) await p.screenshot({ path: `${shots}/${n}.png`, fullPage: !!full }); };
const D = { viewport: { width: 1280, height: 800 } }, M = { viewport: { width: 390, height: 844 }, deviceScaleFactor: 2, hasTouch: true };

const a = await open(D), b = await open(M);
await snap(a, 'desktop-start', true); await snap(b, 'mobil-start', true);
await a.fill('#text', 'Hallo, hier sind die Bilder: https://example.com/album');
await a.setInputFiles('#file', [{ name: 'Urlaub.jpg', mimeType: 'image/jpeg', buffer: Buffer.alloc(1_500_000, 7) }, { name: 'Notizen.txt', mimeType: 'text/plain', buffer: Buffer.from('äöü') }]);
await snap(a, 'desktop-dateien');
await a.click('#go'); await a.waitForSelector('#ready:not([hidden])');
const phrase = await a.textContent('#sentence');
ok(phrase.split(' ').length === 7, 'Satz: ' + phrase);
ok(!a.url().includes('#') && !phrase.split(' ').some((w) => w.length > 3 && a.url().includes(w)), 'Satz und Schlüssel nicht in der Adresszeile');
await snap(a, 'desktop-satz');
await b.fill('#phrase', phrase.split(' ').slice(0, 4).join(' ') + ' ');
ok(await b.textContent('#recvInfo') === 'Noch 3 Wörter.', 'zählt beim Tippen mit');
await b.fill('#phrase', phrase.split(' ')[0] + ' xqzzy '); ok((await b.textContent('#recvInfo')).startsWith('Wort 2 stimmt nicht'), 'nennt das falsche Wort sofort');
await b.fill('#phrase', phrase); ok((await b.textContent('#recvInfo')).startsWith('Alle Wörter passen'), 'sagt, wenn alles passt');
await b.click('#redeem .main'); await b.waitForSelector('#gotFiles:not([hidden])');
ok((await b.textContent('#gotText')).startsWith('Hallo') && await b.locator('#gotFiles li').count() === 2, 'Handy öffnet mit dem Satz, ohne Konto');
await snap(b, 'mobil-empfangen');
const [dl] = await Promise.all([b.waitForEvent('download'), b.click('#gotFiles li:nth-child(2) button')]);
ok(dl.suggestedFilename() === 'Notizen.txt' && readFileSync(await dl.path(), 'utf8') === 'äöü', 'Datei geladen');
await b.goto(URL0 + '/link'); await b.fill('#text', 'WLAN: gast-2026'); await b.click('#go'); await b.waitForSelector('#ready:not([hidden])');
await snap(b, 'mobil-satz', true);
const url = await b.evaluate(() => { let u; navigator.clipboard.writeText = async (t) => { u = t; }; document.getElementById('copyUrl').click(); return u; });
await a.goto(URL0 + '/link'); await a.fill('#phrase', url); await a.click('#redeem .main'); await a.waitForSelector('#gotText:not([hidden])');
ok(await a.textContent('#gotText') === 'WLAN: gast-2026', 'Link statt Wörter eingefügt geht auch');
await b.fill('#phrase', '').catch(() => {});
await b.click('#wipe'); await b.waitForSelector('#start:not([hidden])');
ok((await b.textContent('#sendInfo')).startsWith('Gelöscht'), 'sofort löschen');
await b.fill('#phrase', 'quiet foxes paint'); await b.click('#redeem .main');
ok((await b.textContent('#recvInfo')).includes('sieben') || (await b.textContent('#recvInfo')).includes('7'), 'zu kurzer Satz wird erklärt');
const okProblems = problems.length;
ok(okProblems === 0, 'keine Fehler in der Konsole ' + problems.join(' | '));
const c = await open({ ...M, colorScheme: 'dark' }); await snap(c, 'mobil-dunkel');
const e = await open(D, '/link/d#' + 'A'.repeat(16) + '.' + 'A'.repeat(43)); await e.waitForFunction(() => document.getElementById('h-got').textContent === 'Nicht verfügbar');
ok(true, 'abgelaufener Link wird erklärt');
const w = await a.evaluate(() => document.documentElement.scrollWidth <= innerWidth) && await b.evaluate(() => document.documentElement.scrollWidth <= innerWidth);
ok(w, 'nichts läuft seitlich über');
await browser.close(); srv.close(); s3.close();
console.log(fails ? fails + ' FEHLER' : 'ALLES OK'); process.exit(fails ? 1 : 0);
