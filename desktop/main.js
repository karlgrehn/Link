const { app, BrowserWindow, Tray, Menu, globalShortcut, clipboard, ipcMain, nativeImage, Notification, screen, shell, nativeTheme } = require('electron');
const https = require('https');
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');

if (!app.requestSingleInstanceLock()) { app.quit(); }

// App hieß vorher "Link" (productName). Nutzerdaten (Login, Pairing, Einstellungen)
// bleiben im alten Ordnernamen, damit das Umbenennen auf "Linked" niemanden ausloggt.
app.setPath('userData', path.join(app.getPath('appData'), 'Link'));

let win, tray, quitting = false, hook = null, lastTeamText = '', quickSendActive = false;
const icon = () => nativeImage.createFromPath(path.join(__dirname, 'icon.png'));
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
function notify(title, body) { if (Notification.isSupported()) new Notification({ title, body }).show(); }

// ---------- Einstellungen: welcher Kurzbefehl ----------
// 'caret' = Taste ^, 'combo' = Strg+Umschalt+T, 'off' = keiner, null = noch nicht gefragt
// teamHotkey: 'super' = Windows-/Cmd-Taste + Umschalt + C/V, 'arrows' = Pfeil hoch/runter, 'off' = keiner
const settingsFile = () => path.join(app.getPath('userData'), 'settings.json');
const DEFAULTS = { hotkey: process.platform === 'win32' ? 'caret' : 'combo', teamHotkey: 'super', teamEnabled: true, notifyPopup: true, autostart: true, autopaste: false, autoopen: true };
function loadSettings() { try { return { ...DEFAULTS, ...JSON.parse(fs.readFileSync(settingsFile(), 'utf8')) }; } catch { return { ...DEFAULTS }; } }
function saveSettings(s) { try { fs.writeFileSync(settingsFile(), JSON.stringify(s)); } catch { /* ignorieren */ } }
let settings = { ...DEFAULTS };

// ---------- Fenster ----------
function createWindow() {
  win = new BrowserWindow({
    width: 460, height: 760, minWidth: 360, minHeight: 480, show: false,
    title: 'Linked', icon: icon(), autoHideMenuBar: true, backgroundColor: nativeTheme.shouldUseDarkColors ? '#141412' : '#FFFFFF',
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true,
      backgroundThrottling: false,
    },
  });
  win.setMenuBarVisibility(false);
  win.loadFile(path.join(__dirname, 'app.html'));
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  win.webContents.on('will-navigate', (e) => e.preventDefault());
  win.on('close', (e) => { if (!quitting) { e.preventDefault(); win.hide(); } });
  win.once('ready-to-show', () => { if (!process.argv.includes('--hidden')) win.show(); });
}

function showWin() {
  quickSendActive = false;
  if (!win) return;
  if (win.isMinimized()) win.restore();
  win.show();
  win.setAlwaysOnTop(true);
  win.focus();
  setTimeout(() => win && win.setAlwaysOnTop(false), 400);
}

// Kurzbefehl: Fenster nach vorn, Zwischenablage steht schon im Feld, Strg+Enter sendet.
// Nur in diesem Fall soll sich das Fenster nach dem Senden wieder von selbst verstecken.
function quickSend() {
  showWin();
  quickSendActive = true;
  const t = clipboard.readText().trim();
  if (t && win) win.webContents.executeJavaScript(`window.teilenPrefill && window.teilenPrefill(${JSON.stringify(t)})`).catch(() => {});
}

