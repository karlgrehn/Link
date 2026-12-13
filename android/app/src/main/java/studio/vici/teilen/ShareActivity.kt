package studio.vici.teilen

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import studio.vici.teilen.Ui.add

/** Ziel im Teilen-Menü: Vorschau, ein Tipp auf "Senden", fertig. */
class ShareActivity : Activity() {
    private var text = ""
    private lateinit var info: TextView
    private lateinit var sendBtn: TextView
    private lateinit var qrBtn: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        var t = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim() ?: ""
        if (subject.isNotEmpty() && !t.contains(subject)) t = "$subject\n$t"
        text = t

        if (Store.keys(this) == null) {
            Toast.makeText(this, "Erst in Linked anmelden", Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java))
            finish()
            return
        }
        SyncService.start(this)

        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Link", 40, bold = true))
        col.add(Ui.text(this, "An alle deine Geräte senden", 16, muted = true), 8)
        val preview = Ui.text(this, if (text.length > 600) text.take(600) + "…" else text, 16)
        preview.maxLines = 8
        col.add(Ui.box(this, preview), 24)
        sendBtn = Ui.button(this, "Senden", true) { send() }
        col.add(sendBtn, 24)
        qrBtn = Ui.button(this, "Per QR-Code an jemanden in der Nähe", false) {
            startActivity(Intent(this, QrActivity::class.java).putExtra("text", text)); finish()
        }
        col.add(qrBtn, 8)
        info = Ui.text(this, "", 12, muted = true)
        col.add(info, 8)
        col.add(Ui.link(this, "Abbrechen") { finish() }, 8)
        setContentView(root)
        if (text.isEmpty()) {
            info.text = "Nur Text und Links werden unterstützt."
            sendBtn.visibility = View.GONE
            qrBtn.visibility = View.GONE
        }
    }

    private fun send() {
        val keys = Store.keys(this) ?: return
        val dev = Store.device(this)
        sendBtn.isEnabled = false
        info.text = "Sende"
        Thread {
            val ok = try {
                val plain = JSONObject().put("v", 1).put("t", "text").put("d", text)
                    .put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                Api.send(keys.token, dev, Core.encrypt(keys.aes, plain))
            } catch (e: Exception) { false }
            runOnUiThread {
                if (ok) {
                    Toast.makeText(this, "Gesendet", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    sendBtn.isEnabled = true
                    info.text = "Senden fehlgeschlagen. Prüfe die Verbindung und versuche es erneut."
                }
            }
        }.start()
    }
}
