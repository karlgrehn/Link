"""Bedient die App im Emulator (adb), prüft den Weg Handy <-> Web live und legt Bilder in bilder/ ab."""
import functools, os, re, subprocess, sys, time, xml.etree.ElementTree as ET
print = functools.partial(print, flush=True)
APP = 'vici.studio.link'
os.makedirs('bilder', exist_ok=True)

def adb(*a, **k): return subprocess.run(['adb', *a], check=k.get('check', True), capture_output=True).stdout
def sh(c): return adb('shell', c, check=False).decode(errors='replace')
def shot(n): open(f'bilder/{n}.png', 'wb').write(adb('exec-out', 'screencap', '-p'))
def nodes():
    for _ in range(5):
        sh('uiautomator dump /sdcard/u.xml')
        try: return list(ET.fromstring(adb('exec-out', 'cat', '/sdcard/u.xml')).iter('node'))
        except Exception: time.sleep(1)
    return []
def label(n): return (n.get('text') or n.get('content-desc') or '').replace('\u00a0', ' ')
def find(t, wait=30, exact=True, button=False):
    end = time.time() + wait
    while time.time() < end:
        ns = nodes()
        for n in ns:  # Hinweisfenster anderer Apps des Emulators ("... isn't responding") wegtippen
            if label(n) == 'Wait' and not any('Linked' in label(m) for m in ns): press(n); break
        for n in ns:
            if ((label(n) == t) if exact else re.search(t, label(n))) and (not button or n.get('clickable') == 'true'): return n
        time.sleep(1)
    shot('fehler'); print([(label(n), n.get('bounds')) for n in nodes() if label(n)]); print('Netz:', netz())
    print(sh('dumpsys window | grep -E "mCurrentFocus|mFocusedApp"')); print(sh('logcat -d | grep -iE "ANR in|Reason:|vici" | tail -25'))
    # Hängt die App? Dann zeigt der Stapel des Hauptfadens, woran.
    adb('root', check=False); time.sleep(3); sh(f'kill -3 $(pidof {APP})'); time.sleep(3)
    print(sh('cat $(ls -t /data/anr/trace* /data/anr/anr* | head -1) | grep -A45 \'^"main"\' | grep -E "main|  at |state="'))
    print(sh('logcat -d -s AndroidRuntime:E | tail -40')); sys.exit('nicht gefunden: ' + t)
def tap(t, **k): press(find(t, **k))
def press(n):
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', n.get('bounds')))
    sh(f'input tap {(x1 + x2) // 2} {(y1 + y2) // 2}'); time.sleep(1)
def node(*a): return subprocess.run(['node', 'tools/live.mjs', *a], check=True, capture_output=True, text=True).stdout.strip()
def start(): sh(f'am start -W -n {APP}/studio.vici.teilen.MainActivity'); time.sleep(2)

adb('install', '-r', 'android/app/build/outputs/apk/release/app-release.apk')
SATZ = r'^(Der|Die|Das|The) [A-ZÄÖÜa-zäöüß]+( [A-Za-zÄÖÜäöüß]+){3,5}$'
def satz(): return label(find(SATZ, exact=False))  # steht unten auf der Startseite und groß unter Verbinden
def home():
    if not any(label(n) == 'Einstellungen' and n.get('class', '').endswith('ImageView') for n in nodes()): sh('input keyevent 4'); time.sleep(1)  # auch wenn der Pfeil weggeblättert ist
def unten(t, **k):  # nach unten blättern, bis der Text zu sehen ist
    for _ in range(8):
        for n in nodes():
            if label(n) == t and int(re.findall(r'\d+', n.get('bounds'))[1]) < 2150: return n
        sh('input swipe 540 1500 540 700 300'); time.sleep(1)
    return find(t, **k)
def knopf():  # „Verbinden“ steht auch als Titel oben, gemeint ist der unterste
    press([n for n in nodes() if label(n) == 'Verbinden'][-1])
NETZ = 'for i in 1 2 3; do nc -z -w 4 vici-studios.vercel.app 443 && echo an || echo aus; done; dumpsys connectivity | grep -m1 "Active default"; ip route | head -3'
def netz(): return ' '.join(sh(NETZ).split())
# Direkt nach dem Start hat der Emulator auf den GitHub-Rechnern oft noch kein Netz.
for i in range(24):
    n = netz()
    if 'an an an' in n and 'none' not in n: break
    if i % 6 == 0: sh('svc wifi enable'); sh('svc data enable')
    if i % 6 == 5: print('Netz:', n); sh('cmd connectivity airplane-mode enable'); time.sleep(2); sh('cmd connectivity airplane-mode disable')
    time.sleep(3)