ipcMain.on('received', (_e, payload) => {
  const text = String((payload && payload.text) ?? payload ?? '');
  const ts = payload && payload.ts;
  lastTeamText = text;
  if (settings.autoopen) showWin();
  else popup(text, { discardId: ts || null });
});
ipcMain.on('live', () => { if (win && !win.isVisible()) win.showInactive(); });
ipcMain.on('open-web', () => { shell.openExternal('https://vici-studios.vercel.app/link'); });
ipcMain.on('open-privacy', () => { shell.openExternal('https://vici-studios.vercel.app/datenschutz.html'); });
ipcMain.on('dictated', (_e, text) => {
  if (typeof text !== 'string' || !text) return;
  clipboard.writeText(text);
  if (settings.autopaste && process.platform === 'win32') {
    try {
      spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-WindowStyle', 'Hidden', '-Command',
        "Add-Type -AssemblyName System.Windows.Forms; Start-Sleep -Milliseconds 150; [System.Windows.Forms.SendKeys]::SendWait('^v')"], { windowsHide: true, stdio: 'ignore' });
    } catch { /* ignorieren */ }
  }
});
ipcMain.handle('settings:get', () => settings);
ipcMain.handle('settings:set', (_e, patch) => {
  const allowed = ['hotkey', 'teamHotkey', 'teamEnabled', 'notifyPopup', 'autostart', 'autopaste', 'autoopen'];
  for (const k of allowed) if (k in patch) settings[k] = patch[k];
  saveSettings(settings);
  app.setLoginItemSettings({ openAtLogin: !!settings.autostart, args: ['--hidden'] });
  applyHotkey();
  return settings;
});

// ---------- Update: Button drücken, Rest läuft von selbst ----------
// CI schreibt bei jedem Build dieselbe Build-Nummer (100 + GitHub-Run-Nummer) als letzten Teil
// der Version ("1.0.<n>") UND als version.txt in den Release "aktuell". Vergleich ist daher ein
// einfacher Integer-Vergleich, kein Semver nötig.
const GH_OWNER = 'karlgrehn';
const GH_REPO = 'Link'; // Repo-Name ist technisch, App heißt für Nutzer "Linked"
const ghAsset = (file) => `https://github.com/${GH_OWNER}/${GH_REPO}/releases/download/aktuell/${file}`;

function httpsFollow(url, redirectsLeft = 5) {
  return new Promise((resolve, reject) => {
    https.get(url, { headers: { 'User-Agent': 'Linked-Updater' } }, (res) => {
      if ([301, 302, 303, 307, 308].includes(res.statusCode) && res.headers.location && redirectsLeft > 0) {
        res.resume();
        httpsFollow(new URL(res.headers.location, url).toString(), redirectsLeft - 1).then(resolve, reject);
      } else resolve(res);
    }).on('error', reject);
  });
}
async function fetchText(url) {
  const res = await httpsFollow(url);
  if (res.statusCode !== 200) { res.resume(); throw new Error('HTTP ' + res.statusCode); }
  return await new Promise((resolve, reject) => {
    let t = ''; res.setEncoding('utf8'); res.on('data', (d) => (t += d)); res.on('end', () => resolve(t)); res.on('error', reject);
  });
}
function localBuildNumber() {
  const parts = app.getVersion().split('.');
  return parseInt(parts[parts.length - 1], 10) || 0;
}
async function checkForUpdate() {
  const remote = parseInt((await fetchText(ghAsset('version.txt'))).trim(), 10);
  const local = localBuildNumber();
  if (isNaN(remote)) throw new Error('Version nicht lesbar');
  return { local, remote, available: remote > local };
}
async function downloadAndInstallUpdate(onProgress) {
  const res = await httpsFollow(ghAsset('Linked-Setup.exe'));
  if (res.statusCode !== 200) { res.resume(); throw new Error('HTTP ' + res.statusCode); }
  const total = parseInt(res.headers['content-length'] || '0', 10);
  const dest = path.join(app.getPath('temp'), 'Linked-Update-' + Date.now() + '.exe');
  const out = fs.createWriteStream(dest);
  let got = 0;
  await new Promise((resolve, reject) => {
    res.on('data', (chunk) => { got += chunk.length; if (onProgress && total) onProgress(got / total); });
    res.on('error', reject);
    out.on('error', reject);
    out.on('finish', resolve);
    res.pipe(out);
  });
  const child = spawn(dest, ['/S'], { detached: true, stdio: 'ignore' });
  child.unref();
  quitting = true;
  setTimeout(() => app.quit(), 400);
}
ipcMain.handle('app:version', () => app.getVersion());
ipcMain.handle('update:check', async () => {
  try { return await checkForUpdate(); } catch (e) { return { error: e.message || 'Fehler' }; }
});
ipcMain.handle('update:install', async (event) => {
  try {
    await downloadAndInstallUpdate((p) => { try { event.sender.send('update:progress', p); } catch {} });
    return { ok: true };
  } catch (e) { return { ok: false, error: e.message || 'Fehler' }; }
});

