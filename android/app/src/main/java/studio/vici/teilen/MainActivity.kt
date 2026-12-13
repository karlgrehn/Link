package studio.vici.teilen

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import studio.vici.teilen.Ui.add

class MainActivity : Activity() {
    private enum class Screen { INTRO, LOGIN, VERIFY, RESET, HOME, SETTINGS, LOCK }

    private var screen = Screen.INTRO
    private var preLockScreen = Screen.HOME
    private var bioUnlocked = false
    private var statusView: TextView? = null
    private var listBox: LinearLayout? = null
    private var draft = ""
    private var homeInput: EditText? = null
    private var email = ""
    private var pw = ""
    private var signup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        screen = when {
            Store.keyBytes(this) != null -> Screen.HOME
            Store.seenIntro(this) -> Screen.LOGIN
            else -> Screen.INTRO
        }
        if (screen == Screen.HOME) SyncService.start(this)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (needsUnlock()) {
            preLockScreen = screen
            screen = Screen.LOCK
            render()
            requestUnlock()
            return
        }
        resumeBody()
    }

    private fun resumeBody() {
        Bus.visible = true
        Bus.listener = { refresh() }
        if (screen == Screen.HOME) SyncService.start(this)
        if (screen == Screen.SETTINGS) render()
        refresh()
    }

    private fun needsUnlock(): Boolean =
        (screen == Screen.HOME || screen == Screen.SETTINGS) && Store.flag(this, "biolock", false) && !bioUnlocked && Biometric.available(this)

    private fun requestUnlock() {
        Biometric.prompt(this) { ok ->
            if (ok) { bioUnlocked = true; screen = preLockScreen; render(); resumeBody() }
        }
    }

    /** Kommt man über Kachel oder Kurzbefehl hierher, liegt der Text meist schon in der Zwischenablage. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        val input = homeInput
        if (!hasFocus || screen != Screen.HOME || input == null || input.text.isNotEmpty()) return
        try {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (t.isNotEmpty() && t.length <= 200_000) { input.setText(t); input.setSelection(t.length) }
        } catch (e: Exception) { }
    }

    override fun onPause() {
        Bus.visible = false
        Bus.listener = null
        bioUnlocked = false
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            Screen.SETTINGS -> { screen = Screen.HOME; render() }
            Screen.VERIFY, Screen.RESET -> { screen = Screen.LOGIN; render() }
            Screen.LOGIN -> { screen = Screen.INTRO; render() }
            else -> super.onBackPressed()
        }
    }

    private fun refresh() {
        statusView?.let {
            it.text = when (Bus.status) { Status.ON -> "Verbunden"; Status.CONNECTING -> "Verbinde"; Status.OFF -> "Getrennt" } +
                "  ·  " + Store.email(this)
        }
        listBox?.let { fillList(it) }
    }

    private fun render() {
        statusView = null; listBox = null; homeInput = null
        setContentView(when (screen) {
            Screen.INTRO -> introView()
            Screen.LOGIN -> loginView()
            Screen.VERIFY -> codeView(false)
            Screen.RESET -> codeView(true)
            Screen.HOME -> homeView()
            Screen.SETTINGS -> settingsView()
            Screen.LOCK -> lockView()
        })
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 5 && resultCode == RESULT_OK) openDrop(data?.getStringExtra("key") ?: "")
        if (requestCode == 6 && resultCode == RESULT_OK) pairFromScan(data?.getStringExtra("key") ?: "")
    }

    /** QR-Code aus den Einstellungen des Zweitgeräts: Konto-Schlüssel direkt übernehmen, ohne E-Mail/Passwort. */
    private fun pairFromScan(text: String) {
        val key = Core.parseKey(text)
        if (key == null) {
            Toast.makeText(this, "Das ist kein gültiger Konto-Code.", Toast.LENGTH_LONG).show()
            return
        }
        Store.setKey(this, key)
        enterHome()
    }

    /** QR-Code aus „In der Nähe teilen“: Adresse …/link/d#ID.SCHLÜSSEL */
    private fun openDrop(url: String) {
        val m = Regex("/link/d#([A-Za-z0-9_-]{16})\\.([A-Za-z0-9_-]{43})").find(url) ?: return
        Toast.makeText(this, "Hole Daten", Toast.LENGTH_SHORT).show()
        Thread {
            val text = try {
                val blob = Api.dropGet(m.groupValues[1])
                if (blob == null) null else JSONObject(Core.decrypt(Core.unb64u(m.groupValues[2]), blob)).optString("d")
            } catch (e: Exception) { null }
            runOnUiThread {
                if (text.isNullOrEmpty()) Toast.makeText(this, "Der Code ist abgelaufen oder ungültig.", Toast.LENGTH_LONG).show()
                else startActivity(Intent(this, ReceiveActivity::class.java).putExtra("text", text).putExtra("from", "QR-Code"))
            }
        }.start()
    }

    // ---------- Einführung ----------
    private fun introView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Linked", 40, bold = true))
        col.add(Ui.text(this, "Text und Links von einem Gerät aufs andere. Ohne Umweg.", 24, bold = true), 24)
        val points = listOf(
            "Teilen" to "Im Teilen-Menü Linked wählen. Alle deine Geräte bekommen es sofort.",
            "Empfangen" to "Auf dem Computer öffnet sich ein Fenster zum Kopieren oder Speichern.",
            "Sprechen" to "Diktiere am Handy. Der Text erscheint live am Computer.",
            "In der Nähe" to "Mit einem QR-Code gibst du Text an Leute weiter, die Linked nicht haben.",
        )
        for ((h, t) in points) {
            col.add(Ui.divider(this), 16); (col.getChildAt(col.childCount - 1)).layoutParams.height = Ui.dp(this, 1)
            col.add(Ui.text(this, h, 16, bold = true), 16)
            col.add(Ui.text(this, t, 16, muted = true), 4)
        }
        col.add(Ui.text(this, "Du meldest dich mit demselben Konto an wie in Silence und den anderen Apps von vici.studios. Auf dem Computer nutzt du Linked mit demselben Konto. Alles wird nach 12 Stunden gelöscht.", 16), 32)
        col.add(Ui.button(this, "Weiter", true) { Store.setSeenIntro(this); screen = Screen.LOGIN; render() }, 24)
        return root
    }

    // ---------- Anmelden ----------
    private fun loginView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Linked", 40, bold = true))
        col.add(Ui.text(this, if (signup) "Konto erstellen" else "Anmelden", 24, bold = true), 24)
        col.add(Ui.text(this, "Dasselbe Konto wie in Silence.", 16, muted = true), 8)
        val em = Ui.field(this, "E-Mail", 1, kind = "email"); em.setText(email)
        val pwf = Ui.field(this, "Passwort", 1, kind = "password")
        col.add(em, 24); col.add(pwf, 8)
        val err = Ui.text(this, "", 12, muted = true)
        col.add(err, 8)
        lateinit var go: TextView
        go = Ui.button(this, if (signup) "Konto erstellen" else "Anmelden", true) {
            email = em.text.toString().trim(); pw = pwf.text.toString()
            if (!email.contains("@") || pw.length < 8) { err.text = "Bitte gültige E-Mail und mindestens 8 Zeichen Passwort."; return@button }
            go.isEnabled = false; err.text = "Einen Moment"
            val done: (Boolean, String) -> Unit = { ok, msg ->
                go.isEnabled = true
                when {
                    ok && msg == "verify" -> { screen = Screen.VERIFY; render() }
                    ok -> enterHome()
                    msg == "verify" -> { screen = Screen.VERIFY; render() }
                    else -> err.text = msg
                }
            }
            if (signup) Auth.signUp(email, pw, done) else Auth.signIn(this, email, pw, done)
        }
        col.add(go, 16)
        col.add(Ui.link(this, if (signup) "Ich habe schon ein Konto" else "Neues Konto erstellen") { signup = !signup; email = em.text.toString(); render() }, 8)
        if (!signup) col.add(Ui.link(this, "Passwort vergessen") {
            email = em.text.toString().trim()
            if (!email.contains("@")) { err.text = "Trag oben deine E-Mail ein."; return@link }
            Auth.resend(email, "forget-password") { ok, m -> if (ok) { screen = Screen.RESET; render() } else err.text = m }
        }, 0)
        if (!signup) col.add(Ui.link(this, "Mit QR-Code anmelden") {
            startActivityForResult(Intent(this, ScanActivity::class.java), 6)
        }, 0)
        if (!signup) {
            val pairBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            val pairCode = Ui.field(this, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", 1)
            pairBox.add(Ui.text(this, "Öffne Linked auf dem anderen Gerät bei \"Gerät verbinden\" und trag diesen Code hier ein.", 12, muted = true), 8)
            pairBox.add(pairCode, 8)
            pairBox.add(Ui.button(this, "Anmelden", false) { pairFromScan(pairCode.text.toString()) }, 8)
            col.add(Ui.link(this, "Mit Code von anderem Gerät anmelden") {
                pairBox.visibility = if (pairBox.visibility == View.GONE) View.VISIBLE else View.GONE
            }, 0)
            col.add(pairBox, 0)
        }
        return root
    }

    private fun codeView(reset: Boolean): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Code eingeben", 24, bold = true))
        col.add(Ui.text(this, "Wir haben einen 6-stelligen Code an $email geschickt.", 16, muted = true), 8)
        val code = Ui.field(this, "Code", 1, kind = "number")
        col.add(code, 24)
        val npw = Ui.field(this, "Neues Passwort", 1, kind = "password")
        if (reset) col.add(npw, 8)
        val err = Ui.text(this, "", 12, muted = true)
        col.add(err, 8)
        lateinit var go: TextView
        go = Ui.button(this, "Bestätigen", true) {
            go.isEnabled = false; err.text = "Einen Moment"
            val done: (Boolean, String) -> Unit = { ok, msg -> go.isEnabled = true; if (ok) enterHome() else err.text = msg }
            if (reset) Auth.reset(this, email, code.text.toString(), npw.text.toString(), done)
            else Auth.verify(this, email, pw, code.text.toString(), done)
        }
        col.add(go, 16)
        col.add(Ui.link(this, "Code erneut senden") {
            Auth.resend(email, if (reset) "forget-password" else "email-verification") { ok, m -> err.text = if (ok) "Gesendet." else m }
        }, 8)
        col.add(Ui.link(this, "Zurück") { screen = Screen.LOGIN; render() }, 0)
        return root
    }

    private fun enterHome() {
        pw = ""
        screen = Screen.HOME
        SyncService.start(this)
        render()
    }

    // ---------- Start ----------
    private fun lockView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Linked", 40, bold = true))
        col.add(Ui.text(this, "Gesperrt. Entsperre mit Fingerabdruck oder Gesichtserkennung.", 16, muted = true), 16)
        col.add(Ui.button(this, "Entsperren", true) { requestUnlock() }, 24)
        return root
    }

    private fun homeView(): View {
        val (root, col) = Ui.page(this)
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        titleRow.addView(Ui.text(this, "Linked", 40, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(Ui.button(this, "+", false) { startActivity(Intent(this, PairActivity::class.java)) })
        col.add(titleRow)
        val st = Ui.text(this, "", 12, muted = true)
        statusView = st
        col.add(st, 8)
        col.add(Ui.text(this, "Melde dich am Computer mit demselben Konto an. Dann sind beide Geräte verbunden.", 16, muted = true), 16)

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
        col.add(Ui.pair(this,
            Ui.button(this, "Sprechen", false) { startActivity(Intent(this, VoiceActivity::class.java)) },
            Ui.button(this, "QR-Code", false) {
                val t = input.text.toString().trim()
                if (t.isEmpty()) info.text = "Schreib oben zuerst einen Text." else startActivity(Intent(this, QrActivity::class.java).putExtra("text", t))
            }), 8)
        col.add(Ui.link(this, "QR-Code von jemandem scannen") { startActivityForResult(Intent(this, ScanActivity::class.java), 5) }, 8)

        col.add(Ui.text(this, "Empfangen", 24, bold = true), 32)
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
            box.add(Ui.text(this, "${it.from} · ${fmt.format(java.util.Date(it.ts))}", 12, muted = true), 8)
            box.add(Ui.pair(this, Ui.button(this, "Kopieren", false) { Ui.copy(this, it.text) }, Ui.button(this, "Speichern", false) { Files.save(this, it.text) }), 8)
            box.add(View(this), 0)
            (box.getChildAt(box.childCount - 1)).layoutParams.height = Ui.dp(this, 16)
        }
    }

    // ---------- Einstellungen ----------
    private fun settingsView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Einstellungen", 40, bold = true))

        col.add(Ui.text(this, "Konto", 24, bold = true), 32)
        col.add(Ui.text(this, Store.email(this) + "\nGerät: " + Build.MODEL, 16, muted = true), 8)
        col.add(Ui.button(this, "Auf anderes Gerät übertragen", false) {
            startActivity(Intent(this, PairActivity::class.java))
        }, 16)
        if (Biometric.available(this)) {
            col.add(toggle("Mit Fingerabdruck/Gesichtserkennung entsperren", Store.flag(this, "biolock", false)) { Store.setFlag(this, "biolock", it) }, 8)
        }

        col.add(Ui.text(this, "Empfang", 24, bold = true), 32)
        col.add(toggle("Fenster automatisch öffnen", Store.flag(this, "autoopen", true)) { Store.setFlag(this, "autoopen", it) }, 8)
        col.add(toggle("Empfangenes automatisch kopieren", Store.flag(this, "autocopy", false)) { Store.setFlag(this, "autocopy", it) }, 0)
        col.add(Ui.text(this, "Alles, was du sendest, liegt höchstens 12 Stunden verschlüsselt auf dem Server.", 12, muted = true), 8)

        col.add(Ui.text(this, "Freigaben", 24, bold = true), 32)
        col.add(Ui.text(this, "Damit sich Linked bei neuen Daten sofort öffnet, braucht die App diese Freigaben.", 16, muted = true), 8)
        val nm = getSystemService(NotificationManager::class.java)
        col.add(row("Benachrichtigungen", nm.areNotificationsEnabled()) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }, 8)
        col.add(row("Über anderen Apps einblenden", Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }, 0)
        val pm = getSystemService(PowerManager::class.java)
        col.add(row("Akku-Optimierung aus", pm.isIgnoringBatteryOptimizations(packageName)) {
            try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
            catch (e: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }, 0)
        col.add(row("Mikrofon (Sprechen)", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }, 0)

        col.add(Ui.text(this, "Kurzbefehl", 24, bold = true), 32)
        col.add(Ui.text(this, shortcutHelp(), 16, muted = true), 8)
        if (Build.VERSION.SDK_INT >= 33) {
            col.add(Ui.button(this, "Kachel in Schnelleinstellungen", true) {
                try {
                    getSystemService(StatusBarManager::class.java).requestAddTileService(
                        ComponentName(this, LinkTile::class.java), "Linked", Icon.createWithResource(this, R.drawable.ic_stat), mainExecutor) { }
                } catch (e: Exception) { Toast.makeText(this, "Zieh die Schnelleinstellungen auf und füge die Kachel Linked über den Stift hinzu.", Toast.LENGTH_LONG).show() }
            }, 16)
        }
        col.add(Ui.button(this, "Systemeinstellungen öffnen", false) {
            try { startActivity(Intent(Settings.ACTION_SETTINGS)) } catch (e: Exception) { }
        }, 8)
        col.add(Ui.text(this, "Auf dem Computer ist es die Taste ^. Du änderst sie in den Einstellungen der Windows-App.", 12, muted = true), 8)

        col.add(Ui.text(this, "Update", 24, bold = true), 32)
        val updInfo = Ui.text(this, "Version ${BuildConfig.VERSION_CODE}", 16, muted = true)
        col.add(updInfo, 8)
        col.add(Ui.button(this, "Nach Update suchen", false) {
            updInfo.text = "Suche nach Update …"
            Thread {
                val remote = Updater.remoteVersion()
                runOnUiThread {
                    when {
                        remote == null -> updInfo.text = "Konnte nicht prüfen (keine Verbindung?)."
                        remote <= BuildConfig.VERSION_CODE -> updInfo.text = "Du hast schon die neueste Version."
                        !Updater.canInstall(this) -> {
                            updInfo.text = "Erlaube erst \"Apps installieren\" für Linked, dann nochmal versuchen."
                            Updater.requestInstallPermission(this)
                        }
                        else -> {
                            updInfo.text = "Lädt Update …"
                            Thread {
                                val ok = Updater.download(this) { p ->
                                    runOnUiThread { updInfo.text = "Lädt Update … ${(p * 100).toInt()} %" }
                                }
                                runOnUiThread {
                                    if (ok) { updInfo.text = "Installieren …"; Updater.install(this) }
                                    else updInfo.text = "Herunterladen fehlgeschlagen."
                                }
                            }.start()
                        }
                    }
                }
            }.start()
        }, 16)

        col.add(Ui.button(this, "Abmelden", false) {
            SyncService.stop(this)
            Store.clear(this)
            screen = Screen.LOGIN
            render()
        }, 40)
        col.add(Ui.link(this, "Zurück") { screen = Screen.HOME; render() }, 8)
        return root
    }

    /** Android erlaubt Apps nicht, die Seitentaste selbst zu belegen. Wir können nur den Weg dorthin zeigen. */
    private fun shortcutHelp(): String {
        val head = "Linked lässt sich am schnellsten über die Kachel in den Schnelleinstellungen starten. Die Seitentaste kann nur das System belegen, nicht eine App: "
        return if (Build.MANUFACTURER.equals("samsung", true))
            head + "Einstellungen, Erweiterte Funktionen, Seitentaste, Doppelt drücken, App öffnen, Linked wählen."
        else
            head + "Such in den Einstellungen nach Seitentaste, Ein-/Aus-Taste oder Tastenkürzel. Gibt es dort keine freie App-Auswahl, nimm die Kachel."
    }

    private fun toggle(label: String, on0: Boolean, onChange: (Boolean) -> Unit): View {
        var on = on0
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; minimumHeight = Ui.dp(this@MainActivity, 56); isClickable = true }
        r.add(Ui.text(this, label, 16), 0, row = true)
        val v = Ui.text(this, if (on) "An" else "Aus", 16, bold = on, muted = !on)
        r.addView(v)
        r.setOnClickListener { on = !on; v.text = if (on) "An" else "Aus"; v.typeface = Ui.text(this, "", 16, bold = on).typeface; onChange(on) }
        return wrap(r)
    }

    private fun wrap(r: View): View {
        val w = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        w.addView(Ui.divider(this), LinearLayout.LayoutParams(-1, Ui.dp(this, 1)))
        w.addView(r, LinearLayout.LayoutParams(-1, -2))
        return w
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
        return wrap(r)
    }
}
