# Linked

Text, Links und Dateien von Gerät zu Gerät. Mit Konto automatisch an die eigenen Geräte, ohne Konto per QR-Code oder Merksatz.

- `android/`  Android-App (Kotlin, ohne Fremdbibliotheken). Wird von GitHub Actions zur APK gebaut.
- `server/`   Relay auf Neon Functions + Web-Client (`/`) für PC. `schema.sql` = Tabelle.

- `web/`      Seite vici-studios.vercel.app/link, geht ohne Konto. `web/link/core.js` nutzt auch die Desktop-App.
- `shared/words.txt`  Wörter für den Merksatz. Nach Änderungen `node tools/words.mjs` ausführen.

Teilen ohne Konto: Der Inhalt wird mit einem zufälligen 256-Bit-Schlüssel verschlüsselt (AES-256-GCM). QR-Code und Link tragen
diesen Schlüssel hinter dem `#`, er erreicht den Server nie. Der Merksatz (vier Wörter plus Füllwörter, 29 Bit) wird getrennt davon ausgewürfelt. Aus ihm
entstehen per PBKDF2 ein Fingerabdruck zum Finden und ein Schlüssel, der den eigentlichen Schlüssel einpackt. Der Satz steht in keiner
Adresse und nicht in der Datenbank. Dateien liegen verschlüsselt im privaten Bucket `drops`, 12 h, höchstens 100 MB.

Sicherheit mit Konto: Schlüssel (128 Bit) entsteht auf dem Gerät. Daraus werden per HKDF ein Zugangstoken (geht an den Server) und ein
AES-256-GCM-Schlüssel (bleibt auf den Geräten) abgeleitet. Der Server speichert nur verschlüsselte Blobs, 24 h, max. 100 pro Kanal.

Der Signierschlüssel liegt nur in den GitHub-Secrets `LINKED_KEYSTORE_BASE64` und `LINKED_KEYSTORE_PASSWORD`, nie im Repo.
