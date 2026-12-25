package com.simpledriving.app.ui.map

import android.graphics.Color as AndroidColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.simpledriving.app.data.DEFAULT_MAP_STYLE_URL
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.model.ZtlZoneItem
import com.simpledriving.app.ui.EndpointSelection
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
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

private const val SRC_ZTL = "sd-ztl-zones"
private const val SRC_FASTEST = "sd-fastest"
private const val SRC_SHARED = "sd-shared"
private const val SRC_OUT_ONLY = "sd-out-only"
private const val SRC_RET_ONLY = "sd-ret-only"
private const val SRC_PINS = "sd-pins"

private const val EMPTY_FC = """{"type":"FeatureCollection","features":[]}"""

/**
 * Native MapLibre Android vector map wrapped in Compose with:
 * - Northern Italy default viewport
 * - Google Maps touch behavior (non-destructive tap, long-press pin drop, pinch/rotate/tilt)
 * - Active ZTL polygon overlay + color-coded A<->B symmetric route layers
 */
@Composable
fun SimpleDrivingMapView(
    modifier: Modifier = Modifier,
    origin: EndpointSelection?,
    destination: EndpointSelection?,
    response: RoundTripResponse?,
    activePair: RoundTripPair?,
    ztlZones: List<ZtlZoneItem>,
    showZtlOverlay: Boolean,
    recenterTrigger: Int,
    resetNorthTrigger: Int,
    onMapLongPress: (Double, Double) -> Unit,
    onMapTap: () -> Unit,
    onBearingChanged: (Double) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val mapView = remember {
        MapView(context).apply { onCreate(null) }
    }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var styleReady by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    AndroidView(
        modifier = modifier,
        factory = {
            mapView.getMapAsync { map ->
                mapRef = map
                map.uiSettings.apply {
                    isRotateGesturesEnabled = true
                    isTiltGesturesEnabled = true
                    isZoomGesturesEnabled = true
                    isScrollGesturesEnabled = true
                    isDoubleTapGesturesEnabled = true
                    isQuickZoomGesturesEnabled = true
                    isCompassEnabled = false // We render our own auto-hiding Material FAB
                    isLogoEnabled = false
                }
                map.cameraPosition = CameraPosition.Builder()
                    .target(LatLng(45.15, 8.85)) // Northern Italy center
                    .zoom(7.4)
                    .build()

                map.addOnMapClickListener {
                    onMapTap()
                    false
                }
                map.addOnMapLongClickListener { latLng ->
                    onMapLongPress(latLng.latitude, latLng.longitude)
                    true
                }
                map.addOnCameraMoveListener {
                    onBearingChanged(map.cameraPosition.bearing)
                }

                map.setStyle(Style.Builder().fromUri(DEFAULT_MAP_STYLE_URL)) { style ->
                    ensureRouteLayers(style)
                    styleReady = true
                }
            }
            mapView
        },
    )

    // Update ZTL overlay & active route GeoJSON layers whenever state changes
    LaunchedEffect(styleReady, origin, destination, response, activePair, ztlZones, showZtlOverlay) {
        val map = mapRef ?: return@LaunchedEffect
        val style = map.style ?: return@LaunchedEffect
        if (!styleReady) return@LaunchedEffect

        style.getSourceAs<GeoJsonSource>(SRC_ZTL)?.setGeoJson(
            if (showZtlOverlay) buildZtlFeatureCollectionJson(ztlZones) else EMPTY_FC
        )

        val fastJson = response?.fastestBaseline?.let {
            buildLineFeatureCollection(it.outbound.geometry.coordinates)
        } ?: EMPTY_FC
        style.getSourceAs<GeoJsonSource>(SRC_FASTEST)?.setGeoJson(fastJson)

        val sharedJson = activePair?.sharedGeometry?.toString()
            ?: activePair?.let { buildLineFeatureCollection(it.outbound.geometry.coordinates) }
            ?: EMPTY_FC
        val outOnlyJson = activePair?.outboundOnlyGeometry?.toString() ?: EMPTY_FC
        val retOnlyJson = activePair?.returnOnlyGeometry?.toString() ?: EMPTY_FC

        style.getSourceAs<GeoJsonSource>(SRC_SHARED)?.setGeoJson(sharedJson)
        style.getSourceAs<GeoJsonSource>(SRC_OUT_ONLY)?.setGeoJson(outOnlyJson)
        style.getSourceAs<GeoJsonSource>(SRC_RET_ONLY)?.setGeoJson(retOnlyJson)
        style.getSourceAs<GeoJsonSource>(SRC_PINS)?.setGeoJson(buildPinsJson(origin, destination))

        if (activePair != null) {
            fitRouteBounds(map, activePair)
        }
    }

    LaunchedEffect(recenterTrigger) {
        if (recenterTrigger > 0) {
            val map = mapRef ?: return@LaunchedEffect
            val pair = activePair ?: return@LaunchedEffect
            fitRouteBounds(map, pair)
        }
    }

    LaunchedEffect(resetNorthTrigger) {
        if (resetNorthTrigger > 0) {
            val map = mapRef ?: return@LaunchedEffect
            val pos = CameraPosition.Builder(map.cameraPosition)
                .bearing(0.0)
                .tilt(0.0)
                .build()
            map.animateCamera(CameraUpdateFactory.newCameraPosition(pos), 320)
        }
    }
}

