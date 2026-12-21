"""Bedient die App im Emulator (adb), prüft den Weg Handy -> Web -> Handy und legt Bilder in bilder/ ab."""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET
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
def label(n): return n.get('text') or n.get('content-desc') or ''
def find(t, wait=30, exact=True, button=False):
    end = time.time() + wait
    while time.time() < end:
        ns = nodes()
        for n in ns:  # Hinweisfenster anderer Apps des Emulators ("... isn't responding") wegtippen
            if label(n) == 'Wait' and not any('Linked' in label(m) for m in ns): press(n); break
        for n in ns:
            if ((label(n) == t) if exact else re.search(t, label(n))) and (not button or n.get('clickable') == 'true'): return n
        time.sleep(1)
    shot('fehler'); print([label(n) for n in nodes() if label(n)])
    print(sh('logcat -d -s AndroidRuntime:E | tail -40')); sys.exit('nicht gefunden: ' + t)
def tap(t, **k): press(find(t, **k))
def press(n):
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', n.get('bounds')))
    sh(f'input tap {(x1 + x2) // 2} {(y1 + y2) // 2}'); time.sleep(1)
def node(*a): return subprocess.run(['node', 'tools/live.mjs', *a], check=True, capture_output=True, text=True).stdout.strip()
def start(): sh(f'am start -W -n {APP}/studio.vici.teilen.MainActivity'); time.sleep(2)

adb('install', '-r', 'android/app/build/outputs/apk/release/app-release.apk')
start(); find('Ohne Konto nutzen'); shot('1-start')
tap('Ohne Konto nutzen'); find('Dateien wählen'); shot('2-senden-empfangen')
tap('Text eintippen oder Dateien wählen'); sh("input text 'Hallo%svom%sHandy'"); sh('input keyevent 4'); time.sleep(1)
find('Hallo vom Handy')
sh('cmd uimode night yes'); time.sleep(3); find('Hallo vom Handy'); shot('2-dunkel')  # Text übersteht den Neustart der Seite
sh('cmd uimode night no'); time.sleep(3); find('Hallo vom Handy')
tap('Teilen')
phrase = label(find(r'^[a-z]+( [a-z]+){6}$', exact=False)); print('Satz vom Handy:', phrase); shot('3-satz-und-code')
got = node('open', phrase); print('Web liest:', got); assert 'Hallo vom Handy' in got
tap('Zurück'); find('Dateien wählen')
phrase = node('send', 'Vom Web ans Handy'); print('Satz vom Web:', phrase)
tap('quiet foxes paint golden lamps near rivers'); sh("input text '%s'" % phrase.replace(' ', '%s')); sh('input keyevent 4'); time.sleep(1)
find('Alle Wörter passen', exact=False); tap('Abholen', button=True); find('Vom Web ans Handy'); shot('4-empfangen')
tap('Laden'); find('Öffnen'); shot('5-gespeichert')
print(sh('ls -l /sdcard/Download')); assert 'Test-Datei' in sh('ls /sdcard/Download')
got = adb('exec-out', 'cat', '/sdcard/Download/Test-Datei.bin'); assert got == bytes((i * 31) % 256 for i in range(1500000)), len(got)
tap('Zurück'); find('Dateien wählen')
# Teilen-Menü mit Datei
uri = re.search(r'_id=(\d+)', sh('content query --uri content://media/external/downloads --projection _id')).group(1)
sh(f'am start -a android.intent.action.SEND -t application/octet-stream --eu android.intent.extra.STREAM content://media/external/downloads/{uri} --grant-read-uri-permission -n {APP}/studio.vici.teilen.ShareActivity')
phrase = label(find(r'^[a-z]+( [a-z]+){6}$', exact=False)); got = node('open', phrase); print('Teilen-Menü:', got); assert '1500000' in got
tap('Zurück'); start(); tap('Einstellungen'); find('Update'); shot('6-einstellungen')
sh('cmd uimode night yes'); time.sleep(2); start(); time.sleep(2); shot('7-dunkel')
sh('settings put system accelerometer_rotation 0; settings put system user_rotation 0')
crash = sh('logcat -d -s AndroidRuntime:E | grep -c vici'); print('Abstürze:', crash.strip()); assert crash.strip() in ('', '0')
print('ALLES OK')
