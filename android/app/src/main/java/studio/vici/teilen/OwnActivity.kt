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

/** Lädt Dateien verschlüsselt hoch und schickt den Link an die eigenen Geräte. */
class OwnActivity : Activity() {
    @Volatile private var stopped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this, onField = true)
        Drop.loadWords(this)
        run()
    }

    override fun onDestroy() { stopped = true; super.onDestroy() }

    private fun run() {
        val (root, top, _) = Ui.fieldPage(this)
        val white = -1
        top.add(Ui.bar(this, "An meine Geräte", white))
        val info = Ui.text(this, "Wird verschlüsselt", 16).apply { setTextColor(white) }
        top.add(info, 24)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(white) }
        top.add(bar, 8)
        val retry = Ui.pill(this, "Noch einmal", white, 0xFF141412.toInt()) { run() }.apply { visibility = View.GONE }
        top.add(Ui.flow(this, retry), 16)
        setContentView(root)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val text = intent.getStringExtra("text") ?: ""
        val uris = uris(intent)
        Thread {
            try {
                val files = uris.map { source(this, it) }
                val s = Drop.send(text, files, { stopped }) { p -> runOnUiThread { bar.progress = (p * 1000).toInt(); info.text = "Wird hochgeladen, ${(p * 100).toInt()} %" } }
                val keys = Store.keys(this) ?: throw Drop.Fail("server")
                val what = if (files.size == 1) files[0].name else "${files.size} Dateien"
                val msg = JSONObject().put("v", 1).put("t", "text").put("d", listOf(text, "$what: ${s.url}").filter { it.isNotEmpty() }.joinToString("\n"))
                    .put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                if (!Api.send(keys.token, Store.device(this), Core.encrypt(keys.aes, msg))) throw Drop.Fail("net")
                runOnUiThread { Toast.makeText(this, "An deine Geräte gesendet", Toast.LENGTH_SHORT).show(); finish() }
            } catch (e: Exception) {
                runOnUiThread { bar.visibility = View.GONE; info.text = Drop.explain(e); retry.visibility = View.VISIBLE }
            }
            runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }.start()
    }

    companion object {
        fun start(a: Activity, text: String, uris: List<Uri>) {
            val i = Intent(a, OwnActivity::class.java).putExtra("text", text)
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
