// Linked ohne Konto: verschlüsseln, hochladen, Merksatz, abholen. Von Webseite und Desktop-App benutzt.
// Die Android-App macht dasselbe in Drop.kt. Wer hier das Format ändert, muss es dort auch ändern.
(() => {
  'use strict';
  const API = globalThis.LINKED_API || 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech';
  const CHUNK = 1024 * 1024;
  const TAG = 16;
  const MAX_BYTES = 100_000_000;
  const MAX_FILES = 20;
  const ROUNDS = 310_000;
  const SLOTS = ['adj', 'noun', 'verb', 'adj', 'noun', 'prep', 'noun'];
  const te = new TextEncoder(), td = new TextDecoder();
  const subtle = crypto.subtle;

  const b64u = {
    enc(bytes) { let s = ''; for (const b of bytes) s += String.fromCharCode(b); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); },
    dec(str) { return Uint8Array.from(atob(str.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0)); },
  };
  class LinkedError extends Error { constructor(code) { super(code); this.code = code; } }

  // ---------- Merksatz: 7 + 8 + 7 + 7 + 8 + 3 + 8 = 48 Bit Zufall, gelesen wie ein englischer Satz ----------
  function makePhrase() {
    const r = crypto.getRandomValues(new Uint16Array(SLOTS.length));
    // Alle Listen haben eine Zweierpotenz als Länge, der Rest ist deshalb gleichverteilt.
    return SLOTS.map((k, i) => LINKED_WORDS[k][r[i] % LINKED_WORDS[k].length]).join(' ');
  }
  function near(a, b) { // höchstens ein Buchstabe falsch, zu viel, zu wenig oder zwei vertauscht
    if (Math.abs(a.length - b.length) > 1) return false;
    let i = 0; while (i < a.length && a[i] === b[i]) i++;
    let x = a.length, y = b.length; while (x > i && y > i && a[x - 1] === b[y - 1]) { x--; y--; }
    const m = a.slice(i, x), n = b.slice(i, y);
    return (m.length <= 1 && n.length <= 1) || (m.length === 2 && n.length === 2 && m[0] === n[1] && m[1] === n[0]);
  }
  // Prüft eine Eingabe. { phrase } wenn gültig, sonst { error }.
  function readPhrase(input) {
    const words = String(input).toLowerCase().split(/[^a-z]+/).filter(Boolean);
    if (words.length !== SLOTS.length) return { error: `Es müssen genau ${SLOTS.length} Wörter sein. Bei dir sind es ${words.length}.` };
    const out = [];
    for (let i = 0; i < words.length; i++) {
      const list = LINKED_WORDS[SLOTS[i]];
      if (list.includes(words[i])) { out.push(words[i]); continue; }
      const hits = list.filter((w) => near(w, words[i]));
      if (hits.length !== 1) return { error: `Wort ${i + 1} stimmt nicht: „${words[i]}“. Schau noch einmal auf das andere Gerät.` };
      out.push(hits[0]);
    }
    return { phrase: out.join(' ') };
  }

  /** Hilfe schon beim Tippen: das erste falsche Wort oder wie viele noch fehlen. */
  function phraseHint(input) {
    const text = String(input).toLowerCase(), words = text.split(/[^a-z]+/).filter(Boolean);
    if (!words.length) return '';
    if (words.length > SLOTS.length) return `Das sind zu viele Wörter. Es müssen genau ${SLOTS.length} sein.`;
    const ended = /[^a-z]$/.test(text);
    let done = 0;
    for (let i = 0; i < words.length; i++) {
      const list = LINKED_WORDS[SLOTS[i]];
      if (list.includes(words[i]) || list.filter((w) => near(w, words[i])).length === 1) done++;
      else if (i < words.length - 1 || ended) return `Wort ${i + 1} stimmt nicht: „${words[i]}“. Schau noch einmal auf das andere Gerät.`;
    }
    const left = SLOTS.length - done;
    return left === 0 ? 'Alle Wörter passen. Jetzt auf „Abholen“.' : left === 1 ? 'Noch ein Wort.' : `Noch ${left} Wörter.`;
  }

  async function hmac(key, text) {
    const k = await subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
    return new Uint8Array(await subtle.sign('HMAC', k, te.encode(text)));
  }
  const aesKey = (raw) => subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);

  async function phraseKeys(phrase) {
    const k = await subtle.importKey('raw', te.encode(phrase), 'PBKDF2', false, ['deriveBits']);
    const base = new Uint8Array(await subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: te.encode('linked-satz-v1'), iterations: ROUNDS }, k, 256));
    return { lookup: b64u.enc(await hmac(base, 'lookup')), wrap: await hmac(base, 'wrap') };
  }

  async function seal(raw, bytes) {
    const iv = crypto.getRandomValues(new Uint8Array(12));
    const ct = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv }, await aesKey(raw), bytes));
    const out = new Uint8Array(12 + ct.length); out.set(iv); out.set(ct, 12);
    return b64u.enc(out);
  }
  async function unseal(raw, blob) {
    const b = b64u.dec(blob);
    return new Uint8Array(await subtle.decrypt({ name: 'AES-GCM', iv: b.subarray(0, 12) }, await aesKey(raw), b.subarray(12)));
  }

  // ---------- Dateien: Stücke zu 1 MiB. Die IV nennt Datei, Stück und ob es das letzte ist, so fällt Kürzen oder Vertauschen auf. ----------
  const pieces = (size) => Math.max(1, Math.ceil(size / CHUNK));
  const sealedSize = (size) => size + pieces(size) * TAG;
  function fileIv(file, piece, last) {
    const v = new DataView(new ArrayBuffer(12));
    v.setUint32(0, file); v.setUint32(4, piece); v.setUint32(8, last ? 1 : 0);
    return new Uint8Array(v.buffer);
  }
  async function sealFile(key, file, index) {
    const n = pieces(file.size), parts = [];
    for (let i = 0; i < n; i++) {
      const plain = await file.slice(i * CHUNK, (i + 1) * CHUNK).arrayBuffer();
      parts.push(new Blob([await subtle.encrypt({ name: 'AES-GCM', iv: fileIv(index, i, i === n - 1) }, key, plain)]));
    }
    return new Blob(parts);
  }

  async function call(method, path, body, auth) {
    let r;
    try {
      r = await fetch(API + path, { method, body: body && JSON.stringify(body), headers: auth ? { Authorization: 'Bearer ' + auth } : {} });
    } catch { throw new LinkedError('net'); }
    const j = await r.json().catch(() => ({}));
    if (!r.ok) throw new LinkedError(j.error || 'server');
    return j;
  }

  function put(url, blob, onBytes, signal) {
    return new Promise((ok, no) => {
      const x = new XMLHttpRequest();
      x.open('PUT', url);
      x.upload.onprogress = (e) => onBytes(e.loaded);
      x.onload = () => (x.status >= 200 && x.status < 300 ? ok() : no(new LinkedError('upload')));
      x.onerror = () => no(new LinkedError('net'));
      x.onabort = () => no(new LinkedError('abort'));
      if (signal) { if (signal.aborted) return no(new LinkedError('abort')); signal.addEventListener('abort', () => x.abort(), { once: true }); }
      x.send(blob);
    });
  }

  async function send({ text = '', files = [], origin, onProgress = () => {}, signal }) {
    if (files.length > MAX_FILES) throw new LinkedError('too_many');
    if (files.reduce((n, f) => n + f.size, 0) > MAX_BYTES) throw new LinkedError('too_big');
    const raw = crypto.getRandomValues(new Uint8Array(32));
    const plain = files.length
      ? { v: 2, t: 'files', d: text, f: files.map((f) => ({ n: f.name, s: f.size, m: f.type || 'application/octet-stream' })) }
      : { v: 1, t: 'text', d: text, ts: Date.now() };
    const b = await seal(raw, te.encode(JSON.stringify(plain)));
    if (b.length > 200_000) throw new LinkedError('text_big');
    const sizes = files.map((f) => sealedSize(f.size));
    let phrase, res;
    for (let tries = 0; ; tries++) {
      phrase = makePhrase();
      const k = await phraseKeys(phrase);
      if (signal?.aborted) throw new LinkedError('abort');
      try { res = await call('POST', '/v1/drop', { b, sizes, l: k.lookup, w: await seal(k.wrap, raw) }); break; }
      catch (e) { if (e.code !== 'taken' || tries > 2) throw e; }
    }
    try {
      const total = sizes.reduce((x, n) => x + n, 0);
      const fk = await aesKey(await hmac(raw, 'files'));
      let done = 0;
      for (let i = 0; i < files.length; i++) {
        const sealed = await sealFile(fk, files[i], i);
        await put(res.put[i], sealed, (n) => onProgress((done + n) / total), signal);
        done += sizes[i];
        onProgress(done / total);
      }
    } catch (e) { remove(res).catch(() => {}); throw e; }
    return { id: res.id, del: res.del, phrase, url: `${origin}/link/d#${res.id}.${b64u.enc(raw)}` };
  }

  const remove = ({ id, del }) => call('DELETE', '/v1/drop/' + id, null, del);

  // ---------- Abholen ----------
  function parseUrl(s) {
    const m = /#([A-Za-z0-9_-]{16})\.([A-Za-z0-9_-]{43})$/.exec(String(s).trim());
    return m && { id: m[1], raw: b64u.dec(m[2]) };
  }
  async function redeem(phrase) {
    const k = await phraseKeys(phrase);
    const r = await call('POST', '/v1/phrase', { l: k.lookup });
    return { id: r.id, raw: await unseal(k.wrap, r.w) };
  }
  async function open({ id, raw }) {
    const r = await call('GET', '/v1/drop/' + id);
    let o;
    try { o = JSON.parse(td.decode(await unseal(raw, r.b))); } catch { throw new LinkedError('key'); }
    const files = (o.f || []).map((f, i) => ({
      name: String(f.n).replace(/[\\/\u0000-\u001f]/g, '_') || 'Datei', size: Number(f.s), type: String(f.m), url: (r.get || [])[i], index: i, raw,
    }));
    return { text: o.d || '', files, exp: r.exp * 1000 };
  }
  async function download(file, onProgress = () => {}) {
    let r;
    try { r = await fetch(file.url); } catch { throw new LinkedError('net'); }
    if (!r.ok) throw new LinkedError('gone');
    const fk = await aesKey(await hmac(file.raw, 'files'));
    const n = pieces(file.size), total = sealedSize(file.size), out = [];
    const reader = r.body.getReader();
    let buf = new Uint8Array(CHUNK + TAG), len = 0, i = 0, got = 0;
    const flush = async () => {
      if (i >= n) throw new LinkedError('key');
      try { out.push(new Blob([await subtle.decrypt({ name: 'AES-GCM', iv: fileIv(file.index, i, i === n - 1) }, fk, buf.slice(0, len))])); }
      catch { throw new LinkedError('key'); }
      i++; len = 0;
    };
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      got += value.length; onProgress(Math.min(1, got / total));
      for (let p = 0; p < value.length;) {
        const k = Math.min(buf.length - len, value.length - p);
        buf.set(value.subarray(p, p + k), len); len += k; p += k;
        if (len === buf.length) await flush();
      }
    }
    if (len) await flush();
    if (i !== n) throw new LinkedError('key');
    // HTML und SVG nie mit eigenem Typ ausliefern, sonst liefe fremder Code unter dieser Adresse.
    return new Blob(out, { type: /^(image\/(png|jpe?g|gif|webp|avif)|video\/|audio\/|application\/pdf$)/.test(file.type) ? file.type : 'application/octet-stream' });
  }

  const messages = {
    net: 'Keine Verbindung. Prüfe dein Internet und versuch es noch einmal.',
    rate: 'Zu viele Versuche. Warte eine Minute.',
    gone: 'Nicht gefunden. Der Satz stimmt nicht oder die 12 Stunden sind um.',
    key: 'Die Daten sind beschädigt oder der Link ist unvollständig.',
    too_big: 'Zusammen höchstens 100 MB.',
    too_many: 'Höchstens 20 Dateien auf einmal.',
    text_big: 'Der Text ist zu lang. Schick ihn als Datei.',
    full: 'Der Speicher ist gerade voll. Versuch es später noch einmal.',
    no_store: 'Dateien gehen gerade nicht, Text schon.',
    upload: 'Das Hochladen ist abgebrochen. Versuch es noch einmal.',
  };
  const explain = (e) => messages[e && e.code] || 'Das hat nicht geklappt. Versuch es noch einmal.';

  globalThis.Linked = { makePhrase, readPhrase, phraseHint, phraseKeys, send, remove, parseUrl, redeem, open, download, explain, sealedSize, MAX_BYTES, MAX_FILES };
})();
