package com.simpledriving.app.ui.planner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.UTurnLeft
import androidx.compose.material.icons.rounded.Warning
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.simpledriving.app.BuildConfig
import com.simpledriving.app.data.local.TripLegState
import com.simpledriving.app.data.model.CalmnessPreset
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
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var pendingNavLaunch by remember { mutableStateOf<String?>(null) } // "outbound" | "return"

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val hasFine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        when (pendingNavLaunch) {
            "outbound" -> viewModel.startOutboundNavigation(hasFine)
            "return" -> viewModel.startSavedReturnNavigation(hasFine)
        }
        pendingNavLaunch = null
    }

    fun launchWithLocationPermission(mode: String) {
        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasFine) {
            if (mode == "outbound") viewModel.startOutboundNavigation(true)
            else viewModel.startSavedReturnNavigation(true)
        } else {
            pendingNavLaunch = mode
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
        // 1. Full-bleed MapLibre Native Northern Italy Map (2D Planner OR 3D Follow Driving)
        SimpleDrivingMapView(
            modifier = Modifier.fillMaxSize(),
            origin = state.origin,
            destination = state.destination,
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

        // 2. Top Floating Directions Card + Update Banner + ZTL Alerts
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // In-app Update Available Banner (/api/app/latest)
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isIt) "Aggiornamento v${rel.versionName} disponibile" else "Update v${rel.versionName} available",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = GoogleBlue,
                            )
                            val notes = if (isIt) rel.changelogIt else rel.changelogEn
                            if (notes.isNotBlank()) {
                                Text(notes, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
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

            // Floating Google-Maps-Style Directions Search Card
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 5.dp),
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(GoogleBlue),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Navigation, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Simple Driving",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { viewModel.toggleLocale() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text(if (isIt) "IT" else "EN", fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = { showFeedbackDialog = true }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Feedback, contentDescription = "Feedback", modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { viewModel.logout() }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out", modifier = Modifier.size(18.dp))
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = state.originQuery,
                                onValueChange = { viewModel.onQueryChanged("origin", it) },
                                placeholder = { Text(if (isIt) "Partenza (A) o tieni premuto mappa" else "Start (A) or long-press map") },
                                singleLine = true,
                                trailingIcon = {
                                    if (state.originQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.clearField("origin") }) {
                                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                            )
                            OutlinedTextField(
                                value = state.destQuery,
                                onValueChange = { viewModel.onQueryChanged("dest", it) },
                                placeholder = { Text(if (isIt) "Destinazione (B) nel Nord Italia" else "Destination (B) in Northern Italy") },
                                singleLine = true,
                                trailingIcon = {
                                    if (state.destQuery.isNotEmpty()) {
                                        IconButton(onClick = { viewModel.clearField("dest") }) {
                                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                            )
                        }
                        IconButton(onClick = { viewModel.swapEndpoints() }) {
                            Icon(Icons.Rounded.SwapVert, contentDescription = "Swap A/B")
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // Calmness presets + Time-Aware ZTL toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CalmnessPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = state.selectedPreset == preset,
                                onClick = { viewModel.selectCalmnessPreset(preset) },
                                label = { Text(if (isIt) preset.labelIt else preset.labelEn) },
                            )
                        }
                        FilterChip(
                            selected = state.avoidZtl,
                            onClick = { viewModel.toggleAvoidZtl() },
                            leadingIcon = { Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            label = { Text(if (isIt) "Evita ZTL" else "Avoid ZTL") },
                        )
                    }

                    // Autocomplete suggestions dropdown
                    if (state.searchSuggestions.isNotEmpty()) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        LazyColumn(modifier = Modifier.height(170.dp)) {
                            items(state.searchSuggestions) { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { viewModel.selectSuggestion(item) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Place, contentDescription = null, tint = GoogleBlue, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(item.shortLabel.ifBlank { item.label }, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (item.subtitle.isNotBlank()) {
                                            Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Error banner
                    state.plannerError?.let { err ->
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AlertRedSoft)
                                .padding(8.dp),
                        ) {
                            Text(err, color = AlertRed, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // Status / toast banner
            state.statusBanner?.let { msg ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CalmGreenSoft,
                    shadowElevation = 2.dp,
                ) {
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

        // 3. Auto-appearing Compass FAB (right side when rotated) + Re-center FAB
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
            if (state.activePair != null) {
                FloatingActionButton(
                    onClick = { recenterTrigger++ },
                    containerColor = Color.White,
                    contentColor = GoogleBlue,
                    modifier = Modifier.size(46.dp),
                ) {
                    Icon(Icons.Rounded.MyLocation, contentDescription = "Re-center route")
                }
            }
        }

        // 4. Bottom Dock: Dropped Pin Action Card OR Saved Return Trip Card OR Route Comparison Sheet
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Dropped Pin Action Card (Google Maps long-press)
            state.droppedPin?.let { pin ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Place, contentDescription = null, tint = AlertRed)
                            Spacer(Modifier.width(6.dp))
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
                            OutlinedButton(
                                onClick = { viewModel.applyDroppedPin("origin") },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (isIt) "Imposta Partenza (A)" else "Set Start (A)")
                            }
                            Button(
                                onClick = { viewModel.applyDroppedPin("dest") },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (isIt) "Imposta Dest. (B)" else "Set Dest (B)")
                            }
                        }
                    }
                }
            }

            // Prominent Saved Return Trip Card (shown when a paired trip is parked & ready!)
            val saved = state.savedTrip
            if (saved != null && saved.legState == TripLegState.READY_FOR_RETURN && state.routeResponse == null) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = GoogleBlue),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.UTurnLeft, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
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
                            onClick = { launchWithLocationPermission("return") },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = GoogleBlue),
                        ) {
                            Text(if (isIt) "Avvia Ritorno" else "Start Return", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Loading indicator
            if (state.isPlanning) {
                Card(shape = RoundedCornerShape(16.dp), elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(if (isIt) "Calcolo percorso semplice e ritorno..." else "Solving simplest round-trip...")
                    }
                }
            }

            // Route Results Comparison Sheet
            val resp = state.routeResponse
            if (resp != null && !state.isPlanning) {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // ZTL Warnings or Avoided Badges
                        resp.ztlWarnings.forEach { warn ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AlertRedSoft)
                                    .padding(8.dp),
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

                        // Horizontal selectable route pair cards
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
                                    isIt = isIt,
                                    onClick = { viewModel.selectPair(pair.id) },
                                )
                            }
                        }

                        // Offline tile cache status + Primary Action CTA
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val offText = when (state.offlineStatus.state) {
                                OfflineCacheStatus.State.DOWNLOADING ->
                                    if (isIt) "Cache offline ${state.offlineStatus.progressPct}%…" else "Caching tiles ${state.offlineStatus.progressPct}%…"
                                OfflineCacheStatus.State.READY ->
                                    if (isIt) "Mappa gallerie pronta ✓" else "Tunnel map cached ✓"
                                else -> {
                                    val cams = (state.activePair?.outbound?.speedCameras?.size ?: 0) +
                                        (state.activePair?.returnLeg?.speedCameras?.size ?: 0)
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
                                onClick = { launchWithLocationPermission("outbound") },
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Icon(Icons.Rounded.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (isIt) "Avvia Navigazione" else "Start Navigation")
                            }
                        }
                    }
                }
            } else if (!state.isPlanning && state.presets.isNotEmpty() && state.droppedPin == null) {
                // Sleek Northern Italy quick-pick presets strip when empty
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = if (isIt) "PROVA UN PERCORSO NEL NORD ITALIA" else "TRY A NORTHERN ITALY ROUND TRIP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            state.presets.forEach { preset ->
                                OutlinedButton(
                                    onClick = { viewModel.selectPresetRoute(preset) },
                                    shape = RoundedCornerShape(999.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(preset.name, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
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
private fun RoutePairCard(
    pair: RoundTripPair,
    isSelected: Boolean,
    isRecommended: Boolean,
    isIt: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (isSelected) GoogleBlue else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (isSelected) GoogleBlueSoft.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface
    Card(
        modifier = Modifier
            .width(220.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = bgColor),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = formatMinutes(pair.effectiveTotalDurationS()),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isRecommended) CalmGreen else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${(pair.totalDistanceM / 1000.0).roundToInt()} km",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = if (isRecommended) {
                    if (isIt) "Più semplice · ${pair.symmetry.symmetryScore.roundToInt()}% uguale" else "Simplest · ${pair.symmetry.symmetryScore.roundToInt()}% same road"
                } else {
                    if (isIt) "Più veloce · ${pair.symmetry.symmetryScore.roundToInt()}% uguale" else "Fastest · ${pair.symmetry.symmetryScore.roundToInt()}% same road"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isRecommended) CalmGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${pair.outbound.metrics.totalTurns} ${if (isIt) "svolte" else "turns"} · ${pair.outbound.metrics.roundabouts} ${if (isIt) "rotonde" else "rb"}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    return if (h > 0) "${h}h ${m}m" else "${m} min"
}
