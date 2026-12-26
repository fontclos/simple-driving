package com.simpledriving.app.nav

import com.simpledriving.app.data.model.LegRoute
import com.simpledriving.app.data.model.ManeuverItem
import com.simpledriving.app.data.model.SpeedCameraAlert
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class SpeedLimitSpan(
    val startIdx: Int,
    val endIdx: Int,
    val limitKmh: Int,
)

data class UpcomingCameraState(
    val camera: SpeedCameraAlert,
    val distanceAheadM: Double,
)

data class MatchedNavigationProgress(
    val snappedLat: Double,
    val snappedLon: Double,
    val snappedBearingDeg: Double,
    val segmentIndex: Int,
    val distanceAlongM: Double,
    val remainingDistanceM: Double,
    val remainingDurationS: Double,
    val offRouteDistanceM: Double,
    val isOffRoute: Boolean,
    val maneuverIndex: Int,
    val nextManeuver: ManeuverItem?,
    val followingManeuver: ManeuverItem?,
    val distanceToNextManeuverM: Double,
    val currentSpeedLimitKmh: Int?,
    val upcomingCamera: UpcomingCameraState?,
    val arrived: Boolean,
)

/**
 * Pure-Kotlin GPS map-matcher, maneuver progress tracker, speed-limit lookup,
 * autovelox proximity detector, and tunnel dead-reckoning engine.
 */
