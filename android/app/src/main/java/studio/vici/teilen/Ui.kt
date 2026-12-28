package studio.vici.teilen

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Build
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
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

/** Gemeinsames Aussehen mit der Webseite: Farbfläche zum Senden, Papier zum Empfangen. Größen 12/14/16/24/32, Gewichte 400/600, Ziele min. 48dp. */
object Ui {
    /** field/deep: Farbfläche zum Senden und das Zeichen darin, mit weißer Schrift. Gleiche Werte wie web/link/style.css. */
    class Palette(val bg: Int, val text: Int, val muted: Int, val line: Int, val accent: Int, val field: Int, val deep: Int)

    private val light = Palette(0xFFFFFFFF.toInt(), 0xFF141412.toInt(), 0xFF66655E.toInt(), 0xFFDEDCD5.toInt(), 0xFFBF4415.toInt(), 0xFFBF4415.toInt(), 0xFFAB3A0F.toInt())
    private val night = Palette(0xFF141412.toInt(), 0xFFF4F2EC.toInt(), 0xFFA5A39A.toInt(), 0xFF35342F.toInt(), 0xFFFF8A57.toInt(), 0xFFA83A10.toInt(), 0xFF93310B.toInt())

    fun dark(c: Context) = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    fun palette(c: Context): Palette = if (dark(c)) night else light

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    private fun regularFont(c: Context): Typeface = try { c.resources.getFont(R.font.hanken) } catch (e: Exception) { Typeface.DEFAULT }

    private fun semiboldFont(c: Context): Typeface {
        val base = regularFont(c)
        return if (Build.VERSION.SDK_INT >= 28) Typeface.create(base, 600, false) else Typeface.create(base, Typeface.BOLD)
    }

    private fun monoFont(c: Context): Typeface = try { c.resources.getFont(R.font.plexmono_regular) } catch (e: Exception) { Typeface.MONOSPACE }

