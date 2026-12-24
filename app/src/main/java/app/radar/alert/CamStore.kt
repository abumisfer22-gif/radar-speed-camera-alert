package app.radar.alert

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.*

data class Cam(
    val id: String,
    val lat: Double,
    val lon: Double,
    val maxspeed: Int?,
    val name: String,
    val user: Boolean,
    val community: Boolean = false,
    /** Direction of travel (degrees) the camera applies to; null = both directions. */
    val dir: Double? = null,
    /** One direction, not known yet: taken from your heading the first time you pass it. */
    val learnDir: Boolean = false,
    /** fixed / signal / mobile / avg, or null when not known */
    val type: String? = null
) {
    /** Spoken and shown name, e.g. "كاميرا إشارة". */
    val label get() = CamType.label(type)
}

object CamType {
    const val FIXED = "fixed"; const val SIGNAL = "signal"; const val MOBILE = "mobile"; const val AVG = "avg"
    val all = listOf(FIXED, SIGNAL, MOBILE, AVG)
    fun label(t: String?) = when (t) {
        FIXED -> "كاميرا ثابتة"; SIGNAL -> "كاميرا إشارة"; MOBILE -> "كاميرا متحركة"; AVG -> "كاميرا متوسط سرعة"
        else -> "كاميرا رصد آلي"
    }
    fun choice(t: String?) = when (t) {
        FIXED -> "📷 ثابتة (سرعة)"; SIGNAL -> "🚦 إشارة (قطع إشارة)"; MOBILE -> "🚐 متحركة"; AVG -> "📏 متوسط سرعة"
        else -> "❔ غير محدد"
    }
    /** Reads a type from text such as the issue form's "كاميرا إشارة مرور". */
    fun guess(text: String): String? = when {
        text.contains("إشارة") -> SIGNAL
        text.contains("متحرك") -> MOBILE
        text.contains("متوسط") -> AVG
        text.contains("ثابت") -> FIXED
        else -> null
    }
}

data class Pt(val lat: Double, val lon: Double)

object Geo {
    private const val R = 6371000.0
    fun dist(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val dLat = Math.toRadians(bLat - aLat)
        val dLon = Math.toRadians(bLon - aLon)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * sin(dLon / 2).pow(2)
        return 2 * R * asin(sqrt(h))
    }
    fun bearing(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val y = sin(Math.toRadians(bLon - aLon)) * cos(Math.toRadians(bLat))
        val x = cos(Math.toRadians(aLat)) * sin(Math.toRadians(bLat)) -
                sin(Math.toRadians(aLat)) * cos(Math.toRadians(bLat)) * cos(Math.toRadians(bLon - aLon))
        return (Math.toDegrees(atan2(y, x)) + 360) % 360
    }
    fun angDiff(a: Double, b: Double): Double { val d = abs(a - b) % 360; return if (d > 180) 360 - d else d }
    fun fmt(m: Double): String = if (m >= 1000) String.format("%.1f كم", m / 1000) else "${(m / 10).roundToInt() * 10} م"
}

/** Stores cameras: auto-loaded from OpenStreetMap + ones the user adds. */
object CamStore {
    @Volatile var osm: List<Cam> = emptyList(); private set
    @Volatile var user: List<Cam> = emptyList(); private set
    /** Shared list approved by the project owner (cameras/cameras.json in the GitHub repo). */
    @Volatile var community: List<Cam> = emptyList(); private set
    @Volatile var all: List<Cam> = emptyList(); private set