class RouteProgressTracker(
    private val leg: LegRoute,
) {
    private val coords: List<List<Double>> = leg.geometry.coordinates
    private val cumDistM: DoubleArray
    private val segLensM: DoubleArray
    private val totalDistM: Double
    private val totalDurS: Double = leg.metrics.durationS.coerceAtLeast(1.0)
    private val speedSpans: List<SpeedLimitSpan>
    private val maneuverStartDistM: DoubleArray

    init {
        val n = coords.size
        cumDistM = DoubleArray(n)
        segLensM = DoubleArray(max(0, n - 1))
        for (i in 0 until n - 1) {
            val len = haversineM(coords[i][1], coords[i][0], coords[i + 1][1], coords[i + 1][0])
            segLensM[i] = len
            cumDistM[i + 1] = cumDistM[i] + len
        }
        totalDistM = if (n > 0) cumDistM[n - 1].coerceAtLeast(1.0) else leg.metrics.distanceM.coerceAtLeast(1.0)

        speedSpans = leg.speedLimits.mapNotNull { arr ->
            if (arr.size < 3) return@mapNotNull null
            val s = arr[0].jsonPrimitive.intOrNull ?: return@mapNotNull null
            val e = arr[1].jsonPrimitive.intOrNull ?: return@mapNotNull null
            val kmh = arr[2].jsonPrimitive.intOrNull ?: return@mapNotNull null
            if (kmh in 10..150) SpeedLimitSpan(s, e, kmh) else null
        }

        // Compute exact cumulative distance along route where each maneuver occurs
        maneuverStartDistM = DoubleArray(leg.instructions.size) { idx ->
            val ins = leg.instructions[idx]
            val ptIdx = ins.interval?.firstOrNull()?.coerceIn(0, max(0, n - 1))
            if (ptIdx != null && n > 0) {
                cumDistM[ptIdx]
            } else {
                var acc = 0.0
                for (j in 0 until idx) acc += leg.instructions[j].distanceM
                acc
            }
        }
    }

    fun matchGpsFix(
        lat: Double,
        lon: Double,
        lastDistanceAlongM: Double = 0.0,
        offRouteThresholdM: Double = 55.0,
    ): MatchedNavigationProgress {
        if (coords.size < 2) {
            return MatchedNavigationProgress(
                snappedLat = lat,
                snappedLon = lon,
                snappedBearingDeg = 0.0,
                segmentIndex = 0,
                distanceAlongM = 0.0,
                remainingDistanceM = leg.metrics.distanceM,
                remainingDurationS = leg.metrics.durationS,
                offRouteDistanceM = 0.0,
                isOffRoute = false,
                maneuverIndex = 0,
                nextManeuver = leg.instructions.firstOrNull(),
                followingManeuver = leg.instructions.getOrNull(1),
                distanceToNextManeuverM = leg.instructions.firstOrNull()?.distanceM ?: 0.0,
                currentSpeedLimitKmh = null,
                upcomingCamera = null,
                arrived = false,
            )
        }

        var bestSeg = 0
        var bestDistM = Double.POSITIVE_INFINITY
        var bestT = 0.0
        var bestScore = Double.POSITIVE_INFINITY

        for (i in 0 until coords.size - 1) {
            val lat1 = coords[i][1]
            val lon1 = coords[i][0]
            val lat2 = coords[i + 1][1]
            val lon2 = coords[i + 1][0]
            val (perpM, t) = pointToSegmentM(lat, lon, lat1, lon1, lat2, lon2)
            val alongCandidate = cumDistM[i] + t * segLensM[i]
            // Mild forward-continuity bias so overlapping round-trip loops prefer the forward segment
            val backtrackPenalty = if (alongCandidate < lastDistanceAlongM - 30.0) 18.0 else 0.0
            val score = perpM + backtrackPenalty
            if (score < bestScore) {
                bestScore = score
                bestDistM = perpM
                bestSeg = i
                bestT = t
            }
        }

        val alongM = (cumDistM[bestSeg] + bestT * segLensM[bestSeg]).coerceIn(0.0, totalDistM)
        return buildProgressAt(
            segIdx = bestSeg,
            t = bestT,
            alongM = alongM,
            offRouteM = bestDistM,
            offRouteThresholdM = offRouteThresholdM,
        )
    }

    /**
     * Smooth tunnel dead-reckoning when GPS pauses underground: projects the car forward
     * along the cached polyline at its last known speed.
     */
    fun extrapolateDeadReckoning(
        lastAlongM: Double,
        speedMps: Double,
        elapsedSec: Double,
    ): MatchedNavigationProgress {
        val clampedSpeed = speedMps.coerceIn(5.0, 38.0) // 18..137 km/h
        val nextAlong = (lastAlongM + clampedSpeed * elapsedSec.coerceAtLeast(0.0)).coerceIn(0.0, totalDistM)
        if (coords.size < 2) {
            return matchGpsFix(0.0, 0.0, nextAlong)
        }
        var segIdx = coords.size - 2
        for (i in 0 until coords.size - 1) {
            if (cumDistM[i + 1] >= nextAlong) {
                segIdx = i
                break
            }
        }
        val segLen = segLensM[segIdx].coerceAtLeast(0.1)
        val t = ((nextAlong - cumDistM[segIdx]) / segLen).coerceIn(0.0, 1.0)
        return buildProgressAt(
            segIdx = segIdx,
            t = t,
            alongM = nextAlong,
            offRouteM = 0.0,
            offRouteThresholdM = 55.0,
        )
    }

    private fun buildProgressAt(
        segIdx: Int,
        t: Double,
        alongM: Double,
        offRouteM: Double,
        offRouteThresholdM: Double,
    ): MatchedNavigationProgress {
        val lat1 = coords[segIdx][1]
        val lon1 = coords[segIdx][0]
        val lat2 = coords[segIdx + 1][1]
        val lon2 = coords[segIdx + 1][0]

        val snappedLat = lat1 + t * (lat2 - lat1)
        val snappedLon = lon1 + t * (lon2 - lon1)
        val heading = bearingDeg(lat1, lon1, lat2, lon2)

        val remainingM = (totalDistM - alongM).coerceAtLeast(0.0)
        val remainingS = totalDurS * (remainingM / totalDistM)
        val arrived = remainingM <= 40.0

        // Find the next upcoming maneuver ahead of `alongM`
        var nextIdx = leg.instructions.lastIndex.coerceAtLeast(0)
        for (i in leg.instructions.indices) {
            if (maneuverStartDistM[i] > alongM + 12.0 || i == leg.instructions.lastIndex) {
                nextIdx = i
                break
            }
        }
        val nextManeuver = leg.instructions.getOrNull(nextIdx)
        val followingManeuver = leg.instructions.getOrNull(nextIdx + 1)
        val distToNext = if (nextManeuver != null) {
            (maneuverStartDistM[nextIdx] - alongM).coerceAtLeast(0.0)
        } else {
            remainingM
        }

        val speedLimit = speedSpans.firstOrNull { segIdx in it.startIdx until it.endIdx }?.limitKmh

        val upcomingCam = leg.speedCameras
            .asSequence()
            .map { cam -> UpcomingCameraState(cam, cam.distanceAlongM - alongM) }
            .filter { it.distanceAheadM in 15.0..750.0 }
            .minByOrNull { it.distanceAheadM }

        return MatchedNavigationProgress(
            snappedLat = snappedLat,
            snappedLon = snappedLon,
            snappedBearingDeg = heading,
            segmentIndex = segIdx,
            distanceAlongM = alongM,
            remainingDistanceM = remainingM,
            remainingDurationS = remainingS,
            offRouteDistanceM = offRouteM,
            isOffRoute = offRouteM > offRouteThresholdM,
            maneuverIndex = nextIdx,
            nextManeuver = nextManeuver,
            followingManeuver = followingManeuver,
            distanceToNextManeuverM = distToNext,
            currentSpeedLimitKmh = speedLimit,
            upcomingCamera = upcomingCam,
            arrived = arrived,
        )
    }

    companion object {
        fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = p2 - p1
            val dl = Math.toRadians(lon2 - lon1)
            val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2.0 * r * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        }

        fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dl = Math.toRadians(lon2 - lon1)
            val y = sin(dl) * cos(p2)
            val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
            return ((atan2(y, x) * 180.0 / PI) + 360.0) % 360.0
        }

        fun pointToSegmentM(
            plat: Double,
            plon: Double,
            lat1: Double,
            lon1: Double,
            lat2: Double,
            lon2: Double,
        ): Pair<Double, Double> {
            val mLat = 111132.0
            val mLon = 111320.0 * cos(Math.toRadians(plat))
            val ax = (lon1 - plon) * mLon
            val ay = (lat1 - plat) * mLat
            val bx = (lon2 - plon) * mLon
            val by = (lat2 - plat) * mLat
            val dx = bx - ax
            val dy = by - ay
            val segSq = dx * dx + dy * dy
            if (segSq < 1e-9) return hypot(ax, ay) to 0.0
            val t = max(0.0, min(1.0, -(ax * dx + ay * dy) / segSq))
            return hypot(ax + t * dx, ay + t * dy) to t
        }
    }
}

