package studio.vici.teilen

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Files {
    /** Speichert Text als .txt im Download-Ordner. Gibt den Dateinamen zurück oder null. */
    fun saveText(c: Context, text: String): String? {
        val name = "Linked-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.GERMANY).format(Date()) + ".txt"
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: return null
                c.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            } else {
                val dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return null
                File(dir, name).writeText(text)
            }
            name
        } catch (e: Exception) { null }
    }

    /** Ziel im Download-Ordner. Ab Android 10 bleibt die Datei unsichtbar, bis [done] sie freigibt. */
    class Target(private val c: Context, name: String, mime: String) {
        val uri: Uri?
        private val file: File?
        init {
            if (Build.VERSION.SDK_INT >= 29) {
                val v = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                file = null
            } else {
                uri = null
                val dir = c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                var f = File(dir, name)
                var n = 1
                while (f.exists()) f = File(dir, "${n++}-$name")
                file = f
            }
        }
        fun stream(): OutputStream =
            file?.outputStream() ?: c.contentResolver.openOutputStream(uri!!) ?: throw java.io.IOException("Download-Ordner")
        fun done() {
            if (uri != null) c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        }
        fun drop() { if (uri != null) c.contentResolver.delete(uri, null, null) else file?.delete() }
    }

    /** „Laden“, dann Fortschritt, dann „Öffnen“. load schreibt die Datei in den Strom und läuft nicht auf dem Haupt-Thread. */
    fun loadButton(a: Activity, name: String, mime: String, color: Int, say: (String) -> Unit, load: (OutputStream, (Float) -> Unit) -> Unit): TextView {
        var saved: Uri? = null
        lateinit var b: TextView
        b = Ui.action(a, 0, "Laden", color) {
            saved?.let { u ->
                try { a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                catch (e: Exception) { say("Keine App kann diese Datei öffnen. Sie liegt in Downloads.") }
                return@action
            }
            b.isEnabled = false
            Thread {
                var t: Target? = null
                val err = try {
                    t = Target(a, name, mime)
                    t.stream().use { o -> load(o) { x -> a.runOnUiThread { b.text = "${(x * 100).toInt()} %" } } }
                    t.done(); null
                } catch (e: Exception) { try { t?.drop() } catch (x: Exception) { }; e }
                a.runOnUiThread {
                    b.isEnabled = true
                    if (err == null) { saved = t?.uri; b.text = if (saved != null) "Öffnen" else "Gespeichert"; say("Gespeichert in Downloads") }
                    else { b.text = "Nochmal"; say(if ((err as? Drop.Fail)?.code == "gone") "Die Datei ist nicht mehr da." else Drop.explain(err)) }
                }
            }.start()
        }
        return b
    }

    fun save(c: Context, text: String) {
        val n = saveText(c, text)
        Toast.makeText(c, if (n != null) "Gespeichert: $n" else "Speichern fehlgeschlagen", Toast.LENGTH_LONG).show()
    }
}
