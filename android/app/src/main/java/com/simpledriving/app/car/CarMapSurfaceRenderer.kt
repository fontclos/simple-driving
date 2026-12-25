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
import com.simpledriving.app.data.model.LatLon
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.ZtlZoneItem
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
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleOpacity
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource

private const val CAR_NIGHT_STYLE_URL = "https://tiles.openfreemap.org/styles/dark"
private const val CAR_SRC_ZTL = "sd-car-ztl"
private const val CAR_SRC_FASTEST = "sd-car-fastest"
private const val CAR_SRC_ROUTE = "sd-car-route"
private const val CAR_SRC_OUT_ONLY = "sd-car-out-only"
private const val CAR_SRC_RET_ONLY = "sd-car-ret-only"
private const val CAR_SRC_PUCK = "sd-car-puck"
private const val CAR_EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

/**
 * Renders live Google-Maps-style MapLibre Native vector street maps directly onto the Android Auto
 * head-unit Surface via a VirtualDisplay + Presentation hosting a textureMode MapView:
 * - Active Northern Italy ZTL shaded overlays
 * - Gray fastest baseline + Google Blue shared symmetric corridor + outbound/return divergence on Route Preview
 * - Interactive Pan / Zoom In / Zoom Out / Re-center / Route Overview camera modes
 * - Speed-adaptive 3D follow camera during active Turn-by-Turn navigation + automatic Day/Night switching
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
    private var previewResponse: RoundTripResponse? = null
    private var previewPair: RoundTripPair? = null
    private var ztlZones: List<ZtlZoneItem> = emptyList()
    private var userLocation: LatLon? = null
    private var hasAutoCenteredOnGps = false

    private var overviewMode = false
    private var userPannedAway = false
    private var onOverviewChanged: ((Boolean) -> Unit)? = null

    fun attach() {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
    }

    fun setOnOverviewChangedListener(listener: ((Boolean) -> Unit)?) {
        onOverviewChanged = listener
    }

    fun isOverviewMode(): Boolean = overviewMode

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
            val initTarget = userLocation?.let { LatLng(it.lat, it.lon) } ?: LatLng(45.15, 8.85)
            val initZoom = if (userLocation != null) 14.0 else 8.0
            mapLibre.cameraPosition = CameraPosition.Builder()
                .target(initTarget)
                .zoom(initZoom)
                .build()
            mapLibre.setStyle(Style.Builder().fromUri(styleUrl)) { style ->
                ensureCarLayers(style)
                loadedStyleUrl = styleUrl
                styleReady = true
                renderCurrentState(forceCamera = true)
            }
        }
        presentation = pres
        pres.show()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        this.visibleArea = visibleArea
        renderCurrentState(forceCamera = !userPannedAway)
    }

    override fun onStableAreaChanged(stableArea: Rect) = Unit

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        releaseSurface()
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        userPannedAway = true
        map?.scrollBy(-distanceX, -distanceY)
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        val m = map ?: return
        userPannedAway = true
        val nextZoom = (m.cameraPosition.zoom + (scaleFactor - 1.0)).coerceIn(5.0, 18.0)
        m.moveCamera(CameraUpdateFactory.zoomTo(nextZoom))
    }

    fun zoomIn() {
        val m = map ?: return
        userPannedAway = true
        val next = (m.cameraPosition.zoom + 1.2).coerceAtMost(18.0)
        m.animateCamera(CameraUpdateFactory.zoomTo(next), 250)
    }

    fun zoomOut() {
        val m = map ?: return
        userPannedAway = true
        val next = (m.cameraPosition.zoom - 1.2).coerceAtLeast(5.0)
        m.animateCamera(CameraUpdateFactory.zoomTo(next), 250)
    }

    fun setOverviewMode(enabled: Boolean) {
        overviewMode = enabled
        userPannedAway = false
        onOverviewChanged?.invoke(enabled)
        renderCurrentState(forceCamera = true)
    }

    fun toggleOverviewMode(): Boolean {
        setOverviewMode(!overviewMode)
        return overviewMode
    }

    fun recenter() {
        overviewMode = false
        userPannedAway = false
        onOverviewChanged?.invoke(false)
        renderCurrentState(forceCamera = true)
    }

    fun setZtlZones(zones: List<ZtlZoneItem>) {
        ztlZones = zones
        renderCurrentState(forceCamera = false)
    }

    fun setUserLocation(latLon: LatLon?) {
        userLocation = latLon
        val shouldAutoCenter = latLon != null && !hasAutoCenteredOnGps && !latestNavState.isActive && previewPair == null
        if (shouldAutoCenter) {
            hasAutoCenteredOnGps = true
        }
        renderCurrentState(forceCamera = shouldAutoCenter)
    }

    fun updateNavigationState(state: NavigationUiState) {
        val wasActive = latestNavState.isActive
        latestNavState = state
        if (!state.isActive && wasActive) {
            overviewMode = false
            userPannedAway = false
        }
        syncStyleIfNeeded()
        renderCurrentState(forceCamera = !userPannedAway)
    }

    fun setPreviewRoutes(response: RoundTripResponse?, selectedPair: RoundTripPair?) {
        previewResponse = response
        previewPair = selectedPair
        userPannedAway = false
        renderCurrentState(forceCamera = true)
    }

    fun clearPreview() {
        previewResponse = null
        previewPair = null
        userPannedAway = false
        renderCurrentState(forceCamera = false)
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
                renderCurrentState(forceCamera = true)
            }
        }
    }

    private fun renderCurrentState(forceCamera: Boolean) {
        val m = map ?: return
        val style = m.style ?: return
        if (!styleReady) return

        // Always render active ZTL polygons so the driver immediately sees restricted city centers
        style.getSourceAs<GeoJsonSource>(CAR_SRC_ZTL)?.setGeoJson(buildCarZtlJson(ztlZones))

        val nav = latestNavState
        if (nav.isActive && nav.activeLeg != null) {
            style.getSourceAs<GeoJsonSource>(CAR_SRC_FASTEST)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_OUT_ONLY)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_RET_ONLY)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(
                buildCarLineJson(nav.activeLeg.geometry.coordinates)
            )
            style.getSourceAs<GeoJsonSource>(CAR_SRC_PUCK)?.setGeoJson(
                buildCarPointJson(nav.snappedLat, nav.snappedLon)
            )

            if (!forceCamera) return

            if (overviewMode) {
                val coords = nav.activeLeg.geometry.coordinates.filter { it.size >= 2 }
                if (coords.size >= 2) {
                    val bounds = LatLngBounds.Builder().apply {
                        coords.forEach { include(LatLng(it[1], it[0])) }
                        include(LatLng(nav.snappedLat, nav.snappedLon))
                    }.build()
                    val leftPad = (visibleArea?.left ?: 320) + 48
                    val topPad = (visibleArea?.top ?: 80) + 48
                    runCatching {
                        m.animateCamera(
                            CameraUpdateFactory.newLatLngBounds(bounds, leftPad, topPad, 80, 80),
                            450,
                        )
                    }
                }
            } else {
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
                    .padding(leftPad, topPad, 48.0, 48.0)
                    .build()
                m.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 450)
            }
            return
        }

        // Home / Route Preview mode
        val preview = previewPair
        if (preview != null) {
            style.getSourceAs<GeoJsonSource>(CAR_SRC_PUCK)?.setGeoJson(
                userLocation?.let { buildCarPointJson(it.lat, it.lon) } ?: CAR_EMPTY_FC
            )
            val fastestJson = previewResponse?.fastestBaseline?.let {
                buildCarLineJson(it.outbound.geometry.coordinates)
            } ?: CAR_EMPTY_FC
            style.getSourceAs<GeoJsonSource>(CAR_SRC_FASTEST)?.setGeoJson(fastestJson)

            val sharedJson = preview.sharedGeometry?.toString()
                ?: buildCarLineJson(preview.outbound.geometry.coordinates)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(sharedJson)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_OUT_ONLY)?.setGeoJson(
                preview.outboundOnlyGeometry?.toString() ?: CAR_EMPTY_FC
            )
            style.getSourceAs<GeoJsonSource>(CAR_SRC_RET_ONLY)?.setGeoJson(
                preview.returnOnlyGeometry?.toString() ?: CAR_EMPTY_FC
            )

            if (forceCamera) {
                val coords = (preview.outbound.geometry.coordinates + preview.returnLeg.geometry.coordinates)
                    .filter { it.size >= 2 }
                if (coords.size >= 2) {
                    val builder = LatLngBounds.Builder()
                    coords.forEach { builder.include(LatLng(it[1], it[0])) }
                    runCatching {
                        val left = (visibleArea?.left ?: 320) + 48
                        m.animateCamera(
                            CameraUpdateFactory.newLatLngBounds(builder.build(), left, 64, 72, 64),
                            450,
                        )
                    }
                }
            }
        } else {
            style.getSourceAs<GeoJsonSource>(CAR_SRC_FASTEST)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_ROUTE)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_OUT_ONLY)?.setGeoJson(CAR_EMPTY_FC)
            style.getSourceAs<GeoJsonSource>(CAR_SRC_RET_ONLY)?.setGeoJson(CAR_EMPTY_FC)

            val loc = userLocation
            style.getSourceAs<GeoJsonSource>(CAR_SRC_PUCK)?.setGeoJson(
                loc?.let { buildCarPointJson(it.lat, it.lon) } ?: CAR_EMPTY_FC
            )
            if (forceCamera && loc != null) {
                val leftPad = (visibleArea?.left ?: 260).toDouble()
                val cam = CameraPosition.Builder()
                    .target(LatLng(loc.lat, loc.lon))
                    .bearing(0.0)
                    .tilt(0.0)
                    .zoom(14.5)
                    .padding(leftPad, 40.0, 40.0, 40.0)
                    .build()
                m.animateCamera(CameraUpdateFactory.newCameraPosition(cam), 450)
            }
        }
    }

    private fun ensureCarLayers(style: Style) {
        listOf(
            CAR_SRC_ZTL,
            CAR_SRC_FASTEST,
            CAR_SRC_ROUTE,
            CAR_SRC_OUT_ONLY,
            CAR_SRC_RET_ONLY,
            CAR_SRC_PUCK,
        ).forEach { id ->
            if (style.getSource(id) == null) style.addSource(GeoJsonSource(id, CAR_EMPTY_FC))
        }

        if (style.getLayer("sd-car-ztl-fill") == null) {
            style.addLayer(
                FillLayer("sd-car-ztl-fill", CAR_SRC_ZTL).withProperties(
                    fillColor(AndroidColor.parseColor("#C5221F")),
                    fillOpacity(0.18f),
                )
            )
        }
        if (style.getLayer("sd-car-ztl-border") == null) {
            style.addLayer(
                LineLayer("sd-car-ztl-border", CAR_SRC_ZTL).withProperties(
                    lineColor(AndroidColor.parseColor("#C5221F")),
                    lineWidth(2.2f),
                    lineDasharray(arrayOf(2.5f, 2f)),
                )
            )
        }

        if (style.getLayer("sd-car-fastest-line") == null) {
            style.addLayer(
                LineLayer("sd-car-fastest-line", CAR_SRC_FASTEST).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#9AA0A6")),
                    lineWidth(5.5f),
                    lineOpacity(0.85f),
                )
            )
        }

        if (style.getLayer("sd-car-route-casing") == null) {
            style.addLayer(
                LineLayer("sd-car-route-casing", CAR_SRC_ROUTE).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#0D47A1")),
                    lineWidth(12.5f),
                )
            )
        }
        if (style.getLayer("sd-car-route-line") == null) {
            style.addLayer(
                LineLayer("sd-car-route-line", CAR_SRC_ROUTE).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#4285F4")),
                    lineWidth(8.5f),
                )
            )
        }
        if (style.getLayer("sd-car-out-only") == null) {
            style.addLayer(
                LineLayer("sd-car-out-only", CAR_SRC_OUT_ONLY).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#00897B")),
                    lineWidth(6.0f),
                )
            )
        }
        if (style.getLayer("sd-car-ret-only") == null) {
            style.addLayer(
                LineLayer("sd-car-ret-only", CAR_SRC_RET_ONLY).withProperties(
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                    lineColor(AndroidColor.parseColor("#F29900")),
                    lineWidth(6.0f),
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

    private fun buildCarPointJson(lat: Double, lon: Double): String {
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[$lon,$lat]}}]}"""
    }

    private fun buildCarZtlJson(zones: List<ZtlZoneItem>): String {
        val active = zones.filter { it.active && it.polygon.size >= 4 }
        if (active.isEmpty()) return CAR_EMPTY_FC
        val feats = active.joinToString(",") { z ->
            val ring = z.polygon.joinToString(",") { "[${it[0]},${it[1]}]" }
            """{"type":"Feature","properties":{"id":"${z.id}"},"geometry":{"type":"Polygon","coordinates":[[$ring]]}}"""
        }
        return """{"type":"FeatureCollection","features":[$feats]}"""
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
