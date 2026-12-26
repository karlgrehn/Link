package studio.vici.teilen

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.util.concurrent.Executors

/**
 * Gemeinsame Sitzung: alle mit demselben Schlüssel sehen und ändern denselben Stand, live.
 * Gleiches Verfahren wie class Room in web/link/core.js. Wer hier etwas ändert, muss es dort auch ändern.
 * Der Stand wird nur auf dem Haupt-Thread geändert, das Netz läuft daneben.
 */
class Room(key: ByteArray?, private var lang: String, start: State? = null, private var base: State = State(), private var fresh: Boolean = key == null, private val onChange: (Room) -> Unit, private val onGone: (Room) -> Unit) {
    class F(val i: String, val n: String, val s: Long, val m: String)
    class Upload(val i: String, val src: Drop.Source) { @Volatile var done = 0f; @Volatile var stopped = false }
    class State(val d: String = "", val f: List<F> = emptyList(), val p: Map<String, String> = emptyMap()) {
        fun json(): JSONObject = JSONObject().put("v", 3).put("d", d).put("p", JSONObject(p))
            .put("f", JSONArray(f.map { JSONObject().put("i", it.i).put("n", it.n).put("s", it.s).put("m", it.m) }))
        fun same(o: State) = d == o.d && f.map { it.i } == o.f.map { it.i }
        fun with(d: String = this.d, f: List<F> = this.f, p: Map<String, String> = this.p) = State(d, f, p)
        companion object {
            fun of(o: JSONObject): State {
                val f = o.optJSONArray("f") ?: JSONArray()
                val p = o.optJSONObject("p") ?: JSONObject()
                return State(o.optString("d"), (0 until f.length()).map { f.getJSONObject(it) }.map { F(it.getString("i"), Drop.cleanName(it.getString("n")), it.getLong("s"), it.optString("m")) },
                    Drop.LANGS.filter { p.has(it) && Drop.isPhrase(p.getString(it)) }.associateWith { p.getString(it) })
            }
        }
    }

    val raw: ByteArray = key ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
    val url = "${Drop.SITE}/d#${Core.b64u(raw)}"
    var state: State = start ?: if (key == null) State(p = mapOf(lang to Drop.makePhrase(lang))) else State(); private set
    var loaded = fresh || start != null; private set
    var online = false; private set
    var people = 1; private set
    var problem: String? = null; private set
    var uploads = listOf<Upload>(); private set
    val phrase get() = state.p[lang] ?: ""
    val used get() = state.d.isNotEmpty() || state.f.isNotEmpty() || uploads.isNotEmpty()

    private val id = Core.b64u(Core.hmac(raw, "id".toByteArray())).take(16)
    private val tok = Core.b64u(Core.hmac(raw, "write".toByteArray()))
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newCachedThreadPool()
    private val lock = Object()
    private var rev = 0
    private var saving = false
    private var sent: State? = null
    private var late: Pair<Int, String>? = null
    private var dirty = !state.same(base)
    private var adding = false
    private var ready = !fresh
    private val waiting = mutableListOf<() -> Unit>()
    @Volatile private var stopped = false
    @Volatile private var asleep = false
    @Volatile private var link: HttpURLConnection? = null
    private val flushTask = Runnable { flush() }

    init { if (fresh) create(0) else listen() }

    private fun call(method: String, what: String = "", body: JSONObject? = null) = Drop.call(method, "/v1/room/$id$what", body, tok)
    private fun changed(p: String? = problem) { problem = p; if (!stopped) onChange(this) }
    private fun <T> work(run: () -> T, done: (T?, Exception?) -> Unit) {
        if (stopped) return
        io.execute {
            val (r, e) = try { run() to null } catch (e: Exception) { null to e }
            main.post { if (!stopped) done(r, e) }
        }
    }
    private fun code(e: Exception) = (e as? Drop.Fail)?.code ?: "server"

    private fun create(tries: Int) {
        val l = state.p.keys.first()
        val p = mapOf(l to state.p.getValue(l))
        work({
            val (lookup, wrap) = Drop.phraseKeys(p.getValue(l))
            Drop.call("POST", "/v1/room", JSONObject().put("id", id).put("t", tok).put("b", Drop.seal(raw, State(p = p).json().toString().toByteArray())).put("l", lookup).put("w", Drop.seal(wrap, raw)))
        }) { _, e ->
            when (e?.let { code(it) }) {
                null -> { base = State(p = p); rev = 1; begin() }
                "exists" -> begin() // die Antwort ging verloren, angelegt ist sie
                "taken" -> { state = state.with(p = state.p + (l to Drop.makePhrase(l))); changed(); create(tries) }
                else -> { changed(code(e)); main.postDelayed({ if (!stopped) create(tries + 1) }, minOf(8_000L, 1000L shl minOf(tries, 5))) }
            }
        }
    }
    private fun begin() {
        fresh = false; ready = true
        changed(null)
        waiting.forEach { it() }; waiting.clear()
        if (dirty) soon(0)
        listen()
    }
    private fun whenReady(run: () -> Unit) { if (ready) run() else waiting += run }

