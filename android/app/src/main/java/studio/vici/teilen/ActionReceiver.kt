package studio.vici.teilen

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Schaltflächen in der Benachrichtigung: Kopieren, Speichern, Öffnen. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = intent.getStringExtra("text") ?: return
        when (intent.action) {
            "link.COPY" -> Ui.copy(context, text)
            "link.SAVE" -> Files.save(context, text)
            "link.OPEN" -> {
                if (Drop.parseUrl(text) != null) {
                    try { context.startActivity(Intent(context, DropActivity::class.java).putExtra("url", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                    context.getSystemService(NotificationManager::class.java).cancel(2)
                    return
                }
                val url = Regex("https?://\\S+").find(text)?.value ?: return
                try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
            }
        }
        context.getSystemService(NotificationManager::class.java).cancel(2)
    }
}
