package studio.vici.teilen

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Hält die Verbindung zum Server offen und zeigt neue Einträge sofort an. */
class SyncService : Service() {
    @Volatile private var running = false
    @Volatile private var conn: HttpURLConnection? = null
    @Volatile private var backoff = 1000L
    private val lock = Object()
    private var thread: Thread? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var lastNet: Network? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("sync", "Verbindung", NotificationManager.IMPORTANCE_MIN)
        )
        nm.createNotificationChannel(
            NotificationChannel("incoming", "Neue Einträge", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notification.Builder(this, "sync")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Linked ist bereit")
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } else {
            startForeground(1, n)
        }
        if (Store.keys(this) == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            registerNetwork()
            thread = Thread { loop() }.also { it.isDaemon = true; it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        netCb?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (e: Exception) { } }
        nudge()
        Bus.set(Status.OFF)
        super.onDestroy()
    }

    private fun registerNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val changed = lastNet != null && lastNet != network
                lastNet = network
                if (changed || Bus.status != Status.ON) nudge()
            }

            override fun onLost(network: Network) {
                if (lastNet == network) lastNet = null
            }
        }
        netCb = cb
        try { cm.registerDefaultNetworkCallback(cb) } catch (e: Exception) { }
    }

    private fun nudge() {
        synchronized(lock) { lock.notifyAll() }
        try { conn?.disconnect() } catch (e: Exception) { }
    }

    private fun loop() {
        while (running) {
            val keys = Store.keys(this)
            if (keys == null) { stopSelf(); return }
            try {
                Bus.set(Status.CONNECTING)
                val c = URL("${Api.base}/v1/stream?since=${Store.since(this)}").openConnection() as HttpURLConnection
                conn = c
                c.setRequestProperty("Authorization", "Bearer ${keys.token}")
                c.setRequestProperty("Accept", "text/event-stream")
                c.connectTimeout = 15000
                c.readTimeout = 70000
                if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
                c.inputStream.bufferedReader().use { r ->
                    var event = "message"
                    var data: String? = null
                    while (running) {
                        val line = r.readLine() ?: break
                        when {
                            line.isEmpty() -> {
                                val d = data
                                if (d != null) handle(event, d, keys)
                                event = "message"
                                data = null
                            }
                            line.startsWith("event:") -> event = line.substring(6).trim()
                            line.startsWith("data:") -> data = line.substring(5).trim()
                        }
                    }
                }
            } catch (e: Exception) {
                // Verbindung weg: unten neu aufbauen
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
                conn = null
            }
            if (!running) break
            Bus.set(Status.OFF)
            synchronized(lock) { try { lock.wait(backoff) } catch (e: InterruptedException) { } }
            backoff = minOf(backoff * 2, 15000L)
        }
    }

    private fun handle(event: String, data: String, keys: Keys) {
        val j = JSONObject(data)
        if (event == "hello") {
            if (Store.since(this) == "latest") Store.setSince(this, j.getLong("cursor").toString())
            backoff = 1000L
            Bus.set(Status.ON)
            return
        }
        if (event == "live") return // Diktat-Vorschau ist nur für den Computer
        Store.setSince(this, j.getLong("id").toString())
        if (j.getString("s") == Store.device(this)) return
        val plain = try { JSONObject(Core.decrypt(keys.aes, j.getString("b"))) } catch (e: Exception) { return }
        val text = plain.optString("d")
        if (text.isEmpty() || plain.optString("t") == "live") return
        val item = Item(text, plain.optString("n", "Gerät"), plain.optLong("ts", System.currentTimeMillis()))
        Store.addItem(this, item)
        Bus.fire()
        val old = System.currentTimeMillis() - item.ts > 10 * 60_000L
        present(item, quiet = old)
    }

    private fun present(item: Item, quiet: Boolean) {
        val i = Intent(this, ReceiveActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra("text", item.text)
            .putExtra("from", item.from)
        val pi = PendingIntent.getActivity(
            this, 2, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = Notification.Builder(this, "incoming")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Von ${item.from}")
            .setContentText(item.text.take(120))
            .setStyle(Notification.BigTextStyle().bigText(item.text.take(500)))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(
                Notification.Builder(this, "incoming").setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle("Neuer Eintrag von ${item.from}").build()
            )
        fun act(action: String, label: String, req: Int): Notification.Action = Notification.Action.Builder(
            null, label,
            PendingIntent.getBroadcast(this, req, Intent(this, ActionReceiver::class.java).setAction(action).putExtra("text", item.text), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        ).build()
        b.addAction(act("link.COPY", "Kopieren", 10))
        b.addAction(act("link.SAVE", "Speichern", 11))
        if (Regex("https?://\\S+").containsMatchIn(item.text)) b.addAction(act("link.OPEN", "Öffnen", 12))
        if (Store.flag(this, "autocopy", false)) {
            try { (getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Linked", item.text)) } catch (e: Exception) { }
        }
        val popup = Store.flag(this, "autoopen", true)
        if (!quiet && popup) b.setFullScreenIntent(pi, true)
        getSystemService(NotificationManager::class.java).notify(2, b.build())
        if (!quiet && popup && (Settings.canDrawOverlays(this) || Bus.visible)) {
            try { startActivity(i) } catch (e: Exception) { }
        }
    }

    companion object {
        fun start(c: Context) {
            try { c.startForegroundService(Intent(c, SyncService::class.java)) } catch (e: Exception) { }
        }

        fun stop(c: Context) { c.stopService(Intent(c, SyncService::class.java)) }
    }
}
