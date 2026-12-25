package com.simpledriving.app.car

import android.app.Presentation
import android.content.Context
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.view.Display
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.simpledriving.app.data.DEFAULT_MAP_STYLE_URL
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.nav.NavigationUiState
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource

private const val CAR_NIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val CAR_SRC_ROUTE = "sd-car-route"
private const val CAR_SRC_PUCK = "sd-car-puck"
private const val CAR_EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

/**
 * Renders live MapLibre Native vector street maps directly onto the Android Auto head-unit
 * Surface via a VirtualDisplay + Presentation hosting a textureMode MapView.
 */
class CarMapSurfaceRenderer(
    private val carContext: CarContext,
) : SurfaceCallback, DefaultLifecycleObserver {

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: CarMapPresentation? = null
    private var map: MapLibreMap? = null
    private var styleReady = false
    private var loadedStyleUrl = DEFAULT_MAP_STYLE_URL
    private var visibleArea: Rect? = null
    private var latestNavState: NavigationUiState = NavigationUiState()
    private var previewPair: RoundTripPair? = null

    fun attach() {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        val w = surfaceContainer.width.coerceAtLeast(1)
        val h = surfaceContainer.height.coerceAtLeast(1)
        val dpi = surfaceContainer.dpi.coerceAtLeast(120)

        releaseSurface()

        val displayManager = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        virtualDisplay = displayManager.createVirtualDisplay(
            "SimpleDrivingCarMap",
            w,
            h,
            dpi,
            surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        )
        val display = virtualDisplay?.display ?: return

        val pres = CarMapPresentation(carContext, display) { mapLibre ->
            map = mapLibre
            val styleUrl = desiredStyleUrl()
            mapLibre.cameraPosition = CameraPosition.Builder()
                .target(LatLng(45.15, 8.85))
                .zoom(8.0)
                .build()
            mapLibre.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
                ensureCarLayers(style)
                loadedStyleUrl = styleUrl
                styleReady = true
                renderCurrentState()
            }
        }
        presentation = pres
        pres.show()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        renderCurrentState()
    }

    override fun onStableAreaChanged(stableArea: Rect) = Unit

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        releaseSurface()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        map?.scrollBy(-distanceX, -distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        val m = map ?: return
        val nextZoom = (m.cameraPosition.zoom + (scaleFactor - 1.0)).coerceIn(5.0, 18.0)
        m.moveCamera(CameraUpdateFactory.zoomTo(nextZoom))
    }

    fun updateNavigationState(state: NavigationUiState) {
        latestNavState = state
        syncStyleIfNeeded()
        renderCurrentState()
    }

    fun setPreviewPair(pair: RoundTripPair?) {
        previewPair = pair
        renderCurrentState()
    }

    fun recenter() {
        renderCurrentState()
    }

    override fun onDestroy(owner: LifecycleOwner) {
        releaseSurface()
    }

    private fun desiredStyleUrl(): String {
        val dark = carContext.isDarkMode || latestNavState.isNightMode
        return if (dark) CAR_NIGHT_STYLE_URL else DEFAULT_MAP_STYLE_URL
    }

    private fun syncStyleIfNeeded() {
        val m = map ?: return
        val target = desiredStyleUrl()
        if (target != loadedStyleUrl) {
            styleReady = false
            m.setStyle(Style.Builder().fromUri(target)) { style ->
                ensureCarLayers(style)
                loadedStyleUrl = target
                styleReady = true
                renderCurrentState()
            }
        }
    }

    private fun renderCurrentState() {
        val m = map ?: return
        val style = m.style ?: return
        if (!styleReady) return

        val nav = latestNavState
        if (nav.isActive && nav.activeLeg != null) {
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(
                buildCarLineJson(nav.activeLeg.geometry.coordinates)
            )
            style.getSourceAs<GeoJsonSource>(CAR_SRC_PUCK)?.setGeoJson(
                """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[${nav.snappedLon},${nav.snappedLat}]}}]}"""
            )
            val zoom = when {
                nav.currentSpeedKmh >= 95 -> 14.8
                nav.currentSpeedKmh >= 65 -> 15.6
                else -> 16.5
            }
            val leftPad = (visibleArea?.left ?: 0).toDouble()
            val topPad = (visibleArea?.top ?: 120).toDouble()
            val cam = CameraPosition.Builder()
                .target(LatLng(nav.snappedLat, nav.snappedLon))
                .bearing(nav.bearingDeg)
                .tilt(50.0)
                .zoom(zoom)
                .padding(leftPad, topPad, 40.0, 40.0)
                .build()
            m.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 450)
            return
        }

        style.getSourceAs<GeoJsonSource>(CAR_SRC_PUCK)?.setGeoJson(CAR_EMPTY_FC)
        val preview = previewPair
        if (preview != null) {
            val coords = preview.outbound.geometry.coordinates
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(buildCarLineJson(coords))
            if (coords.size >= 2) {
                val builder = LatLngBounds.Builder()
                coords.forEach { if (it.size >= 2) builder.include(LatLng(it[1], it[0])) }
                runCatching {
                    val left = (visibleArea?.left ?: 260) + 40
                    m.animateCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), left, 60, 60, 60), 450)
                }
            }
        } else {
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(CAR_EMPTY_FC)
        }
    }

    private fun ensureCarLayers(style: Style) {
        if (style.getSource(CAR_SRC_ROUTE) == null) style.addSource(GeoJsonSource(CAR_SRC_ROUTE, CAR_EMPTY_FC))
        if (style.getSource(CAR_SRC_PUCK) == null) style.addSource(GeoJsonSource(CAR_SRC_PUCK, CAR_EMPTY_FC))

        if (style.getLayer("sd-car-route-casing") == null) {
            style.addLayer(
                LineLayer("sd-car-route-casing", CAR_SRC_ROUTE).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#0D47A1")),
                    lineWidth(12.0f),
                )
            )
        }
        if (style.getLayer("sd-car-route-line") == null) {
            style.addLayer(
                LineLayer("sd-car-route-line", CAR_SRC_ROUTE).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#4285F4")),
                    lineWidth(8.0f),
                )
            )
        }
        if (style.getLayer("sd-car-puck-halo") == null) {
            style.addLayer(
                CircleLayer("sd-car-puck-halo", CAR_SRC_PUCK).withProperties(
                    circleRadius(22.0f),
                    circleColor(AndroidColor.parseColor("#1A73E8")),
                    circleOpacity(0.24f),
                )
            )
        }
        if (style.getLayer("sd-car-puck-dot") == null) {
            style.addLayer(
                CircleLayer("sd-car-puck-dot", CAR_SRC_PUCK).withProperties(
                    circleRadius(10.0f),
                    circleColor(AndroidColor.parseColor("#1A73E8")),
                    circleStrokeWidth(3.5f),
                    circleStrokeColor(AndroidColor.WHITE),
                )
            )
        }
    }

    private fun buildCarLineJson(coords: List<List<Double>>): String {
        if (coords.size < 2) return CAR_EMPTY_FC
        val str = coords.joinToString(",") { "[${it[0]},${it[1]}]" }
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$str]}}]}"""
    }

    private fun releaseSurface() {
        styleReady = false
        map = null
        runCatching { presentation?.releaseMap() }
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
    }
}

private class CarMapPresentation(
    context: Context,
    display: Display,
    private val onMapReady: (MapLibreMap) -> Unit,
) : Presentation(context, display) {

    private var mapView: MapView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val opts = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .compassEnabled(false)
            .logoEnabled(false)
            .attributionEnabled(false)
        val mv = MapView(context, opts)
        mv.onCreate(null)
        mv.onStart()
        mv.onResume()
        mv.getMapAsync(onMapReady)
        mapView = mv
        setContentView(mv)
    }

    fun releaseMap() {
        mapView?.let { mv ->
            mv.onPause()
            mv.onStop()
            mv.onDestroy()
        }
        mapView = null
    }
}