    private fun listen() = io.execute {
        var fails = 0
        while (!stopped) {
            synchronized(lock) { while (asleep && !stopped) lock.wait() }
            if (stopped) return@execute
            try {
                val c = URL("${Api.base}/v1/room/$id/stream").openConnection() as HttpURLConnection
                link = c
                c.connectTimeout = 15000
                c.readTimeout = 50000 // der Server meldet sich alle 20 s
                c.setRequestProperty("Authorization", "Bearer $tok")
                if (c.responseCode == 404) { main.post { gone() }; return@execute }
                if (c.responseCode == 200) c.inputStream.bufferedReader().use { r ->
                    var name = ""
                    while (!stopped && !asleep) {
                        val l = r.readLine() ?: break
                        fails = 0
                        if (l.startsWith("event: ")) name = l.substring(7)
                        else if (l.startsWith("data: ")) { val n = name; val o = JSONObject(l.substring(6)); main.post { if (!stopped) event(n, o) } }
                    }
                }
            } catch (e: Exception) { } finally { link?.disconnect() }
            main.post { if (!stopped) { online = false; changed() } }
            if (!asleep) Thread.sleep(minOf(8_000L, 500L shl minOf(fails++, 6)))
        }
    }
    /** Verbindung schließen, solange niemand hinsieht, und danach sofort den neuen Stand holen. */
    fun sleep() { if (stopped) return; flush(); asleep = true; val c = link; io.execute { c?.disconnect() } }
    fun wake() { synchronized(lock) { asleep = false; lock.notifyAll() } }

    private fun event(name: String, o: JSONObject) {
        when (name) {
            "here" -> { people = o.getInt("n"); online = true; changed() }
            "gone" -> gone()
            "state" -> if (saving) late = o.getInt("rev") to o.getString("b") else take(o.getInt("rev"), o.getString("b"))
        }
    }
    private fun gone() { if (!stopped) { stop(); onGone(this) } }

    private fun take(r: Int, b: String) {
        if (r <= rev) return
        val theirs = try { State.of(JSONObject(String(Drop.unseal(raw, b)))) } catch (e: Exception) { return changed("key") }
        // Kam die Antwort auf das eigene Speichern nie an, ist der „fremde“ Stand der eigene.
        val from = sent?.takeIf { it.same(theirs) } ?: base
        state = merge(from, if (loaded) state else state.with(p = emptyMap()), theirs)
        sent = null; base = theirs; rev = r; loaded = true
        if (phrase.isEmpty()) addPhrase()
        if (dirty) soon()
        changed()
    }

    private fun soon(ms: Long = 350) { dirty = true; main.removeCallbacks(flushTask); main.postDelayed(flushTask, ms) }

    /** Speichert sofort. Nie zwei Speichervorgänge gleichzeitig. */
    fun flush() {
        main.removeCallbacks(flushTask)
        if (saving || !dirty || rev == 0 || stopped) return
        val now = state
        val r = rev
        saving = true; dirty = false; sent = now
        work({
            val b = Drop.seal(raw, now.json().toString().toByteArray())
            if (b.length > 200_000) throw Drop.Fail("text_big")
            call("PUT", "", JSONObject().put("rev", r).put("b", b)).getInt("rev")
        }) { n, e ->
            saving = false
            if (n != null) { rev = n; base = now; sent = null; changed(null) }
            else {
                dirty = true
                when (val c = code(e!!)) {
                    "conflict" -> { val o = (e as Drop.Fail).body; take(o.getInt("rev"), o.getString("b")); soon(0) }
                    "gone" -> gone()
                    "text_big" -> { sent = null; changed(c) }
                    else -> { changed(c); soon(3000) }
                }
            }
            late?.let { late = null; if (!stopped) take(it.first, it.second) }
            if (n != null && dirty) soon(0)
        }
    }

    fun setText(d: String) { if (d != state.d) { state = state.with(d = d); soon(if (d.length > 20_000) 1200 else 350) } }

    fun setLang(l: String) { lang = l; if (phrase.isEmpty() && loaded) addPhrase(); changed() }
    private fun addPhrase() {
        if (adding) return
        adding = true
        val l = lang
        val new = Drop.makePhrase(l)
        state = state.with(p = state.p + (l to new))
        whenReady {
            work({ val (lookup, wrap) = Drop.phraseKeys(new); call("POST", "/phrase", JSONObject().put("l", lookup).put("w", Drop.seal(wrap, raw))) }) { _, e ->
                adding = false
                if (e == null) soon(0)
                else { if (state.p[l] == new && base.p[l] == null) state = state.with(p = state.p - l); changed(code(e)) }
            }
        }
    }