// ---------- Konto: dasselbe vici-Konto wie in Silence (Neon Auth). Läuft hier, weil nur so der Origin-Header gesetzt werden darf. ----------
const AUTH_HOST = 'ep-summer-rain-bauv2z21.neonauth.c-8.eu-central-1.aws.neon.tech';
const AUTH_PATH = '/neondb/auth';
const AUTH_ORIGIN = 'https://silence-support.vercel.app';
const LINK_BASE = process.env.TEILEN_BASE || 'https://br-rapid-wildflower-bgysk6mq-teilen.compute.c-9.eu-central-1.aws.neon.tech';

function req(host, path, method, body, headers) {
  return new Promise((resolve, reject) => {
    const data = body ? Buffer.from(JSON.stringify(body)) : null;
    const r = https.request({ host, path, method, timeout: 20000, headers: { 'Content-Type': 'application/json', ...(data ? { 'Content-Length': data.length } : {}), ...headers } }, (res) => {
      let t = ''; res.setEncoding('utf8'); res.on('data', (d) => (t += d)); res.on('end', () => resolve({ code: res.statusCode, text: t, headers: res.headers }));
    });
    r.on('timeout', () => r.destroy(new Error('timeout')));
    r.on('error', reject);
    if (data) r.write(data);
    r.end();
  });
}
const aj = (m, p, b, extra) => req(AUTH_HOST, AUTH_PATH + p, m, b, { Origin: AUTH_ORIGIN, ...extra });
const msg = (r) => { try { const j = JSON.parse(r.text); return j.message || j.error || 'Fehler ' + r.code; } catch { return 'Fehler ' + r.code; } };
const ok = (r) => r.code >= 200 && r.code < 300;
function cookieOf(r, old = '') {
  const m = new Map(old.split('; ').filter((x) => x.includes('=')).map((x) => [x.split('=')[0], x.slice(x.indexOf('=') + 1)]));
  for (const h of r.headers['set-cookie'] || []) { const kv = h.split(';')[0]; const k = kv.split('=')[0].trim(); const v = kv.slice(kv.indexOf('=') + 1).trim(); if (v) m.set(k, v); else m.delete(k); }
  return [...m].map(([k, v]) => k + '=' + v).join('; ');
}
async function finish(email, password, cookie) {
  const jwtOf = async (c) => { if (!c) return null; const r = await aj('GET', '/get-session', null, { Cookie: c }); return ok(r) ? (r.headers['set-auth-jwt'] || null) : null; };
  let jwt = await jwtOf(cookie);
  if (!jwt) {
    const r = await aj('POST', '/sign-in/email', { email, password });
    if (!ok(r)) return { ok: false, msg: msg(r) };
    cookie = cookieOf(r, cookie); jwt = await jwtOf(cookie);
  }
  if (!jwt) return { ok: false, msg: 'Die Anmeldung hat geklappt, aber keine Sitzung gestartet.' };
  const k = await req(new URL(LINK_BASE).host, '/v1/key', 'POST', {}, { Authorization: 'Bearer ' + jwt });
  if (!ok(k)) return { ok: false, msg: 'Linked-Server nicht erreichbar. Versuche es gleich noch einmal.' };
  try { aj('POST', '/sign-out', {}, { Cookie: cookie }).catch(() => {}); } catch { /* egal */ }
  return { ok: true, key: JSON.parse(k.text).key, email };
}
async function signInNow(email, password) {
  const r = await aj('POST', '/sign-in/email', { email, password });
  if (ok(r)) return finish(email, password, cookieOf(r));
  if (r.code === 403) { aj('POST', '/email-otp/send-verification-otp', { email, type: 'email-verification' }).catch(() => {}); return { ok: false, msg: 'verify' }; }
  if (r.code === 401) return { ok: false, msg: 'E-Mail oder Passwort stimmt nicht.' };
  return { ok: false, msg: msg(r) };
}
const wrapAuth = (fn) => async (_e, a) => { try { return await fn(a || {}); } catch { return { ok: false, msg: 'Keine Verbindung. Versuche es online erneut.' }; } };
ipcMain.handle('auth:signin', wrapAuth((a) => signInNow(a.email, a.password)));
ipcMain.handle('auth:signup', wrapAuth(async (a) => {
  const r = await aj('POST', '/sign-up/email', { email: a.email, password: a.password, name: String(a.email).split('@')[0].slice(0, 24) || 'Nutzer' });
  return ok(r) ? { ok: true, msg: 'verify' } : { ok: false, msg: msg(r) };
}));
ipcMain.handle('auth:resend', wrapAuth(async (a) => { const r = await aj('POST', '/email-otp/send-verification-otp', { email: a.email, type: a.type }); return ok(r) ? { ok: true } : { ok: false, msg: msg(r) }; }));
ipcMain.handle('auth:verify', wrapAuth(async (a) => {
  const r = await aj('POST', '/email-otp/verify-email', { email: a.email, otp: String(a.otp).trim() });
  return ok(r) ? finish(a.email, a.password, cookieOf(r)) : { ok: false, msg: msg(r) };
}));
ipcMain.handle('auth:reset', wrapAuth(async (a) => {
  const r = await aj('POST', '/email-otp/reset-password', { email: a.email, otp: String(a.otp).trim(), password: a.password });
  return ok(r) ? signInNow(a.email, a.password) : { ok: false, msg: msg(r) };
}));
ipcMain.on('sent', () => {
  if (!quickSendActive) return; // normales Senden im geöffneten Fenster soll es NICHT verstecken
  quickSendActive = false;
  setTimeout(() => win && win.hide(), 700);
});
app.on('second-instance', showWin);

