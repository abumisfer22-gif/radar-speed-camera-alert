package app.radar.alert

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView

/** Shared palette, type and shapes so every screen (and the floating bubble) looks the same. */
object Ui {
    const val BG = 0xFF0E1726.toInt()
    const val SURFACE = 0xF2172235.toInt()
    const val CHIP = 0xFF22304A.toInt()
    const val INK = 0xFFF4F6FA.toInt()
    const val MUTE = 0xFF8C9AB0.toInt()
    const val AMBER = 0xFFFFB020.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val BLUE = 0xFF2F80ED.toInt()
    const val GREEN = 0xFF27C281.toInt()
    const val ORANGE = 0xFFFF8A00.toInt()
    const val DARK_INK = 0xFF111722.toInt()

    private var regular: Typeface? = null
    private var medium: Typeface? = null
    private var bold: Typeface? = null
    private var black: Typeface? = null

    fun init(c: Context) {
        if (regular != null) return
        val r = c.resources
        regular = r.getFont(R.font.tajawal_regular)
        medium = r.getFont(R.font.tajawal_medium)
        bold = r.getFont(R.font.tajawal_bold)
        black = r.getFont(R.font.tajawal_extrabold)
    }

    fun dp(c: Context, v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), c.resources.displayMetrics).toInt()

    /** weight: 400, 500, 700, 800 */
    fun text(c: Context, size: Float, color: Int = INK, weight: Int = 400, t: String = "") = TextView(c).apply {
        init(c)
        textSize = size; setTextColor(color); text = t
        typeface = when { weight >= 800 -> black; weight >= 700 -> bold; weight >= 500 -> medium; else -> regular }
        includeFontPadding = false
    }

    fun round(c: Context, color: Int, radiusDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(c, radiusDp).toFloat(); setColor(color)
    }

    fun pressable(c: Context, color: Int, radiusDp: Int) =
        RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, color, radiusDp), null)

    /** A round speed-limit road sign: white disc, red ring, number in the middle. */
    fun limitSign(c: Context, sizeDp: Int): Pair<FrameLayout, TextView> {
        val tv = text(c, sizeDp * 0.36f, DARK_INK, 800).apply { gravity = Gravity.CENTER }
        val f = FrameLayout(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL; setColor(Color.WHITE); setStroke(dp(c, (sizeDp / 9).coerceAtLeast(3)), RED)
            }
            addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        return f to tv
    }
}
