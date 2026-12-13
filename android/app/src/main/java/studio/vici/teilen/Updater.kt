package studio.vici.teilen

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-App-Update ohne Play Store: lädt APK + Versionsnummer vom GitHub-Release "aktuell"
 * (dieselbe Build-Nummer, die CI schon als versionCode einbaut). Android erlaubt keiner
 * normalen App, sich selbst ohne Nutzer-Bestätigung zu installieren – der Installer-Dialog
 * erscheint also einmal kurz, das Herunterladen passiert aber komplett automatisch.
 */
object Updater {
    private const val BASE = "https://github.com/karlgrehn/Link/releases/download/aktuell/"
    const val PROVIDER_URI = "content://studio.vici.teilen.updateprovider/update.apk"

    /** null = keine Verbindung oder Antwort nicht lesbar. */
    fun remoteVersion(): Int? {
        return try {
            val c = URL(BASE + "version.txt").openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 15000
            val code = c.responseCode
            if (code != 200) { c.disconnect(); return null }
            val txt = c.inputStream.bufferedReader().use { it.readText() }.trim()
            c.disconnect()
            txt.toIntOrNull()
        } catch (e: Exception) { null }
    }

    /** Lädt die APK in den privaten App-Speicher. onProgress bekommt 0f..1f (nur wenn Server Content-Length schickt). */
    fun download(context: Context, onProgress: (Float) -> Unit): Boolean {
        return try {
            val c = URL(BASE + "linked.apk").openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000
            val code = c.responseCode
            if (code != 200) { c.disconnect(); return false }
            val total = c.contentLength
            val dest = File(context.filesDir, "update.apk")
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(8192)
                    var got = 0
                    var n: Int
                    while (input.read(buf).also { n = it } >= 0) {
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0) onProgress(got.toFloat() / total)
                    }
                }
            }
            c.disconnect()
            true
        } catch (e: Exception) { false }
    }

    fun canInstall(activity: Activity): Boolean = activity.packageManager.canRequestPackageInstalls()

    fun requestInstallPermission(activity: Activity) {
        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName)))
    }

    /** Öffnet den System-Installer mit der heruntergeladenen APK. Nutzer muss noch "Installieren" antippen. */
    fun install(activity: Activity) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(PROVIDER_URI), "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(intent)
    }
}
