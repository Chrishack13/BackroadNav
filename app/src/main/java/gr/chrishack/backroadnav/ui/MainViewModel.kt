package gr.chrishack.backroadnav.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import gr.chrishack.backroadnav.data.*
import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.myspoti.MySpotiController
import gr.chrishack.backroadnav.myspoti.MySpotiState
import gr.chrishack.backroadnav.navigation.*
import gr.chrishack.backroadnav.rally.*
import gr.chrishack.backroadnav.routing.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

enum class AppMode {
    NAVIGATION,
    RALLY,
}

data class MainUiState(
    val appMode: AppMode = AppMode.NAVIGATION,
    val settings: UserSettings = UserSettings(),
    val userLocation: LocationFix? = null,
    val searchQuery: String = "",
    val searchResults: List<PlaceResult> = emptyList(),
    val isSearching: Boolean = false,
    val isSearchSheetOpen: Boolean = false,
    val destination: PlaceResult? = null,
    val routeComparison: RouteComparison? = null,
    val routeFeatureCounts: Map<RoadFeatureType, Int> = emptyMap(),
    val isRouting: Boolean = false,
    val routingError: String? = null,
    val roadFeatures: List<RoadFeature> = emptyList(),
    val isLoadingFeatures: Boolean = false,
    val navHud: NavigationHudState? = null,
    val followUser: Boolean = true,
    val cameraRequestToken: Int = 0,
    val fitBoundsRequestToken: Int = 0,
    val manualBlocks: List<ManualTrafficBlock> = emptyList(),
    val longPressedPlace: PlaceResult? = null,
    val isLayersSheetOpen: Boolean = false,
    val isSettingsSheetOpen: Boolean = false,
    val apiKeyTestStatus: String? = null,
    val isTestingApiKey: Boolean = false,
    val statusBannerMessage: String? = null,
    val mySpotiState: MySpotiState = MySpotiState(),
    val simSpeedMultiplier: Double = 1.5,
    val rallyStagePlan: RallyStagePlan? = null,
    val rallyHud: RallyHudState? = null,
    val freeDriveHorizon: FreeDriveHorizonResult? = null,
    val isTracingHorizon: Boolean = false,
    val isFreeDriveSimulating: Boolean = false,
    val showRallyDisclaimerDialog: Boolean = false,
    val rallyRecalculateCount: Int = 0,
) {
    val isNavigating: Boolean get() = navHud != null
    val isFreeDriveRallyActive: Boolean get() = appMode == AppMode.RALLY && destination == null && navHud == null
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = AppPreferences(application)
    private val valhallaClient = ValhallaClient()
    private val trafficClient = TrafficClient()
    private val trafficAwareRouter = TrafficAwareRouter(valhallaClient, trafficClient)
    private val overpassClient = OverpassClient(cacheDir = File(application.cacheDir, "overpass_tiles"))
    private val freeDriveHorizonClient = FreeDriveHorizonClient(
        valhallaClient = valhallaClient,
        cacheDir = File(application.cacheDir, "overpass_road_tiles"),
    )
    private val geocodingClient = GeocodingClient()
    private val locationTracker = LocationTracker(application)
    private val gpsSimulator = SimulatedGpsDriver()
    private val voiceManager = VoiceGuidanceManager(application)
    private val navEngine = NavigationEngine()
    private val rallyCoDriver = RallyCoDriverEngine()
    val mySpotiController = MySpotiController(application)

    private val _ui = MutableStateFlow(MainUiState())
    val ui: StateFlow<MainUiState> = _ui.asStateFlow()

    private var searchJob: Job? = null
    private var routeJob: Job? = null
    private var horizonJob: Job? = null
    private var overpassJob: Job? = null
    private var trafficLoopJob: Job? = null
    private var lastHorizonTraceMs = 0L
    private var lastKnownMapCenter = LatLngPoint(37.9838, 23.7275) // Athens default

    init {
        NavigationForegroundService.onStopRequested = { stopNavigation() }

        viewModelScope.launch {
            prefs.settingsFlow.collect { settings ->
                voiceManager.muted = settings.voiceMuted
                voiceManager.setLanguage(settings.voiceLanguage)
                _ui.update { it.copy(settings = settings) }
            }
        }

        viewModelScope.launch {
            mySpotiController.state.collect { spoti ->
                _ui.update { it.copy(mySpotiState = spoti) }
            }
        }

        viewModelScope.launch {
            locationTracker.location.collect { fix ->
                if (fix != null && _ui.value.navHud?.isSimulated != true && !_ui.value.isFreeDriveSimulating) {
                    handleLocationFix(fix)
                }
            }
        }

        mySpotiController.startOrReconnect()
    }

    override fun onCleared() {
        super.onCleared()
        locationTracker.stop()
        gpsSimulator.stop()
        trafficLoopJob?.cancel()
        voiceManager.release()
        mySpotiController.release()
        NavigationForegroundService.stop(getApplication())
    }

    fun onLocationPermissionGranted() {
        locationTracker.start()
    }

    fun refreshMySpotiConnection() {
        mySpotiController.startOrReconnect()
    }

    // ---- Search & Places ----

    fun openSearchSheet(open: Boolean) {
        _ui.update {
            it.copy(
                isSearchSheetOpen = open,
                searchQuery = if (!open) "" else it.searchQuery,
                searchResults = if (!open) emptyList() else it.searchResults,
            )
        }
    }

    fun onSearchQueryChanged(query: String) {
        _ui.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.trim().length < 2) {
            _ui.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(320L)
            _ui.update { it.copy(isSearching = true) }
            val bias = _ui.value.userLocation?.point ?: lastKnownMapCenter
            val results = geocodingClient.search(query, biasLocation = bias, limit = 8)
            _ui.update { it.copy(searchResults = results, isSearching = false) }
        }
    }

    fun selectDestination(place: PlaceResult) {
        _ui.update {
            it.copy(
                destination = place,
                isSearchSheetOpen = false,
                searchQuery = "",
                searchResults = emptyList(),
                longPressedPlace = null,
                routingError = null,
            )
        }
        viewModelScope.launch { prefs.addRecentPlace(place) }
        recalculateRoute(fitBounds = true)
    }

    fun clearDestination() {
        stopNavigation()
        _ui.update {
            it.copy(
                destination = null,
                routeComparison = null,
                routeFeatureCounts = emptyMap(),
                routingError = null,
            )
        }
    }

    fun toggleSavedPlace(place: PlaceResult) {
        viewModelScope.launch { prefs.toggleSavedPlace(place) }
        showBanner("Ενημερώθηκαν τα αποθηκευμένα")
    }

    fun setHomePlace(place: PlaceResult) {
        viewModelScope.launch { prefs.setHomePlace(place) }
        showBanner("Αποθηκεύτηκε ως Σπίτι")
    }

    fun setWorkPlace(place: PlaceResult) {
        viewModelScope.launch { prefs.setWorkPlace(place) }
        showBanner("Αποθηκεύτηκε ως Εργασία")
    }

    // ---- Routing & Profiles ----

    /** Switches top-level mode between standard Navigation and standalone Rally Co-Driver. */
    fun setAppMode(mode: AppMode) {
        if (mode == AppMode.RALLY) {
            if (!_ui.value.settings.rallyDisclaimerAccepted) {
                _ui.update { it.copy(showRallyDisclaimerDialog = true) }
                return
            }
            applyAppMode(AppMode.RALLY)
        } else {
            applyAppMode(AppMode.NAVIGATION)
        }
    }

    private fun applyAppMode(mode: AppMode) {
        if (mode == AppMode.RALLY) {
            viewModelScope.launch { prefs.setRallyModeEnabled(true) }
            _ui.update {
                it.copy(
                    appMode = AppMode.RALLY,
                    settings = it.settings.copy(rallyModeEnabled = true),
                    followUser = if (it.destination == null) true else it.followUser,
                )
            }
            if (_ui.value.destination == null) {
                val loc = _ui.value.userLocation
                val startPos = loc?.point ?: lastKnownMapCenter
                val startHeading = loc?.bearingDeg?.toDouble() ?: 35.0
                traceFreeDriveHorizon(startPos, startHeading, force = true)
                showBanner("Free-Drive Ράλι ON — αναγνώριση δρόμου...")
            } else {
                val activeRoute = _ui.value.routeComparison?.activeRoute
                if (activeRoute != null) {
                    val plan = RallyPacenoteAnalyzer.analyzeRoute(activeRoute, _ui.value.roadFeatures)
                    rallyCoDriver.reset(activeRoute.id)
                    _ui.update { it.copy(rallyStagePlan = plan) }
                    showBanner("Ράλι Stage ON — ${plan.corners.size} στροφές")
                }
            }
        } else {
            if (_ui.value.isFreeDriveSimulating) {
                gpsSimulator.stop()
            }
            horizonJob?.cancel()
            viewModelScope.launch { prefs.setRallyModeEnabled(false) }
            _ui.update {
                it.copy(
                    appMode = AppMode.NAVIGATION,
                    settings = it.settings.copy(rallyModeEnabled = false),
                    rallyHud = if (it.isNavigating) it.rallyHud else null,
                    isFreeDriveSimulating = false,
                    freeDriveHorizon = null,
                )
            }
            showBanner("Λειτουργία Πλοήγησης")
        }
    }

    /** Switches active route to any candidate route tapped on the map or in the horizontal cards. */
    fun selectCandidateRoute(routeId: String) {
        val comp = _ui.value.routeComparison ?: return
        if (comp.activeRoute.id == routeId) return
        val chosen = comp.allSelectableRoutes.firstOrNull { it.id == routeId } ?: return
        val remainingAlts = comp.allSelectableRoutes.filter { it.id != chosen.id }
        val updatedComp = comp.copy(
            activeRoute = chosen.copy(isAlternate = false),
            alternates = remainingAlts.map { it.copy(isAlternate = true) },
            baselineMainRoute = null,
        )
        val counts = RouteHazardMatcher.countOnRoute(chosen.shape, _ui.value.roadFeatures)
        val stagePlan = RallyPacenoteAnalyzer.analyzeRoute(chosen, _ui.value.roadFeatures)
        rallyCoDriver.reset(chosen.id)
        _ui.update {
            it.copy(
                routeComparison = updatedComp,
                routeFeatureCounts = counts,
                rallyStagePlan = stagePlan,
            )
        }
        showBanner("Επιλέχθηκε: ${chosen.label} (${formatDuration(chosen.effectiveDurationSec)})")
    }

    /** Quick category search triggered by SearchOverlay chips. */
    fun searchQuickCategory(query: String) {
        _ui.update { it.copy(searchQuery = query) }
        onSearchQueryChanged(query)
    }

    fun selectProfile(profile: RoutingProfile) {
        viewModelScope.launch { prefs.setSelectedProfile(profile) }
        _ui.update { it.copy(settings = it.settings.copy(selectedProfile = profile)) }
        if (_ui.value.destination != null) {
            recalculateRoute(fitBounds = !_ui.value.isNavigating)
        }
    }

    fun recalculateRoute(fitBounds: Boolean = false, isAutoReroute: Boolean = false) {
        val dest = _ui.value.destination ?: return
        val origin = _ui.value.userLocation?.point ?: lastKnownMapCenter
        val settings = _ui.value.settings
        val blocks = _ui.value.manualBlocks

        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            _ui.update { it.copy(isRouting = true, routingError = null) }
            val outcome = runCatching {
                trafficAwareRouter.computeRoute(
                    endpoint = settings.valhallaEndpoint,
                    origin = origin,
                    destination = dest.point,
                    profile = settings.selectedProfile,
                    tuning = settings.tuning,
                    language = settings.voiceLanguage,
                    tomTomApiKey = settings.tomTomApiKey,
                    trafficDemoMode = settings.trafficDemoMode,
                    manualBlocks = blocks,
                )
            }
            outcome.onSuccess { comparison ->
                val counts = RouteHazardMatcher.countOnRoute(
                    routeShape = comparison.activeRoute.shape,
                    allFeatures = _ui.value.roadFeatures,
                )
                val stagePlan = RallyPacenoteAnalyzer.analyzeRoute(
                    route = comparison.activeRoute,
                    roadFeatures = _ui.value.roadFeatures,
                )
                _ui.update {
                    it.copy(
                        routeComparison = comparison,
                        routeFeatureCounts = counts,
                        rallyStagePlan = stagePlan,
                        isRouting = false,
                        fitBoundsRequestToken = if (fitBounds) it.fitBoundsRequestToken + 1 else it.fitBoundsRequestToken,
                    )
                }
                if (isAutoReroute && _ui.value.isNavigating) {
                    navEngine.reset(comparison.activeRoute)
                    rallyCoDriver.reset(comparison.activeRoute.id)
                    val msg = if (_ui.value.settings.rallyModeEnabled) {
                        "Επαναϋπολογισμός συνοδηγού ράλι! ${stagePlan.corners.size} στροφές."
                    } else if (comparison.trafficAnalysis.estimatedSavedSeconds > 30) {
                        val savedMin = (comparison.trafficAnalysis.estimatedSavedSeconds / 60.0).roundToInt().coerceAtLeast(1)
                        "Νέα διαδρομή αποφυγής κίνησης (-$savedMin λ.)"
                    } else {
                        "Επαναϋπολογισμός διαδρομής"
                    }
                    showBanner(msg)
                    voiceManager.speak(msg)
                }
                // Load Overpass road signals along the active route corridor
                fetchOverpassAlongRoute(comparison.activeRoute)
            }.onFailure { err ->
                _ui.update {
                    it.copy(
                        isRouting = false,
                        routingError = "Αδυναμία εύρεσης διαδρομής: ${err.message?.take(120)}",
                    )
                }
            }
        }
    }

    // ---- Manual Traffic Blocking & Demo Mode ----

    fun onMapLongPress(point: LatLngPoint) {
        viewModelScope.launch {
            val place = geocodingClient.reverseGeocode(point) ?: PlaceResult(
                id = "pin_${point.lat}_${point.lon}",
                name = "Επιλεγμένο σημείο",
                subtitle = "%.5f, %.5f".format(java.util.Locale.US, point.lat, point.lon),
                point = point,
            )
            _ui.update { it.copy(longPressedPlace = place) }
        }
    }

    fun dismissLongPressedPlace() {
        _ui.update { it.copy(longPressedPlace = null) }
    }

    fun addManualTrafficBlock(point: LatLngPoint, label: String = "Κίνηση / Κλειστός δρόμος") {
        val block = ManualTrafficBlock(
            id = UUID.randomUUID().toString(),
            center = point,
            radiusMeters = 180.0,
            label = label,
        )
        _ui.update {
            it.copy(
                manualBlocks = it.manualBlocks + block,
                longPressedPlace = null,
            )
        }
        showBanner("Προστέθηκε μπλοκάρισμα — επαναϋπολογισμός παράκαμψης...")
        if (_ui.value.destination != null) {
            recalculateRoute(fitBounds = !_ui.value.isNavigating)
        }
    }

    fun clearManualBlocks() {
        _ui.update { it.copy(manualBlocks = emptyList()) }
        showBanner("Καθαρίστηκαν τα μπλοκαρίσματα")
        if (_ui.value.destination != null) {
            recalculateRoute(fitBounds = !_ui.value.isNavigating)
        }
    }

    fun toggleTrafficDemoMode(enabled: Boolean) {
        viewModelScope.launch { prefs.setTrafficDemoMode(enabled) }
        _ui.update { it.copy(settings = it.settings.copy(trafficDemoMode = enabled)) }
        if (_ui.value.destination != null) {
            recalculateRoute(fitBounds = !_ui.value.isNavigating)
        }
    }

    // ---- Active Navigation & Simulation ----

    fun startNavigation(simulate: Boolean = false) {
        val route = _ui.value.routeComparison?.activeRoute ?: return
        navEngine.reset(route)
        val stagePlan = _ui.value.rallyStagePlan?.takeIf { it.routeId == route.id }
            ?: RallyPacenoteAnalyzer.analyzeRoute(route, _ui.value.roadFeatures)
        rallyCoDriver.reset(route.id)
        val rallyOn = _ui.value.settings.rallyModeEnabled
        val initialRallyHud = if (rallyOn) {
            rallyCoDriver.onTick(
                stagePlan = stagePlan,
                currentSpeedKmh = 0.0,
                alongDistMeters = 0.0,
                aggression = _ui.value.settings.rallyAggression,
                calloutLeadSec = _ui.value.settings.rallyCalloutLeadSec,
                language = _ui.value.settings.voiceLanguage,
                recalculateCount = _ui.value.rallyRecalculateCount,
            ).first
        } else null

        _ui.update {
            it.copy(
                followUser = true,
                rallyStagePlan = stagePlan,
                rallyHud = initialRallyHud,
                navHud = NavigationHudState(
                    activeRoute = route,
                    currentManeuver = route.maneuvers.firstOrNull(),
                    nextManeuver = route.maneuvers.getOrNull(1),
                    remainingDistanceKm = route.totalLengthKm,
                    remainingDurationSec = route.effectiveDurationSec,
                    isSimulated = simulate,
                ),
            )
        }
        val firstInstruction = route.maneuvers.firstOrNull()?.instruction.orEmpty()
        NavigationForegroundService.startOrUpdate(
            getApplication(),
            title = if (rallyOn) "Ράλι • ${stagePlan.corners.size} στροφές" else if (firstInstruction.isNotBlank()) firstInstruction else "Ενεργή πλοήγηση",
            subtitle = "${route.profile.shortLabelEl} • ${formatKm(route.totalLengthKm)}",
        )
        if (rallyOn) {
            voiceManager.speak(
                if (_ui.value.settings.voiceLanguage == VoiceLanguage.GREEK) {
                    "Συνοδηγός ράλι έτοιμος. Ρυθμός ${_ui.value.settings.rallyAggression.labelEl}. ${stagePlan.corners.size} στροφές μπροστά. Καλή οδήγηση!"
                } else {
                    "Rally co-driver ready. ${stagePlan.corners.size} corners ahead."
                }
            )
        } else if (firstInstruction.isNotBlank()) {
            voiceManager.speak(
                if (_ui.value.settings.voiceLanguage == VoiceLanguage.GREEK) {
                    "Ξεκινάει η πλοήγηση με προφίλ ${route.profile.shortLabelEl}. $firstInstruction"
                } else {
                    "Starting navigation. $firstInstruction"
                }
            )
        }

        if (simulate) {
            gpsSimulator.start(
                scope = viewModelScope,
                routeShape = route.shape,
                baseSpeedKmh = 46.0,
                speedMultiplier = if (rallyOn) 1.0 else _ui.value.simSpeedMultiplier,
                rallyStagePlan = if (rallyOn) stagePlan else null,
                rallyAggression = _ui.value.settings.rallyAggression,
                onFix = { fix -> handleLocationFix(fix) },
                onFinished = {
                    showBanner("Ολοκληρώθηκε η προσομοίωση διαδρομής")
                },
            )
        }
        startLiveTrafficRecheckLoop()
    }

    fun stopNavigation() {
        gpsSimulator.stop()
        trafficLoopJob?.cancel()
        trafficLoopJob = null
        NavigationForegroundService.stop(getApplication())
        _ui.update {
            it.copy(
                navHud = null,
                rallyHud = null,
                followUser = false,
            )
        }
    }

    fun acceptPendingReroute() {
        val pending = _ui.value.navHud?.pendingRerouteRoute ?: return
        navEngine.reset(pending.activeRoute)
        val stagePlan = RallyPacenoteAnalyzer.analyzeRoute(pending.activeRoute, _ui.value.roadFeatures)
        rallyCoDriver.reset(pending.activeRoute.id)
        _ui.update {
            it.copy(
                routeComparison = pending,
                rallyStagePlan = stagePlan,
                navHud = it.navHud?.copy(
                    activeRoute = pending.activeRoute,
                    pendingRerouteRoute = null,
                    pendingRerouteReason = null,
                    pendingRerouteSavedSec = 0,
                ),
            )
        }
        val msg = "Εφαρμόστηκε παράκαμψη κίνησης"
        showBanner(msg)
        voiceManager.speak(msg)
    }

    fun dismissPendingReroute() {
        _ui.update {
            it.copy(
                navHud = it.navHud?.copy(
                    pendingRerouteRoute = null,
                    pendingRerouteReason = null,
                    pendingRerouteSavedSec = 0,
                )
            )
        }
    }

    private fun handleLocationFix(fix: LocationFix) {
        _ui.update { it.copy(userLocation = fix) }
        val hud = _ui.value.navHud

        // Case A: Standalone Free-Drive Rally Mode (NO destination required!)
        if (hud == null && _ui.value.appMode == AppMode.RALLY && _ui.value.destination == null) {
            handleFreeDriveRallyTick(fix)
            return
        }

        if (hud == null) return
        val activeRoute = _ui.value.routeComparison?.activeRoute ?: hud.activeRoute

        val tick = navEngine.onLocationUpdate(
            route = activeRoute,
            fix = fix,
            roadFeatures = _ui.value.roadFeatures,
            layers = _ui.value.settings.layers,
            language = _ui.value.settings.voiceLanguage,
        )

        val settings = _ui.value.settings
        val stagePlan = _ui.value.rallyStagePlan
        val alongDistMeters = (activeRoute.totalLengthKm - tick.hudState.remainingDistanceKm).coerceAtLeast(0.0) * 1000.0
        val rallyResult = if (settings.rallyModeEnabled && stagePlan != null) {
            rallyCoDriver.onTick(
                stagePlan = stagePlan,
                currentSpeedKmh = fix.speedKmh,
                alongDistMeters = alongDistMeters,
                aggression = settings.rallyAggression,
                calloutLeadSec = settings.rallyCalloutLeadSec,
                language = settings.voiceLanguage,
                recalculateCount = _ui.value.rallyRecalculateCount,
            )
        } else null

        _ui.update {
            it.copy(
                navHud = tick.hudState.copy(
                    pendingRerouteReason = it.navHud?.pendingRerouteReason,
                    pendingRerouteSavedSec = it.navHud?.pendingRerouteSavedSec ?: 0,
                    pendingRerouteRoute = it.navHud?.pendingRerouteRoute,
                ),
                rallyHud = rallyResult?.first,
            )
        }

        val m = tick.hudState.currentManeuver
        if (m != null) {
            val notifTitle = if (rallyResult != null) {
                rallyResult.first.liveCalloutText
            } else {
                "${formatMeters(tick.hudState.distanceToManeuverMeters)} • ${m.instruction}"
            }
            NavigationForegroundService.startOrUpdate(
                getApplication(),
                title = notifTitle,
                subtitle = "${formatDuration(tick.hudState.remainingDurationSec)} • ${formatKm(tick.hudState.remainingDistanceKm)} • Άφιξη ${tick.hudState.arrivalTimeText}",
            )
        }

        // Prioritize Rally Co-Driver callouts while keeping arrival & speed-camera warnings
        val normalPrompt = tick.voicePrompt
        if (rallyResult != null) {
            val isCriticalNormal = tick.hudState.arrived || (normalPrompt?.contains("κάμερα", ignoreCase = true) == true) ||
                (normalPrompt?.contains("camera", ignoreCase = true) == true)
            when {
                isCriticalNormal && normalPrompt != null -> voiceManager.speak(normalPrompt)
                rallyResult.second != null -> voiceManager.speak(rallyResult.second!!)
            }
        } else {
            normalPrompt?.let { voiceManager.speak(it) }
        }

        if (tick.shouldRerouteOffRoute && _ui.value.settings.tuning.autoRerouteOnTraffic) {
            recalculateRoute(fitBounds = false, isAutoReroute = true)
        }
    }

    private fun handleFreeDriveRallyTick(fix: LocationFix) {
        val currentHorizon = _ui.value.freeDriveHorizon
        val now = System.currentTimeMillis()
        val stale = FreeDriveHorizonClient.isHorizonStale(
            position = fix.point,
            headingDeg = fix.bearingDeg.toDouble(),
            horizonRoute = currentHorizon?.route,
        )
        if (stale && (now - lastHorizonTraceMs) > 4500L && !_ui.value.isTracingHorizon) {
            traceFreeDriveHorizon(fix.point, fix.bearingDeg.toDouble(), force = false)
        }

        val horizon = currentHorizon ?: return
        val shape = horizon.route.shape
        if (shape.size < 2) return
        val (segIdx, _, proj) = GeoUtils.snapToPolyline(fix.point, shape)
        val cum = GeoUtils.cumulativeDistancesMeters(shape)
        val alongMeters = cum[segIdx] + GeoUtils.haversineMeters(shape[segIdx], proj)

        val (rallyHud, spoken) = rallyCoDriver.onTick(
            stagePlan = horizon.stagePlan,
            currentSpeedKmh = fix.speedKmh,
            alongDistMeters = alongMeters,
            aggression = _ui.value.settings.rallyAggression,
            calloutLeadSec = _ui.value.settings.rallyCalloutLeadSec,
            language = _ui.value.settings.voiceLanguage,
            recalculateCount = _ui.value.rallyRecalculateCount,
        )
        _ui.update { it.copy(rallyHud = rallyHud, rallyStagePlan = horizon.stagePlan) }
        if (spoken != null) {
            voiceManager.speak(spoken)
        }
    }

    private fun traceFreeDriveHorizon(position: LatLngPoint, headingDeg: Double, force: Boolean) {
        if (!force && _ui.value.isTracingHorizon) return
        lastHorizonTraceMs = System.currentTimeMillis()
        horizonJob?.cancel()
        horizonJob = viewModelScope.launch {
            _ui.update { it.copy(isTracingHorizon = true) }
            val result = freeDriveHorizonClient.computeHorizon(
                valhallaEndpoint = _ui.value.settings.valhallaEndpoint,
                position = position,
                headingDeg = headingDeg,
                roadFeatures = _ui.value.roadFeatures,
            )
            // Warm Overpass road tile cache in background for instant future turn-off re-tracing
            launch { freeDriveHorizonClient.warmTileCacheAround(position) }

            if (result != null) {
                rallyCoDriver.reset(result.route.id)
                val (initialHud, _) = rallyCoDriver.onTick(
                    stagePlan = result.stagePlan,
                    currentSpeedKmh = _ui.value.userLocation?.speedKmh ?: 0.0,
                    alongDistMeters = 0.0,
                    aggression = _ui.value.settings.rallyAggression,
                    calloutLeadSec = _ui.value.settings.rallyCalloutLeadSec,
                    language = _ui.value.settings.voiceLanguage,
                    recalculateCount = _ui.value.rallyRecalculateCount,
                )
                _ui.update {
                    it.copy(
                        freeDriveHorizon = result,
                        rallyStagePlan = result.stagePlan,
                        rallyHud = initialHud,
                        isTracingHorizon = false,
                    )
                }
            } else {
                _ui.update { it.copy(isTracingHorizon = false) }
            }
        }
    }

    /** Starts or stops a realistic Free-Drive Rally simulation on a real twisty road (zero destination!). */
    fun toggleFreeDriveSimulation() {
        if (_ui.value.isFreeDriveSimulating) {
            gpsSimulator.stop()
            _ui.update { it.copy(isFreeDriveSimulating = false) }
            showBanner("Διακόπηκε η προσομοίωση Free-Drive")
            return
        }

        // Use current horizon if it has corners, otherwise load Penteli mountain road demo horizon!
        viewModelScope.launch {
            val current = _ui.value.freeDriveHorizon?.takeIf { it.route.shape.size >= 6 }
            val demoHorizon = current ?: run {
                _ui.update { it.copy(isTracingHorizon = true) }
                // Penteli twisty provincial road (38.0555, 23.8695 heading 35°)
                val origin = LatLngPoint(38.0555, 23.8695)
                freeDriveHorizonClient.computeHorizon(
                    valhallaEndpoint = _ui.value.settings.valhallaEndpoint,
                    position = origin,
                    headingDeg = 35.0,
                    roadFeatures = _ui.value.roadFeatures,
                    preferCachedOsm = false,
                )
            }
            if (demoHorizon == null) {
                _ui.update { it.copy(isTracingHorizon = false) }
                showBanner("Δεν βρέθηκε δρόμος για προσομοίωση")
                return@launch
            }
            rallyCoDriver.reset(demoHorizon.route.id)
            _ui.update {
                it.copy(
                    freeDriveHorizon = demoHorizon,
                    rallyStagePlan = demoHorizon.stagePlan,
                    isTracingHorizon = false,
                    isFreeDriveSimulating = true,
                    followUser = true,
                )
            }
            showBanner("Free-Drive Demo: ${demoHorizon.roadName} (${demoHorizon.stagePlan.corners.size} στρ.)")
            voiceManager.speak("Ξεκινάει ελεύθερη οδήγηση ράλι. ${demoHorizon.stagePlan.corners.size} στροφές μπροστά!")
            gpsSimulator.start(
                scope = viewModelScope,
                routeShape = demoHorizon.route.shape,
                baseSpeedKmh = 62.0,
                speedMultiplier = 1.0,
                rallyStagePlan = demoHorizon.stagePlan,
                rallyAggression = _ui.value.settings.rallyAggression,
                onFix = { fix -> handleLocationFix(fix) },
                onFinished = {
                    _ui.update { it.copy(isFreeDriveSimulating = false) }
                    showBanner("Ολοκληρώθηκε ο ορίζοντας Free-Drive")
                },
            )
        }
    }

    private fun startLiveTrafficRecheckLoop() {
        trafficLoopJob?.cancel()
        trafficLoopJob = viewModelScope.launch {
            while (_ui.value.isNavigating) {
                delay(90_000L)
                val settings = _ui.value.settings
                if (settings.tomTomApiKey.isBlank() && !settings.trafficDemoMode && _ui.value.manualBlocks.isEmpty()) {
                    continue
                }
                val origin = _ui.value.userLocation?.point ?: continue
                val dest = _ui.value.destination ?: continue
                val candidate = runCatching {
                    trafficAwareRouter.computeRoute(
                        endpoint = settings.valhallaEndpoint,
                        origin = origin,
                        destination = dest.point,
                        profile = settings.selectedProfile,
                        tuning = settings.tuning,
                        language = settings.voiceLanguage,
                        tomTomApiKey = settings.tomTomApiKey,
                        trafficDemoMode = settings.trafficDemoMode,
                        manualBlocks = _ui.value.manualBlocks,
                    )
                }.getOrNull() ?: continue

                val savedSec = candidate.trafficAnalysis.estimatedSavedSeconds
                if (candidate.activeRoute.isBypass && savedSec >= 60) {
                    if (settings.tuning.autoRerouteOnTraffic) {
                        _ui.update {
                            it.copy(
                                navHud = it.navHud?.copy(
                                    pendingRerouteReason = "Βρέθηκε πιο γρήγορη παράκαμψη κίνησης",
                                    pendingRerouteSavedSec = savedSec,
                                    pendingRerouteRoute = candidate,
                                )
                            )
                        }
                        val minSaved = (savedSec / 60.0).roundToInt().coerceAtLeast(1)
                        voiceManager.speak("Βρέθηκε νέα διαδρομή χωρίς κίνηση που εξοικονομεί $minSaved λεπτά.")
                    }
                }
            }
        }
    }

    // ---- Overpass Road Furniture ----

    fun onMapBoundsIdle(bbox: BoundingBox) {
        lastKnownMapCenter = bbox.center()
        if (!_ui.value.settings.layers.anyRoadFeatureEnabled()) return
        // Only query when zoomed in reasonably (span < 0.09°)
        val latSpan = bbox.north - bbox.south
        val lonSpan = bbox.east - bbox.west
        if (latSpan > 0.09 || lonSpan > 0.09) return

        overpassJob?.cancel()
        overpassJob = viewModelScope.launch {
            delay(450L)
            _ui.update { it.copy(isLoadingFeatures = true) }
            val fetched = overpassClient.fetchFeaturesInBounds(bbox)
            mergeRoadFeatures(fetched)
        }
    }

    private fun fetchOverpassAlongRoute(route: NavRoute) {
        if (!_ui.value.settings.layers.anyRoadFeatureEnabled() || route.shape.size < 2) return
        val bbox = GeoUtils.boundingBoxOf(route.shape, paddingMeters = 120.0)
        // Only query routes up to ~15 km span directly to keep Overpass fast
        if ((bbox.north - bbox.south) > 0.14 || (bbox.east - bbox.west) > 0.14) return
        viewModelScope.launch {
            val fetched = overpassClient.fetchFeaturesInBounds(bbox)
            mergeRoadFeatures(fetched)
            val counts = RouteHazardMatcher.countOnRoute(route.shape, _ui.value.roadFeatures)
            val stagePlan = RallyPacenoteAnalyzer.analyzeRoute(route, _ui.value.roadFeatures)
            _ui.update { it.copy(routeFeatureCounts = counts, rallyStagePlan = stagePlan) }
        }
    }

    private fun mergeRoadFeatures(incoming: List<RoadFeature>) {
        if (incoming.isEmpty()) {
            _ui.update { it.copy(isLoadingFeatures = false) }
            return
        }
        val merged = LinkedHashMap<Long, RoadFeature>(_ui.value.roadFeatures.size + incoming.size)
        _ui.value.roadFeatures.forEach { merged[it.id] = it }
        incoming.forEach { merged[it.id] = it }
        val list = merged.values.toList().takeLast(2500)
        _ui.update { it.copy(roadFeatures = list, isLoadingFeatures = false) }
    }

    // ---- Camera & Sheets ----

    fun onUserManualPan() {
        _ui.update { it.copy(followUser = false) }
    }

    fun recenterCamera() {
        _ui.update {
            it.copy(
                followUser = true,
                cameraRequestToken = it.cameraRequestToken + 1,
            )
        }
    }

    fun fitRouteOverview() {
        _ui.update {
            it.copy(
                followUser = false,
                fitBoundsRequestToken = it.fitBoundsRequestToken + 1,
            )
        }
    }

    fun openLayersSheet(open: Boolean) = _ui.update { it.copy(isLayersSheetOpen = open) }
    fun openSettingsSheet(open: Boolean) = _ui.update { it.copy(isSettingsSheetOpen = open) }

    fun updateLayers(layers: LayerVisibility) {
        viewModelScope.launch { prefs.setLayers(layers) }
        _ui.update { it.copy(settings = it.settings.copy(layers = layers)) }
    }

    fun updateMapTheme(theme: MapThemeStyle) {
        viewModelScope.launch { prefs.setMapTheme(theme) }
        _ui.update { it.copy(settings = it.settings.copy(mapTheme = theme)) }
    }

    fun updateTuning(tuning: RoutingTuning) {
        viewModelScope.launch { prefs.setTuning(tuning) }
        _ui.update { it.copy(settings = it.settings.copy(tuning = tuning)) }
    }

    fun saveTomTomKey(key: String) {
        viewModelScope.launch { prefs.setTomTomApiKey(key) }
        _ui.update {
            it.copy(
                settings = it.settings.copy(tomTomApiKey = key.trim()),
                apiKeyTestStatus = null,
            )
        }
    }

    fun testTomTomKey(key: String) {
        viewModelScope.launch {
            _ui.update { it.copy(isTestingApiKey = true, apiKeyTestStatus = null) }
            val result = trafficClient.testApiKey(key)
            _ui.update {
                it.copy(
                    isTestingApiKey = false,
                    apiKeyTestStatus = result.getOrElse { e -> "Σφάλμα: ${e.message}" },
                )
            }
        }
    }

    fun saveValhallaEndpoint(url: String) {
        viewModelScope.launch { prefs.setValhallaEndpoint(url) }
        _ui.update {
            it.copy(settings = it.settings.copy(valhallaEndpoint = url.trim().ifBlank { UserSettings.DEFAULT_VALHALLA_ENDPOINT }))
        }
    }

    fun setVoiceLanguage(lang: VoiceLanguage) {
        viewModelScope.launch { prefs.setVoiceLanguage(lang) }
        _ui.update { it.copy(settings = it.settings.copy(voiceLanguage = lang)) }
    }

    fun toggleVoiceMuted() {
        val next = !_ui.value.settings.voiceMuted
        viewModelScope.launch { prefs.setVoiceMuted(next) }
        _ui.update { it.copy(settings = it.settings.copy(voiceMuted = next)) }
    }

    fun toggleShowMySpotiOverlay() {
        val next = !_ui.value.settings.showMySpotiOverlay
        viewModelScope.launch { prefs.setShowMySpotiOverlay(next) }
        _ui.update { it.copy(settings = it.settings.copy(showMySpotiOverlay = next)) }
    }

    // ---- Rally Co-Driver Controls ----

    fun requestToggleRallyMode(forceValue: Boolean? = null) {
        val current = _ui.value.settings.rallyModeEnabled
        val target = forceValue ?: !current
        if (target && !_ui.value.settings.rallyDisclaimerAccepted) {
            _ui.update { it.copy(showRallyDisclaimerDialog = true) }
            return
        }
        applyRallyModeEnabled(target)
    }

    fun confirmRallyDisclaimer() {
        viewModelScope.launch { prefs.setRallyDisclaimerAccepted(true) }
        _ui.update {
            it.copy(
                showRallyDisclaimerDialog = false,
                settings = it.settings.copy(rallyDisclaimerAccepted = true),
            )
        }
        applyRallyModeEnabled(true)
    }

    fun dismissRallyDisclaimer() {
        _ui.update { it.copy(showRallyDisclaimerDialog = false) }
    }

    private fun applyRallyModeEnabled(enabled: Boolean) {
        applyAppMode(if (enabled) AppMode.RALLY else AppMode.NAVIGATION)
    }

    fun setRallyAggression(mode: RallyAggressionMode) {
        viewModelScope.launch { prefs.setRallyAggression(mode) }
        _ui.update {
            it.copy(
                settings = it.settings.copy(rallyAggression = mode),
                rallyHud = it.rallyHud?.copy(aggression = mode),
            )
        }
        showBanner("Ρυθμός Ράλι: ${mode.labelEl}")
    }

    fun setRallyCalloutLeadSec(sec: Float) {
        val clamped = sec.coerceIn(2.5f, 6.5f)
        viewModelScope.launch { prefs.setRallyCalloutLeadSec(clamped) }
        _ui.update { it.copy(settings = it.settings.copy(rallyCalloutLeadSec = clamped)) }
    }

    fun triggerRallyRecalculate() {
        _ui.update { it.copy(rallyRecalculateCount = it.rallyRecalculateCount + 1) }
        if (_ui.value.destination != null) {
            recalculateRoute(fitBounds = false, isAutoReroute = true)
        } else {
            val loc = _ui.value.userLocation
            val pos = loc?.point ?: lastKnownMapCenter
            val hdg = loc?.bearingDeg?.toDouble() ?: 35.0
            traceFreeDriveHorizon(pos, hdg, force = true)
            showBanner("Επαναϋπολογισμός εμπρός δρόμου...")
            voiceManager.speak("Επαναϋπολογισμός συνοδηγού ράλι!")
        }
    }

    fun dismissStatusBanner() = _ui.update { it.copy(statusBannerMessage = null) }

    private fun showBanner(message: String) {
        _ui.update { it.copy(statusBannerMessage = message) }
        viewModelScope.launch {
            delay(3800L)
            if (_ui.value.statusBannerMessage == message) {
                _ui.update { it.copy(statusBannerMessage = null) }
            }
        }
    }
}

fun formatKm(km: Double): String = if (km < 1.0) {
    "${(km * 1000).roundToInt()} μ"
} else {
    "%.1f χλμ".format(km)
}

fun formatMeters(meters: Double): String = if (meters < 1000.0) {
    val rounded = if (meters > 100) ((meters / 10).roundToInt() * 10) else meters.roundToInt()
    "${rounded.coerceAtLeast(0)} μ"
} else {
    "%.1f χλμ".format(meters / 1000.0)
}

fun formatDuration(seconds: Double): String {
    val totalMin = (seconds / 60.0).roundToInt().coerceAtLeast(1)
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}ω ${m}λ" else "${totalMin} λ."
}
