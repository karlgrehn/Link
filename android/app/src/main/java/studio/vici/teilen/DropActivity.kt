package studio.vici.teilen

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import studio.vici.teilen.Ui.add
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Holt eine einzelne Sendung ab (alte Links und Dateien von eigenen Geräten). Geht ohne Konto. */
class DropActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, "Abholen"))
        val info = Ui.text(this, "Wird geholt und entschlüsselt", 16, muted = true)
        col.add(info, 16)
        setContentView(root)
        val url = intent.getStringExtra("url") ?: ""
        Thread {
            try {
                val ref = Drop.parseUrl(url)?.takeIf { it.id != null } ?: throw Drop.Fail("key")
                val d = Drop.open(ref)
                runOnUiThread { show(d) }
            } catch (e: Exception) { runOnUiThread { info.text = Drop.explain(e) } }
        }.start()
    }

    private fun show(d: Drop.Content) {
        val p = Ui.palette(this)
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, when (d.files.size) { 0 -> "Text für dich"; 1 -> "Eine Datei für dich"; else -> "${d.files.size} Dateien für dich" }))
        val info = Ui.text(this, "Abrufbar bis ${SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(d.until))} Uhr", 14, muted = true)
        col.add(info, 8)
        if (d.text.isNotEmpty()) {
            col.add(Ui.text(this, d.text, 20).apply { setTextIsSelectable(true) }, 24)
            val acts = Ui.flow(this, Ui.pill(this, "Kopieren", p.text, p.bg) { Ui.copy(this, d.text) })
            Regex("https?://\\S+").find(d.text)?.value?.let { u ->
                acts.addView(Ui.action(this, 0, "Link öffnen", p.text) { try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { } })
            }
            col.add(acts, 16)
        }
        val loads = d.files.map { f ->
            val b = Files.loadButton(this, f.name, f.mime, p.accent, { info.text = it }) { o, on -> Drop.download(f, o, onProgress = on) }
            col.add(Ui.divider(this), 16); col.getChildAt(col.childCount - 1).layoutParams.height = Ui.dp(this, 1)
            col.add(Ui.fileRow(this, f.name, f.size, p.text, b))
            b
        }
        if (loads.size > 1) col.add(Ui.flow(this, Ui.action(this, R.drawable.ic_download, "Alle laden", p.text) { loads.filter { it.isEnabled && it.text != "Öffnen" }.forEach { it.performClick() } }), 8)
        setContentView(root)
    }
}
