package studio.vici.teilen

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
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
    private const val ROUNDS = 310_000
    private val SLOTS = listOf("adj", "noun", "verb", "adj", "noun", "prep", "noun")
    private val rnd = SecureRandom()

    class Fail(val code: String) : IOException(code)
    class Source(val name: String, val size: Long, val mime: String, val open: () -> InputStream)
    class Sent(val id: String, val del: String, val url: String, val phrase: String)
    class Ref(val id: String, val raw: ByteArray)
    class Remote(val name: String, val size: Long, val mime: String, val url: String, val index: Int, val raw: ByteArray)
    class Content(val text: String, val files: List<Remote>, val until: Long)

    // ---------- Merksatz ----------
    @Volatile private var words: Map<String, List<String>> = emptyMap()
    fun loadWords(open: () -> InputStream) {
        if (words.isNotEmpty()) return
        words = open().bufferedReader().readLines().filter { it.isNotBlank() }.associate { l -> l.split(" ").let { it[0] to it.drop(1) } }
    }

    fun makePhrase(): String = SLOTS.joinToString(" ") { k -> words.getValue(k).let { it[rnd.nextInt(it.size)] } }

    /** Höchstens ein Buchstabe falsch, zu viel, zu wenig oder zwei vertauscht. */
    private fun near(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        val p = a.commonPrefixWith(b).length
        val s = a.substring(p).commonSuffixWith(b.substring(p)).length
        val m = a.substring(p, a.length - s)
        val n = b.substring(p, b.length - s)
        return (m.length <= 1 && n.length <= 1) || (m.length == 2 && n.length == 2 && m[0] == n[1] && m[1] == n[0])
    }

    /** (Satz, null) wenn gültig, sonst (null, Erklärung). */
    fun readPhrase(input: String): Pair<String?, String?> {
        val w = input.lowercase(java.util.Locale.ROOT).split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (w.size != SLOTS.size) return null to "Es müssen genau ${SLOTS.size} Wörter sein. Bei dir sind es ${w.size}."
        val out = w.mapIndexed { i, x ->
            val list = words.getValue(SLOTS[i])
            if (x in list) x else list.filter { near(it, x) }.singleOrNull()
                ?: return null to "Wort ${i + 1} stimmt nicht: „$x“. Schau noch einmal auf das andere Gerät."
        }
        return out.joinToString(" ") to null
    }

    /** Hilfe schon beim Tippen: das erste falsche Wort oder wie viele noch fehlen. */
    fun phraseHint(input: String): String {
        val t = input.lowercase(java.util.Locale.ROOT)
        val w = t.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        if (w.isEmpty()) return ""
        if (w.size > SLOTS.size) return "Das sind zu viele Wörter. Es müssen genau ${SLOTS.size} sein."
        val ended = t.last() !in 'a'..'z'
        var done = 0
        w.forEachIndexed { i, x ->
            val list = words.getValue(SLOTS[i])
            if (x in list || list.count { near(it, x) } == 1) done++
            else if (i < w.size - 1 || ended) return "Wort ${i + 1} stimmt nicht: „$x“. Schau noch einmal auf das andere Gerät."
        }
        return when (val left = SLOTS.size - done) { 0 -> "Alle Wörter passen. Jetzt auf „Abholen“."; 1 -> "Noch ein Wort."; else -> "Noch $left Wörter." }
    }

    /** (Fingerabdruck für den Server, Schlüssel zum Einpacken) */
    fun phraseKeys(phrase: String): Pair<String, ByteArray> {
        val spec = PBEKeySpec(phrase.toCharArray(), "linked-satz-v1".toByteArray(), ROUNDS, 256)
        val base = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return Core.b64u(Core.hmac(base, "lookup".toByteArray())) to Core.hmac(base, "wrap".toByteArray())
    }

    private fun seal(key: ByteArray, plain: ByteArray): String {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        return Core.b64u(iv + gcm(Cipher.ENCRYPT_MODE, key, iv).doFinal(plain))
    }

    private fun unseal(key: ByteArray, blob: String): ByteArray = try {
        val b = Core.unb64u(blob)
        gcm(Cipher.DECRYPT_MODE, key, b.copyOf(12)).doFinal(b, 12, b.size - 12)
    } catch (e: Exception) { throw Fail("key") }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv)) }

    // ---------- Dateien: Stücke zu 1 MiB, die IV nennt Datei, Stück und ob es das letzte ist ----------
    private fun pieces(size: Long): Int = maxOf(1L, (size + CHUNK - 1) / CHUNK).toInt()
    fun sealedSize(size: Long): Long = size + pieces(size).toLong() * TAG
    private fun fileKey(raw: ByteArray) = Core.hmac(raw, "files".toByteArray())
    private fun fileIv(file: Int, piece: Int, last: Boolean): ByteArray =
        java.nio.ByteBuffer.allocate(12).putInt(file).putInt(piece).putInt(if (last) 1 else 0).array()

    private fun fill(s: InputStream, buf: ByteArray, want: Int): Int {
        var n = 0
        while (n < want) { val r = s.read(buf, n, want - n); if (r < 0) break; n += r }
        return n
    }

    fun sealFile(raw: ByteArray, index: Int, size: Long, input: InputStream, out: OutputStream, onBytes: (Long) -> Unit) {
        val key = fileKey(raw)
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

    fun openFile(raw: ByteArray, index: Int, size: Long, input: InputStream, out: OutputStream, onBytes: (Long) -> Unit) {
        val key = fileKey(raw)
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
    private fun call(method: String, path: String, body: JSONObject?, auth: String? = null): JSONObject {
        val (code, txt) = try { Api.call(method, path, body?.toString(), auth) } catch (e: IOException) { throw Fail("net") }
        val j = try { JSONObject(txt) } catch (e: Exception) { JSONObject() }
        if (code !in 200..299) throw Fail(j.optString("error", "server"))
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
            phrase = makePhrase()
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
                val c = URL(put.getString(i)).openConnection() as HttpURLConnection
                try {
                    c.requestMethod = "PUT"
                    c.doOutput = true
                    c.connectTimeout = 15000
                    c.readTimeout = 60000
                    c.setFixedLengthStreamingMode(sizes[i])
                    c.outputStream.use { o -> f.open().use { s -> sealFile(raw, i, f.size, s, o) { n -> if (stopped()) throw Fail("abort"); onProgress((done + n) / total) } } }
                    if (c.responseCode !in 200..299) throw Fail("upload")
                } catch (e: Fail) { throw e } catch (e: IOException) { throw Fail("net") } finally { c.disconnect() }
                done += sizes[i]
            }
        } catch (e: Exception) { try { remove(sent) } catch (x: Exception) { }; throw e }
        return sent
    }

    fun remove(s: Sent) { call("DELETE", "/v1/drop/${s.id}", null, s.del) }

    fun parseUrl(s: String): Ref? =
        Regex("/link/d#([A-Za-z0-9_-]{16})\\.([A-Za-z0-9_-]{43})").find(s)?.let { Ref(it.groupValues[1], Core.unb64u(it.groupValues[2])) }

    fun redeem(phrase: String): Ref {
        val (lookup, wrap) = phraseKeys(phrase)
        val r = call("POST", "/v1/phrase", JSONObject().put("l", lookup))
        return Ref(r.getString("id"), unseal(wrap, r.getString("w")))
    }

    fun open(ref: Ref): Content {
        val r = call("GET", "/v1/drop/${ref.id}", null)
        val o = JSONObject(String(unseal(ref.raw, r.getString("b"))))
        val f = o.optJSONArray("f") ?: JSONArray()
        val urls = r.optJSONArray("get") ?: JSONArray()
        return Content(o.optString("d"), (0 until f.length()).map { i ->
            val x = f.getJSONObject(i)
            val name = x.getString("n").replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").trimStart('.').ifBlank { "Datei" }
            Remote(name, x.getLong("s"), x.optString("m", "application/octet-stream"), urls.getString(i), i, ref.raw)
        }, r.optLong("exp") * 1000)
    }

    fun download(f: Remote, out: OutputStream, onProgress: (Float) -> Unit) {
        val c = URL(f.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 60000
            if (c.responseCode !in 200..299) throw Fail("gone")
            val total = sealedSize(f.size).toFloat()
            c.inputStream.use { openFile(f.raw, f.index, f.size, it, out) { n -> onProgress(n / total) } }
        } catch (e: Fail) { throw e } catch (e: IOException) { throw Fail("net") } finally { c.disconnect() }
    }

    fun explain(e: Exception): String = when ((e as? Fail)?.code) {
        "net" -> "Keine Verbindung. Prüfe dein Internet und versuch es noch einmal."
        "rate" -> "Zu viele Versuche. Warte eine Minute."
        "gone" -> "Nicht gefunden. Der Satz stimmt nicht oder die 12 Stunden sind um."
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