// ---------- Taste ^ (nur Windows, abfangen mit Tastatur-Hook) ----------
// Electron-globalShortcut kann Tasten außerhalb des US-Layouts nicht zuverlässig belegen.
// Darum horcht ein kleines PowerShell-Programm auf die Taste links neben der 1 und schluckt sie,
// wenn sie ohne Strg/Alt/Umschalt gedrückt wird. Beendet sich, sobald Linked endet.
const HOOK_PS = `
Add-Type -ReferencedAssemblies System.Windows.Forms -TypeDefinition @"
using System; using System.Diagnostics; using System.Runtime.InteropServices; using System.Windows.Forms; using System.Threading;
public static class KH {
  delegate IntPtr Proc(int n, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern IntPtr SetWindowsHookEx(int id, Proc p, IntPtr m, uint t);
  [DllImport("user32.dll")] static extern IntPtr CallNextHookEx(IntPtr h, int n, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] static extern short GetAsyncKeyState(int k);
  [DllImport("kernel32.dll")] static extern IntPtr GetModuleHandle(string n);
  static Proc proc = Cb; static IntPtr hook = IntPtr.Zero;
  static IntPtr Cb(int n, IntPtr w, IntPtr l) {
    if (n >= 0) {
      int vk = Marshal.ReadInt32(l);
      int msg = w.ToInt32();
      bool mods = (GetAsyncKeyState(0x10) & 0x8000) != 0 || (GetAsyncKeyState(0x11) & 0x8000) != 0 || (GetAsyncKeyState(0x12) & 0x8000) != 0;
      if (vk == 0xDC && !mods) {
        if (msg == 0x100) { Console.Out.WriteLine("HOTKEY"); Console.Out.Flush(); }
        if (msg == 0x100 || msg == 0x101) return (IntPtr)1;
      }
    }
    return CallNextHookEx(hook, n, w, l);
  }
  public static void Run() {
    using (Process p = Process.GetCurrentProcess()) using (ProcessModule m = p.MainModule) hook = SetWindowsHookEx(13, proc, GetModuleHandle(m.ModuleName), 0);
    new Thread(() => { while (Console.In.ReadLine() != null) { } Environment.Exit(0); }) { IsBackground = true }.Start();
    Application.Run();
  }
}
"@
[KH]::Run()
`;

