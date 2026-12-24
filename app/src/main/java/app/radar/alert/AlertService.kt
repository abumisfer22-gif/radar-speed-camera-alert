package app.radar.alert

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.*
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.Locale

/** What the screen shows, published by the service. */
data class DriveState(
    val lat: Double, val lon: Double, val speedKmh: Int,
    val near: Cam?, val nearDist: Double, val alerting: Boolean,
    val heading: Double? = null,
    /** Speed limit of the road you are on (OpenStreetMap), km/h */
    val roadLimit: Int? = null,
    /** GPS accuracy radius in metres */
    val accuracy: Float = 0f,
    /** true while driving (heading is reliable) */
    val moving: Boolean = false,
    /** no GPS fix for a while (tunnel, indoors, GPS off) */
    val gpsLost: Boolean = false
)

/**
 * Runs in the foreground while driving: follows the GPS and warns about cameras ahead
 * by voice, beep, vibration, a notification and a floating bubble on top of Google Maps.
 */
class AlertService : Service(), LocationListener {

    companion object {
        @Volatile var running = false; private set
        /** Screens that want live updates (phone screen, Android Auto). */
        val listeners = java.util.concurrent.CopyOnWriteArraySet<(DriveState) -> Unit>()
        /** True while the main screen is open: the floating bubble is not needed then. */
        @Volatile var appVisible = false
        var last: DriveState? = null; private set
        const val STOP = "stop"
        /** Set when the car's Bluetooth started the service, so disconnecting it may stop it. */
        const val EXTRA_BY_CAR = "byCar"
        @Volatile var startedByCar = false
        private const val CH_DRIVE = "drive"
        private const val CH_ALERT = "alert"
        private const val N_DRIVE = 1
        private const val N_ALERT = 2
    }

