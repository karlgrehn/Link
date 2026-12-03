package studio.vici.teilen

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import studio.vici.teilen.Ui.add

class MainActivity : Activity() {
    private enum class Screen { SETUP, HOME, SETTINGS }

    private var screen = Screen.SETUP
    private var statusView: TextView? = null
    private var listBox: LinearLayout? = null
    private var draft = ""
    private var homeInput: EditText? = null
    private var newKey: ByteArray? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        screen = if (Store.keyBytes(this) != null) Screen.HOME else Screen.SETUP
        if (screen == Screen.HOME) SyncService.start(this)
        render()
    }

    override fun onResume() {
        super.onResume()
        Bus.visible = true
        Bus.listener = { refresh() }
        if (screen == Screen.HOME) SyncService.start(this)
        if (screen == Screen.SETTINGS) render()
        refresh()
    }

    /** Kommt man per Kurzbefehl (z. B. doppelt auf die Seitentaste) hierher, liegt der Text meist schon in der Zwischenablage. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val input = homeInput
        if (!hasFocus || screen != Screen.HOME || input == null || input.text.isNotEmpty()) return
        try {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && t.length <= 200_000) { input.setText(t); input.setSelection(t.length) }
        } catch (e: Exception) { /* Zwischenablage nicht lesbar */ }
    }

    override fun onPause() {
        Bus.visible = false
        Bus.listener = null
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (screen == Screen.SETTINGS) { screen = Screen.HOME; render() } else super.onBackPressed()
    }

    private fun refresh() {
        statusView?.let {
            it.text = when (Bus.status) { Status.ON -> "Verbunden"; Status.CONNECTING -> "Verbinde"; Status.OFF -> "Getrennt" }
        }
        listBox?.let { fillList(it) }
    }

    private fun render() {
        statusView = null; listBox = null
        when (screen) {
            Screen.SETUP -> setContentView(setupView())
            Screen.HOME -> setContentView(homeView())
            Screen.SETTINGS -> setContentView(settingsView())
        }
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 5 && resultCode == RESULT_OK) {
            Core.parseKey(data?.getStringExtra("key") ?: "")?.let { startWith(it) }
        }
    }

    private fun startWith(key: ByteArray) {
        Store.setKey(this, key)
        screen = Screen.HOME
        SyncService.start(this)
        render()
    }

    // ---------- Einrichten ----------
    private fun setupView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Link", 40, bold = true))
        col.add(Ui.text(this, "Gerät verbinden", 24, bold = true), 24)
        col.add(Ui.text(this, "Alle Geräte mit demselben Schlüssel tauschen Text und Links aus. Der Server sieht nur verschlüsselte Daten.", 16, muted = true), 8)

        val gen = newKey
        if (gen == null) {
            col.add(Ui.button(this, "Neuen Schlüssel erzeugen", false) { newKey = Core.generateKey(); render() }, 24)
        } else {
            val text = Core.keyText(gen)
            col.add(Ui.qr(this, text), 24)
            col.add(Ui.text(this, "Scanne den QR-Code auf dem nächsten Gerät oder tippe den Schlüssel ab.", 16, muted = true), 16)
            col.add(Ui.box(this, Ui.text(this, text, 24, mono = true)), 16)
            col.add(Ui.text(this, "Trag diesen Schlüssel auf jedem weiteren Gerät ein. Wer ihn kennt, liest alles mit. Speichere ihn jetzt, danach findest du ihn nur unter Einstellungen.", 16, muted = true), 16)
            col.add(Ui.button(this, "Kopieren", false) { Ui.copy(this, text) }, 16)
            col.add(Ui.button(this, "Weiter", true) { newKey = null; startWith(gen) }, 8)
        }

        col.add(Ui.text(this, "Schlüssel von einem anderen Gerät", 16), 40)
        col.add(Ui.button(this, "QR-Code scannen", true) {
            startActivityForResult(Intent(this, ScanActivity::class.java), 5)
        }, 8)
        val input = Ui.field(this, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", 1, caps = true)
        col.add(input, 16)
        col.add(Ui.button(this, "Aus Zwischenablage einfügen", false) {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""
            input.setText(t)
        }, 8)
        val err = Ui.text(this, "Der Schlüssel stimmt nicht. Prüfe die Eingabe.", 12, muted = true)
        err.visibility = View.GONE
        col.add(err, 8)
        col.add(Ui.button(this, "Verbinden", false) {
            val k = Core.parseKey(input.text.toString())
            if (k == null) err.visibility = View.VISIBLE else startWith(k)
        }, 8)
        return root
    }

    // ---------- Start ----------
    private fun homeView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Link", 40, bold = true))
        val st = Ui.text(this, "", 16, muted = true)
        statusView = st
        col.add(st, 8)

        val input = Ui.field(this, "Text oder Link einfügen", 4)
        homeInput = input
        input.setText(draft)
        col.add(input, 24)
        val info = Ui.text(this, "", 12, muted = true)
        col.add(Ui.button(this, "An alle Geräte senden", true) {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) sendText(t, input, info)
        }, 16)
        col.add(info, 8)

        col.add(Ui.text(this, "Empfangen", 24, bold = true), 40)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox = box
        col.add(box, 8)

        col.add(Ui.link(this, "Einstellungen") { draft = input.text.toString(); screen = Screen.SETTINGS; render() }, 24)
        return root
    }

    private fun sendText(t: String, input: EditText, info: TextView) {
        val keys = Store.keys(this) ?: return
        val dev = Store.device(this)
        info.text = "Sende"
        Thread {
            val ok = try {
                val plain = JSONObject().put("v", 1).put("t", "text").put("d", t)
                    .put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                Api.send(keys.token, dev, Core.encrypt(keys.aes, plain))
            } catch (e: Exception) { false }
            runOnUiThread {
                if (ok) { input.setText(""); draft = ""; info.text = "Gesendet" } else info.text = "Senden fehlgeschlagen"
            }
        }.start()
    }

    private fun fillList(box: LinearLayout) {
        box.removeAllViews()
        val items = Store.items(this)
        if (items.isEmpty()) {
            box.add(Ui.text(this, "Noch nichts empfangen.", 16, muted = true))
            return
        }
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMANY)
        for (it in items) {
            box.add(Ui.divider(this), 0)
            (box.getChildAt(box.childCount - 1)).layoutParams.height = Ui.dp(this, 1)
            box.add(Ui.text(this, it.text, 16), 16)
            val meta = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
            meta.add(Ui.text(this, "${it.from} · ${fmt.format(java.util.Date(it.ts))}", 12, muted = true), 0, row = true)
            meta.addView(Ui.button(this, "Kopieren", false) { Ui.copy(this, it.text) })
            box.add(meta, 8)
            box.add(View(this), 0)
            (box.getChildAt(box.childCount - 1)).layoutParams.height = Ui.dp(this, 16)
        }
    }

    // ---------- Einstellungen ----------
    private fun settingsView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Einstellungen", 40, bold = true))
        col.add(Ui.text(this, "Damit sich Link auf neue Daten sofort öffnet, braucht die App diese drei Freigaben.", 16, muted = true), 8)

        val nm = getSystemService(NotificationManager::class.java)
        val notifOn = nm.areNotificationsEnabled()
        col.add(row("Benachrichtigungen", notifOn) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }, 24)
        col.add(row("Über anderen Apps einblenden", Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, 0)
        val pm = getSystemService(PowerManager::class.java)
        col.add(row("Akku-Optimierung aus", pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }, 0)

        col.add(Ui.text(this, "Kurzbefehl", 24, bold = true), 40)
        col.add(Ui.text(this, shortcutHelp(), 16, muted = true), 8)
        col.add(Ui.button(this, "Einstellungen öffnen", false) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e: Exception) { }
        }, 16)

        col.add(Ui.text(this, "Schlüssel", 24, bold = true), 40)
        val keyText = Ui.text(this, "", 24, mono = true)
        val keyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        keyBox.add(Ui.box(this, keyText))
        col.add(Ui.button(this, "Schlüssel anzeigen", false) {
            val kb = Store.keyBytes(this)
            if (kb != null) {
                val t = Core.keyText(kb)
                keyText.text = t
                if (keyBox.childCount == 1) keyBox.addView(Ui.qr(this, t), 0)
                keyBox.visibility = View.VISIBLE
            }
        }, 16)
        col.add(keyBox, 16)
        col.add(Ui.button(this, "Schlüssel kopieren", false) {
            Store.keyBytes(this)?.let { Ui.copy(this, Core.keyText(it)) }
        }, 8)

        col.add(Ui.button(this, "Abmelden", false) {
            SyncService.stop(this)
            Store.clear(this)
            newKey = null
            screen = Screen.SETUP
            render()
        }, 40)
        col.add(Ui.link(this, "Zurück") { screen = Screen.HOME; render() }, 8)
        return root
    }

    /** Android erlaubt Apps nicht, die Seitentaste selbst zu belegen. Wir können nur den Weg dorthin zeigen. */
    private fun shortcutHelp(): String {
        val head = "Damit Link sich beim zweimaligen Drücken der Aus-Taste öffnet, musst du das in den Systemeinstellungen selbst festlegen. Eine App kann das nicht für dich tun. Der Text aus der Zwischenablage steht beim Öffnen schon im Feld. "
        return if (Build.MANUFACTURER.equals("samsung", true))
            head + "Auf Samsung: Einstellungen, Erweiterte Funktionen, Seitentaste, Doppelt drücken, Apps, dann Link wählen."
        else
            head + "Viele Hersteller erlauben bei der Aus-Taste nur feste Ziele wie die Kamera. Such in den Einstellungen nach Seitentaste, Ein-/Aus-Taste oder Tastenkürzel. Gibt es dort keine freie App-Auswahl, hilft ein Eintrag von Link im Teilen-Menü."
    }

    private fun row(label: String, on: Boolean, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            minimumHeight = Ui.dp(this@MainActivity, 56)
            isClickable = true
            setOnClickListener { onClick() }
        }
        r.add(Ui.text(this, label, 16), 0, row = true)
        r.addView(Ui.text(this, if (on) "An" else "Aus", 16, bold = on, muted = !on))
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(Ui.divider(this), LinearLayout.LayoutParams(-1, Ui.dp(this, 1)))
        wrap.addView(r, LinearLayout.LayoutParams(-1, -2))
        return wrap
    }
}
