package com.simpledriving.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

@Serializable
data class LatLon(
    val lat: Double,
    val lon: Double,
)

@Serializable
data class RoutePreferences(
    @SerialName("avoid_highways") val avoidHighways: Double = 0.8,
    @SerialName("avoid_backroads") val avoidBackroads: Double = 0.75,
    @SerialName("avoid_turns") val avoidTurns: Double = 0.7,
    @SerialName("avoid_left_turns") val avoidLeftTurns: Double = 0.8,
    @SerialName("avoid_roundabouts") val avoidRoundabouts: Double = 0.6,
    @SerialName("avoid_narrow_and_hairpins") val avoidNarrowAndHairpins: Double = 0.8,
    @SerialName("avoid_unpaved_and_ferries") val avoidUnpavedAndFerries: Double = 0.85,
    @SerialName("avoid_ztl") val avoidZtl: Boolean = true,
    @SerialName("symmetry_strength") val symmetryStrength: Double = 0.85,
    @SerialName("max_detour_pct") val maxDetourPct: Double = 35.0,
    @SerialName("corridor_radius_m") val corridorRadiusM: Double = 80.0,
)

enum class CalmnessPreset(
    val labelEn: String,
    val labelIt: String,
    val prefs: RoutePreferences,
) {
    CALM(
        labelEn = "Calm",
        labelIt = "Tranquillo",
        prefs = RoutePreferences(
            avoidHighways = 0.85,
            avoidBackroads = 0.80,
            avoidTurns = 0.75,
            avoidLeftTurns = 0.85,
            avoidRoundabouts = 0.65,
            avoidNarrowAndHairpins = 0.85,
            avoidUnpavedAndFerries = 0.85,
            avoidZtl = true,
            symmetryStrength = 0.90,
            maxDetourPct = 38.0,
        ),
    ),
    BALANCED(
        labelEn = "Balanced",
        labelIt = "Bilanciato",
        prefs = RoutePreferences(
            avoidHighways = 0.45,
            avoidBackroads = 0.65,
            avoidTurns = 0.55,
            avoidLeftTurns = 0.60,
            avoidRoundabouts = 0.40,
            avoidNarrowAndHairpins = 0.75,
            avoidUnpavedAndFerries = 0.85,
            avoidZtl = true,
            symmetryStrength = 0.80,
            maxDetourPct = 22.0,
        ),
    ),
    FAST_SYM(
        labelEn = "Fast+Sym",
        labelIt = "Veloce+Sim",
        prefs = RoutePreferences(
            avoidHighways = 0.10,
            avoidBackroads = 0.60,
            avoidTurns = 0.30,
            avoidLeftTurns = 0.35,
            avoidRoundabouts = 0.20,
            avoidNarrowAndHairpins = 0.70,
            avoidUnpavedAndFerries = 0.85,
            avoidZtl = true,
            symmetryStrength = 0.85,
            maxDetourPct = 12.0,
        ),
    ),
}

@Serializable
data class RoundTripRequest(
    val origin: LatLon,
    val destination: LatLon,
    val preferences: RoutePreferences = RoutePreferences(),
    @SerialName("include_alternatives") val includeAlternatives: Boolean = true,
    @SerialName("include_traffic") val includeTraffic: Boolean = true,
    @SerialName("departure_time") val departureTime: String? = null,
    @SerialName("return_time") val returnTime: String? = null,
    val locale: String = "it",
)

@Serializable
data class GeoJsonLineString(
    val type: String = "LineString",
    val coordinates: List<List<Double>> = emptyList(),
)

@Serializable
data class SpeedCameraAlert(
    val lat: Double,
    val lon: Double,
    @SerialName("distance_along_m") val distanceAlongM: Double,
    @SerialName("maxspeed_kmh") val maxspeedKmh: Int? = null,
    val name: String? = null,
)

@Serializable
data class ZtlWarning(
    @SerialName("zone_id") val zoneId: String,
    @SerialName("zone_name") val zoneName: String,
    val city: String = "",
    val leg: String = "outbound",
    val severity: String = "critical",
    @SerialName("active_window") val activeWindow: String = "",
    val message: String = "",
)

