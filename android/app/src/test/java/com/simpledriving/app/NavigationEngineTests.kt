package com.simpledriving.app

import com.simpledriving.app.data.model.GeoJsonLineString
import com.simpledriving.app.data.model.LegMetrics
import com.simpledriving.app.data.model.LegRoute
import com.simpledriving.app.data.model.ManeuverItem
import com.simpledriving.app.data.model.SpeedCameraAlert
import com.simpledriving.app.nav.NavigationController
import com.simpledriving.app.nav.RouteProgressTracker
import com.simpledriving.app.nav.VoicePromptScheduler
import com.simpledriving.app.nav.formatNavDistance
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class NavigationEngineTests {

    private fun sampleLeg(): LegRoute {
        // Straight eastbound 3-segment route ~2.3 km long
        val coords = listOf(
            listOf(7.6800, 45.0700),
            listOf(7.6900, 45.0700), // ~785 m
            listOf(7.7000, 45.0700), // ~1570 m
            listOf(7.7100, 45.0700), // ~2355 m
        )
        return LegRoute(
            geometry = GeoJsonLineString(coordinates = coords),
            metrics = LegMetrics(
                distanceM = 2355.0,
                durationS = 180.0,
                totalTurns = 2,
                leftTurns = 0,
                sharpTurns = 0,
                roundabouts = 1,
                highwayPct = 0.0,
                mainRoadPct = 100.0,
                backroadPct = 0.0,
                roadClassSwitches = 0,
                avgCurvature = 1.0,
                simplicityScore = 95.0,
            ),
            instructions = listOf(
                ManeuverItem(
                    text = "Continue straight on Corso Francia",
                    sign = 0,
                    distanceM = 785.0,
                    timeS = 60.0,
                    streetName = "Corso Francia",
                    interval = listOf(0, 1),
                ),
                ManeuverItem(
                    text = "At roundabout take 2nd exit",
                    sign = 6,
                    distanceM = 785.0,
                    timeS = 60.0,
                    streetName = "SR29",
                    exitNumber = 2,
                    interval = listOf(1, 2),
                ),
                ManeuverItem(
                    text = "Arrive at destination",
                    sign = 4,
                    distanceM = 0.0,
                    timeS = 0.0,
                    interval = listOf(3, 3),
                ),
            ),
            speedLimits = listOf(
                JsonArray(listOf(JsonPrimitive(0), JsonPrimitive(1), JsonPrimitive(50))),
                JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(3), JsonPrimitive(70))),
            ),
            speedCameras = listOf(
                SpeedCameraAlert(
                    lat = 45.0700,
                    lon = 7.6960,
                    distanceAlongM = 1255.0,
                    maxspeedKmh = 70,
                )
            ),
        )
    }

    @Test
    fun mapMatcherSnapsComputesSpeedLimitOffRouteAndArrival() {
        val tracker = RouteProgressTracker(sampleLeg())

        // On segment 0 (~390 m along) -> speed limit 50, not off-route, next maneuver is roundabout at index 1
        val p1 = tracker.matchGpsFix(lat = 45.0701, lon = 7.6850)
        assertFalse(p1.isOffRoute)
        assertEquals(50, p1.currentSpeedLimitKmh)
        assertEquals(1, p1.maneuverIndex)
        assertEquals(2, p1.nextManeuver?.exitNumber)
        assertTrue(p1.snappedBearingDeg in 80.0..100.0)

        // On segment 1 (~900 m along) -> speed limit 70, upcoming autovelox ~355 m ahead!
        val p2 = tracker.matchGpsFix(lat = 45.0700, lon = 7.6915, lastDistanceAlongM = p1.distanceAlongM)
        assertEquals(70, p2.currentSpeedLimitKmh)
        assertNotNull(p2.upcomingCamera)
        assertTrue(p2.upcomingCamera!!.distanceAheadM in 250.0..450.0)

        // Far off-route (>200 m north) -> triggers isOffRoute
        val pOff = tracker.matchGpsFix(lat = 45.0730, lon = 7.6915, lastDistanceAlongM = p2.distanceAlongM)
        assertTrue(pOff.isOffRoute)
        assertTrue(pOff.offRouteDistanceM > 200.0)

        // Arrival at end of leg
        val pArr = tracker.matchGpsFix(lat = 45.0700, lon = 7.7099, lastDistanceAlongM = 2200.0)
        assertTrue(pArr.arrived)
    }

    @Test
    fun tunnelDeadReckoningAdvancesSmoothlyAlongRoute() {
        val tracker = RouteProgressTracker(sampleLeg())
        val est = tracker.extrapolateDeadReckoning(lastAlongM = 500.0, speedMps = 20.0, elapsedSec = 5.0)
        assertEquals(600.0, est.distanceAlongM, 1.0)
        assertFalse(est.isOffRoute)
    }

    @Test
    fun voiceSchedulerSpeaksRoundaboutExitCameraAndArrivalOnce() {
        val tracker = RouteProgressTracker(sampleLeg())
        val scheduler = VoicePromptScheduler()

        // ~240 m before roundabout (roundabout at ~785 m -> stand at ~545 m = lon ~7.6869)
        val approachingRb = tracker.matchGpsFix(lat = 45.0700, lon = 7.6869)
        val promptIt = scheduler.nextPromptFor(approachingRb, locale = "it", isReturnLeg = false)
        assertNotNull(promptIt)
        assertTrue(promptIt!!.contains("2ª uscita"))
        assertTrue(promptIt.contains("SR29"))
        // Should not repeat the same 250 m tier prompt
        assertNull(scheduler.nextPromptFor(approachingRb, locale = "it", isReturnLeg = false))

        // Approaching autovelox within 500 m
        val approachingCam = tracker.matchGpsFix(lat = 45.0700, lon = 7.6915, lastDistanceAlongM = 800.0)
        val camPrompt = scheduler.nextPromptFor(approachingCam, locale = "it", isReturnLeg = false)
        assertNotNull(camPrompt)
        assertTrue(camPrompt!!.contains("Autovelox"))
        assertTrue(camPrompt.contains("70"))

        // Arrival mentions paired return trip
        val arrived = tracker.matchGpsFix(lat = 45.0700, lon = 7.7100, lastDistanceAlongM = 2300.0)
        val arrPrompt = scheduler.nextPromptFor(arrived, locale = "en", isReturnLeg = false)
        assertNotNull(arrPrompt)
        assertTrue(arrPrompt!!.contains("return trip"))
    }

    @Test
    fun formatNavDistanceAndAutoNightTimeWork() {
        assertEquals("350 m", formatNavDistance(362.0))
        assertEquals("1.4 km", formatNavDistance(1420.0))
        assertEquals("15 km", formatNavDistance(15200.0))

        val winterEvening = Calendar.getInstance().apply {
            set(Calendar.MONTH, Calendar.DECEMBER)
            set(Calendar.HOUR_OF_DAY, 18)
        }
        assertTrue(NavigationController.isNightTimeInItaly(winterEvening))

        val summerEvening = Calendar.getInstance().apply {
            set(Calendar.MONTH, Calendar.JULY)
            set(Calendar.HOUR_OF_DAY, 19)
        }
        assertFalse(NavigationController.isNightTimeInItaly(summerEvening))
    }
}