private fun ensureRouteLayers(style: Style) {
    listOf(SRC_ZTL, SRC_FASTEST, SRC_SHARED, SRC_OUT_ONLY, SRC_RET_ONLY, SRC_PINS).forEach { id ->
        if (style.getSource(id) == null) {
            style.addSource(GeoJsonSource(id, EMPTY_FC))
        }
    }

    if (style.getLayer("sd-ztl-fill") == null) {
        style.addLayer(
            FillLayer("sd-ztl-fill", SRC_ZTL).withProperties(
                fillColor(AndroidColor.parseColor("#C5221F")),
                fillOpacity(0.16f),
            )
        )
    }
    if (style.getLayer("sd-ztl-border") == null) {
        style.addLayer(
            LineLayer("sd-ztl-border", SRC_ZTL).withProperties(
                lineColor(AndroidColor.parseColor("#C5221F")),
                lineWidth(2.0f),
                lineDasharray(arrayOf(2.5f, 2f)),
            )
        )
    }

    if (style.getLayer("sd-fastest-line") == null) {
        style.addLayer(
            LineLayer("sd-fastest-line", SRC_FASTEST).withProperties(
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineColor(AndroidColor.parseColor("#9AA0A6")),
                lineWidth(4.5f),
                lineOpacity(0.85f),
            )
        )
    }

    if (style.getLayer("sd-shared-casing") == null) {
        style.addLayer(
            LineLayer("sd-shared-casing", SRC_SHARED).withProperties(
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineColor(AndroidColor.parseColor("#1557B0")),
                lineWidth(9.0f),
            )
        )
    }
    if (style.getLayer("sd-shared-line") == null) {
        style.addLayer(
            LineLayer("sd-shared-line", SRC_SHARED).withProperties(
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineColor(AndroidColor.parseColor("#4285F4")),
                lineWidth(6.0f),
            )
        )
    }

    if (style.getLayer("sd-out-only-line") == null) {
        style.addLayer(
            LineLayer("sd-out-only-line", SRC_OUT_ONLY).withProperties(
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineColor(AndroidColor.parseColor("#00897B")),
                lineWidth(5.0f),
            )
        )
    }

    if (style.getLayer("sd-ret-only-line") == null) {
        style.addLayer(
            LineLayer("sd-ret-only-line", SRC_RET_ONLY).withProperties(
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
                lineColor(AndroidColor.parseColor("#F29900")),
                lineWidth(5.0f),
            )
        )
    }

    if (style.getLayer("sd-pins-circle") == null) {
        style.addLayer(
            CircleLayer("sd-pins-circle", SRC_PINS).withProperties(
                circleRadius(8.0f),
                circleColor(AndroidColor.parseColor("#1A73E8")),
                circleStrokeWidth(3.0f),
                circleStrokeColor(AndroidColor.WHITE),
            )
        )
    }
}

private fun fitRouteBounds(map: MapLibreMap, pair: RoundTripPair) {
    val pts = (pair.outbound.geometry.coordinates + pair.returnLeg.geometry.coordinates)
        .filter { it.size >= 2 }
    if (pts.size < 2) return
    val builder = LatLngBounds.Builder()
    pts.forEach { builder.include(LatLng(it[1], it[0])) }
    runCatching {
        map.animateCamera(
            CameraUpdateFactory.newLatLngBounds(builder.build(), 90, 260, 90, 380),
            550,
        )
    }
}

private fun buildLineFeatureCollection(coords: List<List<Double>>): String {
    if (coords.size < 2) return EMPTY_FC
    val coordStr = coords.joinToString(",") { "[${it[0]},${it[1]}]" }
    return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[$coordStr]}}]}"""
}

private fun buildZtlFeatureCollectionJson(zones: List<ZtlZoneItem>): String {
    val activeZones = zones.filter { it.active && it.polygon.size >= 4 }
    if (activeZones.isEmpty()) return EMPTY_FC
    val features = activeZones.joinToString(",") { z ->
        val ring = z.polygon.joinToString(",") { "[${it[0]},${it[1]}]" }
        """{"type":"Feature","properties":{"id":"${z.id}","active":true},"geometry":{"type":"Polygon","coordinates":[[$ring]]}}"""
    }
    return """{"type":"FeatureCollection","features":[$features]}"""
}

private fun buildPinsJson(origin: EndpointSelection?, dest: EndpointSelection?): String {
    val feats = mutableListOf<String>()
    if (origin != null) {
        feats += """{"type":"Feature","properties":{"kind":"origin"},"geometry":{"type":"Point","coordinates":[${origin.latLon.lon},${origin.latLon.lat}]}}"""
    }
    if (dest != null) {
        feats += """{"type":"Feature","properties":{"kind":"dest"},"geometry":{"type":"Point","coordinates":[${dest.latLon.lon},${dest.latLon.lat}]}}"""
    }
    return """{"type":"FeatureCollection","features":[${feats.joinToString(",")}]}"""
}
