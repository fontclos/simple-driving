package com.simpledriving.app

import com.simpledriving.app.data.auth.TokenStore
import com.simpledriving.app.data.model.AuthUserInfo
import com.simpledriving.app.data.model.MobileAuthResponse
import com.simpledriving.app.data.model.RoundTripResponse
import com.simpledriving.app.data.network.ApiClientFactory
import com.simpledriving.app.offline.CorridorBoundsCalculator
import com.simpledriving.app.ui.planner.formatMinutes
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeTokenStore(
    private var access: String? = null,
    private var refresh: String? = null,
    private var user: AuthUserInfo? = null,
) : TokenStore {
    private var locale: String = "it"
    override fun accessToken(): String? = access
    override fun refreshToken(): String? = refresh
    override fun currentUser(): AuthUserInfo? = user
    override fun saveSession(auth: MobileAuthResponse) {
        access = auth.accessToken
        refresh = auth.refreshToken
        user = auth.user
    }
    override fun clear() {
        access = null
        refresh = null
        user = null
    }
    override fun preferredLocale(): String = locale
    override fun setPreferredLocale(locale: String) {
        this.locale = locale
    }
}

class CoreAndroidTests {

    @Test
    fun corridorBoundsCalculatorPadsNorthernItalyRoute() {
        val out = listOf(listOf(7.6869, 45.0703), listOf(8.0357, 44.7009))
        val ret = listOf(listOf(8.0357, 44.7009), listOf(7.6900, 45.0710))
        val bounds = CorridorBoundsCalculator.computePaddedBounds(out, ret, paddingKm = 2.5)
        assertNotNull(bounds)
        bounds!!
        assertTrue(bounds.north > 45.09)
        assertTrue(bounds.south < 44.68)
        assertTrue(bounds.east > 8.06)
        assertTrue(bounds.west < 7.66)
    }

    @Test
    fun formatMinutesDisplaysHoursAndMinutesCleanly() {
        assertEquals("1 min", formatMinutes(20.0))
        assertEquals("42 min", formatMinutes(42.0 * 60))
        assertEquals("1h 15m", formatMinutes(75.0 * 60))
    }

