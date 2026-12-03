package studio.vici.teilen

import android.os.Handler
import android.os.Looper

enum class Status { OFF, CONNECTING, ON }

/** Einfache Verbindung zwischen Dienst und Oberfläche (gleicher Prozess). */
object Bus {
    @Volatile var status = Status.OFF
    @Volatile var visible = false
    @Volatile var listener: (() -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())

    fun fire() { handler.post { listener?.invoke() } }
    fun set(s: Status) { status = s; fire() }
}