    private lateinit var lm: LocationManager
    private lateinit var nm: NotificationManager
    private lateinit var prefs: android.content.SharedPreferences
    private var audio: AlertAudio? = null
    private var bubble: TextView? = null
    private var wm: WindowManager? = null
    private var prev: Location? = null
    private var fused: FusedLocationProviderClient? = null
    private var moving = false
    private val fusedCb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { onLocationChanged(it) } }
    }
    private var heading: Double? = null
    private val stage = HashMap<String, Int>()   // cam id -> 1 (first warning) / 2 (close)
    private var lastNotifText = ""
    private var lastFixAt = 0L
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Every few seconds: if the GPS has gone quiet, tell the screen so the marker shows it. */
    private val gpsWatch = object : Runnable {
        override fun run() {
            val lost = android.os.SystemClock.elapsedRealtime() - lastFixAt > 10000
            last?.let { s ->
                if (lost && !s.gpsLost) {
                    val l = s.copy(gpsLost = true, moving = false, speedKmh = 0)
                    last = l; listeners.forEach { it(l) }
                }
            }
            main.postDelayed(this, 3000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences("radar", MODE_PRIVATE)
        CamStore.load(this)
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_DRIVE, "أثناء القيادة", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "تنبيهات الكاميرات", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(true); vibrationPattern = longArrayOf(0, 300, 150, 300)
        })
        audio = AlertAudio(this)
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { stopSelf(); return START_NOT_STICKY }
        if (!running) startedByCar = intent?.getBooleanExtra(EXTRA_BY_CAR, false) == true
        val n = driveNotif("جاري البحث عن إشارة GPS…")
        if (Build.VERSION.SDK_INT >= 29) startForeground(N_DRIVE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        else startForeground(N_DRIVE, n)
        if (!running) {
            running = true
            startLocation()
            main.postDelayed(gpsWatch, 3000)
            showBubble()
            CamStore.refreshCommunity(this)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        main.removeCallbacks(gpsWatch)
        try { lm.removeUpdates(this) } catch (e: Exception) { }
        try { fused?.removeLocationUpdates(fusedCb) } catch (e: Exception) { }
        hideBubble()
        audio?.shutdown(); audio = null
        nm.cancel(N_ALERT)
        last = null
        startedByCar = false
        RoadLimit.reset()
        listeners.forEach { it(DriveState(0.0, 0.0, 0, null, 0.0, false)) }
        super.onDestroy()
    }

    // ---------- location ----------
    /**
     * Google's fused location (GPS + Wi-Fi + motion sensors) is more accurate and steadier than raw GPS;
     * phones without Google services fall back to GPS.
     */
    @SuppressLint("MissingPermission")
    private fun startLocation() {
        val gms = try {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(this) == ConnectionResult.SUCCESS
        } catch (e: Exception) { false }
        if (gms) {
            try {
                val f = LocationServices.getFusedLocationProviderClient(this)
                f.requestLocationUpdates(
                    LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                        .setMinUpdateIntervalMillis(500L)
                        .setWaitForAccurateLocation(false)
                        .build(),
                    fusedCb, Looper.getMainLooper())
                fused = f
                return
            } catch (e: Exception) { }
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) { }
    }

    override fun onLocationChanged(l: Location) {
        val p = prev
        // Prefer GPS; ignore coarse network fixes once GPS works
        if (l.provider == LocationManager.NETWORK_PROVIDER && p?.provider == LocationManager.GPS_PROVIDER &&
            l.time - p.time < 10000) return
        // Skip a fix much worse than a recent good one (e.g. a Wi-Fi guess while GPS is fine)
        if (p != null && l.hasAccuracy() && p.hasAccuracy() && l.accuracy > 50 && l.accuracy > p.accuracy * 3 &&
            l.time - p.time < 10000) return
        if (p != null && l.time <= p.time) return

        var speed = if (l.hasSpeed()) l.speed.toDouble() else 0.0
        if (!l.hasSpeed() && p != null) {
            val dt = (l.time - p.time) / 1000.0
            if (dt > 0) speed = l.distanceTo(p) / dt
        }
        // Heading is only trustworthy when moving; keep the last one while stopped
        if (speed > 1.5) {
            if (l.hasBearing()) heading = l.bearing.toDouble()
            else if (p != null && l.distanceTo(p) > 5) heading = ((p.bearingTo(l) + 360) % 360).toDouble()
        }
        moving = speed > 1.5 || (moving && speed > 0.8)   // small hysteresis so the arrow doesn't flicker
        prev = l
        lastFixAt = android.os.SystemClock.elapsedRealtime()

        CamStore.refresh(this, l.latitude, l.longitude, false)
        if (prefs.getBoolean("roadLimit", true) && (!l.hasAccuracy() || l.accuracy < 50))
            RoadLimit.update(l.latitude, l.longitude, heading)
        evaluate(l.latitude, l.longitude, speed, if (l.hasAccuracy()) l.accuracy else 0f)
    }

    private fun evaluate(lat: Double, lon: Double, speed: Double, accuracy: Float) {
        val alertDist = prefs.getInt("dist", 600).toDouble()
        val aheadOnly = prefs.getBoolean("ahead", true)
        var best: Cam? = null
        var bestD = Double.MAX_VALUE
        val h = heading
        for (c in CamStore.all) {
            val d = Geo.dist(lat, lon, c.lat, c.lon)
            // a one-way camera: learn its direction the first time we drive past it
            if (c.learnDir && h != null && speed > 4 && d < 40) { CamStore.setDir(this, c.id, h, false); continue }
            // a one-way camera only counts when we travel the same way (the other carriageway is ignored)
            if (c.dir != null && h != null && speed > 2 && Geo.angDiff(c.dir, h) > 60) continue
            if (aheadOnly && h != null && speed > 2 && d > 60 &&
                Geo.angDiff(Geo.bearing(lat, lon, c.lat, c.lon), h) > 50) continue
            if (d < bestD) { bestD = d; best = c }
        }
        checkMobilePassed(lat, lon)
        // forget cameras we've passed
        stage.keys.toList().forEach { id ->
            val c = CamStore.all.find { it.id == id }
            if (c == null || Geo.dist(lat, lon, c.lat, c.lon) > alertDist + 300) stage.remove(id)
        }
        val kmh = (speed * 3.6).toInt()
        val alerting = best != null && bestD <= alertDist
        if (alerting) warn(best!!, bestD, kmh) else nm.cancel(N_ALERT)

        val text = when {
            best == null -> "لا توجد كاميرات أمامك • ${CamStore.all.size} كاميرا في القاعدة"
            else -> "أقرب كاميرا ${Geo.fmt(bestD)}" + (best.maxspeed?.let { " • الحد $it" } ?: "")
        }
        if (text != lastNotifText) { lastNotifText = text; nm.notify(N_DRIVE, driveNotif(text)) }
        val road = if (prefs.getBoolean("roadLimit", true)) RoadLimit.current else null
        checkSpeeding(kmh, road, alerting)
        updateBubble(kmh, best, bestD, alerting, road)

        val s = DriveState(lat, lon, kmh, best, bestD, alerting, heading, road, accuracy, moving)
        last = s
        listeners.forEach { it(s) }
    }

    /** Mobile cameras you added that you drove right past on this trip. */
    private val passedMobile = HashSet<String>()

    /**
     * After you drive past a mobile camera you added, asks whether it is still there:
     * "غير موجودة" deletes it, "موجودة" keeps it. Asked once per pass, answered from the notification.
     */
    private fun checkMobilePassed(lat: Double, lon: Double) {
        for (c in CamStore.user) {
            if (c.type != CamType.MOBILE) continue
            val d = Geo.dist(lat, lon, c.lat, c.lon)
            if (d < 50) passedMobile += c.id
            else if (d > 200 && passedMobile.remove(c.id)) askMobile(c)
        }
    }

    private fun askMobile(c: Cam) {
        val nid = 1000 + (c.id.hashCode() and 0xFFFF)
        fun act(gone: Boolean, req: Int) = PendingIntent.getBroadcast(this, nid * 2 + req,
            Intent(this, MobileCamReceiver::class.java).setAction(MobileCamReceiver.ACTION)
                .putExtra(MobileCamReceiver.EXTRA_ID, c.id).putExtra(MobileCamReceiver.EXTRA_GONE, gone)
                .putExtra(MobileCamReceiver.EXTRA_NOTIF, nid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(nid, Notification.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("مرّيت على الكاميرا المتحركة")
            .setContentText("هل كانت موجودة في مكانها؟")
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(null, "✓ موجودة", act(false, 0)).build())
            .addAction(Notification.Action.Builder(null, "✗ غير موجودة – احذفها", act(true, 1)).build())
            .setAutoCancel(true).build())
        audio?.alert("مرّيت على الكاميرا المتحركة. هل كانت موجودة؟ جاوب من الإشعار لما توقف.", beeps = 0)
    }

    private fun warn(c: Cam, d: Double, kmh: Int) {
        val st = stage[c.id] ?: 0
        if (st < 1) {
            stage[c.id] = 1
            vibrate(longArrayOf(0, 300, 150, 300))
            val m = ((d / 50).toInt() * 50).coerceAtLeast(50)
            audio?.alert("تنبيه. ${c.label} بعد $m متر" + (c.maxspeed?.let { ". السرعة المحددة $it" } ?: ""), beeps = 2)
            nm.notify(N_ALERT, Notification.Builder(this, CH_ALERT)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle("⚠ ${c.label} بعد ${Geo.fmt(d)}")
                .setContentText(c.maxspeed?.let { "السرعة المحددة $it كم/س" } ?: c.name)
                .setCategory(Notification.CATEGORY_NAVIGATION)
                .setTimeoutAfter(30000).setAutoCancel(true).build())
        } else if (st < 2 && d < 200) {
            stage[c.id] = 2
            vibrate(longArrayOf(0, 500))
            val lim = c.maxspeed
            audio?.alert(if (lim != null && kmh > lim) "خفف السرعة" else null, beeps = 3)
        }
    }

    private var overCount = 0
    private var lastSpeedWarn = 0L

    /** Warns once in a while when you stay above the road's limit (5 km/h margin). */
    private fun checkSpeeding(kmh: Int, limit: Int?, cameraAlert: Boolean) {
        if (limit == null || !prefs.getBoolean("speedWarn", true)) { overCount = 0; return }
        if (kmh > limit + 5) overCount++ else overCount = 0
        val now = System.currentTimeMillis()
        if (overCount >= 4 && !cameraAlert && now - lastSpeedWarn > 45000) {
            lastSpeedWarn = now
            audio?.alert("تجاوزت السرعة المحددة. الحد $limit", beeps = 1)
        }
    }

    private fun vibrate(p: LongArray) {
        val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
        try { v.vibrate(VibrationEffect.createWaveform(p, -1)) } catch (e: Exception) { }
    }

    private fun driveNotif(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, AlertService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH_DRIVE)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("رادار يعمل")
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }

    // ---------- floating bubble over Google Maps ----------
    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (!prefs.getBoolean("overlay", true) || !Settings.canDrawOverlays(this) || bubble != null) return
        val w = getSystemService(WINDOW_SERVICE) as WindowManager
        val tv = Ui.text(this, 15f, Color.WHITE, 700, "رادار").apply {
            gravity = Gravity.CENTER; setLineSpacing(0f, 1.15f)
            setPadding(dp(16), dp(10), dp(16), dp(10)); elevation = dp(8).toFloat()
            compoundDrawablePadding = dp(8)
            background = GradientDrawable().apply { cornerRadius = dp(26).toFloat(); setColor(0xF0172235.toInt()); setStroke(dp(1), 0x33FFFFFF) }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(12); y = dp(140) }
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true
                    lp.x = sx + dx; lp.y = sy + dy; w.updateViewLayout(v, lp)
                }
                MotionEvent.ACTION_UP -> if (!moved) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            true
        }
        try { w.addView(tv, lp); bubble = tv; wm = w } catch (e: Exception) { }
    }

    private fun hideBubble() { bubble?.let { try { wm?.removeView(it) } catch (e: Exception) { } }; bubble = null }

    private fun updateBubble(kmh: Int, c: Cam?, d: Double, alerting: Boolean, road: Int?) {
        val b = bubble ?: return
        b.visibility = if (appVisible) View.GONE else View.VISIBLE
        b.text = if (alerting && c != null) "كاميرا ${Geo.fmt(d)}" + ((c.maxspeed ?: road)?.let { "\nالحد $it • سرعتك $kmh" } ?: "\nسرعتك $kmh")
                 else "$kmh كم/س" + (road?.let { " • الحد $it" } ?: "") + (c?.let { "\nكاميرا ${Geo.fmt(d)}" } ?: "")
        b.textSize = if (alerting) 19f else 15f
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(if (alerting) R.drawable.ic_cam else 0, 0, 0, 0)
        val speeding = road != null && kmh > road + 5
        (b.background as GradientDrawable).setColor(when {
            alerting -> 0xF2FF3B30.toInt()
            speeding -> 0xF2C2410C.toInt()
            else -> 0xF0172235.toInt()
        })
    }
}
