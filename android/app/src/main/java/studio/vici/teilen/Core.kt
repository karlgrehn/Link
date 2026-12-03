package studio.vici.teilen

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class Keys(val token: String, val aes: ByteArray)

/** Gleiches Verfahren wie im Web-Client: 128-Bit-Schlüssel, HKDF-SHA256, AES-256-GCM. */
object Core {
    private const val ALPHA = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val rnd = SecureRandom()

    fun b64u(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    fun unb64u(s: String): ByteArray =
        Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun toBase32(bytes: ByteArray): String {
        var bits = 0
        var v = 0
        val sb = StringBuilder()
        for (b in bytes) {
            v = (v shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHA[(v ushr (bits - 5)) and 31])
                bits -= 5
            }
            v = v and ((1 shl bits) - 1)
        }
        if (bits > 0) sb.append(ALPHA[(v shl (5 - bits)) and 31])
        return sb.toString()
    }

    private fun fromBase32(s: String): ByteArray? {
        var bits = 0
        var v = 0
        val out = ArrayList<Byte>()
        for (ch in s) {
            val x = ALPHA.indexOf(ch)
            if (x < 0) return null
            v = (v shl 5) or x
            bits += 5
            if (bits >= 8) {
                out.add(((v ushr (bits - 8)) and 255).toByte())
                bits -= 8
            }
            v = v and ((1 shl bits) - 1)
        }
        return out.toByteArray()
    }

    private fun checkChars(bytes: ByteArray): String {
        val h = MessageDigest.getInstance("SHA-256").digest(bytes)
        val h0 = h[0].toInt() and 255
        val h1 = h[1].toInt() and 255
        return "" + ALPHA[h0 ushr 3] + ALPHA[((h0 and 7) shl 2) or (h1 ushr 6)]
    }

    fun generateKey(): ByteArray = ByteArray(16).also { rnd.nextBytes(it) }

    fun keyText(bytes: ByteArray): String =
        (toBase32(bytes) + checkChars(bytes)).chunked(4).joinToString("-")

    /** Gibt die 16 Schlüssel-Bytes zurück, null bei Tippfehler. */
    fun parseKey(input: String): ByteArray? {
        val clean = input.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
        if (clean.length != 28) return null
        val head = clean.substring(0, 26)
        val raw = fromBase32(head) ?: return null
        if (raw.size < 16) return null
        val key = raw.copyOf(16)
        if (toBase32(key) != head) return null
        if (checkChars(key) != clean.substring(26)) return null
        return key
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun hkdf(ikm: ByteArray, info: String): ByteArray {
        val prk = hmac("teilen-v1".toByteArray(Charsets.UTF_8), ikm)
        return hmac(prk, info.toByteArray(Charsets.UTF_8) + byteArrayOf(1))
    }

    fun deriveKeys(keyBytes: ByteArray): Keys =
        Keys(b64u(hkdf(keyBytes, "auth")), hkdf(keyBytes, "enc"))

    fun encrypt(aes: ByteArray, plain: String): String {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, iv))
        return b64u(iv + c.doFinal(plain.toByteArray(Charsets.UTF_8)))
    }

    fun decrypt(aes: ByteArray, blob: String): String {
        val raw = unb64u(blob)
        require(raw.size >= 28)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        return String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }

    fun randomId(): String = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
}
