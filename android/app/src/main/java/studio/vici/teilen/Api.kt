package studio.vici.teilen

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Api {
    val base: String = BuildConfig.SERVER_URL

    private fun call(method: String, path: String, body: String?, auth: String?): Pair<Int, String> {
        val c = URL("$base$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15000
            c.readTimeout = 20000
            if (auth != null) c.setRequestProperty("Authorization", "Bearer $auth")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val st = if (code in 200..299) c.inputStream else c.errorStream
            return code to (st?.bufferedReader()?.use { it.readText() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    fun send(token: String, device: String, blob: String, live: Boolean = false): Boolean {
        val b = JSONObject().put("s", device).put("b", blob)
        if (live) b.put("l", 1)
        return call("POST", "/v1/send", b.toString(), token).first in 200..299
    }

    /** Holt den Konto-Schlüssel (16 Bytes, Base64url) mit dem Anmelde-JWT. */
    fun accountKey(jwt: String): String? {
        val (code, txt) = call("POST", "/v1/key", "{}", jwt)
        if (code !in 200..299) return null
        return try { JSONObject(txt).getString("key") } catch (e: Exception) { null }
    }

    fun dropPut(blob: String): String? {
        val (code, txt) = call("POST", "/v1/drop", JSONObject().put("b", blob).toString(), null)
        if (code !in 200..299) return null
        return try { JSONObject(txt).getString("id") } catch (e: Exception) { null }
    }

    fun dropGet(id: String): String? {
        val (code, txt) = call("GET", "/v1/drop/$id", null, null)
        if (code !in 200..299) return null
        return try { JSONObject(txt).getString("b") } catch (e: Exception) { null }
    }
}
