package studio.vici.teilen

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import studio.vici.teilen.Ui.add

/** Fenster, das bei neuen Daten aufgeht: Text lesen und kopieren. */
class ReceiveActivity : Activity() {
    private var text = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(i: Intent) {
        text = i.getStringExtra("text") ?: ""
        val from = i.getStringExtra("from") ?: "Gerät"
        getSystemService(NotificationManager::class.java).cancel(2)
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Von $from", 12, muted = true))
        col.add(Ui.text(this, "Neu empfangen", 24, bold = true), 8)
        col.add(Ui.box(this, Ui.text(this, text, 16)), 24)
        col.add(Ui.pair(this, Ui.button(this, "Kopieren", true) { Ui.copy(this, text) }, Ui.button(this, "Speichern", false) { Files.save(this, text) }), 24)
        val url = Regex("https?://\\S+").find(text)?.value
        if (url != null) {
            col.add(Ui.button(this, "Linked öffnen", false) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
            }, 8)
        }
        col.add(Ui.link(this, "Schließen") { finish() }, 8)
        setContentView(root)
    }
}
