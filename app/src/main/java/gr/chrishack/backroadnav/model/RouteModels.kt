package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable

@Serializable
data class RouteManeuver(
    val index: Int,
    val type: Int,
    val instruction: String,
    val verbalAlert: String = "",
    val verbalPreTransition: String = "",
    val streetNames: List<String> = emptyList(),
    val lengthKm: Double,
    val timeSec: Double,
    val beginShapeIndex: Int,
    val endShapeIndex: Int,
    val location: LatLngPoint,
) {
    val primaryStreet: String
        get() = streetNames.firstOrNull().orEmpty()
}

data class NavRoute(
    val id: String,
    val profile: RoutingProfile,
    val shape: List<LatLngPoint>,
    val maneuvers: List<RouteManeuver>,
    val totalLengthKm: Double,
    val baseDurationSec: Double,
    val trafficDelaySec: Double = 0.0,
    val label: String = profile.labelEl,
    val isBypass: Boolean = false,
    val isAlternate: Boolean = false,
    val summaryBox: BoundingBox = if (shape.isNotEmpty()) GeoUtils.boundingBoxOf(shape) else BoundingBox(0.0, 0.0, 0.0, 0.0),
) {
    val effectiveDurationSec: Double
        get() = baseDurationSec + trafficDelaySec
}

data class CongestedSegment(
    val coordinates: List<LatLngPoint>,
    val severity: Int, // 1=minor, 2=moderate, 3=heavy, 4=closure
    val delaySeconds: Int,
    val description: String,
    val speedRatio: Double? = null,
)

data class TrafficAnalysis(
    val congestedSegments: List<CongestedSegment> = emptyList(),
    val incidents: List<TrafficIncident> = emptyList(),
    val flowSamples: List<TrafficFlowSample> = emptyList(),
    val avoidancePolygons: List<List<List<Double>>> = emptyList(),
    val totalDelaySeconds: Int = 0,
    val estimatedSavedSeconds: Int = 0,
    val isSimulated: Boolean = false,
    val sourceLabel: String = "Χωρίς Live Key",
) {
    val hasCongestion: Boolean get() = congestedSegments.isNotEmpty() || avoidancePolygons.isNotEmpty()
}

data class RouteComparison(
    val activeRoute: NavRoute,
    val baselineMainRoute: NavRoute? = null,
    val alternates: List<NavRoute> = emptyList(),
    val trafficAnalysis: TrafficAnalysis = TrafficAnalysis(),
    val manualBlocks: List<ManualTrafficBlock> = emptyList(),
    val computedAtMs: Long = System.currentTimeMillis(),
) {
    /** Returns all unique selectable routes in display order (active first). */
    val allSelectableRoutes: List<NavRoute>
        get() = buildList {
            add(activeRoute)
            alternates.forEach { if (it.id != activeRoute.id) add(it) }
            baselineMainRoute?.let { b ->
                if (none { it.id == b.id }) add(b)
            }
        }
}
