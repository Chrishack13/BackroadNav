package gr.chrishack.backroadnav.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gr.chrishack.backroadnav.MainActivity
import gr.chrishack.backroadnav.map.MapLibreView
import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.myspoti.MySpotiFloatingOverlay
import gr.chrishack.backroadnav.navigation.NavigationHudState
import gr.chrishack.backroadnav.rally.RallyStagePlan
import gr.chrishack.backroadnav.ui.components.*
import gr.chrishack.backroadnav.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun MainScreen(viewModel: MainViewModel) {
    val ui by viewModel.ui.collectAsState()
    val context = LocalContext.current

    // Keep screen awake during active turn-by-turn navigation
    LaunchedEffect(ui.isNavigating) {
        (context as? MainActivity)?.setKeepScreenOn(ui.isNavigating)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-screen MapLibre vector map
        MapLibreView(
            mapTheme = ui.settings.mapTheme,
            tomTomApiKey = ui.settings.tomTomApiKey,
            layers = ui.settings.layers,
            routeComparison = ui.routeComparison,
            roadFeatures = ui.roadFeatures,
            rallyStagePlan = ui.rallyStagePlan,
            rallyModeEnabled = ui.settings.rallyModeEnabled,
            destinationPoint = ui.destination?.point,
            userLocation = ui.userLocation,
            isNavigating = ui.isNavigating,
            followUser = ui.followUser,
            cameraRequestToken = ui.cameraRequestToken,
            fitBoundsRequestToken = ui.fitBoundsRequestToken,
            onCameraBoundsIdle = viewModel::onMapBoundsIdle,
            onUserManualPan = viewModel::onUserManualPan,
            onLongPress = viewModel::onMapLongPress,
            modifier = Modifier.fillMaxSize(),
        )

        // ---- TOP HUD (Browse OR Active Navigation OR Rally Co-Driver Cockpit) ----
        if (ui.isNavigating && ui.settings.rallyModeEnabled && ui.rallyHud != null) {
            RallyCoDriverTopHud(
                rallyHud = ui.rallyHud!!,
                upcomingHazards = ui.navHud?.upcomingHazards.orEmpty(),
                onSelectAggression = viewModel::setRallyAggression,
                onRecalculate = viewModel::triggerRallyRecalculate,
                onAcceptReroute = viewModel::acceptPendingReroute,
                onDismissReroute = viewModel::dismissPendingReroute,
                pendingRerouteSavedSec = ui.navHud?.pendingRerouteSavedSec ?: 0,
                pendingRerouteReason = ui.navHud?.pendingRerouteReason,
                hasPendingReroute = ui.navHud?.pendingRerouteRoute != null,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else if (ui.isNavigating && ui.navHud != null) {
            ActiveNavigationTopHud(
                hud = ui.navHud!!,
                onAcceptReroute = viewModel::acceptPendingReroute,
                onDismissReroute = viewModel::dismissPendingReroute,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        } else {
            BrowseTopOverlay(
                destination = ui.destination,
                selectedProfile = ui.settings.selectedProfile,
                rallyModeEnabled = ui.settings.rallyModeEnabled,
                trafficDemoMode = ui.settings.trafficDemoMode,
                hasTomTomKey = ui.settings.tomTomApiKey.isNotBlank(),
                onOpenSearch = { viewModel.openSearchSheet(true) },
                onClearDestination = viewModel::clearDestination,
                onSelectProfile = viewModel::selectProfile,
                onToggleRallyMode = { viewModel.requestToggleRallyMode() },
                onOpenSettings = { viewModel.openSettingsSheet(true) },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }

        // Transient status banner
        AnimatedVisibility(
            visible = ui.statusBannerMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = if (ui.isNavigating && ui.settings.rallyModeEnabled) 256.dp else if (ui.isNavigating) 172.dp else 118.dp, start = 20.dp, end = 20.dp),
        ) {
            ui.statusBannerMessage?.let { msg ->
                Surface(
                    color = NavEmerald,
                    contentColor = Color(0xFF021F14),
                    shape = RoundedCornerShape(50),
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // ---- RIGHT-SIDE FLOATING MAP ACTION BUTTONS ----
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.End,
        ) {
            if (ui.isNavigating) {
                MapFab(
                    icon = Icons.Rounded.Flag,
                    tint = if (ui.settings.rallyModeEnabled) NavAmber else Color.White.copy(alpha = 0.72f),
                    onClick = { viewModel.requestToggleRallyMode() },
                    contentDescription = "Ράλι",
                )
                MapFab(
                    icon = if (ui.settings.voiceMuted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                    tint = if (ui.settings.voiceMuted) NavDanger else Color.White,
                    onClick = viewModel::toggleVoiceMuted,
                    contentDescription = "Φωνή",
                )
                MapFab(
                    icon = Icons.Rounded.AltRoute,
                    onClick = viewModel::fitRouteOverview,
                    contentDescription = "Επισκόπηση",
                )
            }
            MapFab(
                icon = Icons.Rounded.Layers,
                onClick = { viewModel.openLayersSheet(true) },
                contentDescription = "Επίπεδα",
            )
            MapFab(
                icon = Icons.Rounded.Traffic,
                tint = if (ui.settings.layers.liveTraffic && (ui.settings.tomTomApiKey.isNotBlank() || ui.settings.trafficDemoMode)) NavDanger else Color.White.copy(alpha = 0.72f),
                onClick = {
                    val layers = ui.settings.layers
                    viewModel.updateLayers(layers.copy(liveTraffic = !layers.liveTraffic))
                },
                contentDescription = "Κίνηση",
            )
            MapFab(
                icon = Icons.Rounded.MusicNote,
                tint = if (ui.settings.showMySpotiOverlay) Color(0xFF1DB954) else Color.White.copy(alpha = 0.7f),
                onClick = viewModel::toggleShowMySpotiOverlay,
                contentDescription = "MySpoti",
            )
            MapFab(
                icon = Icons.Rounded.MyLocation,
                tint = if (ui.followUser) NavPrimary else Color.White,
                onClick = viewModel::recenterCamera,
                contentDescription = "Κεντράρισμα",
            )
            if (!ui.isNavigating) {
                MapFab(
                    icon = Icons.Rounded.Tune,
                    onClick = { viewModel.openSettingsSheet(true) },
                    contentDescription = "Ρυθμίσεις",
                )
            }
        }

        // ---- SPEEDOMETER PILL (Active Navigation) ----
        if (ui.isNavigating && ui.navHud != null) {
            val speed = ui.navHud!!.currentSpeedKmh.roundToInt()
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = 12.dp, bottom = if (ui.settings.showMySpotiOverlay) 144.dp else 82.dp)
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xE80D1520))
                    .border(2.dp, if (speed > 110) NavDanger else NavPrimary, CircleShape),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("$speed", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
                Text("km/h", color = Color.White.copy(alpha = 0.65f), fontSize = 8.sp)
            }
        }

        // ---- BOTTOM STACK (MySpoti Floating Plugin + Route Preview / Nav ETA Bar) ----
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (ui.settings.showMySpotiOverlay) {
                MySpotiFloatingOverlay(
                    state = ui.mySpotiState,
                    onPlayPause = viewModel.mySpotiController::playPause,
                    onNext = viewModel.mySpotiController::nextTrack,
                    onPrevious = viewModel.mySpotiController::previousTrack,
                    onSeek = viewModel.mySpotiController::seekTo,
                    onToggleLike = viewModel.mySpotiController::toggleLike,
                    onToggleShuffle = viewModel.mySpotiController::toggleShuffle,
                    onSkipToQueueItem = viewModel.mySpotiController::skipToQueueItem,
                    onReconnect = viewModel.mySpotiController::startOrReconnect,
                    onLaunchMySpoti = viewModel.mySpotiController::launchMySpoti,
                )
            }

            if (ui.isNavigating && ui.navHud != null) {
                ActiveNavigationBottomBar(
                    hud = ui.navHud!!,
                    onStop = viewModel::stopNavigation,
                )
            } else if (ui.destination != null) {
                RoutePreviewCard(
                    destination = ui.destination!!,
                    selectedProfile = ui.settings.selectedProfile,
                    routeComparison = ui.routeComparison,
                    featureCounts = ui.routeFeatureCounts,
                    rallyStagePlan = ui.rallyStagePlan,
                    rallyModeEnabled = ui.settings.rallyModeEnabled,
                    isRouting = ui.isRouting,
                    routingError = ui.routingError,
                    trafficDemoMode = ui.settings.trafficDemoMode,
                    manualBlocksCount = ui.manualBlocks.size,
                    onSelectProfile = viewModel::selectProfile,
                    onToggleRallyMode = { viewModel.requestToggleRallyMode() },
                    onToggleTrafficDemo = { viewModel.toggleTrafficDemoMode(!ui.settings.trafficDemoMode) },
                    onStartNav = { viewModel.startNavigation(simulate = false) },
                    onStartSim = { viewModel.startNavigation(simulate = true) },
                    onRetry = { viewModel.recalculateRoute(fitBounds = true) },
                    onClose = viewModel::clearDestination,
                )
            }
        }

        // ---- FULL-SCREEN SEARCH OVERLAY ----
        if (ui.isSearchSheetOpen) {
            SearchOverlay(
                query = ui.searchQuery,
                results = ui.searchResults,
                isSearching = ui.isSearching,
                recentPlaces = ui.settings.recentPlaces,
                savedPlaces = ui.settings.savedPlaces,
                homePlace = ui.settings.homePlace,
                workPlace = ui.settings.workPlace,
                onQueryChange = viewModel::onSearchQueryChanged,
                onSelectPlace = viewModel::selectDestination,
                onClose = { viewModel.openSearchSheet(false) },
            )
        }

        // ---- BOTTOM SHEETS ----
        if (ui.isLayersSheetOpen) {
            LayersBottomSheet(
                mapTheme = ui.settings.mapTheme,
                layers = ui.settings.layers,
                manualBlocksCount = ui.manualBlocks.size,
                hasTomTomKey = ui.settings.tomTomApiKey.isNotBlank(),
                onSelectTheme = viewModel::updateMapTheme,
                onUpdateLayers = viewModel::updateLayers,
                onClearManualBlocks = viewModel::clearManualBlocks,
                onOpenSettings = {
                    viewModel.openLayersSheet(false)
                    viewModel.openSettingsSheet(true)
                },
                onDismiss = { viewModel.openLayersSheet(false) },
            )
        }

        if (ui.isSettingsSheetOpen) {
            SettingsBottomSheet(
                settings = ui.settings,
                mySpotiState = ui.mySpotiState,
                apiKeyTestStatus = ui.apiKeyTestStatus,
                isTestingApiKey = ui.isTestingApiKey,
                onSaveTomTomKey = viewModel::saveTomTomKey,
                onTestTomTomKey = viewModel::testTomTomKey,
                onToggleTrafficDemo = viewModel::toggleTrafficDemoMode,
                onUpdateTuning = viewModel::updateTuning,
                onSaveValhallaUrl = viewModel::saveValhallaEndpoint,
                onSelectVoiceLanguage = viewModel::setVoiceLanguage,
                onReconnectMySpoti = viewModel::refreshMySpotiConnection,
                onToggleMySpotiOverlay = viewModel::toggleShowMySpotiOverlay,
                onToggleRallyMode = { viewModel.requestToggleRallyMode(it) },
                onSelectRallyAggression = viewModel::setRallyAggression,
                onChangeRallyLeadSec = viewModel::setRallyCalloutLeadSec,
                onDismiss = { viewModel.openSettingsSheet(false) },
            )
        }

        if (ui.showRallyDisclaimerDialog) {
            RallyDisclaimerDialog(
                onConfirm = viewModel::confirmRallyDisclaimer,
                onDismiss = viewModel::dismissRallyDisclaimer,
            )
        }

        ui.longPressedPlace?.let { place ->
            LongPressActionSheet(
                place = place,
                onNavigateHere = { viewModel.selectDestination(place) },
                onBlockTrafficHere = { viewModel.addManualTrafficBlock(place.point, "Κίνηση: ${place.name}") },
                onSaveFavorite = {
                    viewModel.toggleSavedPlace(place)
                    viewModel.dismissLongPressedPlace()
                },
                onSetHome = {
                    viewModel.setHomePlace(place)
                    viewModel.dismissLongPressedPlace()
                },
                onSetWork = {
                    viewModel.setWorkPlace(place)
                    viewModel.dismissLongPressedPlace()
                },
                onDismiss = viewModel::dismissLongPressedPlace,
            )
        }
    }
}

@Composable
private fun BrowseTopOverlay(
    destination: PlaceResult?,
    selectedProfile: RoutingProfile,
    rallyModeEnabled: Boolean,
    trafficDemoMode: Boolean,
    hasTomTomKey: Boolean,
    onOpenSearch: () -> Unit,
    onClearDestination: () -> Unit,
    onSelectProfile: (RoutingProfile) -> Unit,
    onToggleRallyMode: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Search pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xEE111A26))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .clickable(onClick = onOpenSearch)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = NavPrimary, modifier = Modifier.size(22.dp))
            Text(
                text = destination?.name ?: "Πού θέλετε να πάτε;",
                color = if (destination != null) Color.White else Color.White.copy(alpha = 0.65f),
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (destination != null) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "Καθαρισμός",
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier
                        .size(22.dp)
                        .clickable(onClick = onClearDestination),
                )
            } else {
                Surface(
                    color = when {
                        hasTomTomKey -> NavEmerald.copy(alpha = 0.22f)
                        trafficDemoMode -> NavAmber.copy(alpha = 0.22f)
                        else -> Color.White.copy(alpha = 0.08f)
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.clickable(onClick = onOpenSettings),
                ) {
                    Text(
                        text = when {
                            hasTomTomKey -> "LIVE"
                            trafficDemoMode -> "DEMO"
                            else -> "KEY"
                        },
                        color = when {
                            hasTomTomKey -> NavEmerald
                            trafficDemoMode -> NavAmber
                            else -> Color.White.copy(alpha = 0.7f)
                        },
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // Quick profile chips row + Rally Co-Driver toggle chip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = if (rallyModeEnabled) NavAmber else Color(0xE6142030),
                border = androidx.compose.foundation.BorderStroke(
                    1.2.dp,
                    if (rallyModeEnabled) NavAmber else NavAmber.copy(alpha = 0.6f),
                ),
                modifier = Modifier.clickable(onClick = onToggleRallyMode),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Rounded.Flag,
                        contentDescription = null,
                        tint = if (rallyModeEnabled) Color(0xFF0A0F17) else NavAmber,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = if (rallyModeEnabled) "Ράλι ON" else "Ράλι",
                        color = if (rallyModeEnabled) Color(0xFF0A0F17) else NavAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
            RoutingProfile.entries.forEach { profile ->
                val selected = profile == selectedProfile
                val accent = Color(android.graphics.Color.parseColor(profile.routeColorHex))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (selected) accent else Color(0xE6142030),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (selected) accent else Color.White.copy(alpha = 0.14f),
                    ),
                    modifier = Modifier.clickable { onSelectProfile(profile) },
                ) {
                    Text(
                        text = profile.shortLabelEl,
                        color = if (selected) Color(0xFF06111C) else Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ActiveNavigationTopHud(
    hud: NavigationHudState,
    onAcceptReroute: () -> Unit,
    onDismissReroute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val m = hud.currentManeuver
        // Main maneuver banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xF50B4F3B))
                .border(1.dp, NavEmerald.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = maneuverIconForType(m?.type ?: 0),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(44.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hud.arrived) "Φτάσατε!" else formatMeters(hud.distanceToManeuverMeters),
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = m?.instruction?.ifBlank { "Συνεχίστε ευθεία" } ?: "Συνεχίστε στη διαδρομή",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            hud.nextManeuver?.let { next ->
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.Black.copy(alpha = 0.25f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("Έπειτα:", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                    Icon(maneuverIconForType(next.type), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Text(next.primaryStreet.ifBlank { next.instruction.take(28) }, color = Color.White, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        // Upcoming Road Signals Strip (Traffic Lights, STOP, Crossings, Cameras, Bumps)
        if (hud.upcomingHazards.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                hud.upcomingHazards.forEach { hazard ->
                    val bg = when (hazard.feature.type) {
                        RoadFeatureType.SPEED_CAMERA -> Color(0xE6B45309)
                        RoadFeatureType.STOP_SIGN -> Color(0xE6991B1B)
                        RoadFeatureType.TRAFFIC_LIGHT -> Color(0xE61E293B)
                        else -> Color(0xE61E3A8A)
                    }
                    Surface(color = bg, shape = RoundedCornerShape(12.dp)) {
                        Text(
                            text = "${hazard.feature.type.labelEl} • ${hazard.distanceMeters.roundToInt()}μ",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }

        // Live Traffic Reroute Alert banner
        hud.pendingRerouteRoute?.let {
            val savedMin = (hud.pendingRerouteSavedSec / 60.0).roundToInt().coerceAtLeast(1)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xF57C2D12))
                    .border(1.dp, NavAmber, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.AltRoute, contentDescription = null, tint = NavAmber)
                Column(modifier = Modifier.weight(1f)) {
                    Text("Παράκαμψη Κίνησης (-$savedMin λ.)", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text(hud.pendingRerouteReason.orEmpty(), color = Color.White.copy(alpha = 0.8f), fontSize = 11.sp)
                }
                TextButton(onClick = onDismissReroute) {
                    Text("Όχι", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                }
                Button(
                    onClick = onAcceptReroute,
                    colors = ButtonDefaults.buttonColors(containerColor = NavEmerald),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Αλλαγή", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun ActiveNavigationBottomBar(
    hud: NavigationHudState,
    onStop: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xF0101924))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = formatDuration(hud.remainingDurationSec),
                    color = NavEmerald,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                if (hud.isSimulated) {
                    Surface(color = NavAmber.copy(alpha = 0.25f), shape = RoundedCornerShape(6.dp)) {
                        Text("SIM", color = NavAmber, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                    }
                }
            }
            Text(
                text = "${formatKm(hud.remainingDistanceKm)} • Άφιξη ${hud.arrivalTimeText} • ${hud.activeRoute.profile.shortLabelEl}",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Button(
            onClick = onStop,
            colors = ButtonDefaults.buttonColors(containerColor = NavDanger),
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        ) {
            Text("Τέλος", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RoutePreviewCard(
    destination: PlaceResult,
    selectedProfile: RoutingProfile,
    routeComparison: RouteComparison?,
    featureCounts: Map<RoadFeatureType, Int>,
    rallyStagePlan: RallyStagePlan?,
    rallyModeEnabled: Boolean,
    isRouting: Boolean,
    routingError: String?,
    trafficDemoMode: Boolean,
    manualBlocksCount: Int,
    onSelectProfile: (RoutingProfile) -> Unit,
    onToggleRallyMode: () -> Unit,
    onToggleTrafficDemo: () -> Unit,
    onStartNav: () -> Unit,
    onStartSim: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val active = routeComparison?.activeRoute
    val traffic = routeComparison?.trafficAnalysis
    val accent = Color(android.graphics.Color.parseColor(selectedProfile.routeColorHex))

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Color(0xF2101924))
            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(destination.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(selectedProfile.descriptionEl, color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onClose, modifier = Modifier.size(30.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Κλείσιμο", tint = Color.White.copy(alpha = 0.7f))
            }
        }

        if (isRouting) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
                Text("Υπολογισμός διαδρομής & έλεγχος κίνησης...", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
            }
        } else if (routingError != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(routingError, color = NavDanger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("Ξανά") }
            }
        } else if (active != null) {
            // Main ETA / distance / traffic badge row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(formatDuration(active.effectiveDurationSec), color = accent, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text("• ${formatKm(active.totalLengthKm)}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (traffic != null) {
                    val savedMin = (traffic.estimatedSavedSeconds / 60.0).roundToInt()
                    val delayMin = (traffic.totalDelaySeconds / 60.0).roundToInt()
                    val badgeColor = when {
                        active.isBypass && savedMin > 0 -> NavEmerald
                        delayMin >= 3 -> NavDanger
                        traffic.isSimulated -> NavAmber
                        else -> Color.White.copy(alpha = 0.2f)
                    }
                    val badgeText = when {
                        active.isBypass && savedMin > 0 -> "Παράκαμψη -$savedMin λ."
                        active.isBypass -> "Παράκαμψη ενεργή"
                        delayMin > 0 -> "+$delayMin λ. κίνηση"
                        manualBlocksCount > 0 -> "$manualBlocksCount μπλοκ."
                        else -> traffic.sourceLabel
                    }
                    Surface(color = badgeColor.copy(alpha = 0.22f), shape = RoundedCornerShape(8.dp)) {
                        Text(badgeText, color = badgeColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            }

            // Road signals count summary + Demo toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val lights = featureCounts[RoadFeatureType.TRAFFIC_LIGHT] ?: 0
                val stops = featureCounts[RoadFeatureType.STOP_SIGN] ?: 0
                val crossings = featureCounts[RoadFeatureType.CROSSING] ?: 0
                val cams = featureCounts[RoadFeatureType.SPEED_CAMERA] ?: 0
                if (lights > 0) CountBadge("Φανάρια: $lights", Color(0xFF22C55E))
                if (stops > 0) CountBadge("STOP: $stops", Color(0xFFEF4444))
                if (crossings > 0) CountBadge("Διαβάσεις: $crossings", Color(0xFF3B82F6))
                if (cams > 0) CountBadge("Κάμερες: $cams", NavAmber)
                if (rallyStagePlan != null && rallyStagePlan.corners.isNotEmpty()) {
                    CountBadge(
                        "Ράλι: ${rallyStagePlan.corners.size} στρ. • ${rallyStagePlan.hairpinCount} φουρκ. • ${rallyStagePlan.difficultyScore}/10",
                        NavAmber,
                    )
                }
                Surface(
                    color = if (rallyModeEnabled) NavAmber.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable(onClick = onToggleRallyMode),
                ) {
                    Text(
                        text = if (rallyModeEnabled) "Συνοδηγός Ράλι: ON" else "Συνοδηγός Ράλι",
                        color = if (rallyModeEnabled) NavAmber else Color.White.copy(alpha = 0.85f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    color = if (trafficDemoMode) NavAmber.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.clickable(onClick = onToggleTrafficDemo),
                ) {
                    Text(
                        text = if (trafficDemoMode) "Demo Κίνησης: ON" else "Δοκιμή Κίνησης (Demo)",
                        color = if (trafficDemoMode) NavAmber else Color.White.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            // Start & Simulation buttons
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onStartNav,
                    modifier = Modifier.weight(1.4f),
                    colors = ButtonDefaults.buttonColors(containerColor = NavEmerald),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.Navigation, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Έναρξη", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                OutlinedButton(
                    onClick = onStartSim,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Rounded.PlayCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Προσομοίωση", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun CountBadge(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
    }
}

@Composable
private fun MapFab(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    contentDescription: String,
    tint: Color = Color.White,
) {
    SmallFloatingActionButton(
        onClick = onClick,
        containerColor = Color(0xE6111B28),
        contentColor = tint,
        shape = CircleShape,
        modifier = Modifier
            .size(44.dp)
            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
    ) {
        Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(21.dp))
    }
}

private fun maneuverIconForType(type: Int): androidx.compose.ui.graphics.vector.ImageVector = when (type) {
    4, 5, 6 -> Icons.Rounded.Flag // Arrive
    9, 10, 11 -> Icons.Rounded.TurnRight
    14, 15, 16 -> Icons.Rounded.TurnLeft
    12, 13 -> Icons.Rounded.UTurnRight
    18, 19, 20, 21 -> Icons.Rounded.Merge
    26, 27 -> Icons.Rounded.RoundaboutRight
    else -> Icons.Rounded.Straight
}
