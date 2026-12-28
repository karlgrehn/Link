(() => {
  'use strict';
  const L = globalThis.Linked;
  const $ = (id) => document.getElementById(id);
  const show = (id, on) => { $(id).hidden = !on; };
  const view = (name) => { for (const v of ['start', 'got']) show(v, v === name); scrollTo(0, 0); };
  const size = (n) => (n < 1000 ? n + ' B' : n < 1e6 ? Math.round(n / 1e3) + ' KB' : (n / 1e6).toFixed(1).replace('.', ',') + ' MB');
  const time = (ms) => new Date(ms).toLocaleTimeString('de-DE', { hour: '2-digit', minute: '2-digit' });
  const svgNs = 'http://www.w3.org/2000/svg';
  function icon(name) {
    const s = document.createElementNS(svgNs, 'svg'), u = document.createElementNS(svgNs, 'use');
    s.setAttribute('class', 'ic'); s.setAttribute('aria-hidden', 'true'); u.setAttribute('href', '#i-' + name); s.append(u);
    return s;
  }
  function row(name, bytes, ...rest) {
    const li = document.createElement('li'), n = document.createElement('span'), s = document.createElement('span');
    n.className = 'n'; n.textContent = name; n.title = name; s.className = 's'; s.textContent = size(bytes);
    if (bytes == null) s.textContent = '';
    li.append(icon('file'), n, s, ...rest);
    return li;
  }
  async function copy(text, btn) {
    const label = btn.querySelector('span'), old = label.dataset.old || (label.dataset.old = label.textContent);
    try { await navigator.clipboard.writeText(text); label.textContent = 'Kopiert'; } catch { label.textContent = 'Bitte von Hand kopieren'; }
    setTimeout(() => { label.textContent = old; }, 1600);
  }

  // ---------- Gemeinsame Sitzung ----------
  const SITE = location.origin;
  const mem = { get: (k) => { try { return JSON.parse(localStorage.getItem(k)); } catch { return null; } }, set: (k, v) => { try { v == null ? localStorage.removeItem(k) : localStorage.setItem(k, JSON.stringify(v)); } catch {} } };
  let room = null, note = '', files = '', people = -1;
  let lang = L.pickLang({ chosen: mem.get('linked-sprache'), account: mem.get('vici-sprache') });

  function enter(ref, text = '') {
    if (room) room.stop();
    note = text; files = ''; people = -1; invite(false);
    $('text').value = '';
    room = new L.Room({ key: ref && L.unkey(ref.k), phrases: ref?.p, lang, onChange: draw, onGone: gone });
    drawQr(room.url(SITE));
    draw(room);
  }
  // Fremde Sitzung öffnen. Die eigene bleibt erreichbar, wenn schon etwas darin steht.
  function join(raw) {
    const k = btoa(String.fromCharCode(...raw)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    if (room && room.key === k) { view('start'); return; }
    leave(); view('start');
    enter({ k }, 'opened');
  }
  const home = () => { view('start'); if (!room) enter(mem.get('linked-raum')); };
  function leave() {
    const now = room ? { k: room.key, p: room.state.p, u: room.used } : mem.get('linked-raum');
    if (now?.u) mem.set('linked-vorher', now);
    room?.flush();
  }
  function gone(r) {
    if (!r.loaded && note === 'opened') return enter(mem.get('linked-raum'), 'Die geöffnete Sitzung gibt es nicht mehr. Das hier ist deine eigene.');
    const text = !r.loaded ? '' : 'Die Sitzung wurde auf einem anderen Gerät gelöscht. Hier ist eine neue.';
    enter(null, text);
  }
  function draw(r) {
    if (r !== room) return;
    if (r.loaded) mem.set('linked-raum', { k: r.key, p: r.state.p, u: r.used });
    const t = $('text');
    t.disabled = !r.loaded;
    if (t.value !== r.state.d) { // Änderung von einem anderen Gerät: Cursor bleibt an seiner Stelle
      const at = [t.selectionStart, t.selectionEnd].map((x) => L.moveCaret(t.value, r.state.d, x)), top = t.scrollTop;
      t.value = r.state.d;
      if (document.activeElement === t) t.setSelectionRange(...at);
      t.scrollTop = top;
    }
    const s = L.showPhrase(r.phrase);
    for (const id of ['sentence', 'short']) { if ($(id).textContent !== s) $(id).textContent = s; $(id).lang = lang; }
    // Am Handy liegt „Verbinden“ über der Startseite. Kommt jemand dazu, geht es dort weiter.
    if (r.online) { if (people > 0 && r.people > people) invite(false); people = r.people; }
    for (const b of document.querySelectorAll('[data-lang]')) b.setAttribute('aria-pressed', b.dataset.lang === lang);
    const link = /https?:\/\/\S+/.exec(r.state.d);
    show('copyText', !!r.state.d); show('openUrl', !!link); if (link) $('openUrl').href = link[0];
    const before = mem.get('linked-vorher');
    show('back', !!before && before.k !== r.key);
    drawFiles(r);
    $('sendInfo').textContent = r.uploads.length ? `Wird hochgeladen, ${Math.floor(r.uploads.reduce((n, u) => n + u.done * u.s, 0) / Math.max(1, r.uploads.reduce((n, u) => n + u.s, 0)) * 100)} %`
      : r.problem === 'net' ? 'Keine Verbindung. Wird nachgereicht.'
      : r.problem ? L.explain(r.problem)
      : !r.online ? 'Wird verbunden'
      : r.people > 1 ? `${r.people} Geräte verbunden`
      : note && note !== 'opened' ? note : 'Nur dieses Gerät';
  }
  function drawFiles(r) {
    const now = JSON.stringify([r.state.f, r.uploads.map((u) => u.i)]);
    if (now === files) return; // sonst würde jeder Tastendruck laufende Downloads neu zeichnen
    files = now;
    const x = (f) => {
      const b = document.createElement('button');
      b.type = 'button'; b.setAttribute('aria-label', f.n + ' entfernen'); b.append(icon('x'));
      b.onclick = () => r.removeFile(f.i);
      return b;
    };
    $('files').replaceChildren(...r.state.f.map((f) => row(f.n, f.s, loadButton(f.n, (p) => r.download(f, p), 'sendInfo').b, x(f))), ...r.uploads.map((u) => row(u.n, u.s, x(u))));
    show('files', r.state.f.length + r.uploads.length > 0);
  }
  function loadButton(name, load, info) {
    const b = document.createElement('button'); b.type = 'button'; b.append(icon('load'), 'Laden');
    const run = async () => {
      if (b.disabled) return;
      b.disabled = true;
      try {
        const blob = await load((p) => { b.textContent = Math.floor(p * 100) + ' %'; });
        const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name; a.click();
        setTimeout(() => URL.revokeObjectURL(a.href), 60_000);
        b.textContent = 'Nochmal laden';
      } catch (e) { b.textContent = 'Nochmal versuchen'; $(info).textContent = e.code === 'gone' ? 'Die Datei ist nicht mehr da. Lade die Seite neu.' : L.explain(e); }
      b.disabled = false;
    };
    b.onclick = run;
    return { b, run };
  }
  function drawQr(url) {
    const q = qrcode(0, 'M'); q.addData(url); q.make();
    const n = q.getModuleCount(); let d = '';
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (q.isDark(y, x)) d += `M${x} ${y}h1v1h-1z`;
    const s = document.createElementNS(svgNs, 'svg'), p = document.createElementNS(svgNs, 'path');
    s.setAttribute('viewBox', `0 0 ${n} ${n}`); s.setAttribute('shape-rendering', 'crispEdges'); p.setAttribute('d', d); s.append(p);
    $('qr').replaceChildren(s);
  }
  const coarse = matchMedia('(pointer: coarse)').matches;
  $('text').oninput = () => room.setText($('text').value);
  $('pick').onclick = () => $('file').click();
  $('file').onchange = () => { room.addFiles($('file').files); $('file').value = ''; };
  $('copyText').onclick = () => copy(room.state.d, $('copyText'));
  $('where').textContent = location.host + '/link';
  $('copyUrl').onclick = () => copy(room.url(SITE), $('copyUrl'));
  // Am Handy das Teilen-Menü, am Computer Kopieren. Nur ein Knopf, damit niemand wählen muss.
  const sheet = !!navigator.share && coarse;
  show('shareUrl', sheet); show('copyUrl', !sheet);
  $('shareUrl').onclick = () => navigator.share({ url: room.url(SITE) }).catch(() => {});
  function setLang(l) { lang = l; room.setLang(l); }
  for (const b of document.querySelectorAll('[data-lang]')) b.onclick = () => { mem.set('linked-sprache', b.dataset.lang); setLang(b.dataset.lang); };
  $('fresh').onclick = async () => {
    $('opts').close();
    // „Vergessen“ heißt vergessen: auch der Weg zurück fällt weg.
    mem.set('linked-vorher', null); mem.set('linked-raum', null);
    await room.flush(); enter(null, 'Neue Sitzung. Die alte läuft auf den anderen Geräten weiter.');
  };
  $('back').onclick = () => { $('opts').close(); const b = mem.get('linked-vorher'); leave(); if (!room.used) mem.set('linked-vorher', null); enter(b); };
  let sure = 0;
  $('wipe').onclick = async () => {
    const b = $('wipe').querySelector('.val'), reset = () => { b.textContent = 'Für alle Geräte'; clearTimeout(sure); sure = 0; };
    if (!sure) { b.textContent = 'Sicher? Nochmal tippen'; sure = setTimeout(reset, 4000); return; }
    reset(); $('opts').close();
    try { await room.wipe(); enter(null, 'Alles gelöscht. Hier ist eine neue Sitzung.'); }
    catch (e) { $('sendInfo').textContent = L.explain(e); }
  };
  // Ziehen und Einfügen gehen auf der ganzen Seite, nicht nur im Feld.
  let depth = 0;
  const canDrop = (e) => !$('start').hidden && [...e.dataTransfer.types].includes('Files');
  addEventListener('dragenter', (e) => { if (canDrop(e)) { depth++; $('drop').classList.add('over'); } });
  addEventListener('dragleave', (e) => { if (canDrop(e) && --depth <= 0) { depth = 0; $('drop').classList.remove('over'); } });
  addEventListener('dragover', (e) => { if (canDrop(e)) e.preventDefault(); });
  addEventListener('drop', (e) => { if (canDrop(e)) { e.preventDefault(); depth = 0; $('drop').classList.remove('over'); room.addFiles(e.dataTransfer.files); } });
  addEventListener('paste', (e) => { if (!$('start').hidden && e.clipboardData.files.length) { e.preventDefault(); room.addFiles(e.clipboardData.files); } });
  addEventListener('beforeunload', (e) => { if (room?.pending && room.used) { room.flush(); e.preventDefault(); } });
  for (const e of ['focus', 'pointerdown']) addEventListener(e, () => room?.poke());
  let nap = 0;
  document.addEventListener('visibilitychange', () => {
    clearTimeout(nap);
    if (document.hidden) { room?.flush(); nap = setTimeout(() => room?.sleep(), 180_000); }
    else room?.wake?.();
  });

  // Im Konto gewählte Sprache. konto.js hinterlegt sie nur, solange man dort angemeldet ist, sonst wird nichts abgefragt.
  if (mem.get('vici-sprache') !== null && !mem.get('linked-sprache')) (async () => {
    const r = await fetch('/auth/get-session', { credentials: 'include' }), jwt = r.headers.get('set-auth-jwt');
    if (!jwt) return;
    const l = await (await fetch('/rest/rpc/sprache', { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + jwt }, body: '{}' })).json();
    if (l !== null && typeof l !== 'string') return;
    mem.set('vici-sprache', l || '');
    const next = L.pickLang({ account: l });
    if (next !== lang) setLang(next);
  })().catch(() => {});

  // ---------- Empfangen ----------
  async function openDrop(find) {
    view('got');
    $('h-got').textContent = 'Einen Moment'; $('gotInfo').textContent = 'Wird geholt und entschlüsselt';
    for (const id of ['gotText', 'gotActs', 'gotFiles', 'gotAll', 'gotOpen']) show(id, false);
    const d = await L.open(await find());
    $('h-got').textContent = d.files.length ? (d.files.length === 1 ? 'Eine Datei für dich' : d.files.length + ' Dateien für dich') : 'Text für dich';
    $('gotInfo').textContent = 'Abrufbar bis ' + time(d.exp) + ' Uhr.';
    if (d.text) {
      $('gotText').textContent = d.text; show('gotText', true); show('gotActs', true);
      $('gotCopy').onclick = () => copy(d.text, $('gotCopy'));
      const u = /https?:\/\/\S+/.exec(d.text);
      if (u) { $('gotOpen').href = u[0]; show('gotOpen', true); }
    }
    const loads = d.files.map((f) => { const x = loadButton(f.name, (p) => L.download(f, p), 'gotInfo'); return { li: row(f.name, f.size, x.b), run: x.run }; });
    $('gotFiles').replaceChildren(...loads.map((x) => x.li));
    show('gotFiles', loads.length > 0); show('gotAll', loads.length > 1);
    $('gotAll').onclick = async () => { for (const x of loads) await x.run(); };
    $('h-got').focus();
  }
  const redeem = async () => {
    const say = (t) => { $('recvInfo').textContent = t; };
    try {
      // Wer statt der Wörter den Link einfügt, kommt auch ans Ziel.
      let ref = L.parseUrl($('phrase').value);
      if (!ref) {
        const r = L.readPhrase($('phrase').value);
        if (r.error) return say(r.error);
        $('phrase').value = r.phrase; say('Einen Moment');
        ref = await L.redeem(r.phrase);
      }
      if (ref.id) await openDrop(async () => ref); else join(ref.raw);
      $('phrase').value = ''; say('');
    } catch (e) { home(); say(L.explain(e)); invite(true); $('phrase').focus(); }
  };
  $('redeem').onsubmit = (e) => { e.preventDefault(); redeem(); };
  $('phrase').oninput = () => { $('recvInfo').textContent = L.parseUrl($('phrase').value) ? '' : L.phraseHint($('phrase').value); };
  $('phrase').onkeydown = (e) => { if (e.key === 'Enter') { e.preventDefault(); redeem(); } };

  // ---------- Verbinden (am Handy ein eigener Bildschirm) und Einstellungen ----------
  function invite(on) { document.body.classList.toggle('inviting', on); if (on) scrollTo(0, 0); }
  $('toInvite').onclick = () => { invite(true); $('closeInvite').focus(); };
  $('closeInvite').onclick = () => { invite(false); $('toInvite').focus(); };
  addEventListener('keydown', (e) => { if (e.key === 'Escape') invite(false); });
  $('toOpts').onclick = () => $('opts').showModal();
  $('closeOpts').onclick = () => $('opts').close();
  $('opts').onclick = (e) => { if (e.target === $('opts')) $('opts').close(); };
  function paintShort() {
    const on = mem.get('linked-satz') !== false, b = $('showShort');
    show('short', on); b.setAttribute('aria-pressed', on); b.querySelector('.val').textContent = on ? 'An' : 'Aus';
  }
  $('showShort').onclick = () => { mem.set('linked-satz', mem.get('linked-satz') === false ? null : false); paintShort(); };
  paintShort();

  function fromUrl() {
    const p = L.parseUrl(location.href);
    if (!p && !/\/d\/?$/.test(location.pathname)) return false;
    // Der Schlüssel verschwindet gleich aus der Adresszeile, damit ihn niemand dort abliest.
    if (p && !p.id) { history.replaceState(null, '', '/link'); join(p.raw); return true; }
    openDrop(async () => { if (!p) throw Object.assign(new Error('key'), { code: 'key' }); return p; })
      .catch((e) => { $('h-got').textContent = 'Nicht verfügbar'; $('gotInfo').textContent = e.code === 'gone' ? 'Dieser Link ist abgelaufen oder wurde gelöscht.' : L.explain(e); });
    return true;
  }
  addEventListener('hashchange', fromUrl);
  if (!fromUrl()) enter(mem.get('linked-raum'));
})();
