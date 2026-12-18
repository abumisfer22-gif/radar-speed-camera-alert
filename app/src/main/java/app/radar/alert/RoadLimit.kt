package app.radar.alert

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Finds the speed limit of the road you are driving on, from OpenStreetMap "maxspeed" tags.
 * Roads within 400 m are downloaded once and reused until you leave that area.
 */
object RoadLimit {
    private class Way(val pts: List<Pair<Double, Double>>, val limit: Int?, val fwd: Int?, val back: Int?)

    private val io = Executors.newSingleThreadExecutor()
    @Volatile private var ways: List<Way> = emptyList()
    @Volatile private var busy = false
    private var qLat = 999.0
    private var qLon = 999.0
    private var qTime = 0L

    /** Limit of the current road in km/h, or null when unknown. */
    @Volatile var current: Int? = null; private set

    fun reset() { current = null }

    fun update(lat: Double, lon: Double, heading: Double?) {
        current = match(lat, lon, heading)
        val far = qLat > 900 || Geo.dist(qLat, qLon, lat, lon) > 250
        val stale = System.currentTimeMillis() - qTime > 120000
        if ((far || (current == null && stale)) && !busy) fetch(lat, lon)
    }

    /** Nearest road (within 30 m) that runs in the direction of travel. */
    private fun match(lat: Double, lon: Double, heading: Double?): Int? {
        var best: Way? = null
        var bestScore = Double.MAX_VALUE
        var forward = true
        val cosLat = cos(Math.toRadians(lat))
        for (w in ways) {
            for (i in 0 until w.pts.size - 1) {
                val (aLat, aLon) = w.pts[i]
                val (bLat, bLon) = w.pts[i + 1]
                // distance from point to segment, in metres (local flat projection)
                val ax = (aLon - lon) * cosLat * 111320; val ay = (aLat - lat) * 110540
                val bx = (bLon - lon) * cosLat * 111320; val by = (bLat - lat) * 110540
                val dx = bx - ax; val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
                val d = hypot(ax + t * dx, ay + t * dy)
                if (d > 30) continue
                var score = d
                var fwd = true
                if (heading != null) {
                    val segBearing = Geo.bearing(aLat, aLon, bLat, bLon)
                    val diff = Geo.angDiff(segBearing, heading)
                    fwd = diff <= 90
                    val along = min(diff, 180 - diff)          // 0 = same line, 90 = crossing
                    if (along > 40) continue
                    score += along / 2
                }
                if (score < bestScore) { bestScore = score; best = w; forward = fwd }
            }
        }
        val w = best ?: return null
        return (if (forward) w.fwd else w.back) ?: w.limit
    }

    private fun parse(v: String?): Int? {
        if (v.isNullOrBlank()) return null
        val n = v.takeWhile { it.isDigit() }.toIntOrNull() ?: return null
        return if (v.contains("mph")) (n * 1.609).roundToInt() else n
    }

    private fun fetch(lat: Double, lon: Double) {
        busy = true
        qLat = lat; qLon = lon; qTime = System.currentTimeMillis()
        io.execute {
            val q = "[out:json][timeout:15];way(around:400,$lat,$lon)[highway][~\"^maxspeed\"~\".\"];out tags geom;"
            for (u in listOf("https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter")) {
                try {
                    val c = URL(u).openConnection() as HttpURLConnection
                    c.connectTimeout = 10000; c.readTimeout = 20000
                    c.requestMethod = "POST"; c.doOutput = true
                    c.setRequestProperty("User-Agent", "RadarAlertApp/1.1")
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                    if (c.responseCode != 200) continue
                    val els = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("elements")
                    val list = ArrayList<Way>()
                    for (i in 0 until els.length()) {
                        val e = els.getJSONObject(i)
                        val g = e.optJSONArray("geometry") ?: continue
                        val t = e.optJSONObject("tags") ?: continue
                        val pts = (0 until g.length()).map { g.getJSONObject(it).let { p -> p.getDouble("lat") to p.getDouble("lon") } }
                        if (pts.size < 2) continue
                        val oneway = t.optString("oneway") == "-1"
                        var f = parse(t.optString("maxspeed:forward", null))
                        var b = parse(t.optString("maxspeed:backward", null))
                        if (oneway) { val x = f; f = b; b = x }
                        val all = parse(t.optString("maxspeed", null))
                        if (all == null && f == null && b == null) continue
                        list.add(Way(if (oneway) pts.reversed() else pts, all, f, b))
                    }
                    ways = list
                    break
                } catch (e: Exception) { /* try next server */ }
            }
            busy = false
        }
    }
}
