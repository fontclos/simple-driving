package com.simpledriving.app.ui.planner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Directions
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.simpledriving.app.BuildConfig
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.RoundTripPair
import com.simpledriving.app.nav.NavigationUiState
import com.simpledriving.app.offline.OfflineCacheStatus
import com.simpledriving.app.ui.MainUiState
import com.simpledriving.app.ui.MainViewModel
import com.simpledriving.app.ui.map.SimpleDrivingMapView
import com.simpledriving.app.ui.navigation.NavigationHudOverlay
import com.simpledriving.app.ui.theme.AlertRed
import com.simpledriving.app.ui.theme.AlertRedSoft
import com.simpledriving.app.ui.theme.CalmGreen
import com.simpledriving.app.ui.theme.CalmGreenSoft
import com.simpledriving.app.ui.theme.GoogleBlue
import com.simpledriving.app.ui.theme.GoogleBlueSoft
import com.simpledriving.app.ui.theme.ZtlAmber
import com.simpledriving.app.ui.theme.ZtlAmberSoft
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Clean Google-Maps-style Phone Experience (always-Calm routing, zero demo clutter):
 * - Explore Mode: sleek floating "Where to?" pill + Home/Work/ZTL chips over 90% full-bleed map
 * - Search Sheet: focused destination picker with Home/Work/Recents + live autocomplete
 * - Directions Preview: compact A/B top bar + bottom Simplest vs Fastest comparison + big "Start" CTA
 * - Live Driving Mode: full-screen 3D Turn-by-Turn HUD
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlannerScreen(
    state: MainUiState,
    navState: NavigationUiState,
    viewModel: MainViewModel,
) {
    val context = LocalContext.current
    val isIt = state.locale == "it"

    var recenterTrigger by remember { mutableIntStateOf(0) }
    var resetNorthTrigger by remember { mutableIntStateOf(0) }
    var mapBearing by remember { mutableDoubleStateOf(0.0) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var pendingAction by remember { mutableStateOf<String?>(null) } // "outbound" | "return" | "gps"

    @SuppressLint("MissingPermission")
    fun fetchCurrentGpsAndCenter() {
        val fused = LocationServices.getFusedLocationProviderClient(context)
        runCatching {
            fused.lastLocation.addOnSuccessListener { loc ->
                if (loc != null) {
                    viewModel.updateUserGpsLocation(loc.latitude, loc.longitude)
                    recenterTrigger++
                }
            }
        }
    }

    // Grab initial last-known GPS automatically if permission already granted
    LaunchedEffect(Unit) {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine) fetchCurrentGpsAndCenter()
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val hasLoc = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasLoc) fetchCurrentGpsAndCenter()
        when (pendingAction) {
            "outbound" -> viewModel.startOutboundNavigation(hasLoc)
            "return" -> viewModel.startSavedReturnNavigation(hasLoc)
        }
        pendingAction = null
    }

    fun requestLocationAndRun(action: String) {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine) {
            when (action) {
                "outbound" -> viewModel.startOutboundNavigation(true)
                "return" -> viewModel.startSavedReturnNavigation(true)
                "gps" -> fetchCurrentGpsAndCenter()
            }
        } else {
            pendingAction = action
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permLauncher.launch(perms)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. Full-bleed MapLibre Native Northern Italy Map
        SimpleDrivingMapView(
            modifier = Modifier.fillMaxSize(),
            origin = state.origin,
            destination = state.destination,
            userGpsLocation = state.userGpsLocation,
            response = state.routeResponse,
            activePair = state.activePair,
            ztlZones = state.ztlZones,
            showZtlOverlay = state.showZtlOverlay,
            navState = navState,
            recenterTrigger = recenterTrigger,
            resetNorthTrigger = resetNorthTrigger,
            onMapLongPress = { lat, lon -> viewModel.onMapLongPress(lat, lon) },
            onMapTap = { viewModel.dismissDroppedPin() },
            onBearingChanged = { mapBearing = it },
            onUserPanAway = {
                if (navState.isActive && navState.followCamera) {
                    viewModel.navigationController.setFollowCamera(false)
                }
            },
        )

        // Active Turn-by-Turn Driving HUD
        if (navState.isActive) {
            NavigationHudOverlay(
                nav = navState,
                onToggleMute = { viewModel.navigationController.toggleMute() },
                onToggleNight = { viewModel.navigationController.toggleNightMode() },
                onRecenter = {
                    viewModel.navigationController.setFollowCamera(true)
                    recenterTrigger++
                },
                onEndNavigation = { viewModel.endNavigation() },
            )
            return@Box
        }

        // Full-Screen Google Maps Search Overlay when tapping the search pill or editing Home/Work
        if (state.isSearchSheetOpen) {
            SearchDestinationOverlay(
                state = state,
                isIt = isIt,
                onClose = { viewModel.closeSearchSheet() },
                onQueryChange = { viewModel.onQueryChanged(state.activeSearchField, it) },
                onSelectSuggestion = { viewModel.selectSuggestion(it) },
                onSelectSavedPlace = { viewModel.selectSavedPlace(it) },
                onEditHomeOrWork = { kind -> viewModel.openSearchSheet("dest", editingSavedKind = kind) },
            )
            return@Box
        }

        // 2. Top Chrome: EITHER compact Directions A/B bar OR sleek Google Maps floating pill
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // In-app Update Banner when newer build is live
            state.availableUpdate?.let { rel ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = GoogleBlueSoft),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = GoogleBlue)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (isIt) "Aggiornamento v${rel.versionName} disponibile" else "Update v${rel.versionName} available",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = GoogleBlue,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                val targetUrl = rel.playInternalUrl.ifBlank {
                                    BuildConfig.API_BASE_URL.trimEnd('/') + rel.apkDownloadPath
                                }
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
                                }
                            }
                        ) {
                            Text(if (isIt) "Aggiorna" else "Update", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (state.isDirectionsMode) {
                // Compact Google Maps Directions Top Card (Back + A/B + Swap + Round-trip / One-way selector)
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = { viewModel.closeDirections() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.openSearchSheet("origin") },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.background,
                                ) {
                                    Text(
                                        text = state.origin?.label ?: if (isIt) "Scegli partenza" else "Choose start",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    )
                                }
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.openSearchSheet("dest") },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.background,
                                ) {
                                    Text(
                                        text = state.destination?.label ?: if (isIt) "Scegli destinazione" else "Choose destination",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    )
                                }
                            }
                            IconButton(onClick = { viewModel.swapEndpoints() }) {
                                Icon(Icons.Rounded.SwapVert, contentDescription = "Swap")
                            }
                        }

                        // Round-trip (default) vs One-way segmented pill selector
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (state.includeReturn) GoogleBlueSoft else MaterialTheme.colorScheme.background,
                                border = BorderStroke(
                                    width = if (state.includeReturn) 1.5.dp else 1.dp,
                                    color = if (state.includeReturn) GoogleBlue else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { viewModel.setIncludeReturn(true) },
                            ) {
                                Text(
                                    text = if (isIt) "↔ Andata/Ritorno" else "↔ Round-trip",
                                    color = if (state.includeReturn) GoogleBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (state.includeReturn) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (!state.includeReturn) GoogleBlueSoft else MaterialTheme.colorScheme.background,
                                border = BorderStroke(
                                    width = if (!state.includeReturn) 1.5.dp else 1.dp,
                                    color = if (!state.includeReturn) GoogleBlue else MaterialTheme.colorScheme.outlineVariant,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { viewModel.setIncludeReturn(false) },
                            ) {
                                Text(
                                    text = if (isIt) "→ Solo andata" else "→ One-way",
                                    color = if (!state.includeReturn) GoogleBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (!state.includeReturn) FontWeight.Bold else FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
            } else {
                // Sleek Google Maps Floating Pill Search Bar
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clickable { viewModel.openSearchSheet("dest") },
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(GoogleBlue),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Rounded.Navigation,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = if (isIt) "Dove vuoi andare?" else "Search here",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        val initial = (state.user?.name?.firstOrNull() ?: state.user?.email?.firstOrNull() ?: 'S')
                            .uppercaseChar()
                            .toString()
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(GoogleBlueSoft)
                                .clickable { showAccountMenu = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(initial, color = GoogleBlue, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }

                // Slim Google-Maps Quick Chips: Home, Work, and ZTL map layer toggle (no demo presets!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val home = state.homePlace
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                if (home != null) viewModel.selectSavedPlace(home)
                                else viewModel.openSearchSheet("dest", editingSavedKind = "HOME")
                            },
                            onLongClick = { viewModel.openSearchSheet("dest", editingSavedKind = "HOME") },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Home, contentDescription = null, tint = GoogleBlue, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isIt) "Casa" else "Home",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    val work = state.workPlace
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        modifier = Modifier.combinedClickable(
                            onClick = {
                                if (work != null) viewModel.selectSavedPlace(work)
                                else viewModel.openSearchSheet("dest", editingSavedKind = "WORK")
                            },
                            onLongClick = { viewModel.openSearchSheet("dest", editingSavedKind = "WORK") },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Work, contentDescription = null, tint = GoogleBlue, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (isIt) "Lavoro" else "Work",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (state.showZtlOverlay) AlertRedSoft else MaterialTheme.colorScheme.surface,
                        shadowElevation = 3.dp,
                        modifier = Modifier.clickable { viewModel.toggleZtlOverlay() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (state.showZtlOverlay) AlertRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "ZTL",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (state.showZtlOverlay) AlertRed else MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // Error or Status Toast Pill
            state.plannerError?.let { err ->
                Surface(shape = RoundedCornerShape(12.dp), color = AlertRedSoft, shadowElevation = 2.dp) {
                    Text(
                        text = err,
                        color = AlertRed,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }

            state.statusBanner?.let { msg ->
                Surface(shape = RoundedCornerShape(12.dp), color = CalmGreenSoft, shadowElevation = 2.dp) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = CalmGreen, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(msg, color = CalmGreen, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.dismissStatusBanner() }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = CalmGreen, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }

        // 3. Right-side Floating Map Controls (Auto-Compass + My Location GPS FAB)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedVisibility(visible = abs(mapBearing) > 2.5) {
                SmallFloatingActionButton(
                    onClick = { resetNorthTrigger++ },
                    containerColor = Color.White,
                    contentColor = AlertRed,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Explore,
                        contentDescription = "Reset North",
                        modifier = Modifier.rotate(-mapBearing.toFloat()),
                    )
                }
            }
            FloatingActionButton(
                onClick = {
                    if (state.activePair != null) recenterTrigger++
                    else requestLocationAndRun("gps")
                },
                containerColor = Color.White,
                contentColor = GoogleBlue,
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
            ) {
                Icon(Icons.Rounded.MyLocation, contentDescription = "My Location")
            }
        }

        // 4. Bottom Dock: Dropped Pin OR Saved Return Trip Card OR Route Preview Sheet
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Long-Press Dropped Pin Action Card
            state.droppedPin?.let { pin ->
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = AlertRed)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = pin.label,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = { viewModel.dismissDroppedPin() }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.applyDroppedPin("dest") },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.Directions, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isIt) "Indicazioni" else "Directions")
                            }
                            OutlinedButton(
                                onClick = { viewModel.applyDroppedPin("origin") },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(if (isIt) "Parti da qui" else "Start here")
                            }
                        }
                    }
                }
            }

            // One-Tap "Start Return Trip" Banner when parked at B
            val saved = state.savedTrip
            if (saved != null && saved.legState == TripLegState.READY_FOR_RETURN && !state.isDirectionsMode && state.droppedPin == null) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = GoogleBlue),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.UTurnLeft, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isIt) "Pronto per il ritorno" else "Ready for Return Trip",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "${saved.destLabel} → ${saved.originLabel}",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            onClick = { requestLocationAndRun("return") },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = GoogleBlue),
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(if (isIt) "Avvia" else "Start", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Loading Spinner
            if (state.isPlanning) {
                Card(shape = RoundedCornerShape(18.dp), elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (state.includeReturn) {
                                if (isIt) "Calcolo percorso semplice e ritorno…" else "Finding simplest round trip…"
                            } else {
                                if (isIt) "Calcolo percorso semplice (solo andata)…" else "Finding simplest one-way route…"
                            }
                        )
                    }
                }
            }

            // Google-Maps-Style Bottom Route Comparison Sheet
            val resp = state.routeResponse
            if (resp != null && !state.isPlanning) {
                Card(
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        resp.ztlWarnings.forEach { warn ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AlertRedSoft)
                                    .padding(9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = AlertRed, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(warn.message, color = AlertRed, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        if (resp.ztlBlockedZones.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CalmGreenSoft)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Shield, contentDescription = null, tint = CalmGreen, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = (if (isIt) "ZTL attive evitate: " else "Active ZTLs avoided: ") + resp.ztlBlockedZones.joinToString(", "),
                                    color = CalmGreen,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        if (!resp.trafficNotice.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ZtlAmberSoft)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(resp.trafficNotice, color = ZtlAmber, style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            resp.allDisplayPairs().forEach { pair ->
                                val isSelected = pair.id == state.activePair?.id
                                val isRecommended = pair.id == resp.recommended.id
                                RoutePairCard(
                                    pair = pair,
                                    isSelected = isSelected,
                                    isRecommended = isRecommended,
                                    includeReturn = resp.includeReturn,
                                    isIt = isIt,
                                    onClick = { viewModel.selectPair(pair.id) },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val offText = when (state.offlineStatus.state) {
                                OfflineCacheStatus.State.DOWNLOADING ->
                                    if (isIt) "Cache offline ${state.offlineStatus.progressPct}%…" else "Caching ${state.offlineStatus.progressPct}%…"
                                OfflineCacheStatus.State.READY ->
                                    if (isIt) "Gallerie offline ✓" else "Offline map ✓"
                                else -> {
                                    val cams = (state.activePair?.outbound?.speedCameras?.size ?: 0) +
                                        (if (resp.includeReturn) (state.activePair?.returnLeg?.speedCameras?.size ?: 0) else 0)
                                    if (isIt) "$cams autovelox" else "$cams cameras"
                                }
                            }
                            Text(
                                text = offText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.offlineStatus.state == OfflineCacheStatus.State.READY) CalmGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { requestLocationAndRun("outbound") },
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier.height(46.dp),
                            ) {
                                Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isIt) "Avvia" else "Start", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    // Compact Account & Settings Modal (accessed from top-right avatar)
    if (showAccountMenu) {
        AlertDialog(
            onDismissRequest = { showAccountMenu = false },
            title = {
                Column {
                    Text(state.user?.name?.ifBlank { "Simple Driving" } ?: "Simple Driving", fontWeight = FontWeight.Bold)
                    state.user?.email?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                viewModel.toggleLocale()
                                showAccountMenu = false
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Language, contentDescription = null, tint = GoogleBlue)
                        Spacer(Modifier.width(12.dp))
                        Text(if (isIt) "Lingua: Italiano (cambia in English)" else "Language: English (switch to Italiano)")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showAccountMenu = false
                                showFeedbackDialog = true
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Feedback, contentDescription = null, tint = GoogleBlue)
                        Spacer(Modifier.width(12.dp))
                        Text(if (isIt) "Segnala un problema percorso / ZTL" else "Report route / ZTL issue")
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showAccountMenu = false
                                viewModel.logout()
                            }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = AlertRed)
                        Spacer(Modifier.width(12.dp))
                        Text(if (isIt) "Esci" else "Sign out", color = AlertRed, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAccountMenu = false }) {
                    Text(if (isIt) "Chiudi" else "Close")
                }
            },
        )
    }

    if (showFeedbackDialog) {
        FeedbackDialog(
            isIt = isIt,
            onDismiss = { showFeedbackDialog = false },
            onSubmit = { cat, msg ->
                viewModel.submitFeedback(cat, msg)
                showFeedbackDialog = false
            },
        )
    }
}

@Composable
private fun SearchDestinationOverlay(
    state: MainUiState,
    isIt: Boolean,
    onClose: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectSuggestion: (com.simpledriving.app.data.model.GeocodeResult) -> Unit,
    onSelectSavedPlace: (com.simpledriving.app.data.local.SavedPlaceEntity) -> Unit,
    onEditHomeOrWork: (String) -> Unit,
) {
    val query = if (state.activeSearchField == "origin") state.originQuery else state.destQuery
    val placeholder = when {
        state.editingSavedPlaceKind == "HOME" -> if (isIt) "Cerca indirizzo di Casa…" else "Search your Home address…"
        state.editingSavedPlaceKind == "WORK" -> if (isIt) "Cerca indirizzo di Lavoro…" else "Search your Work address…"
        state.activeSearchField == "origin" -> if (isIt) "Cerca partenza (A)…" else "Search starting point (A)…"
        else -> if (isIt) "Dove vuoi andare?" else "Where to?"
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(placeholder) },
                leadingIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear")
                        }
                    } else {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(12.dp))

            if (state.searchSuggestions.isNotEmpty()) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(state.searchSuggestions) { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectSuggestion(item) }
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = GoogleBlue)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(item.shortLabel.ifBlank { item.label }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (item.subtitle.isNotBlank()) {
                                    Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            } else if (state.editingSavedPlaceKind == null) {
                // Google Maps style Home / Work + Recent Destinations list
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val h = state.homePlace
                                    if (h != null) onSelectSavedPlace(h) else onEditHomeOrWork("HOME")
                                }
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Home, contentDescription = null, tint = GoogleBlue)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isIt) "Casa" else "Home", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = state.homePlace?.shortLabel ?: if (isIt) "Tocca per impostare" else "Tap to set address",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val w = state.workPlace
                                    if (w != null) onSelectSavedPlace(w) else onEditHomeOrWork("WORK")
                                }
                                .padding(vertical = 12.dp, horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Work, contentDescription = null, tint = GoogleBlue)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(if (isIt) "Lavoro" else "Work", fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = state.workPlace?.shortLabel ?: if (isIt) "Tocca per impostare" else "Tap to set address",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                    if (state.recentPlaces.isNotEmpty()) {
                        item {
                            Text(
                                text = if (isIt) "RECENTI" else "RECENT",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 14.dp, bottom = 6.dp, start = 6.dp),
                            )
                        }
                        items(state.recentPlaces) { place ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectSavedPlace(place) }
                                    .padding(vertical = 12.dp, horizontal = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(12.dp))
                                Text(place.shortLabel.ifBlank { place.label }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoutePairCard(
    pair: RoundTripPair,
    isSelected: Boolean,
    isRecommended: Boolean,
    includeReturn: Boolean,
    isIt: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (isSelected) GoogleBlue else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (isSelected) GoogleBlueSoft.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
    Card(
        modifier = Modifier
            .width(216.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = formatMinutes(pair.effectiveOutboundDurationS()),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isRecommended) CalmGreen else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${(pair.outbound.metrics.distanceM / 1000.0).roundToInt()} km",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (includeReturn) {
                    if (isRecommended) {
                        if (isIt) "Più semplice · ${pair.symmetry.symmetryScore.roundToInt()}% uguale" else "Simplest · ${pair.symmetry.symmetryScore.roundToInt()}% same road"
                    } else {
                        if (isIt) "Più veloce · ${pair.symmetry.symmetryScore.roundToInt()}% uguale" else "Fastest · ${pair.symmetry.symmetryScore.roundToInt()}% same road"
                    }
                } else {
                    if (isRecommended) {
                        if (isIt) "Più semplice · Solo andata" else "Simplest · One-way"
                    } else {
                        if (isIt) "Più veloce · Solo andata" else "Fastest · One-way"
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isRecommended) CalmGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            val turns = pair.outbound.metrics.totalTurns
            val rbs = pair.outbound.metrics.roundabouts
            val turnsLabel = if (isIt) {
                if (turns == 1) "svolta" else "svolte"
            } else {
                if (turns == 1) "turn" else "turns"
            }
            val rbLabel = if (isIt) {
                if (rbs == 1) "rotonda" else "rotonde"
            } else {
                if (rbs == 1) "roundabout" else "roundabouts"
            }
            Text(
                text = "$turns $turnsLabel · $rbs $rbLabel",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FeedbackDialog(
    isIt: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String, String) -> Unit,
) {
    var category by remember { mutableStateOf("route_issue") }
    var message by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isIt) "Segnala un problema" else "Report an issue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("route_issue" to (if (isIt) "Percorso" else "Route"), "ztl_error" to "ZTL", "other" to (if (isIt) "Altro" else "Other"))
                        .forEach { (key, label) ->
                            FilterChip(
                                selected = category == key,
                                onClick = { category = key },
                                label = { Text(label) },
                            )
                        }
                }
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    placeholder = { Text(if (isIt) "Descrivi brevemente..." else "Describe briefly...") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSubmit(category, message) }, enabled = message.trim().length >= 3) {
                Text(if (isIt) "Invia" else "Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isIt) "Annulla" else "Cancel")
            }
        },
    )
}

fun formatMinutes(seconds: Double): String {
    val totalMin = (seconds / 60.0).roundToInt().coerceAtLeast(1)
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h > 0 && m == 0 -> "${h}h"
        h > 0 -> "${h}h %02dm".format(java.util.Locale.US, m)
        else -> "${m} min"
    }
}
