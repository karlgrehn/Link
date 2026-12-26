package studio.vici.teilen

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Teilen ohne Konto: verschlüsseln, hochladen, Merksatz, abholen.
 * Gleiches Format wie web/link/core.js. Wer hier etwas ändert, muss es dort auch ändern.
 */
object Drop {
    const val SITE = "https://vici-studios.vercel.app/link"
    const val MAX_BYTES = 100_000_000L
    const val MAX_FILES = 20
    private const val CHUNK = 1024 * 1024
    private const val TAG = 16
    private const val ROUNDS = 1_000_000
    private const val OLD_ROUNDS = 310_000
    private val SLOTS = listOf("wer", "tut", "was", "wo")
    private val rnd = SecureRandom()

    class Fail(val code: String, val body: JSONObject = JSONObject()) : IOException(code)
    class Source(val name: String, val size: Long, val mime: String, val open: () -> InputStream)
    class Sent(val id: String, val del: String, val url: String, val phrase: String)
    /** id ist null, wenn der Schlüssel zu einer gemeinsamen Sitzung gehört ([Room]), sonst ist es eine einzelne Sendung. */
    class Ref(val id: String?, val raw: ByteArray)
    class Remote(val name: String, val size: Long, val mime: String, val url: String, val index: Int, val raw: ByteArray)
    class Content(val text: String, val files: List<Remote>, val until: Long)

    // ---------- Merksatz, auf Deutsch oder Englisch ----------
    val LANGS = listOf("de", "en")
    // Ein kleines Bild wie „Der Pirat kitzelt Pinguine im Kino“. Vier Wörter zählen, die Füllwörter sind nur zum Lesen da.
    private var small = emptySet<String>()
    @Volatile private var words: Map<String, Map<String, List<String>>> = emptyMap()
    fun loadWords(c: Context) {
        if (words.isNotEmpty()) return
        words = mapOf("de" to "words-de.txt", "en" to "words.txt").mapValues { (_, f) ->
            c.assets.open(f).bufferedReader().readLines().filter { it.isNotBlank() }.associate { l ->
                val k = l.substringBefore(" ")
                k to l.substringAfter(" ").split(if (k == "klein") " " else ",")
            }
        }
        small = words.values.flatMap { it.getValue("klein") }.toSet()
    }

