package studio.vici.teilen

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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

    fun save(c: Context, text: String) {
        val n = saveText(c, text)
        Toast.makeText(c, if (n != null) "Gespeichert: $n" else "Speichern fehlgeschlagen", Toast.LENGTH_LONG).show()
    }
}
