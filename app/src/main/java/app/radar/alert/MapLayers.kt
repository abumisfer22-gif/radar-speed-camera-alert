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
    val names = arrayOf("عادية (شوارع)", "قمر صناعي", "تضاريس")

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
            else -> map.setTileSource(TileSourceFactory.MAPNIK)
        }
        map.invalidate()
    }
}