    /** Verglichen und verschlüsselt wird die Umschrift: klein, ä als ae. So ist egal, wie jemand tippt. */
    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase(Locale.ROOT).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
    private fun split(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
    private fun big(s: String) = split(s).filter { fold(it) !in small }
    private fun key(entry: String) = fold(entry.substringAfterLast(" "))

    fun makePhrase(lang: String): String = SLOTS.joinToString(" ") { k -> words.getValue(lang).getValue(k).let { it[rnd.nextInt(it.size)] } }

    /** Sprache des Satzes: eigene Wahl, sonst Konto, sonst Standort (Zeitzone des Geräts), sonst Gerätesprache. */
    fun lang(c: Context): String {
        val p = Store.p(c)
        for (k in listOf("satz_sprache", "konto_sprache")) p.getString(k, null)?.let { if (it in LANGS) return it }
        if (Regex("Europe/(Berlin|Busingen|Vienna|Zurich|Vaduz|Luxembourg)").matches(TimeZone.getDefault().id)) return "de"
        return if (Locale.getDefault().language == "de") "de" else "en"
    }

    /** Höchstens ein Buchstabe falsch, zu viel, zu wenig oder zwei vertauscht. */
    private fun near(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val p = a.commonPrefixWith(b).length
        val s = a.substring(p).commonSuffixWith(b.substring(p)).length
        val m = a.substring(p, a.length - s)
        val n = b.substring(p, b.length - s)
        return (m.length <= 1 && n.length <= 1) || (m.length == 2 && n.length == 2 && m[0] == n[1] && m[1] == n[0])
    }

    private fun findWord(lang: String, slot: String, w: String): String? {
        val list = words.getValue(lang).getValue(slot)
        return list.firstOrNull { key(it) == w } ?: list.filter { near(key(it), w) }.singleOrNull()
    }
    /** Ordnet eine Eingabe der Sprache zu, in der mehr Wörter passen. Genau getroffen zählt mehr als fast getroffen. */
    private fun match(w: List<String>): List<String?> =
        LANGS.map { l -> w.take(SLOTS.size).mapIndexed { i, x -> findWord(l, SLOTS[i], fold(x)) } }
            .maxByOrNull { f -> f.withIndex().sumOf { (i, x) -> (if (x == null) 0 else if (key(x) == fold(w[i])) 2 else 1).toInt() } }!!
    private fun wrong(w: String) = "„$w“ passt nicht. Schau noch einmal auf das andere Gerät."
    private const val TOO_MANY = "Das ist zu viel. Ein Satz sieht so aus: Der Pirat kitzelt Pinguine im Kino."
    private fun newPhrase(input: String): String? = big(input).takeIf { it.size == SLOTS.size }?.let { match(it) }?.takeIf { null !in it }?.joinToString(" ")
    /** Zum Anzeigen: der Ort am Ende („in der Küche“) wird nie umgebrochen. */
    fun showPhrase(p: String) = p.split(" ").let { w -> (w.take(4) + w.drop(4).joinToString("\u00a0")).joinToString(" ").trim() }
    fun isPhrase(p: String) = newPhrase(p) != null
    private val ARTICLES = setOf("der", "die", "das", "the") // kamen in den alten Sätzen nie vor
    /** Bis Dezember 2026 hatten Sätze sieben freie Wörter. Zum Verbinden gelten sie weiter, bis ihre Sitzung endet. */
    private fun oldPhrase(input: String) = split(input).map { fold(it) }.takeIf { w -> w.size == 7 && w.all { x -> x !in ARTICLES && x.all { it in 'a'..'z' } } }?.joinToString(" ")

    /** (Satz, null) wenn gültig, sonst (null, Erklärung). */
    fun readPhrase(input: String): Pair<String?, String?> {
        (newPhrase(input) ?: oldPhrase(input))?.let { return it to null }
        val w = big(input)
        val bad = match(w).indexOf(null)
        return null to if (bad >= 0) wrong(w[bad]) else if (w.size > SLOTS.size) TOO_MANY else "Der Satz ist noch nicht fertig. Er sagt: wer, tut, was, wo."
    }

    /** Hilfe schon beim Tippen: das erste falsche Wort oder was noch fehlt. */
    fun phraseHint(input: String): String {
        val w = big(input)
        if (w.isEmpty() || (oldPhrase(input) != null && !isPhrase(input))) return ""
        val found = match(w)
        val ended = !input.last().isLetter()
        val bad = found.indices.firstOrNull { found[it] == null && (it < w.size - 1 || ended) }
        if (bad != null) return wrong(w[bad])
        if (w.size > SLOTS.size) return TOO_MANY
        return listOf("Wer macht etwas?", "Und was passiert?", "Womit oder mit wem?", "Und wo?", "Der Satz passt.")[found.count { it != null }]
    }

    /** (Fingerabdruck für den Server, Schlüssel zum Einpacken) */
    fun phraseKeys(phrase: String): Pair<String, ByteArray> {
        val spec = if (isPhrase(phrase)) PBEKeySpec(big(phrase).joinToString(" ") { fold(it) }.toCharArray(), "linked-satz-v2".toByteArray(), ROUNDS, 256)
            else PBEKeySpec(fold(phrase).toCharArray(), "linked-satz-v1".toByteArray(), OLD_ROUNDS, 256)
        val base = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Core.b64u(Core.hmac(base, "lookup".toByteArray())) to Core.hmac(base, "wrap".toByteArray())
    }

    fun seal(key: ByteArray, plain: ByteArray): String {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        return Core.b64u(iv + gcm(Cipher.ENCRYPT_MODE, key, iv).doFinal(plain))
    }

    fun unseal(key: ByteArray, blob: String): ByteArray = try {
        val b = Core.unb64u(blob)
        gcm(Cipher.DECRYPT_MODE, key, b.copyOf(12)).doFinal(b, 12, b.size - 12)
    } catch (e: Exception) { throw Fail("key") }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }

