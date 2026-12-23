package app.radar.alert

import android.animation.ValueAnimator
import android.graphics.*
import android.view.animation.LinearInterpolator
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay

/**
 * Your position on the map: a navigation arrow while driving, a dot while stopped,
 * a soft circle showing GPS accuracy, and smooth motion between GPS fixes.
 */
class MeOverlay(private val map: MapView) : Overlay() {

    /** Called every animation frame with the drawn position (used to follow it with the map). */
    var onMove: ((GeoPoint) -> Unit)? = null

    private val d = map.resources.displayMetrics.density
    private var lat = Double.NaN
    private var lon = Double.NaN
    private var heading = 0f
    private var accuracy = 0f
    private var moving = false
    private var lost = false
    private val gray = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8C9AB0.toInt() }
    private val grayHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x338C9AB0 }
    private val qMark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private var anim: ValueAnimator? = null
    private val pt = Point()

    private val accFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x262F80ED; style = Paint.Style.FILL }
    private val accLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x592F80ED; style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; setShadowLayer(4 * d, 0f, 1.5f * d, 0x66000000) }
    private val blue = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F80ED.toInt() }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x332F80ED }

    // navigation arrow pointing up, centred on (0,0)
    private val arrow = Path().apply {
        moveTo(0f, -15 * d); lineTo(11 * d, 12 * d); lineTo(0f, 6 * d); lineTo(-11 * d, 12 * d); close()
    }
    private val arrowOutline = Path().apply {
        moveTo(0f, -20 * d); lineTo(15.5f * d, 16 * d); lineTo(0f, 9.5f * d); lineTo(-15.5f * d, 16 * d); close()
    }

    val hasFix get() = !lat.isNaN()
    /** The heading of the arrow as drawn right now (animated), and whether it is shown. */
    val drawnHeading get() = heading
    val isMoving get() = moving
    val position get() = GeoPoint(lat, lon)

    fun update(newLat: Double, newLon: Double, newHeading: Double?, acc: Float, isMoving: Boolean, gpsLost: Boolean = false) {
        lost = gpsLost
        if (gpsLost) { anim?.cancel(); moving = false; if (!lat.isNaN()) { map.invalidate(); return } }
        accuracy = acc
        moving = isMoving && newHeading != null
        if (lat.isNaN()) {
            lat = newLat; lon = newLon; heading = (newHeading ?: 0.0).toFloat()
            map.invalidate(); onMove?.invoke(position); return
        }
        val fromLat = lat; val fromLon = lon; val fromH = heading
        val toH = (newHeading ?: heading.toDouble()).toFloat()
        // turn the short way round (e.g. 350° → 10° goes through 0°)
        var dh = (toH - fromH) % 360f
        if (dh > 180) dh -= 360f
        if (dh < -180) dh += 360f
        anim?.cancel()
        // a jump of more than 300 m (tunnel, first good fix) is not animated
        val jump = Geo.dist(fromLat, fromLon, newLat, newLon) > 300
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (jump) 0 else 950
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                lat = fromLat + (newLat - fromLat) * t
                lon = fromLon + (newLon - fromLon) * t
                heading = (fromH + dh * t + 360f) % 360f
                map.invalidate()
                onMove?.invoke(position)
            }
            start()
        }
    }

    fun clear() { anim?.cancel(); lat = Double.NaN; lon = Double.NaN; map.invalidate() }

    override fun draw(c: Canvas, mv: MapView, shadow: Boolean) {
        if (shadow || lat.isNaN()) return
        val pj = mv.projection
        pj.toPixels(GeoPoint(lat, lon), pt)
        val x = pt.x.toFloat(); val y = pt.y.toFloat()

        // accuracy circle (only when it is bigger than the marker itself)
        val r = pj.metersToPixels(accuracy, lat, mv.zoomLevelDouble)
        if (!lost && r > 22 * d) { c.drawCircle(x, y, r, accFill); c.drawCircle(x, y, r, accLine) }

        if (lost) {
            // no GPS: a grey circle with "?" where we last were
            qMark.textSize = 15 * d
            c.drawCircle(x, y, 17 * d, grayHalo)
            c.drawCircle(x, y, 12 * d, white)
            c.drawCircle(x, y, 9.5f * d, gray)
            c.save(); c.translate(x, y); c.rotate(-mv.mapOrientation)   // keep "?" upright on a turned map
            c.drawText("?", 0f, 5.2f * d, qMark)
            c.restore()
        } else if (moving) {
            c.save()
            c.translate(x, y); c.rotate(heading)
            c.drawPath(arrowOutline, white)
            c.drawPath(arrow, blue)
            c.restore()
        } else {
            c.drawCircle(x, y, 17 * d, halo)
            c.drawCircle(x, y, 10.5f * d, white)
            c.drawCircle(x, y, 7.5f * d, blue)
        }
    }
}
