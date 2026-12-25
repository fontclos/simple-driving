package com.simpledriving.app

import androidx.car.app.model.CarColor
import androidx.car.app.model.Distance
import androidx.car.app.navigation.model.Maneuver
import com.simpledriving.app.car.CarNavigationMapper
import com.simpledriving.app.data.model.ManeuverItem
import com.simpledriving.app.nav.NavigationUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CarNavigationMapperTests {

    @Test
    fun mapsGraphHopperSignsToAndroidAutoManeuversAndVectorIcons() {
        assertEquals(Maneuver.TYPE_TURN_SHARP_LEFT, CarNavigationMapper.toCarManeuverType(-3, false))
        assertEquals(R.drawable.ic_car_turn_left, CarNavigationMapper.toCarManeuverIconRes(-3, false))

        assertEquals(Maneuver.TYPE_TURN_NORMAL_LEFT, CarNavigationMapper.toCarManeuverType(-2, false))
        assertEquals(R.drawable.ic_car_turn_left, CarNavigationMapper.toCarManeuverIconRes(-2, false))

        assertEquals(Maneuver.TYPE_TURN_SLIGHT_LEFT, CarNavigationMapper.toCarManeuverType(-1, false))
        assertEquals(R.drawable.ic_car_turn_slight_left, CarNavigationMapper.toCarManeuverIconRes(-1, false))

        assertEquals(Maneuver.TYPE_STRAIGHT, CarNavigationMapper.toCarManeuverType(0, false))
        assertEquals(R.drawable.ic_car_straight, CarNavigationMapper.toCarManeuverIconRes(0, false))

        assertEquals(Maneuver.TYPE_TURN_SLIGHT_RIGHT, CarNavigationMapper.toCarManeuverType(1, false))
        assertEquals(R.drawable.ic_car_turn_slight_right, CarNavigationMapper.toCarManeuverIconRes(1, false))

        assertEquals(Maneuver.TYPE_TURN_NORMAL_RIGHT, CarNavigationMapper.toCarManeuverType(2, false))
        assertEquals(R.drawable.ic_car_turn_right, CarNavigationMapper.toCarManeuverIconRes(2, false))

        assertEquals(Maneuver.TYPE_TURN_SHARP_RIGHT, CarNavigationMapper.toCarManeuverType(3, false))
        assertEquals(R.drawable.ic_car_turn_right, CarNavigationMapper.toCarManeuverIconRes(3, false))

        assertEquals(Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW, CarNavigationMapper.toCarManeuverType(6, false))
        assertEquals(R.drawable.ic_car_roundabout, CarNavigationMapper.toCarManeuverIconRes(6, false))

        assertEquals(Maneuver.TYPE_U_TURN_LEFT, CarNavigationMapper.toCarManeuverType(-98, false))
        assertEquals(R.drawable.ic_car_uturn, CarNavigationMapper.toCarManeuverIconRes(-98, false))

        assertEquals(Maneuver.TYPE_DESTINATION, CarNavigationMapper.toCarManeuverType(4, false))
        assertEquals(R.drawable.ic_car_destination, CarNavigationMapper.toCarManeuverIconRes(4, false))

        assertEquals(Maneuver.TYPE_DESTINATION, CarNavigationMapper.toCarManeuverType(0, true))
        assertEquals(R.drawable.ic_car_destination, CarNavigationMapper.toCarManeuverIconRes(0, true))
    }

    @Test
    fun formatsAndroidAutoDistanceAndTrafficColors() {
        val dShort = CarNavigationMapper.toCarDistance(340.0)
        assertEquals(Distance.UNIT_METERS, dShort.displayUnit)
        assertEquals(340.0, dShort.displayDistance, 0.1)

        val dMid = CarNavigationMapper.toCarDistance(2350.0)
        assertEquals(Distance.UNIT_KILOMETERS_P1, dMid.displayUnit)
        assertEquals(2.4, dMid.displayDistance, 0.05)

        val dLong = CarNavigationMapper.toCarDistance(42_600.0)
        assertEquals(Distance.UNIT_KILOMETERS, dLong.displayUnit)
        assertEquals(43.0, dLong.displayDistance, 0.1)

        assertEquals(CarColor.GREEN, CarNavigationMapper.toTravelEstimate(10_000.0, 600.0, 0.0).remainingTimeColor)
        assertEquals(CarColor.YELLOW, CarNavigationMapper.toTravelEstimate(10_000.0, 800.0, 240.0).remainingTimeColor)
        assertEquals(CarColor.RED, CarNavigationMapper.toTravelEstimate(10_000.0, 1200.0, 500.0).remainingTimeColor)
    }

    @Test
    fun preservesRoundaboutExitNumberAndBuildsClusterTrip() {
        val rbItem = ManeuverItem(
            text = "Alla rotonda prendi la 3a uscita",
            sign = 6,
            distanceM = 400.0,
            timeS = 35.0,
            streetName = "SR29",
            exitNumber = 3,
        )
        val carManeuver = CarNavigationMapper.toCarManeuver(rbItem, arrived = false)
        assertEquals(Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CCW, carManeuver.type)
        assertEquals(3, carManeuver.roundaboutExitNumber)

        val navState = NavigationUiState(
            isActive = true,
            destLabel = "Alba",
            nextManeuver = rbItem,
            distanceToNextM = 400.0,
            remainingDistanceM = 18_500.0,
            remainingDurationS = 1200.0,
            isRerouting = false,
        )
        val trip = CarNavigationMapper.toClusterTrip(navState)
        assertFalse(trip.isLoading)
        assertEquals("Alba", trip.destinations.first().name?.toString())
        assertEquals("SR29", trip.currentRoad?.toString())
    }
}
