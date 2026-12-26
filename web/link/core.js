// Linked ohne Konto: verschlüsseln, hochladen, Merksatz, abholen. Von Webseite und Desktop-App benutzt.
// Die Android-App macht dasselbe in Drop.kt. Wer hier das Format ändert, muss es dort auch ändern.
(() => {
  'use strict';
  const API = globalThis.LINKED_API || 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech';
  const CHUNK = 1024 * 1024;
  const TAG = 16;
  const MAX_BYTES = 100_000_000;
  const MAX_FILES = 20;
  const ROUNDS = 1_000_000;
  const OLD_ROUNDS = 310_000;
  const SLOTS = ['wer', 'tut', 'was', 'wo'];
  const te = new TextEncoder(), td = new TextDecoder();
  const subtle = crypto.subtle;

  const b64u = {
    enc(bytes) { let s = ''; for (const b of bytes) s += String.fromCharCode(b); return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); },
    dec(str) { return Uint8Array.from(atob(str.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0)); },
  };
  class LinkedError extends Error { constructor(code) { super(code); this.code = code; } }

  // ---------- Merksatz: ein kleines Bild wie „Der Pirat kitzelt Pinguine im Kino“ ----------
  // Vier Wörter zählen: wer, tut, was, wo. 7 + 7 + 8 + 7 = 29 Bit Zufall. Der, die, im, auf und so weiter sind nur zum Lesen da und dürfen fehlen.
  // Verglichen und verschlüsselt wird die Umschrift: klein, ä als ae. So ist egal, wie jemand tippt.
  const fold = (s) => String(s).normalize('NFC').toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss');
  const LANGS = Object.keys(LINKED_WORDS);
  const SMALL = new Set(LANGS.flatMap((l) => LINKED_WORDS[l].klein));
  const folded = Object.fromEntries(LANGS.map((l) => [l, Object.fromEntries(SLOTS.map((k) => [k, LINKED_WORDS[l][k].map((x) => fold(x.split(' ').at(-1)))]))]));
  function makePhrase(lang = 'en') {
    const r = crypto.getRandomValues(new Uint16Array(SLOTS.length)), words = LINKED_WORDS[lang];
    // Alle Listen haben eine Zweierpotenz als Länge, der Rest ist deshalb gleichverteilt.
    return SLOTS.map((k, i) => words[k][r[i] % words[k].length]).join(' ');
  }
  /** Sprache des Satzes: eigene Wahl, sonst Konto, sonst Standort (Zeitzone des Geräts), sonst Browsersprache. */
  function pickLang({ chosen, account, zone, browser } = {}) {
    if (LANGS.includes(chosen)) return chosen;
    if (LANGS.includes(account)) return account;
    try { zone ??= Intl.DateTimeFormat().resolvedOptions().timeZone; } catch {}
    if (/^Europe\/(Berlin|Busingen|Vienna|Zurich|Vaduz|Luxembourg)$/.test(zone || '')) return 'de';
    return /^de\b/i.test(browser ?? globalThis.navigator?.language ?? '') ? 'de' : 'en';
  }
  function near(a, b) { // höchstens ein Buchstabe falsch, zu viel, zu wenig oder zwei vertauscht
    if (Math.abs(a.length - b.length) > 1) return false;
    let i = 0; while (i < a.length && a[i] === b[i]) i++;
    let x = a.length, y = b.length; while (x > i && y > i && a[x - 1] === b[y - 1]) { x--; y--; }
    const m = a.slice(i, x), n = b.slice(i, y);
    return (m.length <= 1 && n.length <= 1) || (m.length === 2 && n.length === 2 && m[0] === n[1] && m[1] === n[0]);
  }
  function findWord(lang, slot, w) {
    const list = folded[lang][slot], at = list.indexOf(w);
    if (at >= 0) return LINKED_WORDS[lang][slot][at];
    const hits = list.flatMap((x, i) => (near(x, w) ? [i] : []));
    return hits.length === 1 ? LINKED_WORDS[lang][slot][hits[0]] : null;
  }
  // Ordnet eine Eingabe der Sprache zu, in der mehr Wörter passen.
  function match(words) {
    const all = LANGS.map((lang) => ({ lang, found: words.slice(0, SLOTS.length).map((x, i) => findWord(lang, SLOTS[i], fold(x))) }));
    // Genau getroffen zählt mehr als fast getroffen: „interviewt“ und „interviews“ liegen nah beieinander.
    const score = (x) => x.found.reduce((n, f, i) => n + (!f ? 0 : fold(f.split(' ').at(-1)) === fold(words[i]) ? 2 : 1), 0);
    return all.reduce((best, x) => (score(x) > score(best) ? x : best));
  }
  const split = (input) => String(input).normalize('NFC').split(/[^\p{L}]+/u).filter(Boolean);
  const big = (input) => split(input).filter((w) => !SMALL.has(fold(w)));
  const wrong = (w) => `„${w}“ passt nicht. Schau noch einmal auf das andere Gerät.`;
  const TOO_MANY = 'Das ist zu viel. Ein Satz sieht so aus: Der Pirat kitzelt Pinguine im Kino.';
  /** Bis Dezember 2026 hatten Sätze sieben freie Wörter. Zum Verbinden gelten sie weiter, bis ihre Sitzung endet. */
  const oldPhrase = (input) => { const w = split(input); return w.length === 7 && w.every((x) => /^(?!(der|die|das|the)$)[a-z]+$/.test(fold(x))) ? w.map(fold).join(' ') : null; };
  // Prüft eine Eingabe. { phrase, lang } wenn gültig, sonst { error }.
  function readPhrase(input) {
    const words = big(input), { lang, found } = match(words);
    if (words.length === SLOTS.length && found.every(Boolean)) return { phrase: found.join(' '), lang };
    const old = oldPhrase(input);
    if (old) return { phrase: old, lang: null };
    const bad = found.indexOf(null);
    if (bad >= 0) return { error: wrong(words[bad]) };
    return { error: words.length > SLOTS.length ? TOO_MANY : 'Der Satz ist noch nicht fertig. Er sagt: wer, tut, was, wo.' };
  }
  /** Zum Anzeigen: der Ort am Ende („in der Küche“) wird nie umgebrochen. */
  const showPhrase = (p) => { const w = p.split(' '); return [...w.slice(0, 4), w.slice(4).join('\u00a0')].join(' ').trim(); };
  const isPhrase = (p) => typeof p === 'string' && !!readPhrase(p).lang;

  /** Hilfe schon beim Tippen: das erste falsche Wort oder was noch fehlt. */
  function phraseHint(input) {
    const words = big(input);
    if (!words.length) return '';
    if (oldPhrase(input) && !readPhrase(input).lang) return '';
    const { found } = match(words), ended = /[^\p{L}]$/u.test(String(input));
    const bad = found.findIndex((w, i) => !w && (i < words.length - 1 || ended));
    if (bad >= 0) return wrong(words[bad]);
    if (words.length > SLOTS.length) return TOO_MANY;
    return ['Wer macht etwas?', 'Und was passiert?', 'Womit oder mit wem?', 'Und wo?', 'Der Satz passt.'][found.filter(Boolean).length];
  }

  async function hmac(key, text) {
    const k = await subtle.importKey('raw', key, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
    return new Uint8Array(await subtle.sign('HMAC', k, te.encode(text)));
  }
  const aesKey = (raw) => subtle.importKey('raw', raw, 'AES-GCM', false, ['encrypt', 'decrypt']);

  async function phraseKeys(phrase) {
    const neu = isPhrase(phrase);
    const k = await subtle.importKey('raw', te.encode(neu ? big(phrase).map(fold).join(' ') : fold(phrase)), 'PBKDF2', false, ['deriveBits']);
    const base = new Uint8Array(await subtle.deriveBits({ name: 'PBKDF2', hash: 'SHA-256', salt: te.encode(neu ? 'linked-satz-v2' : 'linked-satz-v1'), iterations: neu ? ROUNDS : OLD_ROUNDS }, k, 256));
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
    if (!r.ok) throw Object.assign(new LinkedError(j.error || 'server'), { body: j });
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

  async function send({ text = '', files = [], origin, lang = 'en', onProgress = () => {}, signal }) {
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
      phrase = makePhrase(lang);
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
  // id ist null, wenn der Schlüssel zu einer gemeinsamen Sitzung gehört (Room), sonst ist es eine einzelne Sendung (open).
  function parseUrl(s) {
    const m = /#(?:([A-Za-z0-9_-]{16})\.)?([A-Za-z0-9_-]{43})$/.exec(String(s).trim());
    return m && { id: m[1] || null, raw: b64u.dec(m[2]) };
  }
  async function redeem(phrase) {
    const k = await phraseKeys(phrase);
    const r = await call('POST', '/v1/phrase', { l: k.lookup });
    return { id: r.room ? null : r.id, raw: await unseal(k.wrap, r.w) };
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
    const fk = await aesKey(await hmac(file.raw, file.label || 'files'));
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

  // ---------- Gemeinsame Sitzung ----------
  // Alles leitet sich aus einem zufälligen Schlüssel ab. Satz, Code und Link stehen deshalb fest, bevor etwas eingegeben ist.
  // Stand: { d: Text, f: [{ i, n, s, m }], p: { de: Satz, en: Satz } }. Jede Änderung ersetzt ihn auf dem Server (rev + 1).
  // War jemand schneller, wird der fremde Stand mit dem eigenen zusammengeführt und noch einmal gespeichert.
  function edit(from, to) { // die eine Stelle, an der sich zwei Texte unterscheiden
    let s = 0; while (s < from.length && s < to.length && from[s] === to[s]) s++;
    let e = from.length, t = to.length; while (e > s && t > s && from[e - 1] === to[t - 1]) { e--; t--; }
    return { s, e, text: to.slice(s, t) };
  }
  function mergeText(base, mine, theirs) {
    if (mine === base || mine === theirs) return theirs;
    if (theirs === base) return mine;
    const m = edit(base, mine), t = edit(base, theirs);
    const [a, b] = m.s < t.s || (m.s === t.s && m.e < t.e) ? [m, t] : [t, m];
    if (a.e <= b.s) return base.slice(0, a.s) + a.text + base.slice(a.e, b.s) + b.text + base.slice(b.e);
    // Beide an derselben Stelle: nichts verlieren, beide Fassungen behalten.
    const s = a.s, e = Math.max(a.e, b.e), part = (x) => base.slice(s, x.s) + x.text + base.slice(x.e, e);
    const [x, y] = [part(t), part(m)];
    return base.slice(0, s) + (x.includes(y) ? x : y.includes(x) ? y : x + y) + base.slice(e);
  }
  /** Wo der Cursor steht, wenn sich der Text darunter ändert. */
  function moveCaret(from, to, pos) {
    const x = edit(from, to);
    return pos <= x.s ? pos : pos >= x.e ? pos + to.length - from.length : x.s + Math.min(pos - x.s, x.text.length);
  }
  function mergeState(base, mine, theirs) {
    const had = new Set(base.f.map((f) => f.i)), have = new Set(mine.f.map((f) => f.i)), there = new Set(theirs.f.map((f) => f.i));
    return {
      d: mergeText(base.d, mine.d, theirs.d),
      f: [...theirs.f.filter((f) => have.has(f.i) || !had.has(f.i)), ...mine.f.filter((f) => !had.has(f.i) && !there.has(f.i))],
      p: { ...mine.p, ...theirs.p },
    };
  }
  const readState = (o) => ({
    d: String(o.d || ''),
    f: (Array.isArray(o.f) ? o.f : []).map((f) => ({ i: String(f.i), n: String(f.n).replace(/[\\/\u0000-\u001f]/g, '_') || 'Datei', s: Number(f.s), m: String(f.m) })),
    p: Object.fromEntries(Object.entries(o.p || {}).filter(([l, p]) => LANGS.includes(l) && isPhrase(p))),
  });
  const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));

  class Room {
    /** key: vorhandener Schlüssel (Bytes) oder leer für eine neue Sitzung. phrases: zuletzt gesehene Sätze, damit sie sofort dastehen. onChange bei jeder Änderung, onGone wenn gelöscht oder abgelaufen. */
    constructor({ key = null, phrases = {}, lang = 'en', onChange = () => {}, onGone = () => {} } = {}) {
      this.fresh = !key;
      this.raw = key || crypto.getRandomValues(new Uint8Array(32));
      this.key = b64u.enc(this.raw);
      this.lang = lang; this.onChange = onChange; this.onGone = onGone;
      this.state = { d: '', f: [], p: this.fresh ? { [lang]: makePhrase(lang) } : Object.fromEntries(Object.entries(phrases).filter(([, p]) => isPhrase(p))) };
      this.base = { d: '', f: [], p: {} };
      this.rev = 0; this.heard = Date.now(); this.people = 1; this.online = false; this.loaded = this.fresh; this.problem = null;
      this.uploads = []; this.dirty = false; this.stopped = false;
      this.ready = this.#start();
    }
    get phrase() { return this.state.p[this.lang] || ''; }
    get used() { return !!(this.state.d || this.state.f.length || this.uploads.length); }
    get pending() { return this.dirty || !!this.saving || this.uploads.length > 0; }
    url(origin) { return `${origin}/link/d#${this.key}`; }

    #call(method, what = '', body) { return call(method, '/v1/room/' + this.id + what, body, this.tok); }
    #seal(state) { return seal(this.raw, te.encode(JSON.stringify({ v: 3, ...state }))); }
    #changed(problem = this.problem) { this.problem = problem; if (!this.stopped) this.onChange(this); }

    async #start() {
      this.id = b64u.enc(await hmac(this.raw, 'id')).slice(0, 16);
      this.tok = b64u.enc(await hmac(this.raw, 'write'));
      const lang = Object.keys(this.state.p)[0];
      for (let tries = 0; this.fresh && !this.stopped; tries++) {
        try {
          const p = { [lang]: this.state.p[lang] }, k = await phraseKeys(p[lang]);
          await call('POST', '/v1/room', { id: this.id, t: this.tok, b: await this.#seal({ d: '', f: [], p }), l: k.lookup, w: await seal(k.wrap, this.raw) });
          this.base = { d: '', f: [], p }; this.rev = 1; this.fresh = false;
        } catch (e) {
          if (e.code === 'exists') { this.fresh = false; break; } // die Antwort ging verloren, angelegt ist sie
          if (e.code === 'taken') { this.state.p[lang] = makePhrase(lang); this.#changed(); continue; }
          this.#changed(e.code);
          await wait(Math.min(8_000, 1000 * 2 ** tries));
        }
      }
      if (this.stopped) return;
      this.#changed(null);
      if (this.dirty) this.#soon(0);
      this.#listen();
    }

    async #listen() {
      let fails = 0;
      while (!this.stopped) {
        this.link = new AbortController();
        let dog;
        const alive = () => { clearTimeout(dog); dog = setTimeout(() => this.link.abort(), 50_000); };
        try {
          alive();
          const r = await fetch(`${API}/v1/room/${this.id}/stream`, { headers: { Authorization: 'Bearer ' + this.tok }, signal: this.link.signal });
          if (r.status === 404) { clearTimeout(dog); return this.#gone(); }
          if (!r.ok) throw new LinkedError('net');
          const reader = r.body.getReader(), dec = new TextDecoder();
          let buf = '';
          for (;;) {
            const { value, done } = await reader.read();
            if (done) break;
            alive(); fails = 0;
            buf += dec.decode(value, { stream: true });
            for (let i; (i = buf.indexOf('\n\n')) >= 0;) {
              const m = /^event: (\w+)\ndata: (.*)$/s.exec(buf.slice(0, i)); buf = buf.slice(i + 2);
              if (m) await this.#event(m[1], JSON.parse(m[2]));
            }
          }
        } catch {}
        clearTimeout(dog);
        if (this.stopped) return;
        this.online = false; this.#changed();
        if (this.asleep) await this.asleep;
        else await wait(Math.min(8_000, 500 * 2 ** fails++));
      }
    }
    /** Verbindung schließen, solange niemand hinsieht, und danach sofort den neuen Stand holen. */
    sleep() { if (!this.asleep) { this.asleep = new Promise((ok) => { this.wake = () => { this.asleep = null; ok(); }; }); this.link?.abort(); } }

    /** Nach Stunden ohne Änderung fragt der Server nur noch selten nach. Greift hier jemand zu, neu verbinden. */
    poke() { if (Date.now() - this.heard > 6_000_000) { this.heard = Date.now(); this.link?.abort(); } }

    async #event(name, x) {
      this.heard = Date.now();
      if (name === 'here') { this.people = x.n; this.online = true; this.#changed(); }
      else if (name === 'gone') this.#gone();
      else if (name === 'state') { if (this.saving) await this.saving; await this.#take(x.rev, x.b); }
    }
    #gone() { if (!this.stopped) { this.stop(); this.onGone(this); } }

    async #take(rev, b) {
      if (rev <= this.rev) return;
      let theirs;
      try { theirs = readState(JSON.parse(td.decode(await unseal(this.raw, b)))); } catch { return this.#changed('key'); }
      if (rev <= this.rev) return;
      if (!this.loaded) this.state.p = {};
      // Kam die Antwort auf das eigene Speichern nie an, ist der „fremde“ Stand der eigene.
      const same = (a, c) => a && a.d === c.d && JSON.stringify(a.f) === JSON.stringify(c.f);
      this.state = mergeState(same(this.sent, theirs) ? this.sent : this.base, this.state, theirs);
      this.sent = null; this.base = theirs; this.rev = rev; this.loaded = true;
      if (!this.phrase) this.#addPhrase();
      if (this.dirty) this.#soon();
      this.#changed();
    }

    #soon(ms = 350) {
      this.dirty = true;
      clearTimeout(this.timer);
      this.timer = setTimeout(() => this.flush(), ms);
    }
    /** Speichert sofort. Nie zwei Speichervorgänge gleichzeitig. */
    async flush() {
      clearTimeout(this.timer);
      while (this.saving) await this.saving;
      if (!this.dirty || !this.rev || this.stopped) return;
      let retry = 0;
      this.saving = (async () => {
        this.dirty = false;
        const now = structuredClone(this.state), b = await this.#seal(now);
        if (b.length > 200_000) { this.dirty = true; return this.#changed('text_big'); }
        try {
          this.sent = now;
          const r = await this.#call('PUT', '', { rev: this.rev, b });
          this.rev = r.rev; this.base = now; this.sent = null;
          this.#changed(null);
        } catch (e) {
          this.dirty = true;
          if (e.code === 'conflict') { await this.#take(e.body.rev, e.body.b); retry = 1; }
          else if (e.code === 'gone') this.#gone();
          else { this.#changed(e.code); retry = 3000; }
        }
      })();
      await this.saving;
      this.saving = null;
      if (retry) this.#soon(retry);
    }

    setText(d) { if (d !== this.state.d) { this.state.d = d; this.#soon(d.length > 20_000 ? 1200 : 350); } }

    setLang(lang) { this.lang = lang; if (!this.phrase && this.loaded) this.#addPhrase(); this.#changed(); }
    async #addPhrase() {
      const lang = this.lang, phrase = makePhrase(lang);
      this.state.p[lang] = phrase;
      await Promise.resolve(); await this.ready;
      try {
        const k = await phraseKeys(phrase);
        await this.#call('POST', '/phrase', { l: k.lookup, w: await seal(k.wrap, this.raw) });
        this.#soon(0);
      } catch (e) { if (this.state.p[lang] === phrase && !this.base.p[lang]) delete this.state.p[lang]; this.#changed(e.code); }
    }

    async addFiles(list) {
      const all = [...this.state.f.map((f) => f.s), ...this.uploads.map((u) => u.s)], files = [...list];
      const bytes = [...all, ...files.map((f) => f.size)].reduce((x, n) => x + n, 0);
      if (all.length + files.length > MAX_FILES) return this.#changed('too_many');
      if (bytes > MAX_BYTES) return this.#changed('too_big');
      const mine = files.map((file) => ({ i: b64u.enc(crypto.getRandomValues(new Uint8Array(9))), n: file.name, s: file.size, m: file.type || 'application/octet-stream', file, done: 0, abort: new AbortController() }));
      this.uploads.push(...mine); this.#changed(null);
      await this.ready;
      for (const u of mine) {
        if (!u.abort.signal.aborted) try {
          const n = sealedSize(u.s), { put: to } = await this.#call('POST', '/file', { f: u.i, n });
          try {
            const sealed = await sealFile(await aesKey(await hmac(this.raw, 'file:' + u.i)), u.file, 0);
            await put(to, sealed, (x) => { u.done = x / n; this.#changed(); }, u.abort.signal);
            this.state.f.push({ i: u.i, n: u.n, s: u.s, m: u.m }); this.#soon(0);
          } catch (e) { this.#call('DELETE', '/file/' + u.i).catch(() => {}); throw e; }
        } catch (e) { if (e.code !== 'abort') this.problem = e.code || 'server'; }
        this.uploads = this.uploads.filter((x) => x !== u); this.#changed();
      }
    }
    async removeFile(i) {
      const u = this.uploads.find((x) => x.i === i);
      if (u) return u.abort.abort();
      this.state.f = this.state.f.filter((f) => f.i !== i);
      this.#changed(null); this.#soon(0);
      await this.flush();
      await this.#call('DELETE', '/file/' + i).catch(() => {});
    }
    async download(f, onProgress) {
      const { get } = await this.#call('GET', '/file/' + f.i);
      return download({ size: f.s, type: f.m, url: get, index: 0, raw: this.raw, label: 'file:' + f.i }, onProgress);
    }
    /** Löscht Text, Dateien, Satz und Link für alle. */
    async wipe() { await this.ready; this.stopped = true; try { await this.#call('DELETE'); } catch (e) { if (e.code !== 'gone') { this.stopped = false; throw e; } } this.stop(); }
    stop() { this.stopped = true; clearTimeout(this.timer); for (const u of this.uploads) u.abort.abort(); this.wake?.(); this.link?.abort(); }
  }

  const messages = {
    net: 'Keine Verbindung. Prüfe dein Internet und versuch es noch einmal.',
    rate: 'Zu viele Versuche. Warte eine Minute.',
    gone: 'Nicht gefunden. Der Satz stimmt nicht oder die Zeit ist abgelaufen.',
    key: 'Die Daten sind beschädigt oder der Link ist unvollständig.',
    too_big: 'Zusammen höchstens 100 MB.',
    too_many: 'Höchstens 20 Dateien auf einmal.',
    text_big: 'Der Text ist zu lang. Schick ihn als Datei.',
    full: 'Der Speicher ist gerade voll. Versuch es später noch einmal.',
    too_many_devices: 'Es sind schon 20 Geräte verbunden.',
    no_store: 'Dateien gehen gerade nicht, Text schon.',
    upload: 'Das Hochladen ist abgebrochen. Versuch es noch einmal.',
  };
  const explain = (e) => messages[e && (e.code || e)] || 'Das hat nicht geklappt. Versuch es noch einmal.';

  globalThis.Linked = { Room, showPhrase, pickLang, mergeText, moveCaret, unkey: b64u.dec, makePhrase, readPhrase, phraseHint, phraseKeys, send, remove, parseUrl, redeem, open, download, explain, sealedSize, MAX_BYTES, MAX_FILES };
})();
