package studio.vici.teilen

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Dasselbe vici-Konto wie in Silence: Neon Auth (Better Auth), E-Mail + Passwort, Bestätigung per 6-stelligem Code. */
object Auth {
    private const val BASE = "https://ep-summer-rain-bauv2z21.neonauth.c-8.eu-central-1.aws.neon.tech/neondb/auth"
    private const val ORIGIN = "https://silence-support.vercel.app"
    private val main = Handler(Looper.getMainLooper())

    private class Res(val code: Int, val text: String, val headers: Map<String, List<String>>) {
        val ok get() = code in 200..299
        fun json(): JSONObject = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        fun message(): String {
            val j = json()
            return j.optString("message").ifBlank { j.optString("error").ifBlank { "Fehler $code" } }
        }
    }

    private fun http(method: String, path: String, body: JSONObject?, extra: Map<String, String> = emptyMap()): Res {
        val con = URL(BASE + path).openConnection() as HttpURLConnection
        try {
            con.requestMethod = method
            con.connectTimeout = 12_000
            con.readTimeout = 20_000
            con.setRequestProperty("Content-Type", "application/json")
            con.setRequestProperty("Origin", ORIGIN)
            extra.forEach { (k, v) -> con.setRequestProperty(k, v) }
            if (body != null) {
                con.doOutput = true
                con.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = con.responseCode
            val st = if (code in 200..299) con.inputStream else con.errorStream
            val txt = st?.bufferedReader()?.use { it.readText() } ?: ""
            return Res(code, txt, con.headerFields.filterKeys { it != null }.mapKeys { it.key.lowercase() })
        } finally {
            con.disconnect()
        }
    }

    private fun cookieOf(r: Res, old: String): String {
        val m = LinkedHashMap<String, String>()
        old.split("; ").filter { it.contains("=") }.forEach { m[it.substringBefore("=")] = it.substringAfter("=") }
        for (h in r.headers["set-cookie"] ?: emptyList()) {
            val kv = h.substringBefore(";")
            val k = kv.substringBefore("=").trim()
            val v = kv.substringAfter("=", "").trim()
            if (v.isEmpty()) m.remove(k) else m[k] = v
        }
        return m.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun async(work: () -> Pair<Boolean, String>, done: (Boolean, String) -> Unit) {
        Thread {
            val r = try { work() } catch (e: Exception) { false to "Keine Verbindung. Versuche es online erneut." }
            main.post { done(r.first, r.second) }
        }.start()
    }

    fun signUp(email: String, pw: String, done: (Boolean, String) -> Unit) = async({
        val r = http("POST", "/sign-up/email", JSONObject().put("email", email).put("password", pw).put("name", email.substringBefore("@").take(24).ifBlank { "Nutzer" }))
        if (r.ok) true to "verify" else false to r.message()
    }, done)

    fun resend(email: String, type: String, done: (Boolean, String) -> Unit) = async({
        val r = http("POST", "/email-otp/send-verification-otp", JSONObject().put("email", email).put("type", type))
        if (r.ok) true to "sent" else false to r.message()
    }, done)

    fun verify(c: Context, email: String, pw: String, otp: String, done: (Boolean, String) -> Unit) {
        val app = c.applicationContext
        async({
            val r = http("POST", "/email-otp/verify-email", JSONObject().put("email", email).put("otp", otp.trim()))
            if (!r.ok) return@async false to r.message()
            finish(app, email, pw, cookieOf(r, ""))
        }, done)
    }

    fun reset(c: Context, email: String, otp: String, pw: String, done: (Boolean, String) -> Unit) {
        val app = c.applicationContext
        async({
            val r = http("POST", "/email-otp/reset-password", JSONObject().put("email", email).put("otp", otp.trim()).put("password", pw))
            if (!r.ok) return@async false to r.message()
            signInNow(app, email, pw)
        }, done)
    }

    fun signIn(c: Context, email: String, pw: String, done: (Boolean, String) -> Unit) {
        val app = c.applicationContext
        async({ signInNow(app, email, pw) }, done)
    }

    private fun signInNow(app: Context, email: String, pw: String): Pair<Boolean, String> {
        val r = http("POST", "/sign-in/email", JSONObject().put("email", email).put("password", pw))
        return when {
            r.ok -> finish(app, email, pw, cookieOf(r, ""))
            r.code == 403 -> {
                try { http("POST", "/email-otp/send-verification-otp", JSONObject().put("email", email).put("type", "email-verification")) } catch (_: Exception) { }
                false to "verify"
            }
            r.code == 401 -> false to "E-Mail oder Passwort stimmt nicht."
            else -> false to r.message()
        }
    }

    /** Sitzung → JWT → Konto-Schlüssel vom Link-Server. Das Konto selbst wird nicht gespeichert, nur der Schlüssel. */
    private fun finish(app: Context, email: String, pw: String, cookie0: String): Pair<Boolean, String> {
        var cookie = cookie0
        var jwt = jwtOf(cookie)
        if (jwt == null) {
            val r = http("POST", "/sign-in/email", JSONObject().put("email", email).put("password", pw))
            if (!r.ok) return false to r.message()
            cookie = cookieOf(r, cookie)
            jwt = jwtOf(cookie)
        }
        if (jwt == null) return false to "Die Anmeldung hat geklappt, aber keine Sitzung gestartet."
        val key = Api.accountKey(jwt) ?: return false to "Linked-Server nicht erreichbar. Versuche es gleich noch einmal."
        Store.setKey(app, Core.unb64u(key))
        Store.setEmail(app, email)
        // Sprache aus dem vici-Konto für den Merksatz. Klappt das nicht, gilt der Standort.
        try {
            val con = URL("https://vici-studios.vercel.app/rest/rpc/sprache").openConnection() as HttpURLConnection
            con.requestMethod = "POST"; con.doOutput = true; con.connectTimeout = 8000; con.readTimeout = 8000
            con.setRequestProperty("Content-Type", "application/json"); con.setRequestProperty("Authorization", "Bearer $jwt")
            con.outputStream.use { it.write("{}".toByteArray()) }
            val l = con.inputStream.bufferedReader().use { it.readText() }.trim('"', ' ', '\n')
            Store.p(app).edit().apply { if (l in Drop.LANGS) putString("konto_sprache", l) else remove("konto_sprache") }.apply()
        } catch (_: Exception) { }
        try { http("POST", "/sign-out", JSONObject(), mapOf("Cookie" to cookie)) } catch (_: Exception) { }
        return true to "ok"
    }

    private fun jwtOf(cookie: String): String? {
        if (cookie.isBlank()) return null
        val r = http("GET", "/get-session", null, mapOf("Cookie" to cookie))
        if (!r.ok) return null
        return r.headers["set-auth-jwt"]?.firstOrNull()?.takeIf { it.isNotBlank() }
    }
}
