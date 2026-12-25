"""Schreibt die Bilder des Emulator-Tests verkleinert ins Protokoll, damit man sie auch ohne Artefakt-Download ansehen kann."""
import base64, glob, io, os
from PIL import Image
for f in sorted(glob.glob('bilder/*.png')):
    i = Image.open(f).convert('RGB'); i = i.resize((720, i.height * 720 // i.width), Image.LANCZOS)
    b = io.BytesIO(); i.save(b, 'WEBP', quality=82)
    t = base64.b64encode(b.getvalue()).decode()
    for n in range(0, len(t), 4000): print('BILD', os.path.basename(f), t[n:n + 4000])