    @Test
    fun tokenAuthenticatorRefreshesExpiredBearerAndRetriesRequest() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // 1. Initial protected request returns 401
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"detail":"expired"}"""))
            // 2. Refresh endpoint succeeds with rotated tokens
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "access_token":"fresh-access-tok",
                      "refresh_token":"fresh-refresh-tok",
                      "token_type":"Bearer",
                      "expires_in":3600,
                      "user":{"email":"driver@example.com","name":"Driver","is_owner":false}
                    }
                    """.trimIndent()
                )
            )
            // 3. Retried protected request succeeds
            server.enqueue(MockResponse().setResponseCode(200).setBody("""[]"""))

            val store = FakeTokenStore(
                access = "stale-access-tok",
                refresh = "old-refresh-tok",
                user = AuthUserInfo("driver@example.com", "Driver"),
            )
            var expiredCalled = false
            val api = ApiClientFactory.create(
                baseUrl = server.url("/").toString(),
                tokenStore = store,
                appVersion = "1.0.0",
                onSessionExpired = { expiredCalled = true },
            )

            val results = api.geocode("Torino")
            assertEquals(0, results.size)
            assertEquals("fresh-access-tok", store.accessToken())
            assertEquals("fresh-refresh-tok", store.refreshToken())
            assertEquals(false, expiredCalled)

            val req1 = server.takeRequest()
            assertEquals("Bearer stale-access-tok", req1.getHeader("Authorization"))
            assertEquals("1.0.0", req1.getHeader("X-App-Version"))

            val reqRefresh = server.takeRequest()
            assertEquals("/api/auth/mobile/refresh", reqRefresh.path)

            val reqRetry = server.takeRequest()
            assertEquals("Bearer fresh-access-tok", reqRetry.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun roundTripResponseDeserializesZtlSpeedLimitsAndCameras() {
        val sampleJson = """
            {
              "recommended": {
                "id": "out_simple_1",
                "strategy_label": "Simple Symmetric",
                "outbound": {
                  "geometry": {"type": "LineString", "coordinates": [[7.68, 45.07], [8.03, 44.70]]},
                  "metrics": {
                    "distance_m": 62500.0, "duration_s": 3600.0, "total_turns": 8,
                    "left_turns": 2, "sharp_turns": 1, "roundabouts": 4,
                    "highway_pct": 0.0, "main_road_pct": 92.0, "backroad_pct": 8.0,
                    "road_class_switches": 3, "avg_curvature": 0.96, "simplicity_score": 88.5,
                    "named_roads": ["SR29"]
                  },
                  "instructions": [
                    {"text": "Alla rotonda prendi la 2a uscita", "sign": 6, "distance_m": 240.0, "time_s": 18.0, "exit_number": 2, "interval": [0, 1]}
                  ],
                  "speed_limits": [[0, 1, 70]],
                  "speed_cameras": [{"lat": 44.90, "lon": 7.85, "distance_along_m": 25000.0, "maxspeed_kmh": 70}]
                },
                "return_leg": {
                  "geometry": {"type": "LineString", "coordinates": [[8.03, 44.70], [7.68, 45.07]]},
                  "metrics": {
                    "distance_m": 62700.0, "duration_s": 3620.0, "total_turns": 8,
                    "left_turns": 2, "sharp_turns": 1, "roundabouts": 4,
                    "highway_pct": 0.0, "main_road_pct": 92.0, "backroad_pct": 8.0,
                    "road_class_switches": 3, "avg_curvature": 0.96, "simplicity_score": 88.0,
                    "named_roads": ["SR29"]
                  },
                  "instructions": []
                },
                "symmetry": {
                  "spatial_overlap_pct": 97.5, "outbound_in_return_pct": 97.0,
                  "return_in_outbound_pct": 98.0, "shared_road_names_pct": 100.0,
                  "shared_roads": ["SR29"], "symmetry_score": 98.1
                },
                "total_duration_s": 7220.0, "total_distance_m": 125200.0,
                "time_overhead_vs_fastest_pct": 7.5, "avg_simplicity_score": 88.3,
                "combined_score": 91.2, "live_total_s": 7500.0, "live_congestion": "light"
              },
              "fastest_baseline": {
                "id": "fastest_baseline",
                "strategy_label": "Fastest Baseline",
                "outbound": {
                  "geometry": {"type": "LineString", "coordinates": [[7.68, 45.07], [8.03, 44.70]]},
                  "metrics": {
                    "distance_m": 64000.0, "duration_s": 3300.0, "total_turns": 14,
                    "left_turns": 4, "sharp_turns": 2, "roundabouts": 6,
                    "highway_pct": 65.0, "main_road_pct": 30.0, "backroad_pct": 5.0,
                    "road_class_switches": 6, "avg_curvature": 0.95, "simplicity_score": 68.0,
                    "named_roads": ["A6"]
                  },
                  "instructions": []
                },
                "return_leg": {
                  "geometry": {"type": "LineString", "coordinates": [[8.03, 44.70], [7.68, 45.07]]},
                  "metrics": {
                    "distance_m": 64200.0, "duration_s": 3320.0, "total_turns": 14,
                    "left_turns": 4, "sharp_turns": 2, "roundabouts": 6,
                    "highway_pct": 65.0, "main_road_pct": 30.0, "backroad_pct": 5.0,
                    "road_class_switches": 6, "avg_curvature": 0.95, "simplicity_score": 68.0,
                    "named_roads": ["A6"]
                  },
                  "instructions": []
                },
                "symmetry": {
                  "spatial_overlap_pct": 91.0, "outbound_in_return_pct": 91.0,
                  "return_in_outbound_pct": 91.0, "shared_road_names_pct": 90.0,
                  "shared_roads": ["A6"], "symmetry_score": 90.8
                },
                "total_duration_s": 6620.0, "total_distance_m": 128200.0,
                "time_overhead_vs_fastest_pct": 0.0, "avg_simplicity_score": 68.0,
                "combined_score": 76.0
              },
              "alternatives": [],
              "compute_time_ms": 1820,
              "evaluated_pairs": 6,
              "traffic_status": "live",
              "ztl_warnings": [
                {"zone_id": "torino_ztl_centrale", "zone_name": "Torino ZTL Centrale", "city": "Torino", "leg": "outbound", "severity": "critical", "message": "ZTL active"}
              ],
              "ztl_blocked_zones": ["Alba ZTL Centro"]
            }
        """.trimIndent()

        val decoded = ApiClientFactory.json.decodeFromString<RoundTripResponse>(sampleJson)
        assertEquals(2, decoded.allDisplayPairs().size)
        assertEquals(7500.0, decoded.recommended.effectiveTotalDurationS(), 0.1)
        assertEquals(2, decoded.recommended.outbound.instructions.first().exitNumber)
        assertEquals(1, decoded.recommended.outbound.speedCameras.size)
        assertEquals(70, decoded.recommended.outbound.speedCameras.first().maxspeedKmh)
        assertEquals(1, decoded.ztlWarnings.size)
        assertEquals("Alba ZTL Centro", decoded.ztlBlockedZones.first())
    }
}