@Serializable
data class ManeuverItem(
    val text: String,
    val sign: Int,
    @SerialName("distance_m") val distanceM: Double,
    @SerialName("time_s") val timeS: Double,
    @SerialName("street_name") val streetName: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    @SerialName("exit_number") val exitNumber: Int? = null,
    val interval: List<Int>? = null,
)

@Serializable
data class LegMetrics(
    @SerialName("distance_m") val distanceM: Double,
    @SerialName("duration_s") val durationS: Double,
    @SerialName("total_turns") val totalTurns: Int,
    @SerialName("left_turns") val leftTurns: Int,
    @SerialName("sharp_turns") val sharpTurns: Int,
    val roundabouts: Int,
    @SerialName("highway_pct") val highwayPct: Double,
    @SerialName("main_road_pct") val mainRoadPct: Double,
    @SerialName("backroad_pct") val backroadPct: Double,
    @SerialName("road_class_switches") val roadClassSwitches: Int,
    @SerialName("avg_curvature") val avgCurvature: Double,
    @SerialName("simplicity_score") val simplicityScore: Double,
    @SerialName("named_roads") val namedRoads: List<String> = emptyList(),
)

@Serializable
data class LegRoute(
    val geometry: GeoJsonLineString,
    val metrics: LegMetrics,
    val instructions: List<ManeuverItem> = emptyList(),
    @SerialName("speed_limits") val speedLimits: List<JsonArray> = emptyList(),
    @SerialName("speed_cameras") val speedCameras: List<SpeedCameraAlert> = emptyList(),
)

@Serializable
data class SymmetryMetrics(
    @SerialName("spatial_overlap_pct") val spatialOverlapPct: Double,
    @SerialName("outbound_in_return_pct") val outboundInReturnPct: Double,
    @SerialName("return_in_outbound_pct") val returnInOutboundPct: Double,
    @SerialName("shared_road_names_pct") val sharedRoadNamesPct: Double,
    @SerialName("shared_roads") val sharedRoads: List<String> = emptyList(),
    @SerialName("symmetry_score") val symmetryScore: Double,
)

@Serializable
data class RoundTripPair(
    val id: String,
    @SerialName("strategy_label") val strategyLabel: String,
    val outbound: LegRoute,
    @SerialName("return_leg") val returnLeg: LegRoute,
    val symmetry: SymmetryMetrics,
    @SerialName("shared_geometry") val sharedGeometry: JsonElement? = null,
    @SerialName("outbound_only_geometry") val outboundOnlyGeometry: JsonElement? = null,
    @SerialName("return_only_geometry") val returnOnlyGeometry: JsonElement? = null,
    @SerialName("total_duration_s") val totalDurationS: Double,
    @SerialName("total_distance_m") val totalDistanceM: Double,
    @SerialName("time_overhead_vs_fastest_pct") val timeOverheadVsFastestPct: Double,
    @SerialName("avg_simplicity_score") val avgSimplicityScore: Double,
    @SerialName("combined_score") val combinedScore: Double,
    @SerialName("live_outbound_s") val liveOutboundS: Double? = null,
    @SerialName("live_return_s") val liveReturnS: Double? = null,
    @SerialName("live_total_s") val liveTotalS: Double? = null,
    @SerialName("live_delay_s") val liveDelayS: Double? = null,
    @SerialName("live_congestion") val liveCongestion: String? = null,
) {
    fun effectiveTotalDurationS(): Double = liveTotalS ?: totalDurationS
    fun effectiveOutboundDurationS(): Double = liveOutboundS ?: outbound.metrics.durationS
    fun effectiveReturnDurationS(): Double = liveReturnS ?: returnLeg.metrics.durationS
}

