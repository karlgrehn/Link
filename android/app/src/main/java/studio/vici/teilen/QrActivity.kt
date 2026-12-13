package studio.vici.teilen

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import org.json.JSONObject
import studio.vici.teilen.Ui.add
import java.security.SecureRandom

/** Teilen in der Nähe: Text verschlüsseln, 12 Stunden auf dem Server ablegen, QR-Code mit Adresse zeigen. Der Schlüssel steht nur im QR-Code. */
class QrActivity : Activity() {
    private var link = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        val text = intent.getStringExtra("text") ?: ""
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "In der Nähe teilen", 24, bold = true))
        val info = Ui.text(this, "Erstelle QR-Code", 16, muted = true)
        col.add(info, 8)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.add(box, 24)
        col.add(Ui.link(this, "Fertig") { finish() }, 24)
        setContentView(root)

        Thread {
            val url = try {
                val aes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                val plain = JSONObject().put("v", 1).put("t", "text").put("d", text).put("ts", System.currentTimeMillis()).toString()
                val id = Api.dropPut(Core.encrypt(aes, plain))
                if (id == null) null else "https://vici-studios.vercel.app/link/d#$id.${Core.b64u(aes)}"
            } catch (e: Exception) { null }
            runOnUiThread {
                if (url == null) {
                    info.text = "Das hat nicht geklappt. Prüfe die Verbindung."
                } else {
                    link = url
                    info.text = "Die andere Person scannt den Code mit der Kamera. Mit der Linked-App öffnet er sich dort direkt, sonst im Browser. Gültig für 12 Stunden."
                    box.add(Ui.qr(this, url, 256))
                    box.add(Ui.button(this, "Adresse kopieren", false) { Ui.copy(this, link) }, 24)
                }
            }
        }.start()
    }
}
