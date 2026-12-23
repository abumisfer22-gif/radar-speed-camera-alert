package app.radar.alert

import android.content.Context
import android.graphics.Color
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.TilesOverlay

/** Map styles: standard streets, satellite imagery with road/place names, and terrain. */
object MapLayers {
    const val STANDARD = 0
    const val SATELLITE = 1
    const val TERRAIN = 2
    const val NIGHT = 3
    val names = arrayOf("عادية (شوارع)", "قمر صناعي", "تضاريس", "ليلية (داكنة)")

    /** Turns the light street map dark blue, to match the app and be easy on the eyes at night. */
    private val nightFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix(floatArrayOf(
        -0.21f, -0.42f, -0.08f, 0f, 205f,
        -0.20f, -0.40f, -0.08f, 0f, 212f,
        -0.17f, -0.34f, -0.07f, 0f, 222f,
        0f, 0f, 0f, 1f, 0f
    )))

    /** Esri ArcGIS Online tiles use z/y/x order. */
    private class Esri(name: String, service: String, ext: String, maxZoom: Int) : OnlineTileSourceBase(
        name, 0, maxZoom, 256, ext,
        arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/$service/MapServer/tile/"),
        "Imagery © Esri, Maxar, Earthstar Geographics"
    ) {
        override fun getTileURLString(index: Long) =
            baseUrl + MapTileIndex.getZoom(index) + "/" + MapTileIndex.getY(index) + "/" + MapTileIndex.getX(index)
    }

    private val imagery: OnlineTileSourceBase = Esri("EsriWorldImagery", "World_Imagery", "", 19)
    private val roads: OnlineTileSourceBase = Esri("EsriTransportation", "Reference/World_Transportation", "", 19)
    private val places: OnlineTileSourceBase = Esri("EsriPlaces", "Reference/World_Boundaries_and_Places", "", 19)

    private val labelOverlays = ArrayList<TilesOverlay>()

    fun apply(ctx: Context, map: MapView, type: Int) {
        labelOverlays.forEach { map.overlays.remove(it); it.onDetach(map) }
        labelOverlays.clear()
        map.overlayManager.tilesOverlay.setColorFilter(if (type == NIGHT) nightFilter else null)
        when (type) {
            SATELLITE -> {
                map.setTileSource(imagery)
                // road lines and place names drawn over the photo, below the camera pins
                listOf(roads, places).forEachIndexed { i, src ->
                    val o = TilesOverlay(MapTileProviderBasic(ctx.applicationContext, src), ctx.applicationContext).apply {
                        loadingBackgroundColor = Color.TRANSPARENT
                        loadingLineColor = Color.TRANSPARENT
                    }
                    labelOverlays += o
                    map.overlays.add(i, o)
                }
            }
            TERRAIN -> map.setTileSource(TileSourceFactory.OpenTopo)
            else -> map.setTileSource(TileSourceFactory.MAPNIK)   // STANDARD and NIGHT
        }
        map.invalidate()
    }
}