function stopHook() { if (hook) { try { hook.stdin.end(); hook.kill(); } catch { /* weg */ } hook = null; } }
function startHook() {
  if (process.platform !== 'win32' || hook) return false;
  try {
    const file = path.join(app.getPath('userData'), 'caret-hook.ps1');
    fs.writeFileSync(file, HOOK_PS);
    hook = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-WindowStyle', 'Hidden', '-ExecutionPolicy', 'Bypass', '-File', file], { windowsHide: true, stdio: ['pipe', 'pipe', 'ignore'] });
    let buf = '';
    hook.stdout.on('data', (d) => { buf += d; let i; while ((i = buf.indexOf('\n')) >= 0) { if (buf.slice(0, i).trim() === 'HOTKEY') quickSend(); buf = buf.slice(i + 1); } });
    hook.on('exit', () => { hook = null; });
    return true;
  } catch { hook = null; return false; }
}

// ---------- Eigenes Pop-up: kommt knapp unter dem Bildschirmrand hervor und wieder zurück,
// kein Betriebssystem-Hinweis, kein Ton. Mit eigener Mülltonne zum sofortigen Verwerfen. ----------
let popupWin = null, popupTimer = null;
function clearPopupTimer() { if (popupTimer) { clearInterval(popupTimer); clearTimeout(popupTimer); popupTimer = null; } }
function closePopup() { clearPopupTimer(); if (popupWin) { try { popupWin.close(); } catch { /* schon zu */ } popupWin = null; } }
function animateY(w, from, to, ms, done) {
  const steps = 14, dt = Math.max(1, Math.round(ms / steps));
  const b = w.getBounds();
  let i = 0;
  return setInterval(() => {
    i++;
    const y = Math.round(from + (to - from) * (i / steps));
    try { w.setBounds({ x: b.x, y, width: b.width, height: b.height }); } catch { /* Fenster schon weg */ }
    if (i >= steps) { clearInterval(popupTimer); popupTimer = null; done && done(); }
  }, dt);
}
function popup(text, { discardId = null } = {}) {
  if (settings.notifyPopup === false || !text) return;
  closePopup();
  const area = screen.getPrimaryDisplay().workArea;
  const width = 360, height = 76;
  const x = Math.round(area.x + (area.width - width) / 2);
  const topY = area.y, startY = area.y - height - 8;
  popupWin = new BrowserWindow({
    width, height, x, y: startY, frame: false, resizable: false, movable: false, minimizable: false,
    maximizable: false, alwaysOnTop: true, skipTaskbar: true, show: false, transparent: true, hasShadow: false,
    focusable: false,
    webPreferences: { preload: path.join(__dirname, 'popup-preload.js'), contextIsolation: true, sandbox: true },
  });
  popupWin.setAlwaysOnTop(true, 'screen-saver');
  popupWin.loadFile(path.join(__dirname, 'popup.html'));
  const w = popupWin;
  w.once('ready-to-show', () => {
    if (w !== popupWin) return; // zwischenzeitlich schon ersetzt
    w.webContents.send('popup:text', text.slice(0, 160));
    w.show();
    popupTimer = animateY(w, startY, topY, 200, () => {
      popupTimer = setTimeout(() => {
        if (w !== popupWin) return;
        popupTimer = animateY(w, topY, startY, 200, () => closePopup());
      }, 4000);
    });
  });
  ipcMain.removeAllListeners('popup:trash');
  ipcMain.once('popup:trash', () => {
    closePopup();
    if (discardId && win) win.webContents.send('team:discard', discardId);
  });
}

