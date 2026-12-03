package studio.vici.teilen

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Api {
    val base: String = BuildConfig.SERVER_URL

    fun send(token: String, device: String, blob: String): Boolean {
        val c = URL("$base/v1/send").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("s", device).put("b", blob).toString()
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            return c.responseCode in 200..299
        } finally {
            c.disconnect()
        }
    }
}
