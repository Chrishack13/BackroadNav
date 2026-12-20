package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable

@Serializable
data class TrafficIncident(
    val id: String,
    val coordinates: List<LatLngPoint>,
    val severity: Int, // 1=minor, 2=moderate, 3=major, 4=closed
    val delaySeconds: Int,
    val description: String,
    val fromRoad: String = "",
    val toRoad: String = "",
    val isClosure: Boolean = false,
) {
    fun midpoint(): LatLngPoint {
        if (coordinates.isEmpty()) return LatLngPoint(0.0, 0.0)
        return coordinates[coordinates.size / 2]
    }
}

@Serializable
data class TrafficFlowSample(
    val point: LatLngPoint,
    val currentSpeedKmh: Double,
    val freeFlowSpeedKmh: Double,
    val roadClosure: Boolean = false,
    val confidence: Double = 1.0,
) {
    val speedRatio: Double
        get() = if (freeFlowSpeedKmh > 0.5) (currentSpeedKmh / freeFlowSpeedKmh).coerceIn(0.0, 1.5) else 1.0

    fun isCongested(thresholdRatio: Double): Boolean =
        roadClosure || speedRatio < thresholdRatio
}

@Serializable
data class ManualTrafficBlock(
    val id: String,
    val center: LatLngPoint,
    val radiusMeters: Double = 180.0,
    val label: String = "Μπλοκάρισμα",
)
