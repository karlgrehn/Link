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
        val p = Ui.palette(this)
        col.add(Ui.bar(this, "Neu empfangen"))
        col.add(Ui.text(this, "Von $from", 14, muted = true), 8)
        val drop = Drop.parseUrl(text) != null
        col.add(Ui.text(this, if (drop) text.replace(Regex(": https://\\S+/link/d#\\S+"), "") else text, 20).apply { setTextIsSelectable(true) }, 24)
        if (drop) {
            col.add(Ui.flow(this, Ui.pill(this, "Dateien holen", p.text, p.bg) { startActivity(Intent(this, DropActivity::class.java).putExtra("url", text)); finish() }), 24)
        } else {
            val acts = Ui.flow(this, Ui.pill(this, "Kopieren", p.text, p.bg) { Ui.copy(this, text) }, Ui.action(this, R.drawable.ic_download, "Speichern", p.text) { Files.save(this, text) })
            Regex("https?://\\S+").find(text)?.value?.let { url ->
                acts.addView(Ui.action(this, 0, "Link öffnen", p.text) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { } })
            }
            col.add(acts, 24)
        }
        setContentView(root)
    }
}