@Serializable
data class RoundTripResponse(
    val recommended: RoundTripPair,
    @SerialName("fastest_baseline") val fastestBaseline: RoundTripPair,
    val alternatives: List<RoundTripPair> = emptyList(),
    @SerialName("compute_time_ms") val computeTimeMs: Int = 0,
    @SerialName("evaluated_pairs") val evaluatedPairs: Int = 0,
    val cached: Boolean = false,
    @SerialName("traffic_status") val trafficStatus: String = "unavailable",
    @SerialName("traffic_notice") val trafficNotice: String? = null,
    @SerialName("ztl_warnings") val ztlWarnings: List<ZtlWarning> = emptyList(),
    @SerialName("ztl_blocked_zones") val ztlBlockedZones: List<String> = emptyList(),
) {
    fun allDisplayPairs(): List<RoundTripPair> {
        val list = mutableListOf(recommended)
        if (fastestBaseline.id != recommended.id) {
            list.add(fastestBaseline)
        }
        alternatives.forEach { alt ->
            if (list.none { it.id == alt.id }) list.add(alt)
        }
        return list
    }
}

@Serializable
data class RerouteRequest(
    @SerialName("current_position") val currentPosition: LatLon,
    val destination: LatLon,
    @SerialName("original_corridor_coords") val originalCorridorCoords: List<List<Double>> = emptyList(),
    val preferences: RoutePreferences = RoutePreferences(),
    @SerialName("departure_time") val departureTime: String? = null,
    val locale: String = "it",
)

@Serializable
data class RerouteResponse(
    val leg: LegRoute,
    @SerialName("rejoined_corridor_pct") val rejoinedCorridorPct: Double = 0.0,
    @SerialName("compute_time_ms") val computeTimeMs: Int = 0,
    @SerialName("ztl_warnings") val ztlWarnings: List<ZtlWarning> = emptyList(),
    @SerialName("ztl_blocked_zones") val ztlBlockedZones: List<String> = emptyList(),
)

@Serializable
data class GeocodeResult(
    val label: String,
    @SerialName("short_label") val shortLabel: String = "",
    val lat: Double,
    val lon: Double,
    val city: String = "",
    val subtitle: String = "",
)

@Serializable
data class ReverseGeocodeResult(
    val label: String,
    @SerialName("short_label") val shortLabel: String = "",
)

@Serializable
data class PresetEndpoint(
    val lat: Double,
    val lon: Double,
    val label: String,
)

@Serializable
data class RoutePreset(
    val id: String,
    val name: String,
    val description: String = "",
    val origin: PresetEndpoint,
    val destination: PresetEndpoint,
)

@Serializable
data class ZtlZoneItem(
    val id: String,
    val city: String,
    val name: String,
    val active: Boolean,
    val description: String = "",
    val polygon: List<List<Double>> = emptyList(),
)

@Serializable
data class ZtlZonesResponse(
    @SerialName("evaluated_at_rome") val evaluatedAtRome: String = "",
    val count: Int = 0,
    val zones: List<ZtlZoneItem> = emptyList(),
)

@Serializable
data class MobileLoginRequest(
    val credential: String? = null,
    val email: String? = null,
    val password: String? = null,
)

@Serializable
data class MobileRefreshRequest(
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class AuthUserInfo(
    val email: String,
    val name: String = "",
    val picture: String = "",
    @SerialName("is_owner") val isOwner: Boolean = false,
)

@Serializable
data class MobileAuthResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("token_type") val tokenType: String = "Bearer",
    @SerialName("expires_in") val expiresIn: Int = 3600,
    val user: AuthUserInfo,
)

@Serializable
data class AuthConfigResponse(
    @SerialName("auth_required") val authRequired: Boolean = true,
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("password_auth_enabled") val passwordAuthEnabled: Boolean = true,
)

@Serializable
data class LatestReleaseResponse(
    val available: Boolean = false,
    @SerialName("version_code") val versionCode: Int = 0,
    @SerialName("version_name") val versionName: String = "",
    val sha256: String = "",
    @SerialName("changelog_en") val changelogEn: String = "",
    @SerialName("changelog_it") val changelogIt: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("play_internal_url") val playInternalUrl: String = "",
    @SerialName("apk_download_path") val apkDownloadPath: String = "",
)

@Serializable
data class TelemetryEventRequest(
    @SerialName("event_type") val eventType: String,
    @SerialName("app_version") val appVersion: String? = null,
    @SerialName("corridor_label") val corridorLabel: String? = null,
)

@Serializable
data class FeedbackRequest(
    val category: String = "route_issue",
    val message: String,
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("corridor_label") val corridorLabel: String = "",
)
