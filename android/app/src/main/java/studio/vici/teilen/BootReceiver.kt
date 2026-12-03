package studio.vici.teilen

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Store.keyBytes(context) != null) {
            try { context.startForegroundService(Intent(context, SyncService::class.java)) } catch (e: Exception) { }
        }
    }
}