    // ---------- Dateien: Stücke zu 1 MiB, die IV nennt Datei, Stück und ob es das letzte ist ----------
    private fun pieces(size: Long): Int = maxOf(1L, (size + CHUNK - 1) / CHUNK).toInt()
    fun sealedSize(size: Long): Long = size + pieces(size).toLong() * TAG
    private fun fileKey(raw: ByteArray, label: String) = Core.hmac(raw, label.toByteArray())
    private fun fileIv(file: Int, piece: Int, last: Boolean): ByteArray =
        java.nio.ByteBuffer.allocate(12).putInt(file).putInt(piece).putInt(if (last) 1 else 0).array()

    private fun fill(s: InputStream, buf: ByteArray, want: Int): Int {
        var n = 0
        while (n < want) { val r = s.read(buf, n, want - n); if (r < 0) break; n += r }
        return n
    }

    fun sealFile(raw: ByteArray, index: Int, size: Long, input: InputStream, out: OutputStream, label: String = "files", onBytes: (Long) -> Unit) {
        val key = fileKey(raw, label)
        val n = pieces(size)
        val buf = ByteArray(CHUNK)
        var done = 0L
        for (i in 0 until n) {
            val want = minOf(CHUNK.toLong(), size - i.toLong() * CHUNK).toInt()
            if (fill(input, buf, want) != want) throw Fail("changed")
            val c = gcm(Cipher.ENCRYPT_MODE, key, fileIv(index, i, i == n - 1)).doFinal(buf, 0, want)
            var p = 0
            while (p < c.size) { val k = minOf(65536, c.size - p); out.write(c, p, k); p += k; done += k; onBytes(done) }
        }
    }

    fun openFile(raw: ByteArray, index: Int, size: Long, input: InputStream, out: OutputStream, label: String = "files", onBytes: (Long) -> Unit) {
        val key = fileKey(raw, label)
        val n = pieces(size)
        val buf = ByteArray(CHUNK + TAG)
        var done = 0L
        for (i in 0 until n) {
            val want = (minOf(CHUNK.toLong(), size - i.toLong() * CHUNK) + TAG).toInt()
            if (fill(input, buf, want) != want) throw Fail("key")
            try { out.write(gcm(Cipher.DECRYPT_MODE, key, fileIv(index, i, i == n - 1)).doFinal(buf, 0, want)) }
            catch (e: java.security.GeneralSecurityException) { throw Fail("key") }
            done += want; onBytes(done)
        }
    }

    // ---------- Server ----------
    fun call(method: String, path: String, body: JSONObject?, auth: String? = null): JSONObject {
        val (code, txt) = try { Api.call(method, path, body?.toString(), auth) } catch (e: IOException) { throw Fail("net") }
        val j = try { JSONObject(txt) } catch (e: Exception) { JSONObject() }
        if (code !in 200..299) throw Fail(j.optString("error", "server"), j)
        return j
    }

    fun send(text: String, files: List<Source>, stopped: () -> Boolean = { false }, onProgress: (Float) -> Unit = {}): Sent {
        if (files.size > MAX_FILES) throw Fail("too_many")
        if (files.sumOf { it.size } > MAX_BYTES) throw Fail("too_big")
        val raw = ByteArray(32).also { rnd.nextBytes(it) }
        val plain = JSONObject().put("d", text)
        if (files.isEmpty()) plain.put("v", 1).put("t", "text").put("ts", System.currentTimeMillis())
        else plain.put("v", 2).put("t", "files").put("f", JSONArray(files.map { JSONObject().put("n", it.name).put("s", it.size).put("m", it.mime) }))
        val b = seal(raw, plain.toString().toByteArray())
        if (b.length > 200_000) throw Fail("text_big")
        val sizes = files.map { sealedSize(it.size) }
        var tries = 0
        var phrase: String
        var res: JSONObject
        while (true) {
            phrase = makePhrase("en")
            val (lookup, wrap) = phraseKeys(phrase)
            if (stopped()) throw Fail("abort")
            try {
                res = call("POST", "/v1/drop", JSONObject().put("b", b).put("sizes", JSONArray(sizes)).put("l", lookup).put("w", seal(wrap, raw)))
                break
            } catch (e: Fail) { if (e.code != "taken" || ++tries > 3) throw e }
        }
        val sent = Sent(res.getString("id"), res.getString("del"), "$SITE/d#${res.getString("id")}.${Core.b64u(raw)}", phrase)
        try {
            val total = sizes.sum().toFloat()
            var done = 0L
            val put = res.getJSONArray("put")
            files.forEachIndexed { i, f ->
                upload(put.getString(i), raw, i, f, "files") { n -> if (stopped()) throw Fail("abort"); onProgress((done + n) / total) }
                done += sizes[i]
            }
        } catch (e: Exception) { try { remove(sent) } catch (x: Exception) { }; throw e }
        return sent
    }