// ---------- Team-Tasten: Kopieren/Einfügen direkt aus/in das gerade fokussierte Programm ----------
// Kopieren: löst Strg+C (bzw. Cmd+C) im zuvor fokussierten Programm aus, liest danach die
// Zwischenablage, sendet den Inhalt, und schreibt sofort wieder zurück, was vorher darin stand.
// Einfügen: schreibt den letzten Team-Inhalt in die Zwischenablage, löst Strg+V aus, stellt
// danach ebenfalls den vorherigen Inhalt wieder her. So bleibt die eigene Zwischenablage
// des Nutzers für sein eigenes Strg+V unverändert erhalten.
function simulateCopy() {
  return new Promise((resolve) => {
    if (process.platform === 'win32') {
      spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-WindowStyle', 'Hidden', '-Command',
        "Add-Type -AssemblyName System.Windows.Forms; Start-Sleep -Milliseconds 50; [System.Windows.Forms.SendKeys]::SendWait('^c')"],
        { windowsHide: true, stdio: 'ignore' }).on('exit', () => resolve());
    } else if (process.platform === 'darwin') {
      spawn('osascript', ['-e', 'tell application "System Events" to keystroke "c" using command down'], { stdio: 'ignore' }).on('exit', () => resolve());
    } else {
      resolve(); // Linux: kein verlässlicher plattformweiter Weg ohne Zusatzabhängigkeit (z. B. xdotool)
    }
  });
}
function simulatePaste() {
  return new Promise((resolve) => {
    if (process.platform === 'win32') {
      spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-WindowStyle', 'Hidden', '-Command',
        "Add-Type -AssemblyName System.Windows.Forms; Start-Sleep -Milliseconds 50; [System.Windows.Forms.SendKeys]::SendWait('^v')"],
        { windowsHide: true, stdio: 'ignore' }).on('exit', () => resolve());
    } else if (process.platform === 'darwin') {
      spawn('osascript', ['-e', 'tell application "System Events" to keystroke "v" using command down'], { stdio: 'ignore' }).on('exit', () => resolve());
    } else {
      resolve();
    }
  });
}
// Ganze Zwischenablage merken, nicht nur Text: sonst ginge ein kopiertes Bild oder formatierter Text verloren.
function clipSave() {
  const c = { text: clipboard.readText(), html: clipboard.readHTML(), rtf: clipboard.readRTF() };
  const image = clipboard.readImage();
  if (!image.isEmpty()) c.image = image;
  for (const k of ['text', 'html', 'rtf']) if (!c[k]) delete c[k];
  return c;
}
function clipRestore(c) { if (Object.keys(c).length) clipboard.write(c); else clipboard.clear(); }

