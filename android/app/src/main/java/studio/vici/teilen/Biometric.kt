package studio.vici.teilen

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.Executor

/**
 * Entsperrt die App mit der biometrischen Methode, die das jeweilige Gerät anbietet
 * (Fingerabdruck, Gesichtserkennung, Iris – je nach Hardware). Eine echte "Face ID" gibt
 * es nur auf Apple-Geräten; auf Android übernimmt das System die Auswahl der Methode.
 * Keine Fremdbibliothek nötig: nutzt die Framework-Klassen android.hardware.biometrics.*.
 */
object Biometric {
    fun available(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val bm = c.getSystemService(BiometricManager::class.java) ?: return false
        return bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun prompt(a: Activity, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { onResult(false); return }
        val executor = Executor { r -> a.runOnUiThread(r) }
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onResult(true) }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onResult(false) }
            override fun onAuthenticationFailed() { /* falsche Methode erkannt, Dialog bleibt offen */ }
        }
        val dialog = BiometricPrompt.Builder(a)
            .setTitle("Linked entsperren")
            .setSubtitle("Bestätige, dass du es bist")
            .setNegativeButton("Abbrechen", executor) { _, _ -> onResult(false) }
            .build()
        dialog.authenticate(CancellationSignal(), executor, callback)
    }
}
