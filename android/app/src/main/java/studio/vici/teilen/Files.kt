package studio.vici.teilen

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import java.io.File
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

    fun save(c: Context, text: String) {
        val n = saveText(c, text)
        Toast.makeText(c, if (n != null) "Gespeichert: $n" else "Speichern fehlgeschlagen", Toast.LENGTH_LONG).show()
    }
}
