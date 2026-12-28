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
    private enum class Screen { WELCOME, LOGIN, VERIFY, RESET, HOME, CONNECT, SETTINGS, RECENT, RECEIVE, LOCK }

    private var screen = Screen.WELCOME
    private var preLockScreen = Screen.HOME
    private var bioUnlocked = false
    private var listBox: LinearLayout? = null
    private var paint: (() -> Unit)? = null
    private var email = ""
    private var pw = ""
    private var signup = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Drop.loadWords(this)
        // Ohne Konto geht es nach dem ersten Mal direkt auf die Startseite.
        screen = if (signedIn() || Store.seenIntro(this)) Screen.HOME else Screen.WELCOME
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
        if (screen == Screen.WELCOME && Store.seenIntro(this)) { screen = Screen.HOME; render() }
        Rooms.listener = { paint?.invoke() }
        paint?.invoke()
        if (screen == Screen.HOME && signedIn()) SyncService.start(this)
        if (screen == Screen.SETTINGS || screen == Screen.RECEIVE) render()
        refresh()
    }

    private fun needsUnlock(): Boolean =
        screen !in listOf(Screen.WELCOME, Screen.LOGIN, Screen.VERIFY, Screen.RESET, Screen.LOCK) && signedIn() && Store.flag(this, "biolock", false) && !bioUnlocked && Biometric.available(this)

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
            Screen.CONNECT, Screen.SETTINGS -> go(Screen.HOME)
            Screen.RECENT, Screen.RECEIVE -> go(Screen.SETTINGS)
            Screen.VERIFY, Screen.RESET -> go(Screen.LOGIN)
            Screen.LOGIN -> go(if (Store.seenIntro(this)) Screen.SETTINGS else Screen.WELCOME)
            else -> super.onBackPressed()
        }
    }

    private fun go(s: Screen) { screen = s; render() }

    private fun refresh() { listBox?.let { fillList(it) } }

    private fun render() {
        listBox = null; paint = null
        Ui.styleWindow(this, onField = screen == Screen.HOME || screen == Screen.WELCOME)
        setContentView(when (screen) {
            Screen.WELCOME -> welcomeView()
            Screen.LOGIN -> loginView()
            Screen.VERIFY -> codeView(false)
            Screen.RESET -> codeView(true)
            Screen.HOME -> homeView()
            Screen.CONNECT -> connectView()
            Screen.SETTINGS -> settingsView()
            Screen.RECENT -> recentView()
            Screen.RECEIVE -> receiveView()
            Screen.LOCK -> lockView()
        })
        refresh()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 5 && resultCode == RESULT_OK) {
            val t = data?.getStringExtra("key") ?: ""
            if (Drop.parseUrl(t) != null) { Rooms.open(this, t); go(Screen.HOME) } else pairFromScan(t)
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
    private fun welcomeView(): View {
        val c = this
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.FieldDrawable(c) }
        val m = Ui.dp(this, 24)
        Ui.insets(root) { l, t, r, b -> root.setPadding(m + l, t + Ui.dp(this, 8), m + r, b + m) }
        root.add(brand(-1, -1))
        root.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        root.add(Ui.text(this, "Text und Dateien auf allen Geräten.", 32, bold = true).apply { setTextColor(-1) })
        root.add(Ui.flow(this, Ui.pill(this, "Anmelden", -1, 0xFF141412.toInt()) { go(Screen.LOGIN) },
            Ui.action(this, 0, "Ohne Konto nutzen", -1) { Store.setSeenIntro(this); go(Screen.HOME) }), 24)
        return root
    }

    private fun loginView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, if (signup) "Konto erstellen" else "Anmelden") { onBackPressed() })
        col.add(Ui.text(this, "Dasselbe Konto wie in Silence.", 16, muted = true), 16)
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
        if (!signup) col.add(Ui.link(this, "Andere Wege") {
            val ways = arrayOf("Passwort vergessen", "Mit QR-Code anmelden", "Mit Code anmelden")
            android.app.AlertDialog.Builder(this).setItems(ways) { _, i ->
                when (i) {
                    0 -> {
                        email = em.text.toString().trim()
                        if (!email.contains("@")) err.text = "Trag oben deine E-Mail ein."
                        else Auth.resend(email, "forget-password") { ok, m -> if (ok) go(Screen.RESET) else err.text = m }
                    }
                    1 -> startActivityForResult(Intent(this, ScanActivity::class.java), 6)
                    2 -> askCode()
                }
            }.show()
        }, 0)
        return root
    }

    /** Code vom anderen Gerät, dort unter Einstellungen, Weiteres eigenes Gerät. */
    private fun askCode() {
        val code = Ui.field(this, "XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX", 1, caps = true)
        val box = LinearLayout(this).apply { val m = Ui.dp(this@MainActivity, 24); setPadding(m, 0, m, 0); addView(code, LinearLayout.LayoutParams(-1, -2)) }
        android.app.AlertDialog.Builder(this).setTitle("Code vom anderen Gerät").setMessage("Er steht dort in den Einstellungen bei „Weiteres eigenes Gerät“.").setView(box)
            .setNegativeButton("Abbrechen", null).setPositiveButton("Anmelden") { _, _ -> pairFromScan(code.text.toString()) }.show()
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
        col.add(Ui.link(this, "Zurück") { go(Screen.LOGIN) }, 0)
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

    /**
     * Startseite: ein Bildschirm, der nicht scrollt. Oben das gemeinsame Blatt, unten der Satz und ein Knopf zum Verbinden.
     * Alles andere steht in den Einstellungen.
     */
    private fun homeView(): View {
        val p = Ui.palette(this)
        val white = -1
        val m = Ui.dp(this, 24)
        val top = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.FieldDrawable(context) }
        val low = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setBackgroundColor(p.bg) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(top, LinearLayout.LayoutParams(-1, 0, 1f)); addView(low, LinearLayout.LayoutParams(-1, -2))
        }
        Ui.insets(root) { l, t, r, b -> top.setPadding(m + l, t + Ui.dp(this, 8), m + r, Ui.dp(this, 8)); low.setPadding(m + l, Ui.dp(this, 16), m + r, b + Ui.dp(this, 16)) }

        val head = brand(white, white)
        head.addView(Ui.iconButton(this, R.drawable.ic_settings, "Einstellungen", white) { go(Screen.SETTINGS) }.also {
            it.layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = -Ui.dp(this@MainActivity, 12) }
        })
        top.add(head)
        val input = Ui.plainField(this, "Hier tippen. Alle sehen es sofort.", white, 0xD9FFFFFF.toInt(), 1)
        top.addView(input, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = Ui.dp(this@MainActivity, 8) })
        val fb = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val files = object : android.widget.ScrollView(this) { // höchstens gut drei Dateien, der Rest scrollt in sich
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(Ui.dp(context, 190), View.MeasureSpec.AT_MOST))
        }.apply { addView(fb) }
        top.addView(files, LinearLayout.LayoutParams(-1, -2))
        val pick = Ui.action(this, R.drawable.ic_attach, "Datei", white) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 8)
        }
        // Einfügen nur auf Knopfdruck: Was in der Zwischenablage liegt, sähen sonst sofort alle Verbundenen.
        val paste = Ui.action(this, R.drawable.ic_copy, "Einfügen", white) {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val t = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
            if (t.isEmpty()) Toast.makeText(this, "Die Zwischenablage ist leer.", Toast.LENGTH_SHORT).show() else input.append(t)
        }
        val copy = Ui.action(this, R.drawable.ic_copy, "Kopieren", white) { Ui.copy(this, Rooms.get(this).state.d) }
        val open = Ui.action(this, 0, "Link öffnen", white) {
            webLink(Rooms.get(this).state.d)?.let { u -> try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } catch (e: Exception) { } }
        }
        val info = Ui.text(this, "", 14, muted = true)
        val acts = Ui.flow(this, pick, paste, copy, open)
        if (signedIn() && Store.flag(this, "start_eigene", true)) acts.addView(Ui.action(this, R.drawable.ic_devices, "An meine Geräte", white) { sendOwn(info) })
        if (signedIn() && Store.flag(this, "start_sprechen", false)) acts.addView(Ui.action(this, R.drawable.ic_mic, "Sprechen", white) { startActivity(Intent(this, VoiceActivity::class.java)) })
        top.add(acts, 8)

        val sentence = Ui.text(this, "", 20, bold = true).apply { visibility = if (Store.flag(context, "start_satz", true)) View.VISIBLE else View.GONE }
        low.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            add(sentence); add(info, 4)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = Ui.dp(this@MainActivity, 16) })
        low.addView(Ui.pill(this, "Verbinden", p.text, p.bg) { go(Screen.CONNECT) }, LinearLayout.LayoutParams(-2, -2))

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
            if (drawn !== r) { drawn = r; rows = "" }
            val buttons = Store.flag(this, "start_kopieren", true)
            fun see(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
            see(paste, buttons && r.state.d.isEmpty()); see(copy, buttons && r.state.d.isNotEmpty()); see(open, webLink(r.state.d) != null)
            val now = (r.state.f.map { it.i } + r.uploads.map { "+" + it.i }).joinToString()
            if (now != rows) { rows = now; fillFiles(fb, r) }
            val size = r.uploads.sumOf { it.src.size }
            info.text = when {
                size > 0 || r.uploads.isNotEmpty() -> "Wird hochgeladen, ${(r.uploads.sumOf { (it.done * it.src.size).toDouble() } / maxOf(1L, size) * 100).toInt()} %"
                r.problem == "net" -> "Keine Verbindung. Wird nachgereicht."
                r.problem != null -> Drop.explain(Drop.Fail(r.problem!!))
                !r.online -> "Wird verbunden"
                r.people > 1 -> "${r.people} Geräte verbunden"
                Rooms.note.isNotEmpty() -> Rooms.note
                else -> "Nur dieses Gerät"
            }
        }
        paint?.invoke()
        return root
    }

    /** Verbinden: oben der eigene Satz und Code, darunter das Feld für den Satz vom anderen Gerät. */
    private fun connectView(): View {
        val p = Ui.palette(this)
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, "Verbinden") { go(Screen.HOME) })
        val room = Rooms.get(this)
        col.add(Ui.text(this, "Auf dem anderen Gerät ${Drop.SITE.removePrefix("https://")} öffnen und diesen Satz eintippen:", 16, muted = true), 16)
        val sentence = Ui.text(this, "", 32, bold = true).apply { setTextIsSelectable(true) }
        col.add(sentence, 12)
        val qr = Ui.qr(this, room.url, 160)
        (qr as LinearLayout).getChildAt(0).setPadding(0, 0, 0, 0)
        if (Ui.dark(this)) qr.getChildAt(0).setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12))
        col.add(LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(qr, LinearLayout.LayoutParams(-2, -2))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                add(Ui.text(context, "Oder den Code mit der Kamera scannen.", 16, muted = true))
                add(Ui.action(context, R.drawable.ic_share, "Link schicken", p.text) {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, room.url), null))
                }, 8)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = Ui.dp(this@MainActivity, 24) })
        }, 24)

        line(col, p.line, 32)
        col.add(Ui.text(this, "Das andere Gerät zeigt einen Satz?", 16, bold = true), 32)
        val phrase = Ui.plainField(this, "Hier eintippen", p.text, (p.muted and 0xFFFFFF) or 0xC0000000.toInt(), 1).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        col.add(phrase, 4)
        line(col, p.muted)
        val err = Ui.text(this, "", 14, muted = true)
        col.add(err, 8)
        onChange(phrase) { err.text = if (Drop.parseUrl(it) != null) "" else Drop.phraseHint(it) }
        col.add(Ui.flow(this,
            Ui.pill(this, "Verbinden", p.text, p.bg) {
                val t = phrase.text.toString()
                if (Rooms.open(this, t)) return@pill go(Screen.HOME)
                val (ok, why) = Drop.readPhrase(t)
                err.text = why ?: "Einen Moment"
                if (ok != null) Thread {
                    val (ref, e) = try { Drop.redeem(ok) to null } catch (e: Exception) { null to e }
                    runOnUiThread { if (ref != null) { Rooms.open(this, ref); if (screen == Screen.CONNECT) go(Screen.HOME) } else err.text = Drop.explain(e!!) }
                }.start()
            },
            Ui.action(this, R.drawable.ic_scan, "Code scannen", p.text) { startActivityForResult(Intent(this, ScanActivity::class.java), 5) }), 8)
        var people = -1
        paint = {
            val r = Rooms.get(this)
            Drop.showPhrase(r.phrase).let { if (sentence.text.toString() != it) sentence.text = it }
            // Ist jemand dazugekommen oder die Sitzung eine andere, geht es auf der Startseite weiter.
            if (r !== room || (people > 0 && r.people > people)) root.post { if (screen == Screen.CONNECT) go(Screen.HOME) }
            if (r.online) people = r.people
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
        col.add(Ui.bar(this, "Einstellungen") { go(Screen.HOME) })
        fun title(t: String) = col.add(Ui.text(this, t, 16, bold = true).apply { setTextColor(Ui.palette(context).accent); setPadding(0, 0, 0, Ui.dp(context, 8)) }, 32)
        fun flag(label: String, key: String, def: Boolean) = col.add(toggle(label, Store.flag(this, key, def)) { Store.setFlag(this, key, it) })
        fun home(run: () -> Unit) { run(); go(Screen.HOME) }

        title("Startseite")
        flag("Satz zeigen", "start_satz", true)
        flag("Einfügen und Kopieren", "start_kopieren", true)
        if (signedIn()) {
            flag("An meine Geräte", "start_eigene", true)
            flag("Sprechen", "start_sprechen", false)
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val names = arrayOf("Wie das Handy", "Hell", "Dunkel")
            val now = Store.p(this).getInt("aussehen", 0)
            col.add(item("Aussehen", names[now]) {
                android.app.AlertDialog.Builder(this).setTitle("Aussehen").setSingleChoiceItems(names, now) { d, i ->
                    d.dismiss()
                    Store.p(this).edit().putInt("aussehen", i).apply()
                    // Android merkt sich die Wahl und zeichnet die App neu.
                    getSystemService(android.app.UiModeManager::class.java).setApplicationNightMode(intArrayOf(
                        android.app.UiModeManager.MODE_NIGHT_AUTO, android.app.UiModeManager.MODE_NIGHT_NO, android.app.UiModeManager.MODE_NIGHT_YES)[i])
                    render()
                }.show()
            })
        }

        title("Sitzung")
        val l = Drop.lang(this)
        col.add(item("Sprache des Satzes", if (l == "de") "Deutsch" else "Englisch") { Rooms.setLang(this, if (l == "de") "en" else "de"); render() })
        col.add(item("Neue Sitzung") { home { Rooms.fresh(this) } })
        if (Rooms.hasBefore(this)) col.add(item("Zur vorigen Sitzung") { home { Rooms.back(this) } })
        col.add(item("Alles löschen") {
            android.app.AlertDialog.Builder(this).setTitle("Für alle Geräte löschen?").setMessage("Text, Dateien, Satz und Link sind danach überall weg.")
                .setNegativeButton("Abbrechen", null).setPositiveButton("Löschen") { _, _ ->
                    Rooms.get(this).wipe { e -> if (e == null) home { Rooms.fresh(this, "Alles gelöscht") } else Toast.makeText(this, Drop.explain(e), Toast.LENGTH_LONG).show() }
                }.show()
        })

        title("Konto")
        if (!signedIn()) col.add(item("Anmelden") { go(Screen.LOGIN) })
        else {
            col.add(item("Zuletzt empfangen") { go(Screen.RECENT) })
            col.add(item("Empfang und Freigaben") { go(Screen.RECEIVE) })
            col.add(item("Weiteres eigenes Gerät") { startActivity(Intent(this, PairActivity::class.java)) })
            if (Biometric.available(this)) flag("Mit Fingerabdruck entsperren", "biolock", false)
            col.add(item("Abmelden", Store.email(this)) {
                android.app.AlertDialog.Builder(this).setTitle("Abmelden?").setNegativeButton("Abbrechen", null).setPositiveButton("Abmelden") { _, _ ->
                    SyncService.stop(this); Store.clear(this); go(Screen.WELCOME)
                }.show()
            })
        }

        title("App")
        if (Build.VERSION.SDK_INT >= 33) col.add(item("Kachel hinzufügen") {
            try {
                getSystemService(StatusBarManager::class.java).requestAddTileService(
                    ComponentName(this, LinkTile::class.java), "Linked", Icon.createWithResource(this, R.drawable.ic_stat), mainExecutor) { }
            } catch (e: Exception) { Toast.makeText(this, "Zieh die Schnelleinstellungen auf und füge die Kachel Linked über den Stift hinzu.", Toast.LENGTH_LONG).show() }
        })
        update(col)
        version(col)
        return root
    }

    private fun recentView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, "Zuletzt empfangen") { go(Screen.SETTINGS) })
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listBox = box
        col.add(box, 24)
        return root
    }

    private fun receiveView(): View {
        val (root, col) = Ui.page(this)
        col.add(Ui.bar(this, "Empfang und Freigaben") { go(Screen.SETTINGS) })
        col.add(toggle("Fenster automatisch öffnen", Store.flag(this, "autoopen", true)) { Store.setFlag(this, "autoopen", it) }, 24)
        col.add(toggle("Empfangenes automatisch kopieren", Store.flag(this, "autocopy", false)) { Store.setFlag(this, "autocopy", it) }, 0)
        col.add(Ui.text(this, "Damit sich Linked bei neuen Daten sofort öffnet, braucht die App diese Freigaben.", 16, muted = true), 32)
        val nm = getSystemService(NotificationManager::class.java)
        col.add(row("Benachrichtigungen", nm.areNotificationsEnabled()) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }, 16)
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
        return root
    }

    /** Zeile in den Einstellungen: Name, rechts gedämpft der heutige Wert. */
    private fun item(label: String, value: String = "", onClick: () -> Unit): View = row(label, false, onClick).also { w ->
        (((w as LinearLayout).getChildAt(1) as LinearLayout).getChildAt(1) as TextView).apply { text = value; maxWidth = Ui.dp(context, 180); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    }

    /** Letzte Zeile der Einstellungen, in allen vici-Apps gleich. */
    private fun version(col: LinearLayout) = col.add(Ui.text(this, "Version ${BuildConfig.VERSION_NAME}", 14, muted = true), 32)

    private fun update(col: LinearLayout) {
        val updInfo = Ui.text(this, "", 14, muted = true).apply { visibility = View.GONE; setPadding(0, 0, 0, Ui.dp(context, 16)) }
        col.add(item("Nach Update suchen") {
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
        })
        col.add(updInfo)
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