    private fun rebuild() {
        val o = osm
        // drop community cameras that OpenStreetMap already has (within 40 m)
        val extra = community.filter { c -> o.none { Geo.dist(it.lat, it.lon, c.lat, c.lon) < 40 } }
        all = o + extra + user
    }
    var onChange: (() -> Unit)? = null

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var fetching = false
    private var loaded = false

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        osm = read(File(ctx.filesDir, "osm.json"), false)
        val saved = read(File(ctx.filesDir, "user.json"), true)
        user = dedupe(saved)
        if (user.size != saved.size) saveUser(ctx)
        community = read(File(ctx.filesDir, "community.json"), false).mapIndexed { i, c -> c.copy(id = "c$i", community = true) }
        rebuild()
    }

    /**
     * Merges cameras you saved twice (within 20 m), keeping the details of both:
     * a known direction wins over "learn on next pass", and a speed limit is kept.
     */
    private fun dedupe(list: List<Cam>): List<Cam> {
        val out = ArrayList<Cam>()
        for (c in list) {
            val i = out.indexOfFirst { Geo.dist(it.lat, it.lon, c.lat, c.lon) < 20 }
            if (i < 0) { out += c; continue }
            val a = out[i]
            val dir = a.dir ?: c.dir
            out[i] = a.copy(maxspeed = a.maxspeed ?: c.maxspeed, dir = dir, type = a.type ?: c.type, learnDir = dir == null && (a.learnDir || c.learnDir))
        }
        return out
    }

    private fun read(f: File, isUser: Boolean): List<Cam> = try {
        if (!f.exists()) emptyList() else parse(JSONArray(f.readText()), isUser)
    } catch (e: Exception) { emptyList() }

    private fun parse(a: JSONArray, isUser: Boolean): List<Cam> = (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val lat = o.optDouble("lat", Double.NaN)
        val lon = o.optDouble("lon", o.optDouble("lng", Double.NaN))
        if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
        Cam(
            o.optString("id", (if (isUser) "u" else "o") + i + "_" + System.nanoTime()),
            lat, lon,
            o.optString("maxspeed").filter { it.isDigit() }.toIntOrNull(),
            o.optString("name").ifBlank { o.optString("type").ifBlank { if (isUser) "كاميرا مضافة" else "كاميرا رصد آلي" } },
            isUser,
            dir = o.optDouble("dir", Double.NaN).takeIf { !it.isNaN() },
            learnDir = o.optBoolean("learnDir", false),
            type = o.optString("kind").takeIf { it in CamType.all } ?: CamType.guess(o.optString("type") + " " + o.optString("name"))
        )
    }

    private fun toJson(list: List<Cam>): String = JSONArray().apply {
        list.forEach { c ->
            put(JSONObject().put("id", c.id).put("lat", c.lat).put("lon", c.lon)
                .put("maxspeed", c.maxspeed?.toString() ?: "").put("name", c.name)
                .apply { c.dir?.let { put("dir", Math.round(it).toInt()) }; if (c.learnDir) put("learnDir", true); c.type?.let { put("kind", it) } })
        }
    }.toString()

    private fun saveUser(ctx: Context) {
        val s = toJson(user)
        io.execute { File(ctx.filesDir, "user.json").writeText(s) }
    }

    fun addUser(ctx: Context, lat: Double, lon: Double, maxspeed: Int?, dir: Double? = null, learnDir: Boolean = false, type: String? = null) {
        user = user + Cam("u" + System.currentTimeMillis(), lat, lon, maxspeed, "كاميرا مضافة", true, dir = dir, learnDir = learnDir, type = type)
        saveUser(ctx); rebuild(); onChange?.invoke()
    }

    /**
     * "كاميرا هنا": saves a camera where you are right now, one-way in your direction of travel
     * (or learnt on the next pass if you are stopped). The type is set later from the map.
     * Returns null when there is no GPS position yet.
     */
    fun quickAdd(ctx: Context): Cam? {
        val s = AlertService.last?.takeIf { it.lat != 0.0 && !it.gpsLost } ?: return null
        val dir = s.heading?.takeIf { s.moving }
        addUser(ctx, s.lat, s.lon, null, dir = dir, learnDir = dir == null)
        return user.last()
    }

    fun setType(ctx: Context, id: String, type: String?) {
        if (user.none { it.id == id }) return
        user = user.map { if (it.id == id) it.copy(type = type) else it }
        saveUser(ctx); rebuild(); onChange?.invoke()
    }

    /** Sets which way a camera you added applies: a heading, "learn on next pass", or both ways. */
    fun setDir(ctx: Context, id: String, dir: Double?, learn: Boolean) {
        if (user.none { it.id == id }) return
        user = user.map { if (it.id == id) it.copy(dir = dir, learnDir = learn && dir == null) else it }
        saveUser(ctx); rebuild(); onChange?.invoke()
    }

    fun removeUser(ctx: Context, id: String) {
        user = user.filter { it.id != id }
        saveUser(ctx); rebuild(); onChange?.invoke()
    }

    fun exportUser(): String = toJson(user)

    fun importUser(ctx: Context, text: String): Int {
        val added = parse(JSONArray(text), true).mapIndexed { i, c -> c.copy(id = "u" + System.currentTimeMillis() + "_" + i) }
        val before = user.size
        user = dedupe(user + added)
        saveUser(ctx); rebuild(); onChange?.invoke()
        return user.size - before
    }

    @Volatile private var fetchingCommunity = false

    /** Downloads the shared camera list from GitHub, at most every 6 hours (or when forced). */
    fun refreshCommunity(ctx: Context, force: Boolean = false, done: ((Int?) -> Unit)? = null) {
        val p = ctx.getSharedPreferences("radar", Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - p.getLong("cT", 0) < 6 * 3600000L) return
        if (fetchingCommunity) return
        fetchingCommunity = true
        val app = ctx.applicationContext
        io.execute {
            var n: Int? = null
            try {
                val c = URL(Config.COMMUNITY_URL + "?t=" + System.currentTimeMillis() / 600000).openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 20000
                c.setRequestProperty("User-Agent", "RadarAlertApp/1.1")
                if (c.responseCode == 200) {
                    val text = c.inputStream.bufferedReader().readText()
                    val list = parse(JSONArray(text), false).mapIndexed { i, cam -> cam.copy(id = "c$i", community = true) }
                    File(app.filesDir, "community.json").writeText(text)
                    p.edit().putLong("cT", System.currentTimeMillis()).apply()
                    community = list
                    rebuild()
                    n = list.size
                }
            } catch (e: Exception) { }
            fetchingCommunity = false
            main.post { if (n != null) onChange?.invoke(); done?.invoke(n) }
        }
    }

    /** Downloads cameras within 40 km from OpenStreetMap (Overpass API), at most every 15 km of travel. */
    fun refresh(ctx: Context, lat: Double, lon: Double, force: Boolean, done: ((Int?) -> Unit)? = null) {
        val p = ctx.getSharedPreferences("radar", Context.MODE_PRIVATE)
        if (!p.getBoolean("osm", true)) return
        val fLat = p.getFloat("fLat", 999f).toDouble()
        val fLon = p.getFloat("fLon", 999f).toDouble()
        val fT = p.getLong("fT", 0)
        val fresh = fLat < 900 && Geo.dist(fLat, fLon, lat, lon) < 15000 && System.currentTimeMillis() - fT < 7 * 86400000L
        if ((!force && fresh) || fetching) return
        fetching = true
        val app = ctx.applicationContext
        io.execute {
            var count: Int? = null
            val r = 40000
            val q = "[out:json][timeout:25];(" +
                    "node[\"highway\"=\"speed_camera\"](around:$r,$lat,$lon);" +
                    "node[\"enforcement\"=\"maxspeed\"](around:$r,$lat,$lon);" +
                    "node[\"speed_camera\"](around:$r,$lat,$lon););out body;"
            for (u in listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter", "https://overpass.private.coffee/api/interpreter")) {
                try {
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("User-Agent", "RadarAlertApp/1.0")
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                    if (c.responseCode != 200) continue
                    val els = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("elements")
                    val seen = HashSet<Long>()
                    val list = ArrayList<Cam>()
                    for (i in 0 until els.length()) {
                        val e = els.getJSONObject(i)
                        if (!e.has("lat") || !seen.add(e.getLong("id"))) continue
                        val t = e.optJSONObject("tags") ?: JSONObject()
                        val ms = t.optString("maxspeed").ifBlank { t.optString("maxspeed:forward") }
                        list.add(Cam("osm" + e.getLong("id"), e.getDouble("lat"), e.getDouble("lon"),
                            ms.takeWhile { it.isDigit() }.toIntOrNull(),
                            t.optString("name:ar").ifBlank { t.optString("name") }.ifBlank { "كاميرا رصد آلي" }, false))
                    }
                    File(app.filesDir, "osm.json").writeText(toJson(list))
                    p.edit().putFloat("fLat", lat.toFloat()).putFloat("fLon", lon.toFloat())
                        .putLong("fT", System.currentTimeMillis()).apply()
                    osm = list
                    rebuild()
                    count = list.size
                    break
                } catch (e: Exception) { /* try next server */ }
            }
            fetching = false
            main.post { if (count != null) onChange?.invoke(); done?.invoke(count) }
        }
    }
}
