package com.simpledriving.app.car

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.core.graphics.drawable.IconCompat
import com.simpledriving.app.R
import com.simpledriving.app.data.model.ManeuverItem
import com.simpledriving.app.nav.NavigationUiState
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * Pure mapper translating Simple Driving GraphHopper maneuvers and NavigationUiState into
 * Google-Maps-grade Android Auto NavigationTemplate & Instrument Cluster models with
 * crisp directional vector CarIcons and traffic-colored ETAs.
 */
object CarNavigationMapper {

    fun carIcon(context: Context, @DrawableRes resId: Int, tint: CarColor? = null): CarIcon {
        val builder = CarIcon.Builder(IconCompat.createWithResource(context, resId))
        if (tint != null) {
            builder.setTint(tint)
        }
        return builder.build()
    }

    fun toCarManeuverType(sign: Int, arrived: Boolean): Int {
        if (arrived || sign == 4) return Maneuver.TYPE_DESTINATION
        return when (sign) {
            -3 -> Maneuver.TYPE_TURN_SHARP_LEFT
            -2 -> Maneuver.TYPE_TURN_NORMAL_LEFT
            -1 -> Maneuver.TYPE_TURN_SLIGHT_LEFT
            1 -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
            2 -> Maneuver.TYPE_TURN_NORMAL_RIGHT
            3 -> Maneuver.TYPE_TURN_SHARP_RIGHT
            6 -> Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW
            -8, -98 -> Maneuver.TYPE_U_TURN_LEFT
            8 -> Maneuver.TYPE_U_TURN_RIGHT
            else -> Maneuver.TYPE_STRAIGHT
        }
    }

    @DrawableRes
    fun toCarManeuverIconRes(sign: Int, arrived: Boolean): Int {
        if (arrived || sign == 4) return R.drawable.ic_car_destination
        return when (sign) {
            -3, -2 -> R.drawable.ic_car_turn_left
            -1 -> R.drawable.ic_car_turn_slight_left
            1 -> R.drawable.ic_car_turn_slight_right
            2, 3 -> R.drawable.ic_car_turn_right
            6 -> R.drawable.ic_car_roundabout
            -8, -98, 8 -> R.drawable.ic_car_uturn
            else -> R.drawable.ic_car_straight
        }
    }

    fun toCarDistance(meters: Double): Distance {
        val clamped = meters.coerceAtLeast(0.0)
        return when {
            clamped >= 10_000.0 -> Distance.create(
                (clamped / 1000.0).roundToInt().toDouble(),
                Distance.UNIT_KILOMETERS,
            )
            clamped >= 1_000.0 -> Distance.create(
                ((clamped / 100.0).roundToInt() / 10.0),
                Distance.UNIT_KILOMETERS_P1,
            )
            else -> Distance.create(
                clamped.roundToInt().toDouble(),
                Distance.UNIT_METERS,
            )
        }
    }

    fun toCarManeuver(
        item: ManeuverItem?,
        arrived: Boolean,
        context: Context? = null,
    ): Maneuver {
        val sign = item?.sign ?: 0
        val type = toCarManeuverType(sign, arrived)
        val icon = if (context != null) {
            carIcon(context, toCarManeuverIconRes(sign, arrived))
        } else {
            CarIcon.APP_ICON
        }
        val builder = Maneuver.Builder(type).setIcon(icon)

        if (type == Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW && item?.exitNumber != null) {
            builder.setRoundaboutExitNumber(item.exitNumber.coerceAtLeast(1))
        }
        return builder.build()
    }

    fun toCarStep(
        item: ManeuverItem?,
        arrived: Boolean,
        fallbackRoad: String,
        context: Context? = null,
    ): Step {
        val maneuver = toCarManeuver(item, arrived, context)
        val road = item?.streetName?.takeIf { it.isNotBlank() } ?: fallbackRoad
        val cue = item?.text?.takeIf { it.isNotBlank() } ?: road
        return Step.Builder(cue)
            .setManeuver(maneuver)
            .setRoad(road)
            .build()
    }

    fun toTravelEstimate(
        remainingDistM: Double,
        remainingDurS: Double,
        trafficDelayS: Double = 0.0,
    ): TravelEstimate {
        val remSec = remainingDurS.roundToInt().coerceAtLeast(60).toLong()
        val arrivalMs = System.currentTimeMillis() + (remSec * 1000L)
        val tz = TimeZone.getDefault()
        val arrival = DateTimeWithZone.create(arrivalMs, tz)
        val etaColor = when {
            trafficDelayS >= 420.0 -> CarColor.RED
            trafficDelayS >= 180.0 -> CarColor.YELLOW
            else -> CarColor.GREEN
        }
        return TravelEstimate.Builder(toCarDistance(remainingDistM), arrival)
            .setRemainingTimeSeconds(remSec)
            .setRemainingTimeColor(etaColor)
            .build()
    }

    fun toClusterTrip(nav: NavigationUiState, context: Context? = null): Trip {
        val dest = Destination.Builder()
            .setName(nav.destLabel.ifBlank { "Destination" })
            .build()
        val destEstimate = toTravelEstimate(nav.remainingDistanceM, nav.remainingDurationS)
        val step = toCarStep(nav.nextManeuver, nav.hasArrived, nav.destLabel, context)
        val stepEstimate = toTravelEstimate(nav.distanceToNextM, (nav.nextManeuver?.timeS ?: 30.0))

        val builder = Trip.Builder()
            .addDestination(dest, destEstimate)
            .addStep(step, stepEstimate)
            .setLoading(nav.isRerouting)

        val roadName = nav.nextManeuver?.streetName?.takeIf { it.isNotBlank() }
        if (roadName != null) {
            builder.setCurrentRoad(roadName)
        }
        return builder.build()
    }
}
