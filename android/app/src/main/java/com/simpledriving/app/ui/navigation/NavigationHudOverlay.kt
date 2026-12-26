package com.simpledriving.app.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness4
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.RoundaboutRight
import androidx.compose.material.icons.rounded.Straight
import androidx.compose.material.icons.rounded.TurnLeft
import androidx.compose.material.icons.rounded.TurnRight
import androidx.compose.material.icons.rounded.TurnSharpLeft
import androidx.compose.material.icons.rounded.TurnSharpRight
import androidx.compose.material.icons.rounded.TurnSlightLeft
import androidx.compose.material.icons.rounded.TurnSlightRight
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.simpledriving.app.nav.NavigationUiState
import com.simpledriving.app.nav.formatNavDistance
import com.simpledriving.app.ui.planner.formatMinutes
import com.simpledriving.app.ui.theme.AlertRed
import com.simpledriving.app.ui.theme.CalmGreen
import com.simpledriving.app.ui.theme.GoogleBlue
import com.simpledriving.app.ui.theme.ZtlAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen Google-Maps-inspired Turn-by-Turn Driving HUD:
 * - High-contrast top maneuver banner with roundabout exit badge & "Then" preview
 * - Italian circular speed-limit road sign + current speed + Autovelox countdown pill
 * - Tunnel dead-reckoning / simple-corridor rerouting badges
 * - Bottom ETA bar with Voice Mute, Day/Night toggle, Re-center 3D, and End/Park CTA
 */