async function teamCopy() {
  if (!win) return;
  if (process.platform !== 'win32' && process.platform !== 'darwin') { popup('Team-Kopieren ist auf Linux noch nicht möglich.'); return; }
  const saved = clipSave();
  clipboard.clear(); // so ist auch erkennbar, wenn derselbe Text noch einmal kopiert wird
  await simulateCopy();
  await sleep(150);
  const after = clipboard.readText();
  clipRestore(saved); // eigene Zwischenablage sofort wiederherstellen
  if (!after) { popup('Nichts ausgewählt.'); return; }
  try {
    const ok = await win.webContents.executeJavaScript(`window.teilenTeamCopy && window.teilenTeamCopy(${JSON.stringify(after)})`);
    popup(ok ? 'An Team gesendet.' : 'Senden fehlgeschlagen. Bist du angemeldet?');
  } catch { popup('Senden fehlgeschlagen.'); }
}
async function teamPaste() {
  if (process.platform !== 'win32' && process.platform !== 'darwin') { popup('Team-Einfügen ist auf Linux noch nicht möglich.'); return; }
  if (!lastTeamText) { popup('Noch nichts vom Team erhalten.'); return; }
  const saved = clipSave();
  clipboard.writeText(lastTeamText);
  await simulatePaste();
  await sleep(150);
  clipRestore(saved); // eigene Zwischenablage auch hier wiederherstellen
}

function applyHotkey() {
  globalShortcut.unregisterAll();
  stopHook();
  let ok = true;
  if (settings.hotkey === 'caret') ok = startHook();
  else if (settings.hotkey === 'combo') ok = globalShortcut.register('CommandOrControl+Shift+T', quickSend);
  if (!ok && Notification.isSupported()) new Notification({ title: 'Linked', body: 'Der Kurzbefehl konnte nicht aktiviert werden.' }).show();
  let teamOk = true;
  if (settings.teamEnabled !== false && settings.teamHotkey === 'super') {
    teamOk = globalShortcut.register('Super+Shift+C', teamCopy) && globalShortcut.register('Super+Shift+V', teamPaste);
  } else if (settings.teamEnabled !== false && settings.teamHotkey === 'arrows') {
    teamOk = globalShortcut.register('Up', teamCopy) && globalShortcut.register('Down', teamPaste);
  }
  if (!teamOk && Notification.isSupported()) new Notification({ title: 'Linked', body: 'Die Team-Tasten konnten nicht aktiviert werden.' }).show();
  buildTray();
}

function setHotkey(v) { settings.hotkey = v; saveSettings(settings); applyHotkey(); }
function setTeamHotkey(v) { settings.teamHotkey = v; saveSettings(settings); applyHotkey(); }

function buildTray() {
  if (!tray) { tray = new Tray(icon().resize({ width: 16, height: 16 })); tray.setToolTip('Linked'); tray.on('click', showWin); }
  const radio = (label, v) => ({ label, type: 'radio', checked: settings.hotkey === v, click: () => setHotkey(v) });
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Öffnen', click: showWin },
    { label: 'Zwischenablage senden', click: quickSend },
    { type: 'separator' },
    { label: 'Kurzbefehl', submenu: [
      ...(process.platform === 'win32' ? [radio('Taste ^', 'caret')] : []),
      radio('Strg+Umschalt+T', 'combo'),
      radio('Aus', 'off'),
    ] },
    { label: 'Team-Tasten', submenu: [
      { label: 'Windows-/Cmd-Taste + Umschalt + C/V', type: 'radio', checked: settings.teamHotkey === 'super', click: () => setTeamHotkey('super') },
      { label: 'Pfeil hoch / Pfeil runter', type: 'radio', checked: settings.teamHotkey === 'arrows', click: () => setTeamHotkey('arrows') },
      { label: 'Aus', type: 'radio', checked: settings.teamHotkey === 'off', click: () => setTeamHotkey('off') },
    ] },
    { type: 'separator' },
    { label: 'Beenden', click: () => { quitting = true; app.quit(); } },
  ]));
}

app.whenReady().then(async () => {
  settings = loadSettings();
  createWindow();
  app.setLoginItemSettings({ openAtLogin: !!settings.autostart, args: ['--hidden'] });
  buildTray();
  applyHotkey();
});
app.on('before-quit', () => { quitting = true; stopHook(); });
app.on('will-quit', () => { globalShortcut.unregisterAll(); stopHook(); });
app.on('window-all-closed', () => {});