else: sys.exit('Der Emulator bekommt kein Netz.')
print('Netz:', netz())
sh('settings put global hide_error_dialogs 1')  # Fenster fremder Apps würden Eingaben abfangen
print('Zeitzone:', sh('getprop persist.sys.timezone').strip())
start(); find('Ohne Konto nutzen'); shot('1-start')
tap('Ohne Konto nutzen'); find('Datei'); find('Nur dieses Gerät'); shot('2-start')
phrase = satz(); print('Satz sofort da:', phrase); assert re.match('D(er|ie|as) ', phrase), 'nicht deutsch'
# Das Web kommt dazu, bevor etwas eingegeben ist, und tippt live mit
web = subprocess.Popen(['node', 'tools/live.mjs', 'live', phrase], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
def webline():
    x = web.stdout.readline().strip()
    if x not in ('da', 'ok'): shot('fehler'); print('Web meldet:', x, '| Handy zeigt:', [label(n) for n in nodes() if label(n)][:9], 'Netz:', netz())
    return x
def webdo(x): web.stdin.write(x + '\n'); web.stdin.flush()
tap('Verbinden'); assert satz() == phrase; shot('4-verbinden'); home()
assert webline() == 'da'
find('2 Geräte verbunden', exact=False)
tap('Hier tippen. Alle sehen es sofort.'); sh("input text 'Hallo%svom%sHandy'"); sh('input keyevent 4')
webdo('warte Hallo vom Handy'); assert webline() == 'ok'; print('Handy -> Web live')
webdo('vorn Web: '); find('Web: Hallo vom Handy'); print('Web -> Handy live')
webdo('datei'); assert webline() == 'ok'; find('Test-Datei.bin'); shot('3-gemeinsam')
sh('cmd uimode night yes'); time.sleep(3); find('Web: Hallo vom Handy'); shot('8-dunkel')  # übersteht den Neustart der Seite
sh('cmd uimode night no'); time.sleep(3)
tap('Laden'); find('Öffnen'); assert 'Test-Datei' in sh('ls /sdcard/Download')
got = adb('exec-out', 'cat', '/sdcard/Download/Test-Datei.bin'); assert got == bytes((i * 31) % 256 for i in range(1500000)), len(got)
# App beenden und wieder öffnen: dieselbe Sitzung
sh(f'am force-stop {APP}'); webdo('vorn Neu ')
start(); find('Neu Web: Hallo vom Handy'); assert satz() == phrase; print('Sitzung bleibt')
tap('Einstellungen'); find('Startseite'); tap('Sprache des Satzes'); find('Englisch'); shot('6-einstellungen'); tap('Zurück'); time.sleep(2)
en = satz(); print('Englisch:', en); assert en.startswith('The ')
tap('Einstellungen'); tap('Sprache des Satzes'); find('Deutsch')
# Startseite anpassen: Knopf ausblenden und wieder zeigen
tap('Einfügen und Kopieren'); tap('Zurück'); find('Datei'); assert not any(label(n) == 'Kopieren' for n in nodes()), 'Kopieren noch da'
tap('Einstellungen'); tap('Einfügen und Kopieren'); tap('Zurück'); find('Kopieren'); assert satz() == phrase; print('Einstellungen wirken')
# Teilen-Menü: fragt bei laufender Sitzung nach dem Ziel
uri = re.search(r'_id=(\d+)', sh('content query --uri content://media/external/downloads --projection _id')).group(1)
sh(f'am start -a android.intent.action.SEND -t application/octet-stream --eu android.intent.extra.STREAM content://media/external/downloads/{uri} --grant-read-uri-permission -n {APP}/studio.vici.teilen.ShareActivity')
find('In die laufende Sitzung'); shot('7-teilen-menue'); tap('In die laufende Sitzung')
webdo('dateien 2'); assert webline() == 'ok'; print('Teilen-Menü -> Web live')
webdo('ende'); web.wait(10)
# Dem Web beitreten, mit den Wörtern
other = subprocess.Popen(['node', 'tools/live.mjs', 'neu', 'Vom Web ans Handy'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
w = other.stdout.readline().strip(); print('Satz vom Web:', w)
fold = w.lower().translate(str.maketrans({'ä': 'ae', 'ö': 'oe', 'ü': 'ue', 'ß': 'ss'}))
tap('Verbinden'); press(unten('Hier eintippen')); sh("input text '%s'" % fold.replace(' ', '%s')); sh('input keyevent 4'); time.sleep(1)
unten('Der Satz passt.'); shot('5-satz-eintippen'); knopf(); find('Vom Web ans Handy'); print('Handy tritt bei')
tap('Einstellungen'); press(unten('Zur vorigen Sitzung')); find('Neu Web: Hallo vom Handy')
other.stdin.write('ende\n'); other.stdin.flush(); other.wait(10)
# Alte Links einzelner Sendungen
url = node('send', 'Alter Link'); tap('Verbinden'); press(unten('Hier eintippen')); sh("input text '%s'" % url); sh('input keyevent 4'); time.sleep(1)
knopf(); find('Alter Link'); shot('9-einzelne-sendung'); tap('Zurück')
start(); home(); tap('Einstellungen'); find('Startseite'); unten('Version ' + re.search(r'versionName=(\S+)', sh(f'dumpsys package {APP}')).group(1)); shot('6-einstellungen-unten'); home()
sh('cmd uimode night yes'); time.sleep(2); start(); time.sleep(2); shot('8-dunkel')
sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0')
crash = sh('logcat -d -s AndroidRuntime:E | grep -c vici'); print('Abstürze:', crash.strip()); assert crash.strip() in ('', '0')
print('ALLES OK')