    /** Randlos zeichnen. Die Abstände zu Status- und Navigationsleiste setzt [insets]. */
    @Suppress("DEPRECATION")
    fun styleWindow(a: Activity, onField: Boolean = false) {
        val w = a.window
        w.decorView.setBackgroundColor(palette(a).bg)
        w.statusBarColor = 0
        w.navigationBarColor = 0
        if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
        var f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        if (!dark(a) && !onField) f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        if (!dark(a)) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        w.decorView.systemUiVisibility = f
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    @Suppress("DEPRECATION")
    fun insets(v: View, apply: (l: Int, t: Int, r: Int, b: Int) -> Unit) {
        v.setOnApplyWindowInsetsListener { _, i ->
            if (Build.VERSION.SDK_INT >= 30) {
                val x = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                apply(x.left, x.top, x.right, x.bottom)
            } else apply(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
    }

    /** Das Logo groß und angeschnitten auf der Farbfläche, wie auf der Webseite. */
    class FieldDrawable(private val c: Context) : Drawable() {
        private val p = palette(c)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.deep }
        override fun draw(cv: Canvas) {
            cv.save(); cv.clipRect(bounds); cv.drawColor(p.field)
            val s = dp(c, 300).toFloat() / 100f
            cv.translate(bounds.right - 84 * s, bounds.bottom - 92 * s)
            cv.drawPath(sign(s), paint)
            cv.restore()
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
    }
    /** Das Zeichen: zwei gleiche Hälften, eine zeigt hin, eine zurück. Gleiche Punkte wie in web/link.html. */
    private fun sign(s: Float) = Path().apply {
        moveTo(46 * s, 5 * s); lineTo(46 * s, 87 * s); lineTo(12 * s, 68 * s); close()
        moveTo(54 * s, 95 * s); lineTo(54 * s, 13 * s); lineTo(88 * s, 32 * s); close()
    }

    private fun ripple(c: Context, color: Int, bg: Drawable?, round: Int): RippleDrawable {
        val mask = GradientDrawable().apply { cornerRadius = dp(c, round).toFloat(); setColor(-1) }
        return RippleDrawable(ColorStateList.valueOf((color and 0xFFFFFF) or 0x2E000000), bg, mask)
    }

    fun iconButton(c: Context, icon: Int, label: String, color: Int, onClick: () -> Unit): ImageView = ImageView(c).apply {
        setImageResource(icon)
        setColorFilter(color)
        contentDescription = label
        if (Build.VERSION.SDK_INT >= 26) tooltipText = label
        scaleType = ImageView.ScaleType.CENTER
        minimumWidth = dp(c, 48); minimumHeight = dp(c, 48)
        background = ripple(c, color, null, 24)
        setOnClickListener { onClick() }
    }

    /** Aktion als Zeichen plus Wort, ohne Kasten. */
    fun action(c: Context, icon: Int, label: String, color: Int, onClick: () -> Unit): TextView = TextView(c).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(color)
        typeface = semiboldFont(c)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(c, 48)
        if (icon != 0) {
            val d = c.getDrawable(icon)!!.mutate().apply { setTint(color); setBounds(0, 0, dp(c, 20), dp(c, 20)) }
            setCompoundDrawablesRelative(d, null, null, null)
            compoundDrawablePadding = dp(c, 8)
        }
        setPadding(0, 0, dp(c, 4), 0)
        background = ripple(c, color, null, 8)
        setOnClickListener { onClick() }
    }

    /** Gefüllte Hauptaktion. */
    fun pill(c: Context, label: String, bg: Int, fg: Int, onClick: () -> Unit): TextView = action(c, 0, label, fg, onClick).apply {
        gravity = Gravity.CENTER
        setPadding(dp(c, 24), 0, dp(c, 24), 0)
        background = ripple(c, fg, GradientDrawable().apply { cornerRadius = dp(c, 24).toFloat(); setColor(bg) }, 24)
    }

    /** Aktionen nebeneinander. Passt eine nicht mehr in die Zeile, rutscht sie in die nächste. */
    class Flow(c: Context) : ViewGroup(c) {
        private val gap = dp(c, 24)
        private fun place(width: Int, lay: Boolean): Int {
            var x = 0; var y = 0; var h = 0
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                if (v.visibility == View.GONE) continue
                if (x > 0 && x + v.measuredWidth > width) { x = 0; y += h; h = 0 }
                if (lay) v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
                x += v.measuredWidth + gap; h = maxOf(h, v.measuredHeight)
            }
            return y + h
        }
        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws)
            for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(w, place(w, false))
        }
        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { place(r - l, true) }
    }
    fun flow(c: Context, vararg v: View): Flow = Flow(c).apply { v.forEach { addView(it) } }

    /** Großes Eingabefeld ohne Rahmen, Schrift liegt direkt auf der Fläche. */
    fun plainField(c: Context, hint: String, color: Int, hintColor: Int, lines: Int): EditText = EditText(c).apply {
        this.hint = hint
        setHintTextColor(hintColor)
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
        typeface = regularFont(c)
        background = null
        setPadding(0, dp(c, 8), 0, dp(c, 8))
        gravity = Gravity.TOP or Gravity.START
        minLines = lines
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = GradientDrawable().apply { setColor(color); setSize(dp(c, 2), 0) }
    }

    /** Kopfzeile wie in Android üblich: Zurück-Pfeil und Titel. */
    fun bar(a: Activity, title: String, color: Int = palette(a).text, back: () -> Unit = { a.finish() }): View = LinearLayout(a).apply {
        gravity = Gravity.CENTER_VERTICAL
        val b = iconButton(a, R.drawable.ic_back, "Zurück", color, back)
        addView(b, LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)).apply { leftMargin = -dp(a, 12) })
        addView(Ui.text(a, title, 24, bold = true).apply { setTextColor(color); setPadding(dp(a, 8), 0, 0, 0) })
    }

    fun fileRow(c: Context, name: String, size: Long, color: Int, end: View): View = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(c, 56)
        addView(ImageView(c).apply { setImageResource(R.drawable.ic_file); setColorFilter(color) }, LinearLayout.LayoutParams(dp(c, 20), dp(c, 20)))
        addView(Ui.text(c, name, 16).apply { setTextColor(color); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; setPadding(dp(c, 12), 0, dp(c, 12), 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(Ui.text(c, size(size), 14).apply { setTextColor(color); setPadding(0, 0, dp(c, 8), 0) })
        addView(end)
    }

    fun size(n: Long): String = when {
        n < 1000 -> "$n B"
        n < 1_000_000 -> "${n / 1000} KB"
        else -> String.format(java.util.Locale.GERMANY, "%.1f MB", n / 1e6)
    }

    fun text(c: Context, s: String, size: Int, bold: Boolean = false, muted: Boolean = false, mono: Boolean = false): TextView {
        val p = palette(c)
        return TextView(c).apply {
            text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            setTextColor(if (muted) p.muted else p.text)
            typeface = if (mono) monoFont(c) else if (bold) semiboldFont(c) else regularFont(c)
            setLineSpacing(0f, if (size >= 20) 0.95f else 1.2f) // Familjen Grotesk ist schon weit
            includeFontPadding = false
        }
    }

    fun button(c: Context, label: String, primary: Boolean, onClick: () -> Unit): TextView {
        val p = palette(c)
        return if (primary) pill(c, label, p.text, p.bg, onClick) else action(c, 0, label, p.text, onClick)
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
            isClickable = true
            setOnClickListener { onClick() }
        }
    }

    fun field(c: Context, hint: String, lines: Int, caps: Boolean = false, kind: String = "text"): EditText {
        val p = palette(c)
        val line = GradientDrawable().apply { setColor(0); setStroke(dp(c, 1), p.muted) }
        val bg = android.graphics.drawable.LayerDrawable(arrayOf(line)).apply { val o = -dp(c, 2); setLayerInset(0, o, o, o, 0) }
        return EditText(c).apply {
            this.hint = hint
            setHintTextColor(p.muted)
            setTextColor(p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = regularFont(c)
            background = bg
            setPadding(0, dp(c, 16), 0, dp(c, 16))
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
            typeface = regularFont(c) // Passwortfelder stellen sonst auf Festbreitenschrift um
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

    /** Seite mit Farbfläche: Kopf auf der Farbe, Rest auf dem Hintergrund. Rückgabe: (Wurzel, Farbspalte, untere Spalte). */
    fun fieldPage(a: Activity): Triple<ScrollView, LinearLayout, LinearLayout> {
        val top = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = FieldDrawable(a) }
        val low = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val all = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(top, LinearLayout.LayoutParams(-1, -2)); addView(low, LinearLayout.LayoutParams(-1, -2)) }
        val sv = ScrollView(a).apply { setBackgroundColor(palette(a).bg); isFillViewport = true; addView(all, ViewGroup.LayoutParams(-1, -2)) }
        val m = dp(a, 24)
        insets(sv) { l, t, r, b -> top.setPadding(m + l, t + dp(a, 8), m + r, m); low.setPadding(m + l, m, m + r, b + dp(a, 32)) }
        return Triple(sv, top, low)
    }

    /** Scrollbare Spalte mit 24dp Rand. Rückgabe: (Scroll-Wurzel, Spalte). */
    fun page(a: Activity): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
        }
        val sv = ScrollView(a).apply {
            setBackgroundColor(palette(a).bg)
            isFillViewport = true
            addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val m = dp(a, 24)
        insets(sv) { l, t, r, b -> sv.setPadding(0, t, 0, 0); col.setPadding(m + l, dp(a, 16), m + r, b + dp(a, 32)) }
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
        cm.setPrimaryClip(ClipData.newPlainText("Linked", s))
        Toast.makeText(c, "Kopiert", Toast.LENGTH_SHORT).show()
    }
}