@Composable
fun NavigationHudOverlay(
    nav: NavigationUiState,
    onToggleMute: () -> Unit,
    onToggleNight: () -> Unit,
    onRecenter: () -> Unit,
    onEndNavigation: () -> Unit,
) {
    val isIt = nav.locale == "it"

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Top Maneuver Banner + Status Pills
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = CalmGreen),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = maneuverIconFor(nav.nextManeuver?.sign ?: 0, nav.hasArrived),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(38.dp),
                        )
                        val exitNum = nav.nextManeuver?.exitNumber
                        if (nav.nextManeuver?.sign == 6 && exitNum != null) {
                            Spacer(Modifier.height(2.dp))
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White,
                            ) {
                                Text(
                                    text = if (isIt) "${exitNum}ª" else "Exit $exitNum",
                                    color = CalmGreen,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(14.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (nav.hasArrived) {
                                if (isIt) "Arrivato!" else "Arrived!"
                            } else {
                                formatNavDistance(nav.distanceToNextM)
                            },
                            color = Color.White,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = nav.nextManeuver?.text?.ifBlank { nav.destLabel } ?: nav.destLabel,
                            color = Color.White.copy(alpha = 0.94f),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Secondary "Then" preview pill
            val thenStep = nav.followingManeuver
            if (thenStep != null && !nav.hasArrived) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF0D5224),
                    shadowElevation = 4.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (isIt) "Poi" else "Then",
                            color = Color.White.copy(alpha = 0.8f),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = maneuverIconFor(thenStep.sign, false),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = thenStep.streetName.ifBlank { thenStep.text },
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Rerouting or Tunnel Dead-Reckoning badge
            if (nav.isRerouting) {
                Surface(shape = RoundedCornerShape(12.dp), color = GoogleBlue) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isIt) "Rientro sul percorso semplice…" else "Rejoining your simple route…",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else if (nav.isOfflineTunnelMode) {
                Surface(shape = RoundedCornerShape(12.dp), color = Color(0xFF303134)) {
                    Text(
                        text = if (isIt) "Modalità galleria · mappa in cache" else "Tunnel mode · using cached map",
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // 2. Right Floating Driving Controls (Voice Mute + Day/Night + Re-center 3D)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            FilledTonalIconButton(onClick = onToggleMute, modifier = Modifier.size(46.dp)) {
                Icon(
                    imageVector = if (nav.isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = if (isIt) "Audio voce" else "Voice mute",
                )
            }
            FilledTonalIconButton(onClick = onToggleNight, modifier = Modifier.size(46.dp)) {
                Icon(
                    Icons.Rounded.Brightness4,
                    contentDescription = if (isIt) "Tema giorno/notte" else "Toggle Day/Night",
                )
            }
            if (!nav.followCamera) {
                FilledTonalIconButton(onClick = onRecenter, modifier = Modifier.size(46.dp)) {
                    Icon(
                        Icons.Rounded.MyLocation,
                        contentDescription = if (isIt) "Ricentra" else "Re-center",
                        tint = GoogleBlue,
                    )
                }
            }
        }

        // 3. Bottom Stack: Speed Limit + Autovelox Alert + Bottom ETA / Arrival Bar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Speed limit sign + Autovelox alert row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                // Authentic Italian Speed Limit Sign + Current GPS Speed
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val limit = nav.currentSpeedLimitKmh
                    val isOver = limit != null && nav.currentSpeedKmh > limit + 5
                    if (limit != null) {
                        Surface(
                            modifier = Modifier.size(56.dp),
                            shape = CircleShape,
                            color = Color.White,
                            border = BorderStroke(5.dp, AlertRed),
                            shadowElevation = 6.dp,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "$limit",
                                    color = Color(0xFF202124),
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 18.sp,
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isOver) AlertRed else MaterialTheme.colorScheme.surface,
                        shadowElevation = 5.dp,
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "${nav.currentSpeedKmh}",
                                fontSize = 20.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (isOver) Color.White else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "km/h",
                                fontSize = 10.sp,
                                color = if (isOver) Color.White.copy(alpha = 0.9f) else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                // Upcoming Autovelox Speed Camera Alert Pill
                nav.upcomingCamera?.let { upCam ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ZtlAmber,
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = if (isIt) "Autovelox · ${formatNavDistance(upCam.distanceAheadM)}" else "Camera · ${formatNavDistance(upCam.distanceAheadM)}",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                )
                                upCam.camera.maxspeedKmh?.let { spd ->
                                    Text(
                                        text = if (isIt) "Limite $spd km/h" else "Limit $spd km/h",
                                        color = Color.White.copy(alpha = 0.9f),
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom ETA Bar OR Arrival & Return-Ready Card
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
            ) {
                if (nav.hasArrived) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isIt) "Arrivato a ${nav.destLabel}" else "Arrived at ${nav.destLabel}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            if (!nav.isReturnLeg && nav.hasReturnLeg) {
                                Text(
                                    text = if (isIt) "Il percorso di ritorno è salvato per quando riparti." else "Paired return trip saved for later.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = CalmGreen,
                                )
                            }
                        }
                        Button(
                            onClick = onEndNavigation,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(if (isIt) "Fine" else "Done", fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formatMinutes(nav.remainingDurationS),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = CalmGreen,
                            )
                            val remDist = if (nav.remainingDistanceM < 1000.0) {
                                formatNavDistance(nav.remainingDistanceM)
                            } else {
                                String.format(Locale.US, "%.1f km", nav.remainingDistanceM / 1000.0)
                            }
                            val etaClock = formatArrivalClock(nav.remainingDurationS)
                            Text(
                                text = "$remDist · ${if (isIt) "Arrivo" else "ETA"} $etaClock",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Button(
                            onClick = onEndNavigation,
                            colors = ButtonDefaults.buttonColors(containerColor = AlertRed, contentColor = Color.White),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (isIt) "Esci" else "Exit", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

private fun maneuverIconFor(sign: Int, arrived: Boolean): ImageVector {
    if (arrived || sign == 4) return Icons.Rounded.Flag
    return when (sign) {
        -3 -> Icons.Rounded.TurnSharpLeft
        -2 -> Icons.Rounded.TurnLeft
        -1 -> Icons.Rounded.TurnSlightLeft
        1 -> Icons.Rounded.TurnSlightRight
        2 -> Icons.Rounded.TurnRight
        3 -> Icons.Rounded.TurnSharpRight
        6 -> Icons.Rounded.RoundaboutRight
        -98, -8, 8 -> Icons.Rounded.UTurnLeft
        else -> Icons.Rounded.Straight
    }
}

private fun formatArrivalClock(remainingSec: Double): String {
    val etaMs = System.currentTimeMillis() + (remainingSec.roundToInt().coerceAtLeast(60) * 1000L)
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(etaMs))
}
