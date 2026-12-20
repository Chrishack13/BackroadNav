package gr.chrishack.backroadnav.navigation

import gr.chrishack.backroadnav.data.RouteHazardMatcher
import gr.chrishack.backroadnav.model.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class NavigationHudState(
    val activeRoute: NavRoute,
    val currentShapeIndex: Int = 0,
    val currentManeuver: RouteManeuver? = null,
    val nextManeuver: RouteManeuver? = null,
    val distanceToManeuverMeters: Double = 0.0,
    val remainingDistanceKm: Double = 0.0,
    val remainingDurationSec: Double = 0.0,
    val arrivalTimeText: String = "",
    val currentSpeedKmh: Double = 0.0,
    val offRouteDistanceMeters: Double = 0.0,
    val upcomingHazards: List<UpcomingHazard> = emptyList(),
    val arrived: Boolean = false,
    val isSimulated: Boolean = false,
    val pendingRerouteReason: String? = null,
    val pendingRerouteSavedSec: Int = 0,
    val pendingRerouteRoute: RouteComparison? = null,
)

/**
 * Pure turn-by-turn navigation state tracker:
 * - Snaps live GPS fix to route polyline
 * - Advances maneuvers and calculates remaining distance, ETA, arrival clock
 * - Triggers voice prompts at 400m, 150m, 35m and speed-camera alerts at 250m
 * - Detects off-route deviations (> 45m for > 4s) for auto-rerouting
 */
class NavigationEngine {
    private var lastShapeIndex = 0
    private var cumDistMeters = DoubleArray(0)
    private var routeId = ""
    private var offRouteSinceMs: Long? = null
    private var lastRerouteRequestMs = 0L
    private val spokenPrompts = mutableSetOf<String>()

    companion object {
        const val OFF_ROUTE_THRESHOLD_M = 45.0
        const val OFF_ROUTE_DEBOUNCE_MS = 4_000L
        const val REROUTE_COOLDOWN_MS = 10_000L
        const val ARRIVAL_THRESHOLD_M = 30.0
    }

    fun reset(route: NavRoute) {
        routeId = route.id
        lastShapeIndex = 0
        cumDistMeters = GeoUtils.cumulativeDistancesMeters(route.shape)
        offRouteSinceMs = null
        spokenPrompts.clear()
    }

    data class TickResult(
        val hudState: NavigationHudState,
        val shouldRerouteOffRoute: Boolean,
        val voicePrompt: String? = null,
    )

