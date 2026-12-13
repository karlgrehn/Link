package studio.vici.teilen

import android.app.Activity
import android.os.Bundle
import studio.vici.teilen.Ui.add

/** Zeigt den Konto-Schlüssel als QR-Code, damit ein zweites Gerät sich ohne E-Mail/Passwort anmeldet. */
class PairActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        val key = Store.keyBytes(this)
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Gerät verbinden", 24, bold = true))
        if (key == null) {
            col.add(Ui.text(this, "Kein Konto angemeldet.", 16, muted = true), 8)
        } else {
            val text = Core.keyText(key)
            col.add(Ui.text(this, "Öffne Linked auf dem anderen Gerät und scanne diesen Code bei „Mit QR-Code anmelden“. Beide Geräte sind danach sofort mit demselben Konto verbunden.", 16, muted = true), 8)
            col.add(Ui.qr(this, text, 256), 24)
            col.add(Ui.text(this, text, 12, muted = true, mono = true), 16)
            col.add(Ui.button(this, "Code kopieren", false) { Ui.copy(this, text) }, 16)
            col.add(Ui.text(this, "Wer diesen Code sieht, kommt in dein Konto. Zeig ihn nur deinen eigenen Geräten.", 12, muted = true), 24)
        }
        col.add(Ui.link(this, "Fertig") { finish() }, 24)
        setContentView(root)
    }
}
