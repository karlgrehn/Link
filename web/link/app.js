(() => {
  'use strict';
  const L = globalThis.Linked;
  const $ = (id) => document.getElementById(id);
  const show = (id, on) => { $(id).hidden = !on; };
  const view = (name) => { for (const v of ['start', 'ready', 'got']) show(v, v === name); scrollTo(0, 0); };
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
    li.append(icon('file'), n, s, ...rest);
    return li;
  }
  async function copy(text, btn) {
    const label = btn.querySelector('span'), old = label.dataset.old || (label.dataset.old = label.textContent);
    try { await navigator.clipboard.writeText(text); label.textContent = 'Kopiert'; } catch { label.textContent = 'Bitte von Hand kopieren'; }
    setTimeout(() => { label.textContent = old; }, 1600);
  }

  // ---------- Senden ----------
  let files = [], sent = null, abort = null;
  function drawFiles() {
    $('files').replaceChildren(...files.map((f, i) => {
      const b = document.createElement('button');
      b.type = 'button'; b.setAttribute('aria-label', f.name + ' entfernen'); b.append(icon('x'));
      b.disabled = !!abort;
      b.onclick = () => { files.splice(i, 1); drawFiles(); };
      return row(f.name, f.size, b);
    }));
    show('files', files.length > 0);
  }
  function addFiles(list) {
    if (abort || !list.length) return;
    files = files.concat([...list]);
    const over = files.length > L.MAX_FILES ? 'too_many' : files.reduce((n, f) => n + f.size, 0) > L.MAX_BYTES ? 'too_big' : null;
    $('sendInfo').textContent = over ? L.explain({ code: over }) : '';
    drawFiles();
  }
  function busy(on) {
    for (const id of ['go', 'pick', 'text']) $(id).disabled = on;
    show('cancel', on);
    show('bar', on && files.length > 0);
    drawFiles();
  }
  async function send() {
    if (abort) return;
    const text = $('text').value.trim();
    if (!text && !files.length) { $('sendInfo').textContent = 'Tipp etwas ein oder wähle eine Datei.'; $('text').focus(); return; }
    abort = new AbortController(); busy(true);
    $('sendInfo').textContent = 'Wird verschlüsselt'; $('bar').value = 0;
    try {
      sent = await L.send({ text, files, origin: location.origin, signal: abort.signal, onProgress: (p) => { $('bar').value = p; $('sendInfo').textContent = 'Wird hochgeladen, ' + Math.floor(p * 100) + ' %'; } });
      $('sentence').textContent = sent.phrase;
      $('until').textContent = 'Geht bis ' + time(Date.now() + 12 * 3600e3) + ' Uhr. Danach ist alles gelöscht.';
      drawQr(sent.url);
      $('text').value = ''; files = []; $('sendInfo').textContent = '';
      view('ready');
    } catch (e) { $('sendInfo').textContent = e.code === 'abort' ? '' : L.explain(e); }
    abort = null; busy(false);
  }
  function drawQr(url) {
    const q = qrcode(0, 'M'); q.addData(url); q.make();
    const n = q.getModuleCount(); let d = '';
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (q.isDark(y, x)) d += `M${x} ${y}h1v1h-1z`;
    const s = document.createElementNS(svgNs, 'svg'), p = document.createElementNS(svgNs, 'path');
    s.setAttribute('viewBox', `0 0 ${n} ${n}`); s.setAttribute('shape-rendering', 'crispEdges'); p.setAttribute('d', d); s.append(p);
    $('qr').replaceChildren(s);
  }
  if (matchMedia('(pointer: coarse)').matches) $('text').placeholder = 'Text eintippen oder Dateien wählen';
  $('go').onclick = send;
  $('cancel').onclick = () => abort && abort.abort();
  $('pick').onclick = () => $('file').click();
  $('file').onchange = () => { addFiles($('file').files); $('file').value = ''; };
  $('text').onkeydown = (e) => { if (e.key === 'Enter' && (e.ctrlKey || e.metaKey)) send(); };
  $('where').textContent = location.host + '/link';
    $('copyUrl').onclick = () => copy(sent.url, $('copyUrl'));
  // Am Handy das Teilen-Menü, am Computer Kopieren. Nur ein Knopf, damit niemand wählen muss.
  const sheet = !!navigator.share && matchMedia('(pointer: coarse)').matches;
  show('shareUrl', sheet); show('copyUrl', !sheet);
  $('shareUrl').onclick = () => navigator.share({ url: sent.url }).catch(() => {});
  $('again').onclick = () => { view('start'); $('text').focus(); };
  $('wipe').onclick = async () => {
    try { await L.remove(sent); view('start'); $('sendInfo').textContent = 'Gelöscht. Satz und Link gehen nicht mehr.'; }
    catch (e) { $('until').textContent = L.explain(e); }
  };
  // Ziehen und Einfügen gehen auf der ganzen Seite, nicht nur im Feld.
  let depth = 0;
  const canDrop = (e) => !$('start').hidden && [...e.dataTransfer.types].includes('Files');
  addEventListener('dragenter', (e) => { if (canDrop(e)) { depth++; $('drop').classList.add('over'); } });
  addEventListener('dragleave', (e) => { if (canDrop(e) && --depth <= 0) { depth = 0; $('drop').classList.remove('over'); } });
  addEventListener('dragover', (e) => { if (canDrop(e)) e.preventDefault(); });
  addEventListener('drop', (e) => { if (canDrop(e)) { e.preventDefault(); depth = 0; $('drop').classList.remove('over'); addFiles(e.dataTransfer.files); } });
  addEventListener('paste', (e) => { if (!$('start').hidden && e.clipboardData.files.length) { e.preventDefault(); addFiles(e.clipboardData.files); } });
  addEventListener('beforeunload', (e) => { if (abort) e.preventDefault(); });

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
    const loads = d.files.map((f) => {
      const b = document.createElement('button'); b.type = 'button'; b.append(icon('load'), 'Laden');
      const run = async () => {
        if (b.disabled) return;
        b.disabled = true;
        try {
          const blob = await L.download(f, (p) => { b.textContent = Math.floor(p * 100) + ' %'; });
          const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = f.name; a.click();
          setTimeout(() => URL.revokeObjectURL(a.href), 60_000);
          b.textContent = 'Nochmal laden';
        } catch (e) { b.textContent = 'Nochmal versuchen'; $('gotInfo').textContent = e.code === 'gone' ? 'Der Download-Link ist abgelaufen. Lade die Seite neu.' : L.explain(e); }
        b.disabled = false;
      };
      b.onclick = run;
      return { li: row(f.name, f.size, b), run };
    });
    $('gotFiles').replaceChildren(...loads.map((x) => x.li));
    show('gotFiles', loads.length > 0); show('gotAll', loads.length > 1);
    $('gotAll').onclick = async () => { for (const x of loads) await x.run(); };
    $('h-got').focus();
  }
  const redeem = async () => {
    // Wer statt der Wörter den Link einfügt, kommt auch ans Ziel.
    const ref = L.parseUrl($('phrase').value.trim());
    if (ref) {
      try { await openDrop(async () => ref); $('phrase').value = ''; }
      catch (e) { view('start'); $('recvInfo').textContent = L.explain(e); }
      return;
    }
    const r = L.readPhrase($('phrase').value);
    if (r.error) { $('recvInfo').textContent = r.error; return; }
    $('phrase').value = r.phrase; $('recvInfo').textContent = '';
    try { await openDrop(() => L.redeem(r.phrase)); $('phrase').value = ''; }
    catch (e) { view('start'); $('recvInfo').textContent = L.explain(e); $('phrase').focus(); }
  };
  $('redeem').onsubmit = (e) => { e.preventDefault(); redeem(); };
  $('phrase').oninput = () => { $('recvInfo').textContent = L.parseUrl($('phrase').value.trim()) ? '' : L.phraseHint($('phrase').value); };
  $('phrase').onkeydown = (e) => { if (e.key === 'Enter') { e.preventDefault(); redeem(); } };

  function fromUrl() {
    if (!/\/d\/?$/.test(location.pathname) && !L.parseUrl(location.href)) return;
    const p = L.parseUrl(location.href);
    openDrop(async () => { if (!p) throw Object.assign(new Error('key'), { code: 'key' }); return p; })
      .catch((e) => { $('h-got').textContent = 'Nicht verfügbar'; $('gotInfo').textContent = e.code === 'gone' ? 'Dieser Link ist abgelaufen oder wurde gelöscht.' : L.explain(e); });
  }
  addEventListener('hashchange', fromUrl);
  fromUrl();
})();
