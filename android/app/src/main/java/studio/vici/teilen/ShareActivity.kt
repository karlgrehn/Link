package studio.vici.teilen

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import studio.vici.teilen.Ui.add

/** Ziel im Teilen-Menü. Ohne Konto geht es direkt zu Merksatz und QR-Code, mit Konto wählt man das Ziel. */
class ShareActivity : Activity() {
    private var text = ""
    private var uris: List<Uri> = emptyList()
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this, onField = true)
        var t = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim() ?: ""
        if (subject.isNotEmpty() && !t.contains(subject)) t = "$subject\n$t".trim()
        text = t
        @Suppress("DEPRECATION")
        uris = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.toList() ?: emptyList()
            else -> listOfNotNull(intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        }
        if (text.isEmpty() && uris.isEmpty()) { Toast.makeText(this, "Hier gibt es nichts zu teilen.", Toast.LENGTH_LONG).show(); finish(); return }
        if (Store.keys(this) == null) { share(false); return }
        SyncService.start(this)

        val white = -1
        val (root, top, low) = Ui.fieldPage(this)
        top.add(Ui.bar(this, "Teilen", white))
        val what = listOf(text, if (uris.isEmpty()) "" else if (uris.size == 1) "Eine Datei" else "${uris.size} Dateien").filter { it.isNotEmpty() }.joinToString("\n")
        top.add(Ui.text(this, what, 24).apply { setTextColor(white); maxLines = 8; ellipsize = android.text.TextUtils.TruncateAt.END }, 24)
        info = Ui.text(this, "", 14).apply { setTextColor(white) }
        top.add(info, 16)
        top.add(Ui.flow(this, Ui.pill(this, "An meine Geräte", white, 0xFF141412.toInt()) { own() }), 8)
        low.add(Ui.text(this, "Für jemand anderen?", 16, muted = true))
        low.add(Ui.flow(this, Ui.action(this, R.drawable.ic_share, "Satz und QR-Code zeigen", Ui.palette(this).text) { share(false) }), 4)
        setContentView(root)
    }

    private fun share(own: Boolean) { QrActivity.start(this, text, uris, own); finish() }

    private fun own() {
        if (uris.isNotEmpty()) { share(true); return }
        val keys = Store.keys(this) ?: return
        val dev = Store.device(this)
        info.text = "Wird gesendet"
        Thread {
            val ok = try {
                val plain = JSONObject().put("v", 1).put("t", "text").put("d", text)
                    .put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                Api.send(keys.token, dev, Core.encrypt(keys.aes, plain))
            } catch (e: Exception) { false }
            runOnUiThread {
                if (ok) { Toast.makeText(this, "Gesendet", Toast.LENGTH_SHORT).show(); finish() }
                else info.text = "Senden fehlgeschlagen. Prüfe die Verbindung und versuche es erneut."
            }
        }.start()
    }
}