    fun onLocationUpdate(
        route: NavRoute,
        fix: LocationFix,
        roadFeatures: List<RoadFeature>,
        layers: LayerVisibility,
        language: VoiceLanguage,
        nowMs: Long = System.currentTimeMillis(),
    ): TickResult {
        if (route.id != routeId || cumDistMeters.size != route.shape.size) {
            reset(route)
        }
        val shape = route.shape
        if (shape.size < 2) {
            return TickResult(
                hudState = NavigationHudState(activeRoute = route, arrived = true, isSimulated = fix.isSimulated),
                shouldRerouteOffRoute = false,
            )
        }

        // Search forward window first to prevent jumping back on loops; fallback to full search if far
        var (segIdx, distToRoute, proj) = GeoUtils.snapToPolyline(fix.point, shape, startIndex = lastShapeIndex)
        if (distToRoute > 80.0) {
            val (globalIdx, globalDist, globalProj) = GeoUtils.snapToPolyline(fix.point, shape, startIndex = 0)
            if (globalDist < distToRoute) {
                segIdx = globalIdx
                distToRoute = globalDist
                proj = globalProj
            }
        }
        lastShapeIndex = segIdx.coerceIn(0, shape.lastIndex - 1)

        val totalMeters = cumDistMeters.last()
        val alongProj = cumDistMeters[lastShapeIndex] + GeoUtils.haversineMeters(shape[lastShapeIndex], proj)
        val remainingMeters = (totalMeters - alongProj).coerceAtLeast(0.0)
        val remainingFraction = if (totalMeters > 1.0) (remainingMeters / totalMeters).coerceIn(0.0, 1.0) else 0.0
        val remainingDurationSec = route.effectiveDurationSec * remainingFraction

        val arrived = remainingMeters <= ARRIVAL_THRESHOLD_M ||
            GeoUtils.haversineMeters(fix.point, shape.last()) <= ARRIVAL_THRESHOLD_M

        // Find active upcoming maneuver (first maneuver whose beginShapeIndex is ahead of current index)
        val nextManeuverIdx = route.maneuvers.indexOfFirst { it.beginShapeIndex > lastShapeIndex }
            .let { if (it == -1) route.maneuvers.lastIndex else it }
            .coerceIn(0, (route.maneuvers.size - 1).coerceAtLeast(0))
        val currentManeuver = route.maneuvers.getOrNull(nextManeuverIdx)
        val followingManeuver = route.maneuvers.getOrNull(nextManeuverIdx + 1)

        val distToManeuver = if (currentManeuver != null) {
            val mIdx = currentManeuver.beginShapeIndex.coerceIn(0, shape.lastIndex)
            (cumDistMeters[mIdx] - alongProj).coerceAtLeast(0.0)
        } else {
            remainingMeters
        }

        val upcomingHazards = RouteHazardMatcher.findUpcomingHazards(
            routeShape = shape,
            currentShapeIndex = lastShapeIndex,
            allFeatures = roadFeatures,
            enabledLayers = layers,
            speedKmh = fix.speedKmh,
            maxLookaheadMeters = 650.0,
        )

        // Check off-route deviation
        var shouldReroute = false
        if (!arrived && !fix.isSimulated && distToRoute > OFF_ROUTE_THRESHOLD_M) {
            if (offRouteSinceMs == null) offRouteSinceMs = nowMs
            val offDuration = nowMs - (offRouteSinceMs ?: nowMs)
            if (offDuration >= OFF_ROUTE_DEBOUNCE_MS && (nowMs - lastRerouteRequestMs) >= REROUTE_COOLDOWN_MS) {
                shouldReroute = true
                lastRerouteRequestMs = nowMs
                offRouteSinceMs = null
            }
        } else {
            offRouteSinceMs = null
        }

        // Determine voice announcement
        val voicePrompt = buildVoicePrompt(
            arrived = arrived,
            maneuver = currentManeuver,
            distanceMeters = distToManeuver,
            hazards = upcomingHazards,
            language = language,
        )

        val arrivalText = SimpleDateFormat("HH:mm", Locale.getDefault())
            .format(Date(nowMs + (remainingDurationSec * 1000.0).toLong()))

        return TickResult(
            hudState = NavigationHudState(
                activeRoute = route,
                currentShapeIndex = lastShapeIndex,
                currentManeuver = currentManeuver,
                nextManeuver = followingManeuver,
                distanceToManeuverMeters = distToManeuver,
                remainingDistanceKm = remainingMeters / 1000.0,
                remainingDurationSec = remainingDurationSec,
                arrivalTimeText = arrivalText,
                currentSpeedKmh = fix.speedKmh,
                offRouteDistanceMeters = distToRoute,
                upcomingHazards = upcomingHazards,
                arrived = arrived,
                isSimulated = fix.isSimulated,
            ),
            shouldRerouteOffRoute = shouldReroute,
            voicePrompt = voicePrompt,
        )
    }

    private fun buildVoicePrompt(
        arrived: Boolean,
        maneuver: RouteManeuver?,
        distanceMeters: Double,
        hazards: List<UpcomingHazard>,
        language: VoiceLanguage,
    ): String? {
        if (arrived) {
            val key = "arrived_$routeId"
            if (spokenPrompts.add(key)) {
                return if (language == VoiceLanguage.GREEK) "Φτάσατε στον προορισμό σας." else "You have arrived at your destination."
            }
            return null
        }

        // Speed camera warning at <= 260m
        val camera = hazards.firstOrNull { it.feature.type == RoadFeatureType.SPEED_CAMERA && it.distanceMeters <= 260.0 }
        if (camera != null) {
            val key = "cam_${camera.feature.id}"
            if (spokenPrompts.add(key)) {
                val distRounded = (camera.distanceMeters / 10).roundToInt() * 10
                return if (language == VoiceLanguage.GREEK) {
                    "Προσοχή, κάμερα ταχύτητας σε $distRounded μέτρα."
                } else {
                    "Speed camera in $distRounded meters."
                }
            }
        }

        if (maneuver == null || maneuver.instruction.isBlank()) return null
        val text = maneuver.verbalPreTransition.ifBlank { maneuver.instruction }

        val stage = when {
            distanceMeters <= 40.0 -> "now"
            distanceMeters in 110.0..175.0 -> "150"
            distanceMeters in 340.0..440.0 -> "400"
            else -> null
        } ?: return null

        val key = "m_${routeId}_${maneuver.index}_$stage"
        if (!spokenPrompts.add(key)) return null

        return when (stage) {
            "400" -> if (language == VoiceLanguage.GREEK) "Σε 400 μέτρα, $text" else "In 400 meters, $text"
            "150" -> if (language == VoiceLanguage.GREEK) "Σε 150 μέτρα, $text" else "In 150 meters, $text"
            else -> text
        }
    }
}