    fun upload(url: String, raw: ByteArray, index: Int, f: Source, label: String, onBytes: (Long) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.setFixedLengthStreamingMode(sealedSize(f.size))
            c.outputStream.use { o -> f.open().use { s -> sealFile(raw, index, f.size, s, o, label, onBytes) } }
            if (c.responseCode !in 200..299) throw Fail("upload")
        } catch (e: Fail) { throw e } catch (e: IOException) { throw Fail("net") } finally { c.disconnect() }
    }

    fun remove(s: Sent) { call("DELETE", "/v1/drop/${s.id}", null, s.del) }

    fun parseUrl(s: String): Ref? =
        Regex("/link/d#(?:([A-Za-z0-9_-]{16})\\.)?([A-Za-z0-9_-]{43})(?![A-Za-z0-9_-])").find(s)?.let { Ref(it.groupValues[1].ifEmpty { null }, Core.unb64u(it.groupValues[2])) }

    fun redeem(phrase: String): Ref {
        val (lookup, wrap) = phraseKeys(phrase)
        val r = call("POST", "/v1/phrase", JSONObject().put("l", lookup))
        return Ref(if (r.has("room")) null else r.getString("id"), unseal(wrap, r.getString("w")))
    }

    fun cleanName(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trimStart('.').ifBlank { "Datei" }

    fun open(ref: Ref): Content {
        val r = call("GET", "/v1/drop/${ref.id}", null)
        val o = JSONObject(String(unseal(ref.raw, r.getString("b"))))
        val f = o.optJSONArray("f") ?: JSONArray()
        val urls = r.optJSONArray("get") ?: JSONArray()
        return Content(o.optString("d"), (0 until f.length()).map { i ->
            val x = f.getJSONObject(i)
            Remote(cleanName(x.getString("n")), x.getLong("s"), x.optString("m", "application/octet-stream"), urls.getString(i), i, ref.raw)
        }, r.optLong("exp") * 1000)
    }

    fun download(f: Remote, out: OutputStream, label: String = "files", onProgress: (Float) -> Unit) {
        val c = URL(f.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 60000
            if (c.responseCode !in 200..299) throw Fail("gone")
            val total = sealedSize(f.size).toFloat()
            c.inputStream.use { openFile(f.raw, f.index, f.size, it, out, label) { n -> onProgress(n / total) } }
        } catch (e: Fail) { throw e } catch (e: IOException) { throw Fail("net") } finally { c.disconnect() }
    }

    fun explain(e: Exception): String = when ((e as? Fail)?.code) {
        "net" -> "Keine Verbindung. Prüfe dein Internet und versuch es noch einmal."
        "rate" -> "Zu viele Versuche. Warte eine Minute."
        "gone" -> "Nicht gefunden. Der Satz stimmt nicht oder die Zeit ist abgelaufen."
        "key" -> "Die Daten sind beschädigt oder der Link ist unvollständig."
        "too_big" -> "Zusammen höchstens 100 MB."
        "too_many" -> "Höchstens 20 Dateien auf einmal."
        "text_big" -> "Der Text ist zu lang. Schick ihn als Datei."
        "full" -> "Der Speicher ist gerade voll. Versuch es später noch einmal."
        "no_store" -> "Dateien gehen gerade nicht, Text schon."
        "upload" -> "Das Hochladen ist abgebrochen. Versuch es noch einmal."
        "changed" -> "Eine Datei hat sich beim Senden geändert. Wähle sie neu aus."
        else -> "Das hat nicht geklappt. Versuch es noch einmal."
    }
}
