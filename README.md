# Link

Text und Links per Teilen-Menü an alle eigenen Geräte schicken. Ende-zu-Ende verschlüsselt.

- `android/`  Android-App (Kotlin, ohne Fremdbibliotheken). Wird von GitHub Actions zur APK gebaut.
- `server/`   Relay auf Neon Functions + Web-Client (`/`) für PC. `schema.sql` = Tabelle.

Sicherheit: Schlüssel (128 Bit) entsteht auf dem Gerät. Daraus werden per HKDF ein Zugangstoken (geht an den Server) und ein
AES-256-GCM-Schlüssel (bleibt auf den Geräten) abgeleitet. Der Server speichert nur verschlüsselte Blobs, 24 h, max. 100 pro Kanal.

Das Repo muss privat bleiben, weil `android/teilen.jks` zum Signieren der APK dabeiliegt.
