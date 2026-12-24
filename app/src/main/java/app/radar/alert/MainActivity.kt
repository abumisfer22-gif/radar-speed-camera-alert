package app.radar.alert

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.*
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object { const val ACTION_START = "app.radar.alert.START" }

    private lateinit var map: MapView
    private lateinit var speedTv: TextView
    private lateinit var nearLabel: TextView
    private lateinit var nearTv: TextView
    private lateinit var subTv: TextView
    private lateinit var topSign: FrameLayout
    private lateinit var topSignTv: TextView
    private lateinit var alertBox: LinearLayout
    private lateinit var alertDist: TextView
    private lateinit var alertSub: TextView
    private lateinit var alertSign: FrameLayout
    private lateinit var alertSignTv: TextView
    private lateinit var alertBar: View
    private lateinit var startBtn: LinearLayout
    private lateinit var startIcon: ImageView
    private lateinit var startTv: TextView
    private lateinit var addChip: View
    private val prefs by lazy { getSharedPreferences("radar", MODE_PRIVATE) }
    private lateinit var meLayer: MeOverlay
    private var zoomedIn = false
    private val camMarkers = ArrayList<Marker>()
    private var follow = true
    private var addMode = false
    private var openMapsAfterStart = false
    private val testAudio by lazy { AlertAudio(this) }
    private lateinit var topCard: View
    private lateinit var alertTitle: TextView
    private lateinit var quickBtn: View

    private fun dp(v: Int) = Ui.dp(this, v)
    private fun txt(size: Float, color: Int = Ui.INK, weight: Int = 400, t: String = "") = Ui.text(this, size, color, weight, t)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        Configuration.getInstance().userAgentValue = packageName
        Configuration.getInstance().osmdroidBasePath = filesDir
        Configuration.getInstance().osmdroidTileCache = cacheDir
        CamStore.load(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        CamStore.onChange = { drawCams() }
        drawCams()
        CamStore.refreshCommunity(this)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** "Connected to the car – tap to start" notification lands here. */
    private fun handleIntent(i: Intent?) {
        if (i?.action == ACTION_START && !AlertService.running) toggle(false)
    }

    // ---------- UI ----------
    private fun buildUi() {
        val root = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; setBackgroundColor(Ui.BG) }
        map = MapView(this).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            isTilesScaledToDpi = true
            controller.setZoom(12.0)
            controller.setCenter(GeoPoint(24.7136, 46.6753))
            setOnTouchListener { _, _ -> follow = false; false }
        }
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean { if (!addMode) return false; askAdd(p); return true }
            override fun longPressHelper(p: GeoPoint): Boolean { askAdd(p); return true }
        }))
        meLayer = MeOverlay(map).apply {
            onMove = { p ->
                if (follow) {
                    // heading-up: turn the map so the arrow always points to the top of the screen
                    if (prefs.getBoolean("headingUp", true) && meLayer.isMoving) map.setMapOrientation(-meLayer.drawnHeading, false)
                    map.controller.setCenter(p)
                }
            }
        }
        map.overlays.add(meLayer)
        root.addView(map, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ----- top card: speed | nearest camera | limit sign -----
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = Ui.round(this@MainActivity, Ui.SURFACE, 24); elevation = dp(6).toFloat()
            setPadding(dp(16), dp(12), dp(14), dp(12))
        }
        val speedCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        speedTv = txt(38f, Ui.INK, 800, "0").apply { gravity = Gravity.CENTER; includeFontPadding = false }
        speedCol.addView(speedTv)
        speedCol.addView(txt(12f, Ui.MUTE, 500, "كم/س").apply { gravity = Gravity.CENTER; setPadding(0, dp(2), 0, 0) })
        top.addView(speedCol, LinearLayout.LayoutParams(dp(68), WRAP_CONTENT))
        top.addView(View(this).apply { setBackgroundColor(0x22FFFFFF) }, LinearLayout.LayoutParams(dp(1), dp(46)).apply { marginStart = dp(10); marginEnd = dp(14) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        nearLabel = txt(13f, Ui.MUTE, 500, "رادار جاهز")
        nearTv = txt(22f, Ui.INK, 700, "اضغط ابدأ القيادة").apply { setPadding(0, dp(4), 0, dp(4)); maxLines = 1 }
        subTv = txt(13f, Ui.MUTE, 400).apply { maxLines = 1 }
        info.addView(nearLabel); info.addView(nearTv); info.addView(subTv)
        top.addView(info, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        Ui.limitSign(this, 54).let { (f, t) -> topSign = f; topSignTv = t }
        topSign.visibility = View.GONE
        top.addView(topSign, LinearLayout.LayoutParams(dp(54), dp(54)).apply { marginStart = dp(8) })
        root.addView(top, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply { setMargins(dp(12), dp(12), dp(12), 0) })
        topCard = top

        // ----- map style button (standard / satellite / terrain) -----
        val layersBtn = FrameLayout(this).apply {
            background = Ui.round(this@MainActivity, Ui.SURFACE, 24); elevation = dp(6).toFloat()
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_layers); imageTintList = ColorStateList.valueOf(Ui.INK) },
                FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            contentDescription = "نوع الخريطة"
            setOnClickListener { chooseMapType() }
        }
        root.addView(layersBtn, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.LEFT).apply { setMargins(dp(12), dp(124), 0, 0) })

        // ----- windshield (HUD) mode button, under the layers button -----
        val hudBtn = FrameLayout(this).apply {
            background = Ui.round(this@MainActivity, Ui.SURFACE, 24); elevation = dp(6).toFloat()
            addView(txt(13f, Ui.INK, 800, "HUD").apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            contentDescription = "وضع الزجاج الأمامي"
            setOnClickListener { openHud() }
        }
        root.addView(hudBtn, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.LEFT).apply { setMargins(dp(12), dp(180), 0, 0) })

        // ----- alert card -----
        alertBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Ui.round(this@MainActivity, Ui.RED, 24)
            elevation = dp(10).toFloat(); setPadding(dp(18), dp(16), dp(18), dp(16)); visibility = View.GONE
        }
        val aRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val camBadge = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33FFFFFF) }
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_cam) },
                FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        }
        aRow.addView(camBadge, LinearLayout.LayoutParams(dp(56), dp(56)))
        val aText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(10), 0) }
        alertTitle = txt(16f, Color.WHITE, 700, "كاميرا رصد آلي")
        aText.addView(alertTitle)
        alertDist = txt(44f, Color.WHITE, 800).apply { setPadding(0, dp(4), 0, dp(2)) }
        alertSub = txt(14f, 0xE6FFFFFF.toInt(), 500)
        aText.addView(alertDist); aText.addView(alertSub)
        aRow.addView(aText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        Ui.limitSign(this, 64).let { (f, t) -> alertSign = f; alertSignTv = t }
        aRow.addView(alertSign, LinearLayout.LayoutParams(dp(64), dp(64)))
        alertBox.addView(aRow)
        val track = FrameLayout(this).apply { background = Ui.round(this@MainActivity, 0x40FFFFFF, 3) }
        alertBar = View(this).apply { background = Ui.round(this@MainActivity, Color.WHITE, 3) }
        track.addView(alertBar, FrameLayout.LayoutParams(0, MATCH_PARENT, Gravity.START))
        alertBox.addView(track, LinearLayout.LayoutParams(MATCH_PARENT, dp(6)).apply { topMargin = dp(14) })
        root.addView(alertBox, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP).apply { setMargins(dp(12), dp(118), dp(12), 0) })

        // ----- bottom panel -----
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; elevation = dp(12).toFloat()
            background = GradientDrawable().apply {
                setColor(Ui.BG); val r = dp(28).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(16), dp(16), dp(16), dp(10))
        }
        startBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isClickable = true
            setOnClickListener { toggle(false) }
        }
        startIcon = ImageView(this)
        startTv = txt(18f, Ui.DARK_INK, 800)
        startBtn.addView(startIcon, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) })
        startBtn.addView(startTv)
        startBtn.elevation = dp(3).toFloat()
        panel.addView(startBtn, LinearLayout.LayoutParams(MATCH_PARENT, dp(54)))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun chip(icon: Int, tint: Int, label: String, onClick: () -> Unit): View {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true
                background = Ui.pressable(this@MainActivity, Color.TRANSPARENT, 16); setPadding(0, dp(6), 0, dp(4))
                setOnClickListener { onClick() }
            }
            val circle = FrameLayout(this).apply {
                tag = "circle"
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.CHIP) }
                addView(ImageView(this@MainActivity).apply { setImageResource(icon); imageTintList = ColorStateList.valueOf(tint) },
                    FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            }
            col.addView(circle, LinearLayout.LayoutParams(dp(46), dp(46)))
            col.addView(txt(12f, Ui.MUTE, 500, label).apply { gravity = Gravity.CENTER; maxLines = 1; setPadding(0, dp(6), 0, 0) })
            row.addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            return col
        }
        chip(R.drawable.ic_map, Ui.BLUE, "Google Maps") { if (AlertService.running) openGoogleMaps() else toggle(true) }
        chip(R.drawable.ic_locate, Ui.INK, "موقعي") {
            follow = true
            if (meLayer.hasFix) { map.controller.animateTo(meLayer.position); if (map.zoomLevelDouble < 15) map.controller.setZoom(16.5) }
            else toast("ابدأ القيادة لتحديد موقعك")
        }
        addChip = chip(R.drawable.ic_add_pin, Ui.ORANGE, "إضافة كاميرا") { setAddMode(!addMode) }
        chip(R.drawable.ic_settings, Ui.INK, "الإعدادات") { settings() }
        panel.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))

        // ----- "كاميرا هنا": one tap saves a camera where you are, while driving -----
        quickBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; isClickable = true
            background = Ui.pressable(this@MainActivity, Ui.ORANGE, 30); elevation = dp(8).toFloat()
            setPadding(dp(18), 0, dp(20), 0)
            addView(ImageView(this@MainActivity).apply { setImageResource(R.drawable.ic_add_pin); imageTintList = ColorStateList.valueOf(Color.WHITE) },
                LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) })
            addView(txt(17f, Color.WHITE, 800, "كاميرا هنا"))
            visibility = View.GONE
            setOnClickListener { quickAdd() }
        }
        root.addView(quickBtn, FrameLayout.LayoutParams(WRAP_CONTENT, dp(60), Gravity.BOTTOM or Gravity.RIGHT).apply { setMargins(0, 0, dp(14), dp(200)) })
        panel.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            (quickBtn.layoutParams as FrameLayout.LayoutParams).let { if (it.bottomMargin != v.height + dp(14)) { it.bottomMargin = v.height + dp(14); quickBtn.requestLayout() } }
        }

        // map credits, just above the bottom panel
        val credits = org.osmdroid.views.overlay.CopyrightOverlay(this).apply { setTextSize(10); setTextColor(0xFF5A6478.toInt()) }
        map.overlays.add(0, credits)

        // Android 15 draws the app under the status and navigation bars: keep the cards clear of them,
        // and place the alert card and layers button just under the top card.
        root.setOnApplyWindowInsetsListener { _, ins ->
            val topInset: Int; val bottomInset: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                topInset = b.top; bottomInset = b.bottom
            } else @Suppress("DEPRECATION") { topInset = ins.systemWindowInsetTop; bottomInset = ins.systemWindowInsetBottom }
            (top.layoutParams as FrameLayout.LayoutParams).topMargin = topInset + dp(10)
            top.requestLayout()
            panel.setPadding(dp(16), dp(16), dp(16), bottomInset + dp(10))
            ins
        }
        top.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
            (layersBtn.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != bottom + dp(10)) { it.topMargin = bottom + dp(10); layersBtn.requestLayout() } }
            (hudBtn.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != bottom + dp(64)) { it.topMargin = bottom + dp(64); hudBtn.requestLayout() } }
            (alertBox.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != bottom + dp(10)) { it.topMargin = bottom + dp(10); alertBox.requestLayout() } }
        }
        panel.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> credits.setOffset(dp(8), v.height + dp(4)); map.invalidate() }
        MapLayers.apply(this, map, prefs.getInt("mapType", MapLayers.STANDARD))

        setContentView(root)
        setRunningUi(false)
    }

    private fun setAddMode(on: Boolean) {
        addMode = on
        (addChip.findViewWithTag<View>("circle").background as GradientDrawable).setColor(if (on) Ui.ORANGE else Ui.CHIP)
        ((addChip.findViewWithTag<FrameLayout>("circle")).getChildAt(0) as ImageView).imageTintList =
            ColorStateList.valueOf(if (on) Color.WHITE else Ui.ORANGE)
        if (on) toast("اضغط على الخريطة مكان الكاميرا")
    }

    /** Best position we know: the running service, the drawn marker, or the phone's last known fix. */
    private fun knownLocation(): Pair<Double, Double>? {
        AlertService.last?.takeIf { it.lat != 0.0 }?.let { return it.lat to it.lon }
        if (meLayer.hasFix) return meLayer.position.latitude to meLayer.position.longitude
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
        return try {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }
                .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
        } catch (e: SecurityException) { null }
    }

    private fun refreshAll() {
        val loc = knownLocation()
        val dlg = AlertDialog.Builder(this).setTitle("تحديث الكاميرات")
            .setMessage("جاري التحميل…").setPositiveButton("حسناً", null).show()
        var comm: String? = null
        var osm: String? = if (loc == null) "OpenStreetMap: موقعك غير معروف – اضغط «تشغيل الرادار» وانتظر تحديد موقعك ثم أعد المحاولة" else null
        fun show() {
            dlg.setMessage(listOf(osm ?: "OpenStreetMap: جاري التحميل…", comm ?: "القاعدة المشتركة: جاري التحميل…",
                "المجموع: ${CamStore.all.size} كاميرا").joinToString("\n\n"))
        }
        CamStore.refreshCommunity(this, true) { n ->
            comm = if (n == null) "القاعدة المشتركة: تعذر الاتصال" else "القاعدة المشتركة: $n كاميرا"
            show()
        }
        if (loc != null) CamStore.refresh(this, loc.first, loc.second, true) { n ->
            osm = if (n == null) "OpenStreetMap: تعذر الاتصال بالخادم – تأكد من الإنترنت وأعد المحاولة"
                  else "OpenStreetMap: $n كاميرا حولك (40 كم)"
            show()
        }
        show()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    private fun centerOn(lat: Double, lon: Double) {
        map.controller.animateTo(GeoPoint(lat, lon))
        if (map.zoomLevelDouble < 15) map.controller.setZoom(16.0)
    }

    private fun drawCams() {
        map.overlays.removeAll(camMarkers.toSet()); camMarkers.clear()
        val camIc = getDrawable(R.drawable.pin_cam)
        val userIc = getDrawable(R.drawable.pin_user)
        val typeIc = mapOf(CamType.FIXED to camIc, CamType.SIGNAL to getDrawable(R.drawable.pin_signal),
            CamType.MOBILE to getDrawable(R.drawable.pin_mobile), CamType.AVG to getDrawable(R.drawable.pin_avg))
        for (c in CamStore.all) {
            val m = Marker(map).apply {
                position = GeoPoint(c.lat, c.lon); icon = typeIc[c.type] ?: if (c.user) userIc else camIc
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                setOnMarkerClickListener { _, _ -> camDialog(c); true }
            }
            camMarkers.add(m); map.overlays.add(m)
        }
        map.invalidate()
        if (AlertService.last == null) subTv.text = "${CamStore.all.size} كاميرا محفوظة"
    }

    private fun camDialog(c: Cam) {
        val src = when { c.user -> "أضفتها أنت"; c.community -> "من قاعدة رادار المشتركة"; else -> "من OpenStreetMap" }
        val title = c.label + (c.maxspeed?.let { " • الحد $it" } ?: "") + "\n" + src
        val actions = mutableListOf<Pair<String, () -> Unit>>("فتح في Google Maps" to { openInMaps(c) })
        if (c.user) {
            actions += when {
                c.dir != null -> "الاتجاه: واحد ✓ — اجعلها للاتجاهين" to { CamStore.setDir(this, c.id, null, false); toast("صارت تنبّه في الاتجاهين") }
                c.learnDir -> "الاتجاه: يتحدد أول ما تمر — اجعلها للاتجاهين" to { CamStore.setDir(this, c.id, null, false); toast("صارت تنبّه في الاتجاهين") }
                else -> "الاتجاه: الاتجاهين — اجعلها اتجاه واحد" to {
                    CamStore.setDir(this, c.id, null, true)
                    toast("مرّ من عندها بالاتجاه المطلوب، وبعدها ما تنبّهك في الطريق المعاكس")
                }
            }
            actions += "النوع: ${CamType.choice(c.type)} — تغيير" to { pickType(c.type) { t -> CamStore.setType(this, c.id, t); toast("صارت: ${CamType.label(t)}") } }
            actions += "شارك مع الجميع" to { shareCam(c) }
            actions += "حذف" to { CamStore.removeUser(this, c.id); toast("تم الحذف") }
        }
        AlertDialog.Builder(this).setTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton("إغلاق", null).show()
    }

    /** Asks for a camera type; null = not known. */
    private fun pickType(cur: String?, done: (String?) -> Unit) {
        val opts = CamType.all + listOf<String?>(null)
        AlertDialog.Builder(this).setTitle("نوع الكاميرا")
            .setSingleChoiceItems(opts.map { CamType.choice(it) }.toTypedArray(), opts.indexOf(cur)) { d, i -> d.dismiss(); done(opts[i]) }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun openInMaps(c: Cam) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("geo:${c.lat},${c.lon}?q=${c.lat},${c.lon}(${Uri.encode(c.name)})"))
        i.setPackage("com.google.android.apps.maps")
        try { startActivity(i) } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=${c.lat},${c.lon}")))
        }
    }

    /** Opens a prefilled GitHub form; once the owner approves it, the camera reaches every user. */
    private fun shareCam(c: Cam) {
        AlertDialog.Builder(this).setTitle("مشاركة الكاميرا مع الجميع")
            .setMessage("بيفتح لك نموذج في GitHub فيه موقع الكاميرا جاهز. اضغط «Submit» (يحتاج حساب GitHub). بعد مراجعتها والموافقة عليها تظهر لكل مستخدمي رادار.")
            .setPositiveButton("متابعة") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Config.shareUrl(c)))) }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun field(hint: String, value: String = "") = EditText(this).apply {
        this.hint = hint; setText(value); inputType = InputType.TYPE_CLASS_NUMBER; textSize = 17f
        setTextColor(Ui.INK); setHintTextColor(Ui.MUTE); typeface = Ui.text(this@MainActivity, 1f, weight = 500).typeface
    }

    private fun padded(v: View) = FrameLayout(this).apply { setPadding(dp(22), dp(4), dp(22), 0); addView(v) }

    private fun askAdd(p: GeoPoint) {
        val input = field("السرعة المحددة (اختياري)")
        // your current heading counts only if you are driving and close to the new camera
        val s = AlertService.last
        val myHeading = s?.heading?.takeIf { s.moving && Geo.dist(s.lat, s.lon, p.latitude, p.longitude) < 500 }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(input) }
        fun opt(g: RadioGroup, id: Int, label: String) = RadioButton(this).apply {
            this.id = id; text = label; textSize = 15f; setTextColor(Ui.INK)
            typeface = txt(1f, weight = 500).typeface; setPadding(dp(8), dp(6), 0, dp(6))
        }.also { g.addView(it) }
        box.addView(txt(13f, Ui.MUTE, 500, "نوع الكاميرا:").apply { setPadding(0, dp(12), 0, 0) })
        val types = RadioGroup(this)
        CamType.all.forEachIndexed { i, t -> opt(types, 10 + i, CamType.choice(t)) }
        types.check(10)
        box.addView(types)
        box.addView(txt(13f, Ui.MUTE, 500, "تنبّه في:").apply { setPadding(0, dp(12), 0, 0) })
        val group = RadioGroup(this)
        fun opt(id: Int, label: String) = opt(group, id, label)
        opt(1, if (myHeading != null) "اتجاه واحد (نفس اتجاه سيري الحين)" else "اتجاه واحد (يتحدد أول ما أمرّ من عندها)")
        opt(2, "الاتجاهين")
        group.check(1)
        box.addView(group)
        AlertDialog.Builder(this).setTitle("إضافة كاميرا هنا؟").setView(ScrollView(this).apply { addView(padded(box)) })
            .setPositiveButton("إضافة") { _, _ ->
                val oneWay = group.checkedRadioButtonId == 1
                CamStore.addUser(this, p.latitude, p.longitude, input.text.toString().toIntOrNull(),
                    dir = if (oneWay) myHeading else null, learnDir = oneWay && myHeading == null,
                    type = CamType.all.getOrNull(types.checkedRadioButtonId - 10))
                setAddMode(false)
                toast(if (oneWay && myHeading == null) "تمت الإضافة – مرّ من عندها بالاتجاه المطلوب ليتحدد اتجاهها" else "تمت إضافة الكاميرا")
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun chooseMapType() {
        val cur = prefs.getInt("mapType", MapLayers.STANDARD)
        AlertDialog.Builder(this).setTitle("نوع الخريطة")
            .setSingleChoiceItems(MapLayers.names, cur) { d, i ->
                prefs.edit().putInt("mapType", i).apply()
                MapLayers.apply(this, map, i)
                d.dismiss()
            }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun about() {
        val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "" }
        val msg = """رادار – تنبيه كاميرات الرصد الآلي
الإصدار $ver

© 2026 abumisfer22
جميع حقوق التطبيق محفوظة لمالكه.
منشور كمصدر مفتوح بترخيص MIT.

حقوق أطراف أخرى:
• بيانات الخريطة والكاميرات © مساهمو OpenStreetMap (ODbL)
• صور القمر الصناعي © Esri, Maxar, Earthstar Geographics
• خريطة التضاريس © OpenTopoMap (CC-BY-SA)
• خط Tajawal – SIL Open Font License 1.1

التطبيق مساعد فقط. التزم دائماً بالسرعة المحددة وأنظمة المرور."""
        AlertDialog.Builder(this).setTitle("حول التطبيق").setMessage(msg)
            .setPositiveButton("حسناً", null)
            .setNeutralButton("صفحة التطبيق") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${Config.OWNER}/${Config.REPO}")))
            }.show()
    }

    private fun settings() {
        testAudioUsed = true
        testAudio   // start the voice engine now, so the test button speaks on the first press
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22), dp(4), dp(22), 0) }
        box.addView(txt(13f, Ui.MUTE, 500, "مسافة التنبيه (متر)"))
        val dist = field("600", prefs.getInt("dist", 600).toString())
        box.addView(dist)
        fun check(key: String, label: String) = CheckBox(this).apply {
            text = label; isChecked = prefs.getBoolean(key, true); textSize = 15.5f; setTextColor(Ui.INK)
            typeface = txt(1f, weight = 500).typeface; setPadding(dp(8), dp(10), 0, dp(10))
        }.also { box.addView(it) }
        val voice = check("voice", "تنبيه صوتي بالعربي")
        val beep = check("beep", "صفارة تنبيه")
        val ahead = check("ahead", "نبّه فقط على الكاميرات أمامي")
        val overlay = check("overlay", "فقاعة عائمة فوق Google Maps")
        val osm = check("osm", "تحميل الكاميرات تلقائياً")
        val road = check("roadLimit", "عرض السرعة المحددة للطريق")
        val speedWarn = check("speedWarn", "تنبيه إذا تجاوزت السرعة المحددة")
        val headingUp = check("headingUp", "الخريطة تدور مع اتجاهي (السهم دائماً للأعلى)")
        val pauseMusic = check("pauseMusic", "إيقاف الموسيقى مؤقتاً أثناء التنبيه (بدونها تنخفض فقط)")
        val boost = check("boost", "رفع الصوت تلقائياً أثناء التنبيه")
        box.addView(Button(this).apply {
            text = "🔊 تجربة صوت التنبيه"; textSize = 15f; isAllCaps = false
            setOnClickListener {
                // try the current choices before saving them
                prefs.edit().putBoolean("pauseMusic", pauseMusic.isChecked).putBoolean("boost", boost.isChecked).apply()
                testAudio.alert("تنبيه. كاميرا رصد آلي بعد 500 متر. السرعة المحددة 120", beeps = 2)
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        box.addView(txt(12.5f, Ui.MUTE, 400,
            "البيانات من OpenStreetMap وقد لا تكون كاملة؛ أضف الكاميرات الناقصة بالضغط المطوّل على الخريطة. التزم دائماً بالسرعة المحددة.\n\n© 2026 abumisfer22 – رادار")
            .apply { setLineSpacing(0f, 1.3f); setPadding(0, dp(10), 0, 0) })
        AlertDialog.Builder(this).setTitle("الإعدادات").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("حفظ") { _, _ ->
                prefs.edit().putInt("dist", (dist.text.toString().toIntOrNull() ?: 600).coerceIn(100, 3000))
                    .putBoolean("voice", voice.isChecked).putBoolean("beep", beep.isChecked)
                    .putBoolean("ahead", ahead.isChecked).putBoolean("overlay", overlay.isChecked)
                    .putBoolean("osm", osm.isChecked).putBoolean("roadLimit", road.isChecked)
                    .putBoolean("speedWarn", speedWarn.isChecked).putBoolean("headingUp", headingUp.isChecked)
                    .putBoolean("pauseMusic", pauseMusic.isChecked).putBoolean("boost", boost.isChecked).apply()
                if (!headingUp.isChecked) map.setMapOrientation(0f)
                if (overlay.isChecked && !Settings.canDrawOverlays(this)) askOverlay()
            }
            .setNeutralButton("المزيد") { _, _ -> more() }
            .setNegativeButton("إلغاء", null).show()
    }

    private fun more() {
        val car = prefs.getString("carName", null)
        val items = arrayOf("تحديث الكاميرات الآن", "نسخ كاميراتي (تصدير)", "استيراد كاميرات",
            if (car == null) "التشغيل التلقائي مع السيارة" else "التشغيل مع السيارة: $car", "حول التطبيق وحقوق الملكية")
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> {
                    refreshAll()
                }
                3 -> carSetup()
                4 -> about()
                1 -> {
                    (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("cams", CamStore.exportUser()))
                    toast("تم النسخ – أرسلها لمن تريد")
                }
                2 -> {
                    val e = EditText(this).apply { hint = "[{\"lat\":24.7,\"lon\":46.6}]"; minLines = 3; setTextColor(Ui.INK); setHintTextColor(Ui.MUTE) }
                    AlertDialog.Builder(this).setTitle("الصق قائمة الكاميرات").setView(padded(e))
                        .setPositiveButton("استيراد") { _, _ ->
                            try { toast("تم استيراد ${CamStore.importUser(this, e.text.toString())} كاميرا") } catch (x: Exception) { toast("صيغة غير صحيحة") }
                        }.setNegativeButton("إلغاء", null).show()
                }
            }
        }.show()
    }

    private fun askOverlay() {
        AlertDialog.Builder(this).setTitle("الفقاعة العائمة")
            .setMessage("حتى يظهر التنبيه فوق Google Maps، فعّل «الظهور فوق التطبيقات الأخرى» لتطبيق رادار.")
            .setPositiveButton("فتح الإعدادات") { _, _ ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("لاحقاً", null).show()
    }

    // ---------- start / stop ----------
    private fun toggle(withMaps: Boolean) {
        if (AlertService.running) {
            startService(Intent(this, AlertService::class.java).setAction(AlertService.STOP)); return
        }
        openMapsAfterStart = withMaps
        val need = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need += Manifest.permission.ACCESS_FINE_LOCATION; need += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need += Manifest.permission.POST_NOTIFICATIONS
        if (need.isEmpty()) launch() else requestPermissions(need.toTypedArray(), 7)
    }

    // ---------- auto start with the car's Bluetooth ----------
    private fun carSetup() {
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 8); return
        }
        val bt = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        val devices = try { bt?.bondedDevices?.toList() ?: emptyList() } catch (e: SecurityException) { emptyList() }
        if (devices.isEmpty()) { toast("ما فيه أجهزة بلوتوث مقترنة. اقرن جوالك بالسيارة أولاً"); return }
        val names = devices.map { d -> (try { d.name } catch (e: SecurityException) { null }) ?: d.address }
        val b = AlertDialog.Builder(this).setTitle("اختر بلوتوث السيارة")
            .setItems(names.toTypedArray()) { _, i ->
                prefs.edit().putString("carBt", devices[i].address).putString("carName", names[i]).apply()
                toast("رادار بيشتغل تلقائياً مع ${names[i]}")
                askBackgroundLocation()
            }
            .setNegativeButton("إلغاء", null)
        if (prefs.getString("carBt", null) != null) b.setNeutralButton("إيقاف التشغيل التلقائي") { _, _ ->
            prefs.edit().remove("carBt").remove("carName").apply(); toast("تم إيقاف التشغيل التلقائي")
        }
        b.show()
    }

    /** Needed so the GPS works when the car (not you) starts Radar with the screen off. */
    private fun askBackgroundLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED) return
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 10); return
        }
        AlertDialog.Builder(this).setTitle("إذن الموقع في الخلفية")
            .setMessage("عشان يشتغل رادار لحاله لما تركب السيارة والجوال مقفول، اختر في الصفحة الجاية «السماح طوال الوقت» (Allow all the time).")
            .setPositiveButton("متابعة") { _, _ -> requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), 9) }
            .setNegativeButton("لاحقاً", null).show()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        when (code) {
            8 -> { if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) carSetup() else toast("يحتاج إذن الأجهزة القريبة لمعرفة بلوتوث السيارة"); return }
            9 -> return
            10 -> { if (res.firstOrNull() == PackageManager.PERMISSION_GRANTED) askBackgroundLocation(); return }
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) launch()
        else toast("التطبيق يحتاج إذن الموقع للتنبيه بالكاميرات")
    }

    private fun launch() {
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName) && !prefs.getBoolean("askedBattery", false)) {
            // with the screen locked, battery saving can delay or silence the alerts
            prefs.edit().putBoolean("askedBattery", true).apply()
            AlertDialog.Builder(this).setTitle("التنبيه والشاشة مقفلة")
                .setMessage("عشان يشتغل التنبيه وصوته واضح والشاشة مقفلة، اسمح لرادار يشتغل بدون توفير البطارية.")
                .setPositiveButton("سماح") { _, _ ->
                    try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
                    catch (e: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
                .setNegativeButton("لاحقاً", null).show()
        } else if (prefs.getBoolean("overlay", true) && !Settings.canDrawOverlays(this) && !prefs.getBoolean("askedOverlay", false)) {
            prefs.edit().putBoolean("askedOverlay", true).apply(); askOverlay()
        }
        startForegroundService(Intent(this, AlertService::class.java))
        follow = true
        setRunningUi(true)
        if (openMapsAfterStart) openGoogleMaps()
    }

    private fun openGoogleMaps() {
        val i = packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
        if (i != null) startActivity(i)
        else startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps")))
    }

    private fun quickAdd() {
        val c = CamStore.quickAdd(this)
        if (c == null) { toast("ما فيه إشارة GPS للحين"); return }
        Toast.makeText(this, "تم حفظ الكاميرا ✓  حدّد نوعها من الخريطة لما توقف", Toast.LENGTH_LONG).show()
        vibrateShort()
    }

    private fun vibrateShort() {
        val v = if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator
                else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator)
        try { v.vibrate(android.os.VibrationEffect.createOneShot(80, android.os.VibrationEffect.DEFAULT_AMPLITUDE)) } catch (e: Exception) { }
    }

    private fun openHud() {
        if (!AlertService.running) toggle(false)
        startActivity(Intent(this, HudActivity::class.java))
    }

    private fun setRunningUi(on: Boolean) {
        if (::quickBtn.isInitialized) quickBtn.visibility = if (on) View.VISIBLE else View.GONE
        startBtn.background = Ui.pressable(this, if (on) Ui.RED else Ui.AMBER, 18)
        startIcon.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_play)
        val fg = if (on) Color.WHITE else Ui.DARK_INK
        startIcon.imageTintList = ColorStateList.valueOf(fg)
        startTv.setTextColor(fg)
        startTv.text = if (on) "إيقاف" else "ابدأ القيادة"
        if (!on) {
            if (::meLayer.isInitialized) meLayer.clear()
            alertBox.visibility = View.GONE; topSign.visibility = View.GONE
            speedTv.text = "0"; speedTv.setTextColor(Ui.INK)
            nearLabel.text = "رادار جاهز"; nearTv.text = "اضغط ابدأ القيادة"
            subTv.text = "${CamStore.all.size} كاميرا محفوظة"
        }
    }

    private fun render(s: DriveState) {
        if (!AlertService.running) { setRunningUi(false); return }
        setRunningUi(true)
        val c = s.near
        val camLim = c?.maxspeed?.takeIf { s.nearDist < 1500 }
        val lim = camLim ?: s.roadLimit
        speedTv.text = s.speedKmh.toString()
        speedTv.setTextColor(if (lim != null && s.speedKmh > lim + (if (camLim != null) 0 else 5)) Ui.RED else Ui.INK)
        if (c == null) {
            nearLabel.text = "لا توجد كاميرات أمامك"; nearTv.text = "الطريق آمن"
            subTv.text = "${CamStore.all.size} كاميرا في القاعدة"
        } else {
            nearLabel.text = "أقرب كاميرا"; nearTv.text = Geo.fmt(s.nearDist)
            subTv.text = c.maxspeed?.let { "حد الكاميرا $it كم/س" } ?: c.name
        }
        topSign.visibility = if (lim != null && !s.alerting) View.VISIBLE else View.GONE
        topSignTv.text = lim?.toString() ?: ""

        if (s.alerting && c != null) {
            alertBox.visibility = View.VISIBLE
            alertDist.text = Geo.fmt(s.nearDist)
            alertTitle.text = c.label
            alertSub.text = "سرعتك ${s.speedKmh} كم/س"
            val aLim = c.maxspeed ?: s.roadLimit
            alertSign.visibility = if (aLim != null) View.VISIBLE else View.GONE
            alertSignTv.text = aLim?.toString() ?: ""
            val total = prefs.getInt("dist", 600).toDouble()
            val frac = (1 - s.nearDist / total).coerceIn(0.0, 1.0)
            (alertBar.parent as View).post {
                alertBar.layoutParams = alertBar.layoutParams.apply { width = ((alertBar.parent as View).width * frac).roundToInt() }
            }
        } else alertBox.visibility = View.GONE

        // keep the position layer on top of the camera pins
        if (map.overlays.lastOrNull() !== meLayer) { map.overlays.remove(meLayer); map.overlays.add(meLayer) }
        meLayer.update(s.lat, s.lon, s.heading, s.accuracy, s.moving, s.gpsLost)
        if (follow && !zoomedIn) { zoomedIn = true; map.controller.setZoom(16.5); map.controller.setCenter(GeoPoint(s.lat, s.lon)) }
    }

    private val listener: (DriveState) -> Unit = { runOnUiThread { render(it) } }

    private var testAudioUsed = false
    override fun onDestroy() {
        if (testAudioUsed) testAudio.shutdown()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        AlertService.appVisible = true   // the floating bubble hides while the app itself is open
        map.onResume()
        AlertService.listeners.add(listener)
        AlertService.last?.let { render(it) } ?: setRunningUi(AlertService.running)
        drawCams()
    }

    override fun onPause() {
        AlertService.appVisible = false
        AlertService.listeners.remove(listener)
        map.onPause()
        super.onPause()
    }
}
