package studio.vici.teilen

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.Toast
import org.json.JSONObject
import studio.vici.teilen.Ui.add
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Teilen ohne Konto: lädt verschlüsselt hoch und zeigt Merksatz und QR-Code. Mit "own" geht der Link stattdessen an die eigenen Geräte. */
class QrActivity : Activity() {
    @Volatile private var stopped = false
    private var sent: Drop.Sent? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this, onField = true)
        Drop.loadWords { assets.open("words.txt") }
        run()
    }

    override fun onDestroy() { stopped = true; super.onDestroy() }

    private fun run() {
        val (root, top, _) = Ui.fieldPage(this)
        val white = -1
        top.add(Ui.bar(this, "Teilen", white))
        val info = Ui.text(this, "Wird verschlüsselt", 16).apply { setTextColor(white) }
        top.add(info, 24)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(white) }
        top.add(bar, 8)
        val retry = Ui.pill(this, "Noch einmal", white, 0xFF141412.toInt()) { run() }.apply { visibility = View.GONE }
        top.add(Ui.flow(this, retry), 16)
        setContentView(root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val text = intent.getStringExtra("text") ?: ""
        val own = intent.getBooleanExtra("own", false)
        val uris = uris(intent)
        Thread {
            try {
                val files = uris.map { source(this, it) }
                val s = Drop.send(text, files, { stopped }) { p -> runOnUiThread { bar.progress = (p * 1000).toInt(); info.text = "Wird hochgeladen, ${(p * 100).toInt()} %" } }
                if (own) {
                    val keys = Store.keys(this) ?: throw Drop.Fail("server")
                    val what = if (files.size == 1) files[0].name else "${files.size} Dateien"
                    val msg = JSONObject().put("v", 1).put("t", "text").put("d", listOf(text, "$what: ${s.url}").filter { it.isNotEmpty() }.joinToString("\n"))
                        .put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                    if (!Api.send(keys.token, Store.device(this), Core.encrypt(keys.aes, msg))) throw Drop.Fail("net")
                }
                runOnUiThread { if (own) { Toast.makeText(this, "An deine Geräte gesendet", Toast.LENGTH_SHORT).show(); finish() } else { sent = s; ready(s) } }
            } catch (e: Exception) {
                runOnUiThread { bar.visibility = View.GONE; info.text = Drop.explain(e); retry.visibility = View.VISIBLE }
            }
            runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }.start()
    }

    private fun ready(s: Drop.Sent) {
        val white = -1
        val (root, top, low) = Ui.fieldPage(this)
        fun line(t: String, size: Int = 16, bold: Boolean = false) = Ui.text(this, t, size, bold = bold).apply { setTextColor(white) }
        top.add(Ui.bar(this, "Fertig zum Abholen", white))
        top.add(line("Am Computer", bold = true), 24)
        top.add(line("1. Im Browser ${Drop.SITE.removePrefix("https://")} öffnen.\n2. Unter „Abholen“ diese sieben Wörter eintippen:"), 4)
        top.add(line(s.phrase, 32, true).apply { setTextIsSelectable(true); textLocale = Locale.ENGLISH }, 12)
        top.add(line("Mit einem anderen Handy", bold = true), 32)
        top.add(line("Kamera auf den Code halten und antippen, was erscheint."), 4)
        top.add(Ui.qr(this, s.url, 232), 16)
        top.add(line("Die Person ist nicht bei dir?", bold = true), 32)
        top.add(Ui.flow(this, Ui.action(this, R.drawable.ic_share, "Link schicken", white) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.url), null))
        }))
        val until = SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(System.currentTimeMillis() + 12 * 3600_000L))
        val info = Ui.text(this, "Geht bis $until Uhr. Danach ist alles gelöscht. Niemand braucht ein Konto.", 16, muted = true)
        low.add(info)
        low.add(Ui.flow(this,
            Ui.pill(this, "Fertig", Ui.palette(this).text, Ui.palette(this).bg) { finish() },
            Ui.action(this, R.drawable.ic_delete, "Jetzt löschen", Ui.palette(this).text) {
                Thread {
                    val err = try { Drop.remove(s); null } catch (e: Exception) { Drop.explain(e) }
                    runOnUiThread { if (err == null) { Toast.makeText(this, "Gelöscht. Satz und Link gehen nicht mehr.", Toast.LENGTH_LONG).show(); finish() } else info.text = err }
                }.start()
            }), 16)
        setContentView(root)
    }

    companion object {
        fun start(a: Activity, text: String, uris: List<Uri>, own: Boolean = false) {
            val i = Intent(a, QrActivity::class.java).putExtra("text", text).putExtra("own", own)
            if (uris.isNotEmpty()) {
                // Leserecht für die Dateien an die nächste Seite weitergeben
                i.clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            a.startActivity(i)
        }

        fun uris(i: Intent): List<Uri> = i.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } } ?: emptyList()

        /** Name und Größe einer fremden Datei. Nur content:, sonst könnte eine andere App uns eigene Dateien unterschieben. */
        fun source(c: Context, u: Uri): Drop.Source {
            if (u.scheme != "content" || u.authority == "studio.vici.teilen.updateprovider") throw Drop.Fail("changed")
            val r = c.contentResolver
            var name = u.lastPathSegment ?: "Datei"
            var size = -1L
            r.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) { it.getString(0)?.let { n -> name = n }; if (!it.isNull(1)) size = it.getLong(1) }
            }
            val open = { r.openInputStream(u) ?: throw Drop.Fail("changed") }
            // Manche Apps nennen keine Größe. Dann einmal durchzählen.
            if (size < 0) size = open().use { s -> val b = ByteArray(65536); var n = 0L; while (true) { val k = s.read(b); if (k < 0 || n > Drop.MAX_BYTES) break; n += k }; n }
            return Drop.Source(name, size, r.getType(u) ?: "application/octet-stream", open)
        }
    }
}
