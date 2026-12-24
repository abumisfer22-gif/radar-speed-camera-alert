package app.radar.alert

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Windshield mode (HUD): a black screen with big bright text, mirrored so that it reads
 * correctly when reflected in the windshield at night. Tap to switch mirroring, back to leave.
 */
class HudActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("radar", MODE_PRIVATE) }
    private lateinit var root: FrameLayout
    private lateinit var speedTv: TextView
    private lateinit var unitTv: TextView
    private lateinit var limitTv: TextView
    private lateinit var camTv: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        speedTv = Ui.text(this, 150f, Ui.GREEN, 800, "0").apply { gravity = Gravity.CENTER; includeFontPadding = false }
        unitTv = Ui.text(this, 26f, Ui.GREEN, 700, "كم/س").apply { gravity = Gravity.CENTER }
        limitTv = Ui.text(this, 34f, Color.WHITE, 700, "").apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@HudActivity, 18), 0, 0) }
        camTv = Ui.text(this, 46f, Ui.RED, 800, "").apply { gravity = Gravity.CENTER; setPadding(0, Ui.dp(this@HudActivity, 18), 0, 0) }
        col.addView(speedTv); col.addView(unitTv); col.addView(limitTv); col.addView(camTv)
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            setOnClickListener {
                val m = !prefs.getBoolean("hudMirror", true)
                prefs.edit().putBoolean("hudMirror", m).apply(); applyMirror()
                Toast.makeText(this@HudActivity, if (m) "معكوس للزجاج" else "عادي", Toast.LENGTH_SHORT).show()
            }
        }
        setContentView(root)
        applyMirror()
        hideBars()
        if (!AlertService.running) Toast.makeText(this, "شغّل الرادار عشان تظهر السرعة والتنبيهات", Toast.LENGTH_LONG).show()
        AlertService.last?.let { render(it) }
    }

    private fun applyMirror() { root.scaleX = if (prefs.getBoolean("hudMirror", true)) -1f else 1f }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else @Suppress("DEPRECATION") {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun render(s: DriveState) {
        val limit = s.near?.takeIf { s.nearDist < 1500 }?.maxspeed ?: s.roadLimit
        val over = limit != null && s.speedKmh > limit + 5
        val color = when { s.gpsLost -> Ui.MUTE; over || s.alerting -> Ui.RED; else -> Ui.GREEN }
        speedTv.text = if (s.gpsLost) "--" else s.speedKmh.toString()
        speedTv.setTextColor(color); unitTv.setTextColor(color)
        limitTv.text = limit?.let { "الحد $it" } ?: ""
        val c = s.near
        camTv.text = if (s.alerting && c != null) "📷 ${Geo.fmt(s.nearDist)}" else ""
        root.setBackgroundColor(if (s.alerting) 0xFF2A0000.toInt() else Color.BLACK)
    }

    private val listener: (DriveState) -> Unit = { runOnUiThread { render(it) } }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }
    override fun onResume() { super.onResume(); AlertService.appVisible = true; AlertService.listeners.add(listener) }
    override fun onPause() { AlertService.listeners.remove(listener); AlertService.appVisible = false; super.onPause() }
}
