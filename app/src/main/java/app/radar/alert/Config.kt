package app.radar.alert

import android.net.Uri

/** Where the shared (community) camera list lives and where people propose new cameras. */
object Config {
    const val OWNER = "abumisfer22-gif"
    const val REPO = "radar-speed-camera-alert"
    const val COMMUNITY_URL = "https://raw.githubusercontent.com/$OWNER/$REPO/main/cameras/cameras.json"

    /** Opens GitHub's "new issue" form with the camera already filled in. */
    fun shareUrl(c: Cam): String =
        Uri.parse("https://github.com/$OWNER/$REPO/issues/new").buildUpon()
            .appendQueryParameter("template", "camera.yml")
            .appendQueryParameter("title", "كاميرا جديدة: ${"%.5f".format(java.util.Locale.US, c.lat)}, ${"%.5f".format(java.util.Locale.US, c.lon)}" +
                (c.maxspeed?.let { " • الحد $it" } ?: "") + (c.dir?.let { " • اتجاه ${Math.round(it)}°" } ?: "") +
                (c.type?.let { " • " + CamType.label(it) } ?: ""))
            .appendQueryParameter("lat", "%.6f".format(java.util.Locale.US, c.lat))
            .appendQueryParameter("lon", "%.6f".format(java.util.Locale.US, c.lon))
            .appendQueryParameter("maxspeed", c.maxspeed?.toString() ?: "")
            .appendQueryParameter("type", when (c.type) { CamType.FIXED -> "ثابتة"; CamType.SIGNAL -> "إشارة مرور"; CamType.MOBILE -> "متحركة"; CamType.AVG -> "متوسط سرعة"; else -> "غير متأكد" })
            .build().toString()
}