/**
 * Calm spoken-prompt scheduler: avoids noisy chatter on long straight stretches while
 * giving timely 800m -> 250m -> now turn cues, explicit roundabout exits, and autovelox alerts.
 */
class VoicePromptScheduler {
    private val spokenKeys = mutableSetOf<String>()

    fun reset() {
        spokenKeys.clear()
    }

    fun nextPromptFor(
        progress: MatchedNavigationProgress,
        locale: String,
        isReturnLeg: Boolean,
        hasReturnLeg: Boolean = true,
    ): String? {
        val isIt = locale == "it"

        if (progress.arrived && spokenKeys.add("arrived")) {
            return if (isIt) {
                if (isReturnLeg || !hasReturnLeg) "Sei arrivato a destinazione. Buon riposo."
                else "Sei arrivato a destinazione. Il percorso di ritorno è salvato e pronto quando vuoi."
            } else {
                if (isReturnLeg || !hasReturnLeg) "You have arrived at your destination."
                else "You have arrived. Your paired return trip is saved and ready whenever you are."
            }
        }

        // Autovelox speed camera alert at <= 500 m ahead
        progress.upcomingCamera?.let { upCam ->
            val camKey = "cam_${(upCam.camera.distanceAlongM / 50.0).toInt()}"
            if (upCam.distanceAheadM <= 500.0 && spokenKeys.add(camKey)) {
                val spd = upCam.camera.maxspeedKmh
                return if (isIt) {
                    if (spd != null) "Autovelox tra ${roundDist(upCam.distanceAheadM)} metri, limite $spd."
                    else "Autovelox tra ${roundDist(upCam.distanceAheadM)} metri."
                } else {
                    if (spd != null) "Speed camera in ${roundDist(upCam.distanceAheadM)} meters, limit $spd."
                    else "Speed camera in ${roundDist(upCam.distanceAheadM)} meters."
                }
            }
        }

        val maneuver = progress.nextManeuver ?: return null
        val dist = progress.distanceToNextManeuverM
        val idx = progress.maneuverIndex

        // Calm filter: skip "continue straight" chatter unless close to destination
        if (maneuver.sign == 0 && dist > 150.0) return null

        val tier = when {
            dist <= 65.0 -> "now"
            dist in 180.0..300.0 -> "250"
            dist in 700.0..900.0 && maneuver.sign != 0 -> "800"
            else -> return null
        }

        val key = "m_${idx}_$tier"
        if (!spokenKeys.add(key)) return null

        val actionText = buildManeuverPhrase(maneuver, isIt)
        return when (tier) {
            "now" -> actionText
            "250" -> if (isIt) "Tra 250 metri, $actionText" else "In 250 meters, $actionText"
            else -> if (isIt) "Tra 800 metri, $actionText" else "In 800 meters, $actionText"
        }
    }

    private fun buildManeuverPhrase(m: ManeuverItem, isIt: Boolean): String {
        val street = m.streetName.takeIf { it.isNotBlank() }
        if (m.sign == 6 && m.exitNumber != null) {
            return if (isIt) {
                val ord = "${m.exitNumber}ª"
                if (street != null) "alla rotonda prendi la $ord uscita su $street"
                else "alla rotonda prendi la $ord uscita"
            } else {
                val ord = ordinalEn(m.exitNumber)
                if (street != null) "at the roundabout, take the $ord exit onto $street"
                else "at the roundabout, take the $ord exit"
            }
        }
        return m.text.ifBlank {
            if (isIt) "prosegui sul percorso" else "continue along the route"
        }
    }

    private fun roundDist(m: Double): Int = ((m / 50.0).toInt().coerceAtLeast(1) * 50)

    private fun ordinalEn(n: Int): String = when (n) {
        1 -> "1st"
        2 -> "2nd"
        3 -> "3rd"
        else -> "${n}th"
    }
}