    fun addFiles(list: List<Drop.Source>) {
        val sizes = state.f.map { it.s } + uploads.map { it.src.size } + list.map { it.size }
        if (sizes.size > Drop.MAX_FILES) return changed("too_many")
        if (sizes.sum() > Drop.MAX_BYTES) return changed("too_big")
        val rnd = SecureRandom()
        val mine = list.map { Upload(Core.b64u(ByteArray(9).also { b -> rnd.nextBytes(b) }), it) }
        uploads = uploads + mine
        changed(null)
        whenReady { next(mine) }
    }
    private fun next(queue: List<Upload>) {
        val u = queue.firstOrNull() ?: return
        val n = Drop.sealedSize(u.src.size)
        var last = 0L
        work({
            if (u.stopped) throw Drop.Fail("abort")
            val to = call("POST", "/file", JSONObject().put("f", u.i).put("n", n)).getString("put")
            try {
                Drop.upload(to, raw, 0, u.src, "file:${u.i}") { x ->
                    if (u.stopped || stopped) throw Drop.Fail("abort")
                    u.done = x.toFloat() / n
                    if (System.currentTimeMillis() - last > 100) { last = System.currentTimeMillis(); main.post { changed() } }
                }
            } catch (e: Exception) { try { call("DELETE", "/file/${u.i}") } catch (x: Exception) { }; throw e }
        }) { _, e ->
            uploads = uploads - u
            if (e == null) { state = state.with(f = state.f + F(u.i, u.src.name, u.src.size, u.src.mime)); soon(0) }
            changed(e?.let { code(it) }?.takeIf { it != "abort" } ?: problem)
            next(queue.drop(1))
        }
    }
    fun removeFile(i: String) {
        uploads.firstOrNull { it.i == i }?.let { it.stopped = true; return }
        state = state.with(f = state.f.filter { it.i != i })
        soon(0); changed(null)
        // Erst den Stand speichern, dann die Datei löschen, sonst zeigen andere kurz eine tote Zeile.
        main.postDelayed({ work({ call("DELETE", "/file/$i") }) { _, _ -> } }, 1500)
    }
    /** Läuft nicht auf dem Haupt-Thread. */
    fun download(f: F, out: java.io.OutputStream, onProgress: (Float) -> Unit) {
        val get = call("GET", "/file/${f.i}").getString("get")
        Drop.download(Drop.Remote(f.n, f.s, f.m, get, 0, raw), out, "file:${f.i}", onProgress)
    }
    /** Löscht Text, Dateien, Satz und Link für alle. */
    fun wipe(done: (Exception?) -> Unit) = whenReady {
        work({ call("DELETE") }) { _, e -> if (e == null || code(e) == "gone") { stop(); done(null) } else done(e) }
    }
    fun stop() {
        if (stopped) return
        stopped = true
        main.removeCallbacks(flushTask)
        uploads.forEach { it.stopped = true }
        wake()
        val c = link
        io.execute { c?.disconnect() }
        io.shutdown()
    }

    fun save(): String = JSONObject().put("k", Core.b64u(raw)).put("s", state.json()).put("b", base.json()).put("u", used).put("n", fresh).toString()

    companion object {
        class Edit(val s: Int, val e: Int, val text: String)
        /** Die eine Stelle, an der sich zwei Texte unterscheiden. */
        fun edit(from: String, to: String): Edit {
            val s = from.commonPrefixWith(to).length
            val t = from.substring(s).commonSuffixWith(to.substring(s)).length
            return Edit(s, from.length - t, to.substring(s, to.length - t))
        }
        fun mergeText(base: String, mine: String, theirs: String): String {
            if (mine == base || mine == theirs) return theirs
            if (theirs == base) return mine
            val m = edit(base, mine)
            val t = edit(base, theirs)
            val (a, b) = if (m.s < t.s || (m.s == t.s && m.e < t.e)) m to t else t to m
            if (a.e <= b.s) return base.substring(0, a.s) + a.text + base.substring(a.e, b.s) + b.text + base.substring(b.e)
            // Beide an derselben Stelle: nichts verlieren, beide Fassungen behalten.
            val e = maxOf(a.e, b.e)
            fun part(x: Edit) = base.substring(a.s, x.s) + x.text + base.substring(x.e, e)
            val x = part(t)
            val y = part(m)
            return base.substring(0, a.s) + (if (y in x) x else if (x in y) y else x + y) + base.substring(e)
        }
        fun merge(base: State, mine: State, theirs: State): State {
            val had = base.f.map { it.i }.toSet()
            val have = mine.f.map { it.i }.toSet()
            val there = theirs.f.map { it.i }.toSet()
            return State(mergeText(base.d, mine.d, theirs.d),
                theirs.f.filter { it.i in have || it.i !in had } + mine.f.filter { it.i !in had && it.i !in there }, mine.p + theirs.p)
        }
    }
}

