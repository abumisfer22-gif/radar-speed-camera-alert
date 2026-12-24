package app.radar.alert.car

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.*
import androidx.car.app.validation.HostValidator
import androidx.car.app.versioning.CarAppApiLevels
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.radar.alert.AlertService
import app.radar.alert.CamStore
import app.radar.alert.DriveState
import app.radar.alert.Geo

/** Android Auto entry point: shows the nearest cameras on the car screen and alerts there too. */
class RadarCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    override fun onCreateSession(): Session = RadarSession()
}

class RadarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = RadarScreen(carContext)
}

class RadarScreen(ctx: CarContext) : Screen(ctx), DefaultLifecycleObserver {

    private val main = Handler(Looper.getMainLooper())
    private var state: DriveState? = AlertService.last
    private var lastRefresh = 0L
    private var lastAlertCam: String? = null

    private val listener: (DriveState) -> Unit = { s ->
        main.post {
            state = s
            val c = s.near
            if (s.alerting && c != null && c.id != lastAlertCam) { lastAlertCam = c.id; showAlert(s) }
            if (!s.alerting) lastAlertCam = null
            val now = System.currentTimeMillis()
            if (now - lastRefresh > 4000 || !AlertService.running) { lastRefresh = now; invalidate() }
        }
    }

    init { lifecycle.addObserver(this) }

    override fun onStart(owner: LifecycleOwner) {
        AlertService.listeners.add(listener)
        CamStore.load(carContext)
        if (!AlertService.running && hasLocation()) start()
    }

    override fun onStop(owner: LifecycleOwner) { AlertService.listeners.remove(listener) }

    private fun hasLocation() =
        carContext.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun start() {
        if (!hasLocation()) {
            CarToast.makeText(carContext, "افتح رادار في الجوال واسمح بالموقع", CarToast.LENGTH_LONG).show(); return
        }
        try {
            carContext.startForegroundService(Intent(carContext, AlertService::class.java))
        } catch (e: Exception) {
            CarToast.makeText(carContext, "افتح رادار في الجوال واضغط ابدأ", CarToast.LENGTH_LONG).show()
        }
        invalidate()
    }

    private fun stop() {
        carContext.startService(Intent(carContext, AlertService::class.java).setAction(AlertService.STOP))
        invalidate()
    }

    private fun showAlert(s: DriveState) {
        val c = s.near ?: return
        val title = "${s.near?.label ?: "كاميرا رصد آلي"} بعد ${Geo.fmt(s.nearDist)}"
        val sub = (c.maxspeed ?: s.roadLimit)?.let { "السرعة المحددة $it كم/س" } ?: "سرعتك ${s.speedKmh} كم/س"
        try {
            if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_5) {
                carContext.getCarService(AppManager::class.java).showAlert(
                    Alert.Builder(1, CarText.create(title), 8000).setSubtitle(CarText.create(sub)).build())
                return
            }
        } catch (e: Exception) { }
        CarToast.makeText(carContext, "$title • $sub", CarToast.LENGTH_LONG).show()
    }

    override fun onGetTemplate(): Template {
        val s = state
        val running = AlertService.running
        val list = ItemList.Builder()
        if (!running) {
            list.setNoItemsMessage("رادار متوقف. اضغط «تشغيل»")
        } else if (s == null || s.lat == 0.0) {
            list.setNoItemsMessage("جاري تحديد الموقع…")
        } else {
            val limit = s.near?.takeIf { s.alerting }?.maxspeed ?: s.roadLimit
            list.addItem(Row.Builder()
                .setTitle("سرعتك ${s.speedKmh} كم/س" + (limit?.let { "  •  الحد $it" } ?: ""))
                .addText(if (s.alerting) "⚠ كاميرا بعد ${Geo.fmt(s.nearDist)}" else "لا توجد كاميرا قريبة أمامك")
                .build())
            val near = CamStore.all
                .map { it to Geo.dist(s.lat, s.lon, it.lat, it.lon) }
                .filter { it.second < 5000 }
                .sortedBy { it.second }
                .take(5)
            for ((c, d) in near) {
                val place = Place.Builder(CarLocation.create(c.lat, c.lon))
                    .setMarker(PlaceMarker.Builder().setColor(if (c.user) CarColor.YELLOW else CarColor.RED).build())
                    .build()
                list.addItem(Row.Builder()
                    .setTitle("كاميرا ${Geo.fmt(d)}")
                    .addText(c.maxspeed?.let { "السرعة المحددة $it كم/س" } ?: c.name)
                    .setMetadata(Metadata.Builder().setPlace(place).build())
                    .build())
            }
        }
        val toggle = Action.Builder()
            .setTitle(if (running) "إيقاف" else "تشغيل")
            .setOnClickListener { if (AlertService.running) stop() else start() }
            .build()
        return PlaceListMapTemplate.Builder()
            .setTitle("رادار")
            .setHeaderAction(Action.APP_ICON)
            .setItemList(list.build())
            .setActionStrip(ActionStrip.Builder().addAction(toggle).apply {
                if (running) addAction(Action.Builder().setTitle("كاميرا هنا").setOnClickListener {
                    val c = CamStore.quickAdd(carContext)
                    CarToast.makeText(carContext, if (c != null) "تم حفظ الكاميرا" else "ما فيه إشارة GPS", CarToast.LENGTH_SHORT).show()
                }.build())
            }.build())
            .setCurrentLocationEnabled(hasLocation())
            .build()
    }
}
