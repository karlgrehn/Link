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

/** Ziel im Teilen-Menü. Ohne Konto geht es direkt in die gemeinsame Sitzung, mit Konto wählt man das Ziel. */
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
        val signedIn = Store.keys(this) != null
        if (signedIn) SyncService.start(this)
        // Mit einer laufenden Sitzung lesen vielleicht andere mit. Dann erst fragen, wohin.
        val busy = Rooms.get(this).let { it.used || it.people > 1 }
        if (!signedIn && !busy) { put(); return }

        val white = -1
        val p = Ui.palette(this)
        val (root, top, low) = Ui.fieldPage(this)
        top.add(Ui.bar(this, "Teilen", white))
        val what = listOf(text, if (uris.isEmpty()) "" else if (uris.size == 1) "Eine Datei" else "${uris.size} Dateien").filter { it.isNotEmpty() }.joinToString("\n")
        top.add(Ui.text(this, what, 24).apply { setTextColor(white); maxLines = 8; ellipsize = android.text.TextUtils.TruncateAt.END }, 24)
        info = Ui.text(this, "", 14).apply { setTextColor(white) }
        top.add(info, 16)
        val dark = 0xFF141412.toInt()
        val now = { put() }
        val new = { Rooms.fresh(this, "Neue Sitzung.", keepOld = true); put() }
        if (signedIn) {
            top.add(Ui.flow(this, Ui.pill(this, "An meine Geräte", white, dark) { own() }), 8)
            low.add(Ui.text(this, "Oder in eine gemeinsame Sitzung", 16, muted = true))
            low.add(if (busy) Ui.flow(this, Ui.action(this, 0, "Laufende Sitzung", p.text, now), Ui.action(this, 0, "Neue Sitzung", p.text, new)) else Ui.flow(this, Ui.action(this, R.drawable.ic_share, "Satz und Code zeigen", p.text, now)), 4)
        } else {
            top.add(Ui.flow(this, Ui.pill(this, "In die laufende Sitzung", white, dark, now)), 8)
            low.add(Ui.text(this, "In der laufenden Sitzung sehen es alle verbundenen Geräte sofort.", 16, muted = true))
            low.add(Ui.flow(this, Ui.action(this, R.drawable.ic_add, "Lieber eine neue Sitzung", p.text, new)), 4)
        }
        setContentView(root)
    }

    /** Legt alles in die Sitzung und zeigt sie. Die Dateien werden hier geöffnet, weil nur diese Seite sie lesen darf. */
    private fun put() {
        val room = Rooms.get(this)
        if (text.isNotEmpty()) room.setText(listOf(room.state.d, text).filter { it.isNotEmpty() }.joinToString("\n"))
        if (uris.isNotEmpty()) MainActivity.addFiles(this, uris)
        startActivity(Intent(this, MainActivity::class.java).apply {
            if (uris.isNotEmpty()) { // das Leserecht muss bis zum Ende des Hochladens halten
                clipData = android.content.ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        })
        finish()
    }

    private fun own() {
        if (uris.isNotEmpty()) { OwnActivity.start(this, text, uris); finish(); return }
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