/** Die eine Sitzung, die alle Seiten der App zeigen. Sie überlebt das Schließen der App. */
object Rooms {
    var note = ""; private set
    var listener: (() -> Unit)? = null
    private var room: Room? = null
    private const val NOW = "sitzung"
    private const val BEFORE = "sitzung_vorher"

    fun get(c: Context): Room = room ?: restore(c.applicationContext, NOW, "")
    private fun prefs(c: Context) = Store.p(c)

    private fun restore(c: Context, slot: String, text: String): Room {
        val o = try { JSONObject(prefs(c).getString(slot, "") ?: "") } catch (e: Exception) { return enter(c, null, null, Room.State(), text) }
        return enter(c, Core.unb64u(o.getString("k")), Room.State.of(o.getJSONObject("s")), Room.State.of(o.getJSONObject("b")), text, o.optBoolean("n"))
    }
    private fun enter(c: Context, key: ByteArray?, state: Room.State?, base: Room.State, text: String, fresh: Boolean = key == null): Room {
        room?.stop()
        note = text
        Drop.loadWords(c)
        val r = Room(key, Drop.lang(c), state, base, fresh, { x -> if (x === room) { keep(c); listener?.invoke() } }, { x -> if (x === room) gone(c, x) })
        room = r
        keep(c)
        listener?.invoke()
        return r
    }
    private fun keep(c: Context) { room?.let { if (it.loaded) prefs(c).edit().putString(NOW, it.save()).apply() } }
    private fun gone(c: Context, r: Room) {
        if (!r.loaded) restore(c, NOW, "Die geöffnete Sitzung gibt es nicht mehr. Das hier ist deine eigene.")
        else enter(c, null, null, Room.State(), if (r.used) "Die Sitzung wurde auf einem anderen Gerät gelöscht oder ist abgelaufen. Hier ist eine neue." else "")
    }

    /** Fremde Sitzung öffnen. Die eigene bleibt erreichbar, wenn schon etwas darin steht. */
    fun join(c0: Context, raw: ByteArray) {
        val c = c0.applicationContext
        val now = get(c)
        if (now.raw.contentEquals(raw)) return
        leave(c, now)
        enter(c, raw, null, Room.State(), "")
    }
    private fun leave(c: Context, r: Room) { r.flush(); if (r.used && r.loaded) prefs(c).edit().putString(BEFORE, r.save()).apply() }
    /** Die App ist nicht mehr zu sehen: alles sichern, Verbindung schließen. */
    fun pause(c: Context) { room?.let { it.sleep(); keep(c) } }
    fun hasBefore(c: Context) = prefs(c).contains(BEFORE)
    fun back(c0: Context) {
        val c = c0.applicationContext
        val old = prefs(c).getString(BEFORE, null) ?: return
        prefs(c).edit().remove(BEFORE).apply()
        room?.let { leave(c, it) }
        prefs(c).edit().putString(NOW, old).apply()
        restore(c, NOW, "")
    }
    fun fresh(c: Context, text: String = "Neue Sitzung. Die alte läuft auf den anderen Geräten weiter.", keepOld: Boolean = false) {
        val a = c.applicationContext
        room?.let { if (keepOld) leave(a, it) else it.flush() }
        if (!keepOld) prefs(a).edit().remove(BEFORE).apply()
        enter(a, null, null, Room.State(), text)
    }
    fun setLang(c: Context, l: String) { prefs(c).edit().putString("satz_sprache", l).apply(); get(c).setLang(l) }

    /** Öffnet, was in einem Link oder Code steckt: Sitzung auf der Startseite, einzelne Sendung auf ihrer eigenen. */
    fun open(c: Context, text: String): Boolean {
        val ref = Drop.parseUrl(text) ?: return false
        open(c, ref)
        return true
    }
    fun open(c: Context, ref: Drop.Ref) {
        val i = if (ref.id == null) { join(c, ref.raw); android.content.Intent(c, MainActivity::class.java) }
        else android.content.Intent(c, DropActivity::class.java).putExtra("url", "${Drop.SITE}/d#${ref.id}.${Core.b64u(ref.raw)}")
        if (c !is android.app.Activity) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        c.startActivity(i)
    }
}
