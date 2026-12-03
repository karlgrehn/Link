package studio.vici.teilen

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.Camera
import android.os.Bundle
import android.view.Gravity
import android.view.TextureView
import android.widget.FrameLayout
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import studio.vici.teilen.Ui.add

/** Scannt einen Link-QR-Code (Teilen in der Nähe). Ohne Google-Dienste (zxing-core + Camera-API). */
@Suppress("DEPRECATION")
class ScanActivity : Activity(), TextureView.SurfaceTextureListener {
    private var camera: Camera? = null
    private lateinit var tv: TextureView
    private lateinit var holder: FrameLayout
    private val reader = MultiFormatReader().apply {
        setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
    }
    @Volatile private var done = false
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.styleWindow(this)
        val p = Ui.palette(this)
        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            setPadding(Ui.dp(this@ScanActivity, 24), Ui.dp(this@ScanActivity, 24), Ui.dp(this@ScanActivity, 24), Ui.dp(this@ScanActivity, 24))
        }
        root.add(Ui.text(this, "QR-Code scannen", 24, bold = true))
        root.add(Ui.text(this, "Halte die Kamera auf den QR-Code.", 16, muted = true), 8)
        holder = FrameLayout(this)
        tv = TextureView(this)
        tv.surfaceTextureListener = this
        holder.addView(tv, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        val lp = android.widget.LinearLayout.LayoutParams(-1, 0, 1f)
        lp.topMargin = Ui.dp(this, 24)
        root.addView(holder, lp)
        root.add(Ui.link(this, "Abbrechen") { finish() }, 8)
        setContentView(root)
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 7)
        } else startCamera(st)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        if (res.isNotEmpty() && res[0] == PackageManager.PERMISSION_GRANTED) {
            if (tv.isAvailable) startCamera(tv.surfaceTexture!!)
        } else {
            android.widget.Toast.makeText(this, "Ohne Kamera-Freigabe geht nur die Eingabe per Hand", android.widget.Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun startCamera(st: SurfaceTexture) {
        try {
            val cam = Camera.open()
            camera = cam
            val params = cam.parameters
            val size = params.supportedPreviewSizes
                .filter { it.width <= 1280 && it.height <= 960 }
                .maxByOrNull { it.width * it.height } ?: params.supportedPreviewSizes[0]
            params.setPreviewSize(size.width, size.height)
            if (params.supportedFocusModes?.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE) == true) {
                params.focusMode = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE
            }
            cam.parameters = params
            cam.setDisplayOrientation(90)
            // Hochformat: Vorschau ist w x h quer, also Seitenverhältnis h/w
            holder.post {
                val width = holder.width
                val height = (width.toFloat() * size.width / size.height).toInt()
                tv.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
            }
            cam.setPreviewTexture(st)
            cam.setPreviewCallback { data, c ->
                if (done || busy) return@setPreviewCallback
                busy = true
                try {
                    val s = c.parameters.previewSize
                    val src = PlanarYUVLuminanceSource(data, s.width, s.height, 0, 0, s.width, s.height, false)
                    val text = reader.decodeWithState(BinaryBitmap(HybridBinarizer(src))).text
                    val m = Regex("([A-Za-z2-9]{4}-){6}[A-Za-z2-9]{4}").find(text)?.value ?: text
                    if (Core.parseKey(m) != null || text.contains("/link/d#")) {
                        done = true
                        setResult(RESULT_OK, Intent().putExtra("key", if (text.contains("/link/d#")) text else m))
                        runOnUiThread { finish() }
                    }
                } catch (e: Exception) {
                    // kein QR-Code im Bild
                } finally {
                    reader.reset()
                    busy = false
                }
            }
            cam.startPreview()
        } catch (e: Exception) {
            android.widget.Toast.makeText(this, "Kamera nicht verfügbar", android.widget.Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { stopCamera(); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private fun stopCamera() {
        try { camera?.setPreviewCallback(null); camera?.stopPreview(); camera?.release() } catch (e: Exception) { }
        camera = null
    }

    override fun onPause() { stopCamera(); super.onPause() }
}
