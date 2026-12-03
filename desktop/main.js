const { app, BrowserWindow, Tray, Menu, globalShortcut, clipboard, ipcMain, nativeImage, dialog, Notification } = require('electron');
const { spawn } = require('child_process');
const fs = require('fs');
const path = require('path');

if (!app.requestSingleInstanceLock()) { app.quit(); }

let win, tray, quitting = false, hook = null;
const icon = () => nativeImage.createFromPath(path.join(__dirname, 'icon.png'));

// ---------- Einstellungen: welcher Kurzbefehl ----------
// 'caret' = Taste ^, 'combo' = Strg+Umschalt+T, 'off' = keiner, null = noch nicht gefragt
const settingsFile = () => path.join(app.getPath('userData'), 'settings.json');
function loadSettings() { try { return JSON.parse(fs.readFileSync(settingsFile(), 'utf8')); } catch { return { hotkey: null }; } }
function saveSettings(s) { try { fs.writeFileSync(settingsFile(), JSON.stringify(s)); } catch { /* ignorieren */ } }
let settings = { hotkey: null };

// ---------- Fenster ----------
function createWindow() {
  win = new BrowserWindow({
    width: 480, height: 720, minWidth: 360, minHeight: 480, show: false,
    title: 'Link', icon: icon(), autoHideMenuBar: true, backgroundColor: '#F6F5F1',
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
  if (!win) return;
  if (win.isMinimized()) win.restore();
  win.show();
  win.setAlwaysOnTop(true);
  win.focus();
  setTimeout(() => win && win.setAlwaysOnTop(false), 400);
}

// Kurzbefehl: Fenster nach vorn, Zwischenablage steht schon im Feld, Strg+Enter sendet
function quickSend() {
  showWin();
  const t = clipboard.readText().trim();
  if (t && win) win.webContents.executeJavaScript(`window.teilenPrefill && window.teilenPrefill(${JSON.stringify(t)})`).catch(() => {});
}

ipcMain.on('received', showWin);
ipcMain.on('sent', () => setTimeout(() => win && win.hide(), 700));
app.on('second-instance', showWin);

// ---------- Taste ^ (nur Windows, abfangen mit Tastatur-Hook) ----------
// Electron-globalShortcut kann Tasten außerhalb des US-Layouts nicht zuverlässig belegen.
// Darum horcht ein kleines PowerShell-Programm auf die Taste links neben der 1 und schluckt sie,
// wenn sie ohne Strg/Alt/Umschalt gedrückt wird. Beendet sich, sobald Link endet.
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

function applyHotkey() {
  globalShortcut.unregisterAll();
  stopHook();
  let ok = true;
  if (settings.hotkey === 'caret') ok = startHook();
  else if (settings.hotkey === 'combo') ok = globalShortcut.register('CommandOrControl+Shift+T', quickSend);
  if (!ok && Notification.isSupported()) new Notification({ title: 'Link', body: 'Der Kurzbefehl konnte nicht aktiviert werden.' }).show();
  buildTray();
}

function setHotkey(v) { settings.hotkey = v; saveSettings(settings); applyHotkey(); }

async function askHotkey() {
  const caretOk = process.platform === 'win32';
  const buttons = caretOk ? ['Taste ^ nutzen', 'Strg+Umschalt+T nutzen', 'Keinen'] : ['Strg+Umschalt+T nutzen', 'Keinen'];
  const { response } = await dialog.showMessageBox(win, {
    type: 'question', title: 'Link', buttons, defaultId: 0, cancelId: buttons.length - 1, noLink: true,
    message: 'Kurzbefehl zum schnellen Senden',
    detail: 'Mit dem Kurzbefehl öffnet sich Link, die Zwischenablage steht schon im Feld, und Strg+Enter sendet.' + (caretOk ? '\n\nWenn du die Taste ^ wählst, kannst du ^ in keinem Programm mehr tippen (außer mit Umschalt, Strg oder Alt). Du kannst das jederzeit im Tray-Menü ändern.' : '\n\nDu kannst das jederzeit im Tray-Menü ändern.'),
  });
  const pick = caretOk ? ['caret', 'combo', 'off'][response] : ['combo', 'off'][response];
  setHotkey(pick);
}

function buildTray() {
  if (!tray) { tray = new Tray(icon().resize({ width: 16, height: 16 })); tray.setToolTip('Link'); tray.on('click', showWin); }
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
    { type: 'separator' },
    { label: 'Beenden', click: () => { quitting = true; app.quit(); } },
  ]));
}

app.whenReady().then(async () => {
  settings = loadSettings();
  createWindow();
  app.setLoginItemSettings({ openAtLogin: true, args: ['--hidden'] });
  buildTray();
  if (settings.hotkey === null) {
    win.once('ready-to-show', () => setTimeout(askHotkey, 500)); // nur beim ersten Start fragen
  } else applyHotkey();
});
app.on('before-quit', () => { quitting = true; stopHook(); });
app.on('will-quit', () => { globalShortcut.unregisterAll(); stopHook(); });
app.on('window-all-closed', () => {});
