package studio.vici.teilen

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Item(val text: String, val from: String, val ts: Long)

object Store {
    fun p(c: Context) = c.applicationContext.getSharedPreferences("teilen", Context.MODE_PRIVATE)

    @Volatile private var cached: Keys? = null

    fun keyBytes(c: Context): ByteArray? = p(c).getString("key", null)?.let { Core.unb64u(it) }

    fun keys(c: Context): Keys? {
        cached?.let { return it }
        val kb = keyBytes(c) ?: return null
        return Core.deriveKeys(kb).also { cached = it }
    }

    fun setKey(c: Context, key: ByteArray) {
        cached = null
        p(c).edit().putString("key", Core.b64u(key)).putString("since", "latest").remove("items").apply()
    }

    fun clear(c: Context) {
        cached = null
        p(c).edit().remove("key").remove("since").remove("items").remove("email").remove("konto_sprache").apply()
    }

    fun email(c: Context): String = p(c).getString("email", "") ?: ""
    fun setEmail(c: Context, e: String) { p(c).edit().putString("email", e).apply() }
    fun seenIntro(c: Context): Boolean = p(c).getBoolean("intro", false)
    fun setSeenIntro(c: Context) { p(c).edit().putBoolean("intro", true).apply() }
    fun flag(c: Context, name: String, def: Boolean): Boolean = p(c).getBoolean("f_$name", def)
    fun setFlag(c: Context, name: String, v: Boolean) { p(c).edit().putBoolean("f_$name", v).apply() }

    fun device(c: Context): String {
        val pr = p(c)
        return pr.getString("dev", null) ?: Core.randomId().also { pr.edit().putString("dev", it).apply() }
    }

    fun since(c: Context): String = p(c).getString("since", "latest") ?: "latest"
    fun setSince(c: Context, v: String) { p(c).edit().putString("since", v).apply() }

    @Synchronized
    fun items(c: Context): List<Item> {
        val arr = try { JSONArray(p(c).getString("items", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            Item(o.getString("d"), o.optString("n", "Gerät"), o.optLong("ts", 0))
        }
    }

    @Synchronized
    fun addItem(c: Context, it: Item) {
        val list = listOf(it) + items(c)
        val arr = JSONArray()
        list.take(20).forEach { x -> arr.put(JSONObject().put("d", x.text).put("n", x.from).put("ts", x.ts)) }
        p(c).edit().putString("items", arr.toString()).apply()
    }
}
