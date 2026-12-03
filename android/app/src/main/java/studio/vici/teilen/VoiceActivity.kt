package studio.vici.teilen

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject
import studio.vici.teilen.Ui.add
import java.util.Locale
import java.util.concurrent.Executors

/** Diktat: Der Text erscheint live auf dem Computer. Start und Ende per Tipp. */
class VoiceActivity : Activity(), RecognitionListener {
    private var sr: SpeechRecognizer? = null
    private var active = false
    private val committed = StringBuilder()
    private var partial = ""
    private lateinit var live: TextView
    private lateinit var status: TextView
    private lateinit var btn: TextView
    private val ui = Handler(Looper.getMainLooper())
    private val net = Executors.newSingleThreadExecutor()
    private var lastSend = 0L
    private var pending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val (root, col) = Ui.page(this)
        col.add(Ui.text(this, "Sprechen", 40, bold = true))
        status = Ui.text(this, "Tippe auf Start und sprich. Der Text erscheint live auf deinem Computer.", 16, muted = true)
        col.add(status, 8)
        live = Ui.text(this, "", 24)
        col.add(Ui.box(this, live), 24)
        btn = Ui.button(this, "Start", true) { if (active) stopAll(true) else begin() }
        col.add(btn, 24)
        col.add(Ui.link(this, "Zurück") { stopAll(false); finish() }, 8)
        col.add(Ui.text(this, "Die Erkennung läuft über den Spracherkennungsdienst deines Handys.", 12, muted = true), 24)
        setContentView(root)
    }

    private fun begin() {
        if (Store.keys(this) == null) { status.text = "Erst anmelden."; return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { status.text = "Auf diesem Handy gibt es keine Spracherkennung."; return }
        SyncService.start(this)
        committed.setLength(0); partial = ""; live.text = ""
        active = true
        btn.text = "Stopp"
        status.text = "Ich höre zu"
        sr = SpeechRecognizer.createSpeechRecognizer(this).also { it.setRecognitionListener(this) }
        listen()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
            else status.text = "Ohne Mikrofon-Freigabe geht Sprechen nicht."
        }
    }

    private fun listen() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
        try { sr?.startListening(i) } catch (e: Exception) { stopAll(false) }
    }

    private fun full(): String = (committed.toString() + " " + partial).trim()

    private fun pushLive(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastSend < 450) {
            if (!pending) { pending = true; ui.postDelayed({ pending = false; pushLive(true) }, 450) }
            return
        }
        lastSend = now
        val text = full()
        val keys = Store.keys(this) ?: return
        val dev = Store.device(this)
        net.execute {
            try {
                val plain = JSONObject().put("v", 1).put("t", "live").put("d", text).put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                Api.send(keys.token, dev, Core.encrypt(keys.aes, plain), live = true)
            } catch (e: Exception) { }
        }
    }

    private fun stopAll(sendFinal: Boolean) {
        val wasActive = active
        active = false
        try { sr?.stopListening(); sr?.destroy() } catch (e: Exception) { }
        sr = null
        btn.text = "Start"
        if (wasActive && sendFinal) {
            val text = full()
            if (text.isNotEmpty()) {
                val keys = Store.keys(this)
                val dev = Store.device(this)
                if (keys != null) net.execute {
                    try {
                        val plain = JSONObject().put("v", 1).put("t", "text").put("voice", 1).put("d", text).put("n", Build.MODEL).put("ts", System.currentTimeMillis()).toString()
                        Api.send(keys.token, dev, Core.encrypt(keys.aes, plain))
                    } catch (e: Exception) { }
                }
                status.text = "Gesendet. Der Text liegt am Computer in der Zwischenablage."
            } else status.text = "Nichts gehört."
        }
    }

    override fun onPartialResults(b: Bundle?) {
        partial = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
        live.text = full()
        pushLive(false)
    }

    override fun onResults(b: Bundle?) {
        val t = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
        if (!t.isNullOrBlank()) { if (committed.isNotEmpty()) committed.append(' '); committed.append(t) }
        partial = ""
        live.text = full()
        pushLive(true)
        if (active) ui.postDelayed({ if (active) listen() }, 150)
    }

    override fun onError(error: Int) {
        if (!active) return
        when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                ui.postDelayed({ if (active) listen() }, 300)
            else -> { status.text = "Die Spracherkennung ist ausgefallen (Fehler $error)."; stopAll(true) }
        }
    }

    override fun onReadyForSpeech(p: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(v: Float) {}
    override fun onBufferReceived(b: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(t: Int, b: Bundle?) {}

    override fun onPause() { if (active) stopAll(true); super.onPause() }
    override fun onDestroy() { try { sr?.destroy() } catch (e: Exception) { }; super.onDestroy() }
}
