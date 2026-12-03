package studio.vici.teilen

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import android.graphics.Color
import android.widget.EditText
import android.widget.ImageView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Design nach Karls Kodex: 4 Farben + 1 Akzent, Größen 12/16/24/40, Gewichte 400/600, 8dp-Raster, Radius 12, Ziele min. 48dp. */
object Ui {
    class Palette(val bg: Int, val text: Int, val muted: Int, val line: Int, val accent: Int, val onAccent: Int)

    fun palette(c: Context): Palette {
        return Palette(0xFFFFFFFF.toInt(), 0xFF141412.toInt(), 0xFF6B6A63.toInt(), 0xFFE7E5DE.toInt(), 0xFFD94F1E.toInt(), 0xFFFFFFFF.toInt())
    }

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    private fun regularFont(c: Context): Typeface = try { c.resources.getFont(R.font.hanken) } catch (e: Exception) { Typeface.DEFAULT }

    private fun semiboldFont(c: Context): Typeface {
        val base = regularFont(c)
        return if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, 600, false) else Typeface.create(base, Typeface.BOLD)
    }

    private fun monoFont(c: Context): Typeface = try { c.resources.getFont(R.font.plexmono_regular) } catch (e: Exception) { Typeface.MONOSPACE }

    @Suppress("DEPRECATION")
    fun styleWindow(a: Activity) {
        val p = palette(a)
        a.window.decorView.setBackgroundColor(p.bg)
        a.window.statusBarColor = p.bg
        a.window.navigationBarColor = p.bg
        run {
            var f = a.window.decorView.systemUiVisibility
            f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            a.window.decorView.systemUiVisibility = f
        }
    }

    fun text(c: Context, s: String, size: Int, bold: Boolean = false, muted: Boolean = false, mono: Boolean = false): TextView {
        val p = palette(c)
        return TextView(c).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(if (muted) p.muted else p.text)
            typeface = if (mono) monoFont(c) else if (bold) semiboldFont(c) else regularFont(c)
            setLineSpacing(0f, 1.2f)
            includeFontPadding = false
        }
    }

    fun button(c: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val p = palette(c)
        val bg = GradientDrawable().apply {
            cornerRadius = dp(c, 12).toFloat()
            if (primary) setColor(p.accent) else { setColor(0); setStroke(dp(c, 1), p.line) }
        }
        return TextView(c).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(if (primary) p.onAccent else p.text)
            typeface = semiboldFont(c)
            gravity = Gravity.CENTER
            minHeight = dp(c, 48)
            setPadding(dp(c, 24), 0, dp(c, 24), 0)
            background = RippleDrawable(ColorStateList.valueOf(p.line), bg, null)
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    fun link(c: Context, label: String, onClick: () -> Unit): TextView {
        val p = palette(c)
        return TextView(c).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(p.muted)
            typeface = regularFont(c)
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(c, 48)
            setPadding(dp(c, 8), 0, dp(c, 8), 0)
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    fun field(c: Context, hint: String, lines: Int, caps: Boolean = false, kind: String = "text"): EditText {
        val p = palette(c)
        val bg = GradientDrawable().apply { cornerRadius = dp(c, 12).toFloat(); setColor(0); setStroke(dp(c, 1), p.line) }
        return EditText(c).apply {
            this.hint = hint
            setHintTextColor(p.muted)
            setTextColor(p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = regularFont(c)
            background = bg
            setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16))
            gravity = Gravity.TOP or Gravity.START
            if (lines > 1) {
                minLines = lines
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            } else {
                inputType = when (kind) {
                    "password" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    "email" -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    "number" -> InputType.TYPE_CLASS_NUMBER
                    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                        (if (caps) InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS else 0)
                }
            }
        }
    }

    fun box(c: Context, child: View): View {
        val p = palette(c)
        val bg = GradientDrawable().apply { cornerRadius = dp(c, 12).toFloat(); setColor(0); setStroke(dp(c, 1), p.line) }
        return LinearLayout(c).apply {
            background = bg
            setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16))
            addView(child, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    /** QR-Code (schwarz auf weiß, damit jeder Scanner ihn liest) in weißem Rahmen. */
    fun qr(c: Context, content: String, size: Int = 224): View {
        val hints = mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val scale = 10
        val w = m.width * scale
        val h = m.height * scale
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = if (m.get(x / scale, y / scale)) Color.BLACK else Color.WHITE
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val img = ImageView(c).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
        }
        val frame = LinearLayout(c).apply {
            setBackgroundColor(Color.WHITE)
            setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16))
            addView(img, LinearLayout.LayoutParams(dp(c, size), dp(c, size)))
        }
        return LinearLayout(c).apply { addView(frame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
    }

    fun divider(c: Context): View = View(c).apply { setBackgroundColor(palette(c).line) }

    /** Scrollbare Spalte mit 24dp Rand. Rückgabe: (Scroll-Wurzel, Spalte). */
    fun page(a: Activity): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(a, 24), dp(a, 24), dp(a, 24), dp(a, 48))
        }
        val sv = ScrollView(a).apply {
            setBackgroundColor(palette(a).bg)
            isFillViewport = true
            addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        return Pair(sv, col)
    }

    fun LinearLayout.add(v: View, top: Int = 0, row: Boolean = false) {
        val lp = if (row) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(context, top)
        addView(v, lp)
    }

    /** Zwei Elemente nebeneinander, gleich breit. */
    fun pair(c: Context, a: View, b: View): View = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(c, 4) })
        addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(c, 4) })
    }

    fun copy(c: Context, s: String) {
        val cm = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Link", s))
        Toast.makeText(c, "Kopiert", Toast.LENGTH_SHORT).show()
    }
}
