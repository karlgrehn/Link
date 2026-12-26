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
    private enum class Screen { LOGIN, VERIFY, RESET, HOME, SETTINGS, LOCK }

    private var screen = Screen.LOGIN
    private var preLockScreen = Screen.HOME
    private var bioUnlocked = false
    private var statusView: TextView? = null
    private var listBox: LinearLayout? = null
    private var paint: (() -> Unit)? = null
    private var email = ""
    private var pw = ""
    private var signup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Drop.loadWords(this)
        // Ohne Konto geht es nach dem ersten Mal direkt auf die Startseite.
        screen = if (signedIn() || Store.seenIntro(this)) Screen.HOME else Screen.LOGIN
        connect()
        render()
        if (intent.clipData != null) screen = Screen.HOME // kommt aus dem Teilen-Menü
    }

    override fun onStart() { super.onStart(); Rooms.get(this).wake() }
    override fun onStop() { Rooms.pause(this); super.onStop() }

    private fun signedIn() = Store.keyBytes(this) != null

    /** Verbindung und Benachrichtigungen braucht nur, wer ein Konto hat. */
    private fun connect() {
        if (!signedIn()) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        SyncService.start(this)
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
        if (screen == Screen.LOGIN && Store.seenIntro(this) && !signedIn() && Rooms.get(this).used) { screen = Screen.HOME; render() }
        Rooms.listener = { paint?.invoke() }
        paint?.invoke()
        if (screen == Screen.HOME && signedIn()) SyncService.start(this)
        if (screen == Screen.SETTINGS) render()
        refresh()
    }

    private fun needsUnlock(): Boolean =
        (screen == Screen.HOME || screen == Screen.SETTINGS) && signedIn() && Store.flag(this, "biolock", false) && !bioUnlocked && Biometric.available(this)

    private fun requestUnlock() {
        Biometric.prompt(this) { ok ->
            if (ok) { bioUnlocked = true; screen = preLockScreen; render(); resumeBody() }
        }
    }

    override fun onPause() {
        Bus.visible = false
        Bus.listener = null
        Rooms.listener = null
        bioUnlocked = false
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            Screen.SETTINGS -> { screen = Screen.HOME; render() }
            Screen.VERIFY, Screen.RESET -> { screen = Screen.LOGIN; render() }
            Screen.LOGIN -> if (Store.seenIntro(this)) { screen = Screen.HOME; render() } else super.onBackPressed()
            else -> super.onBackPressed()
        }
    }

    private fun refresh() {
        statusView?.let {
            it.text = if (!signedIn()) "" else when (Bus.status) { Status.ON -> "Verbunden"; Status.CONNECTING -> "Verbinde"; Status.OFF -> "Getrennt" } +
                "  ·  " + Store.email(this)
        }
        listBox?.let { fillList(it) }
    }

    private fun render() {
        statusView = null; listBox = null; paint = null
        Ui.styleWindow(this, onField = screen == Screen.HOME)
        setContentView(when (screen) {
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
        if (requestCode == 5 && resultCode == RESULT_OK) {
            val t = data?.getStringExtra("key") ?: ""
            if (Drop.parseUrl(t) != null) { Rooms.open(this, t); if (screen == Screen.HOME) render() } else pairFromScan(t)
        }
        if (requestCode == 8 && resultCode == RESULT_OK && data != null) addFiles(this, OwnActivity.uris(data).ifEmpty { listOfNotNull(data.data) })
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

    // ---------- Anmelden ----------
    private fun loginView(): View {
        val (root, col) = Ui.page(this)
        col.add(brand(Ui.palette(this).accent, Ui.palette(this).text))
        col.add(Ui.text(this, "Teilen geht auch ohne Konto, mit einem Satz oder QR-Code.", 16, muted = true), 16)
        col.add(Ui.flow(this, Ui.pill(this, "Ohne Konto nutzen", Ui.palette(this).field, -1) { Store.setSeenIntro(this); screen = Screen.HOME; render() }), 16)
        col.add(Ui.text(this, if (signup) "Konto erstellen" else "Anmelden", 24, bold = true), 40)
        col.add(Ui.text(this, "Dann landet alles sofort auf deinen eigenen Geräten. Dasselbe Konto wie in Silence.", 16, muted = true), 8)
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
        col.add(Ui.flow(this, go), 16)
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
        col.add(Ui.flow(this, go), 16)
        col.add(Ui.link(this, "Code erneut senden") {
            Auth.resend(email, if (reset) "forget-password" else "email-verification") { ok, m -> err.text = if (ok) "Gesendet." else m }
        }, 8)
        col.add(Ui.link(this, "Zurück") { screen = Screen.LOGIN; render() }, 0)
        return root
    }

    private fun enterHome() {
        pw = ""
        Store.setSeenIntro(this)
        screen = Screen.HOME
        connect()
        render()
    }

    // ---------- Start ----------
    private fun lockView(): View {
        val (root, col) = Ui.page(this)
        col.add(brand(Ui.palette(this).accent, Ui.palette(this).text))
        col.add(Ui.text(this, "Gesperrt. Entsperre mit Fingerabdruck oder Gesichtserkennung.", 16, muted = true), 16)
        col.add(Ui.flow(this, Ui.button(this, "Entsperren", true) { requestUnlock() }), 24)
        return root
    }

    /** Logo und Name, wie im Kopf der Webseite. */
    private fun brand(mark: Int, color: Int): LinearLayout = LinearLayout(this).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@MainActivity, 48)
        addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_stat); setColorFilter(mark) }, LinearLayout.LayoutParams(Ui.dp(context, 28), Ui.dp(context, 28)))
        addView(Ui.text(context, "Linked", 24, bold = true).apply { setTextColor(color); setPadding(Ui.dp(context, 8), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun line(v: LinearLayout, color: Int, top: Int = 0) {
        v.add(Ui.divider(this), top)
        v.getChildAt(v.childCount - 1).apply { setBackgroundColor(color); layoutParams.height = Ui.dp(this@MainActivity, 1) }
    }
    private fun onChange(e: EditText, run: (String) -> Unit) = e.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) = run(s.toString())
    })

    /** Die gemeinsame Sitzung: oben auf der Farbe, was alle sehen und ändern, darunter Satz und Code zum Dazuholen. */
    private fun homeView(): View {
        val p = Ui.palette(this)
        val white = -1
        val (root, top, low) = Ui.fieldPage(this)
        fun white(t: String, size: Int = 16) = Ui.text(this, t, size).apply { setTextColor(white) }

        val head = brand(white, white)
        if (signedIn()) head.addView(Ui.iconButton(this, R.drawable.ic_add, "Gerät verbinden", white) { startActivity(Intent(this, PairActivity::class.java)) })
        head.addView(Ui.iconButton(this, R.drawable.ic_settings, "Einstellungen", white) { screen = Screen.SETTINGS; render() }.also {
            (it.layoutParams as? ViewGroup.MarginLayoutParams)?.rightMargin = -Ui.dp(this, 12)
        })
        top.add(head)
        val st = white("", 14)
        statusView = st
        if (signedIn()) top.add(st)
        top.add(white("Was hier steht, sehen alle verbundenen Geräte sofort. Jeder kann es ändern."), 16)
        val input = Ui.plainField(this, "Text eintippen oder Dateien wählen", white, 0xD9FFFFFF.toInt(), 4)
        top.add(input, 16)
        val fb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        top.add(fb, 8)
        val pick = Ui.action(this, R.drawable.ic_attach, "Dateien wählen", white) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 8)
        }
        // Einfügen nur auf Knopfdruck: Was in der Zwischenablage liegt, sähen sonst sofort alle Verbundenen.
        val paste = Ui.action(this, 0, "Einfügen", white) {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (t.isEmpty()) Toast.makeText(this, "Die Zwischenablage ist leer.", Toast.LENGTH_SHORT).show() else input.append(t)
        }
        val copy = Ui.action(this, R.drawable.ic_copy, "Kopieren", white) { Ui.copy(this, Rooms.get(this).state.d) }
        val open = Ui.action(this, 0, "Link öffnen", white) {
            webLink(Rooms.get(this).state.d)?.let { u -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { } }
        }
        top.add(Ui.flow(this, pick, paste, copy, open), 8)
        val info = white("", 14)
        if (signedIn()) top.add(Ui.flow(this,
            Ui.pill(this, "An meine Geräte", white, 0xFF141412.toInt()) { sendOwn(info) },
            Ui.action(this, R.drawable.ic_mic, "Sprechen", white) { startActivity(Intent(this, VoiceActivity::class.java)) }), 8)
        top.add(info, 12)

        // Dazuholen
        low.add(Ui.text(this, "Weiteres Gerät dazuholen", 24, bold = true))
        low.add(Ui.text(this, "Dort ${Drop.SITE.removePrefix("https://")} öffnen und diesen Satz eingeben:", 16, muted = true), 8)
        val sentence = Ui.text(this, "", 32, bold = true).apply { setTextIsSelectable(true) }
        low.add(sentence, 12)
        val langs = Drop.LANGS.map { l -> l to Ui.action(this, 0, if (l == "de") "Deutsch" else "Englisch", p.muted) { Rooms.setLang(this, l) } }
        low.add(Ui.flow(this, *langs.map { it.second }.toTypedArray()), 4)
        low.add(Ui.text(this, "Oder mit einem anderen Handy die Kamera auf den Code halten.", 16), 16)
        val qr = LinearLayout(this)
        low.add(qr, 12)
        low.add(Ui.flow(this, Ui.action(this, R.drawable.ic_share, "Link schicken", p.text) {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, Rooms.get(this).url), null))
        }), 8)

        // Dazukommen
        line(low, p.line, 24)
        low.add(Ui.text(this, "Zeigt ein anderes Gerät einen Satz?", 24, bold = true), 32)
        low.add(Ui.text(this, "Tippe sie hier ein oder scanne den Code. Dann seht ihr beide dasselbe.", 16, muted = true), 8)
        val phrase = Ui.plainField(this, "Hier den Satz eintippen", p.text, (p.muted and 0xFFFFFF) or 0xC0000000.toInt(), 1).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        low.add(phrase, 8)
        line(low, p.muted)
        val err = Ui.text(this, "", 14, muted = true)
        low.add(err, 8)
        onChange(phrase) { err.text = if (Drop.parseUrl(it) != null) "" else Drop.phraseHint(it) }
        fun joined() { phrase.setText(""); err.text = "" }
        low.add(Ui.flow(this,
            Ui.pill(this, "Verbinden", p.text, p.bg) {
                val t = phrase.text.toString()
                if (Rooms.open(this, t)) { joined(); return@pill }
                val (ok, why) = Drop.readPhrase(t)
                err.text = why ?: "Einen Moment"
                if (ok != null) Thread {
                    val (ref, e) = try { Drop.redeem(ok) to null } catch (e: Exception) { null to e }
                    runOnUiThread { if (ref != null) { Rooms.open(this, ref); joined() } else err.text = Drop.explain(e!!) }
                }.start()
            },
            Ui.action(this, R.drawable.ic_scan, "Code scannen", p.text) { startActivityForResult(Intent(this, ScanActivity::class.java), 5) }), 8)

        if (signedIn()) {
            low.add(Ui.text(this, "Zuletzt auf deinen Geräten", 16, bold = true), 40)
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            listBox = box
            low.add(box, 8)
        } else {
            line(low, p.line, 32)
            low.add(Ui.text(this, "Mit Konto landet alles sofort auf deinen eigenen Geräten.", 16, muted = true), 24)
            low.add(Ui.flow(this, Ui.action(this, R.drawable.ic_devices, "Anmelden", p.accent) { screen = Screen.LOGIN; render() }), 4)
        }
        line(low, p.line, 24)
        val back = Ui.action(this, 0, "Zur vorigen Sitzung", p.text) { Rooms.back(this) }
        low.add(Ui.flow(this, Ui.action(this, 0, "Neue Sitzung", p.text) { Rooms.fresh(this) }, back,
            Ui.action(this, R.drawable.ic_delete, "Alles löschen", p.text) {
                android.app.AlertDialog.Builder(this).setTitle("Für alle Geräte löschen?").setMessage("Text, Dateien, Satz und Link sind danach überall weg.")
                    .setNegativeButton("Abbrechen", null).setPositiveButton("Löschen") { _, _ ->
                        Rooms.get(this).wipe { e -> if (e == null) { Rooms.fresh(this, "Alles gelöscht. Hier ist eine neue Sitzung.") } else info.text = Drop.explain(e) }
                    }.show()
            }), 12)

        // Zeichnen: läuft bei jeder Änderung, auch von anderen Geräten
        var applying = false
        var drawn: Room? = null
        var rows = ""
        onChange(input) { if (!applying) Rooms.get(this).let { r -> if (r.loaded) r.setText(it); paint?.invoke() } }
        paint = {
            val r = Rooms.get(this)
            input.isEnabled = r.loaded
            if (input.text.toString() != r.state.d) {
                // Nur die geänderte Stelle ersetzen, dann bleibt der Cursor, wo er war.
                val e = Room.edit(input.text.toString(), r.state.d)
                applying = true; input.text.replace(e.s, e.e, e.text); applying = false
            }
            Drop.showPhrase(r.phrase).let { if (sentence.text.toString() != it) sentence.text = it }
            for ((l, v) in langs) v.setTextColor(if (l == Drop.lang(this)) p.accent else p.muted)
            if (drawn != null && drawn !== r) {
                // Andere Sitzung: oben zeigen, was darin steht. Mit Fokus im Wörterfeld bliebe die Seite unten stehen.
                currentFocus?.let { f -> getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(f.windowToken, 0); f.clearFocus() }
                root.post { root.scrollTo(0, 0) }
            }
            if (drawn !== r) { drawn = r; rows = ""; qr.removeAllViews(); qr.addView(Ui.qr(this, r.url, 176)) }
            paste.visibility = if (r.state.d.isEmpty()) View.VISIBLE else View.GONE
            copy.visibility = if (r.state.d.isEmpty()) View.GONE else View.VISIBLE
            open.visibility = if (webLink(r.state.d) == null) View.GONE else View.VISIBLE
            back.visibility = if (Rooms.hasBefore(this)) View.VISIBLE else View.GONE
            val now = (r.state.f.map { it.i } + r.uploads.map { "+" + it.i }).joinToString()
            if (now != rows) { rows = now; fillFiles(fb, r) }
            val size = r.uploads.sumOf { it.src.size }
            info.text = when {
                size > 0 || r.uploads.isNotEmpty() -> "Wird hochgeladen, ${(r.uploads.sumOf { (it.done * it.src.size).toDouble() } / maxOf(1L, size) * 100).toInt()} %"
                r.problem == "net" -> "Keine Verbindung. Dein Text bleibt hier und wird nachgereicht."
                r.problem != null -> Drop.explain(Drop.Fail(r.problem!!))
                !r.online -> "Wird verbunden"
                r.people > 1 -> "${r.people} Geräte verbunden. Änderungen sind sofort überall."
                Rooms.note.isNotEmpty() -> Rooms.note
                else -> "Bis jetzt ist nur dieses Gerät verbunden."
            }
        }
        paint?.invoke()
        return root
    }
    private fun webLink(t: String) = Regex("https?://\\S+").find(t)?.value

    private fun fillFiles(box: LinearLayout, r: Room) {
        box.removeAllViews()
        val white = -1
        fun remove(name: String, i: String) = Ui.iconButton(this, R.drawable.ic_close, "$name entfernen", white) { r.removeFile(i) }
        for (f in r.state.f) box.add(Ui.fileRow(this, f.n, f.s, white, LinearLayout(this).apply {
            addView(Files.loadButton(this@MainActivity, f.n, f.m, white, { m -> Toast.makeText(this@MainActivity, m, Toast.LENGTH_LONG).show() }) { o, on -> r.download(f, o, on) })
            addView(remove(f.n, f.i))
        }))
        for (u in r.uploads) box.add(Ui.fileRow(this, u.src.name, u.src.size, white, remove(u.src.name, u.i)))
    }

    /** Text direkt, Dateien als Link auf diese Sitzung an die eigenen Geräte. */
    private fun sendOwn(info: TextView) {
        val r = Rooms.get(this)
        if (r.state.d.isBlank() && r.state.f.isEmpty()) { info.text = if (r.uploads.isEmpty()) "Tipp etwas ein oder wähle eine Datei." else "Warte, bis alles hochgeladen ist."; return }
        r.flush()
        val what = r.state.f.let { if (it.size == 1) it[0].n else "${it.size} Dateien" }
        sendText(listOf(r.state.d.trim(), if (r.state.f.isEmpty()) "" else "$what: ${r.url}").filter { it.isNotEmpty() }.joinToString("\n"), info)
    }

    private fun sendText(t: String, info: TextView) {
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
                info.text = if (ok) "An deine Geräte gesendet" else "Senden fehlgeschlagen"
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
            box.add(Ui.text(this, it.text.replace(Regex(": https://\\S+/link/d#\\S+"), ""), 16), 16)
            box.add(Ui.text(this, "${it.from} · ${fmt.format(java.util.Date(it.ts))}", 12, muted = true), 8)
            val p = Ui.palette(this)
            val drop = Drop.parseUrl(it.text) != null
            box.add(Ui.flow(this,
                if (drop) Ui.action(this, R.drawable.ic_download, "Dateien holen", p.accent) { Rooms.open(this, it.text) }
                else Ui.action(this, R.drawable.ic_copy, "Kopieren", p.text) { Ui.copy(this, it.text) },
                Ui.action(this, 0, "Speichern", p.text) { Files.save(this, it.text) }.apply { visibility = if (drop) View.GONE else View.VISIBLE }), 4)
        }
    }

    // ---------- Einstellungen ----------
    private fun settingsView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, "Einstellungen") { screen = Screen.HOME; render() })

        col.add(Ui.text(this, "Konto", 16, bold = true), 32)
        if (!signedIn()) {
            col.add(Ui.text(this, "Du nutzt Linked ohne Konto. Mit Konto landet alles sofort auf deinen eigenen Geräten.", 16, muted = true), 8)
            col.add(Ui.flow(this, Ui.pill(this, "Anmelden", Ui.palette(this).text, Ui.palette(this).bg) { screen = Screen.LOGIN; render() }), 16)
            update(col)
            version(col)
            return root
        }
        col.add(Ui.text(this, listOf(Store.email(this), "Gerät: " + Build.MODEL).filter { it.isNotEmpty() }.joinToString("\n"), 16, muted = true), 8)
        col.add(Ui.button(this, "Auf anderes Gerät übertragen", false) {
            startActivity(Intent(this, PairActivity::class.java))
        }, 16)
        if (Biometric.available(this)) {
            col.add(toggle("Mit Fingerabdruck/Gesichtserkennung entsperren", Store.flag(this, "biolock", false)) { Store.setFlag(this, "biolock", it) }, 8)
        }

        col.add(Ui.text(this, "Empfang", 16, bold = true), 32)
        col.add(toggle("Fenster automatisch öffnen", Store.flag(this, "autoopen", true)) { Store.setFlag(this, "autoopen", it) }, 8)
        col.add(toggle("Empfangenes automatisch kopieren", Store.flag(this, "autocopy", false)) { Store.setFlag(this, "autocopy", it) }, 0)
        col.add(Ui.text(this, "Alles, was du sendest, liegt höchstens 12 Stunden verschlüsselt auf dem Server. Eine gemeinsame Sitzung bleibt, bis sie 7 Tage niemand benutzt.", 12, muted = true), 8)

        col.add(Ui.text(this, "Freigaben", 16, bold = true), 32)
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

        col.add(Ui.text(this, "Kurzbefehl", 16, bold = true), 32)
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

        update(col)

        col.add(Ui.button(this, "Abmelden", false) {
            SyncService.stop(this)
            Store.clear(this)
            screen = Screen.LOGIN
            render()
        }, 40)
        version(col)
        return root
    }

    /** Letzte Zeile der Einstellungen, in allen vici-Apps gleich. */
    private fun version(col: LinearLayout) = col.add(Ui.text(this, "Version ${BuildConfig.VERSION_NAME}", 14, muted = true), 32)

    private fun update(col: LinearLayout) {
        col.add(Ui.text(this, "Update", 16, bold = true), 32)
        val updInfo = Ui.text(this, "", 16, muted = true).apply { visibility = View.GONE }
        col.add(updInfo, 8)
        col.add(Ui.button(this, "Nach Update suchen", false) {
            updInfo.visibility = View.VISIBLE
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
    }

    /** Android erlaubt Apps nicht, die Seitentaste selbst zu belegen. Wir können nur den Weg dorthin zeigen. */
    private fun shortcutHelp(): String {
        val head = "Linked lässt sich am schnellsten über die Kachel in den Schnelleinstellungen starten. Die Seitentaste kann nur das System belegen, nicht eine App: "
        return if (Build.MANUFACTURER.equals("samsung", true))
            head + "Einstellungen, Erweiterte Funktionen, Seitentaste, Doppelt drücken, App öffnen, Linked wählen."
        else
            head + "Such in den Einstellungen nach Seitentaste, Ein-/Aus-Taste oder Tastenkürzel. Gibt es dort keine freie App-Auswahl, nimm die Kachel."
    }

    /** Der übliche Android-Schalter, in den Farben der App. */
    private fun toggle(label: String, on0: Boolean, onChange: (Boolean) -> Unit): View {
        val p = Ui.palette(this)
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val sw = android.widget.Switch(this).apply {
            text = label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(p.text)
            typeface = Ui.text(context, "", 16).typeface
            minHeight = Ui.dp(context, 56)
            isChecked = on0
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(p.accent, p.muted))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf((p.accent and 0xFFFFFF) or 0x66000000, p.line))
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        return wrap(sw)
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

    companion object {
        /** Legt Dateien in die Sitzung. Name und Größe lesen kann dauern, deshalb nebenher. */
        fun addFiles(a: Activity, uris: List<Uri>) {
            val c = a.applicationContext
            val room = Rooms.get(c)
            Thread {
                val add = uris.mapNotNull { u -> try { OwnActivity.source(c, u) } catch (e: Exception) { null } }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (add.size < uris.size) Toast.makeText(c, "Eine Datei ließ sich nicht lesen.", Toast.LENGTH_LONG).show()
                    if (add.isNotEmpty()) room.addFiles(add)
                }
            }.start()
        }
    }
}
