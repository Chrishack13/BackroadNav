package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable

@Serializable
enum class RoadFeatureType(
    val osmTag: String,
    val labelEl: String,
    val iconKey: String,
    val warnDistanceMeters: Double,
    val priority: Int,
) {
    SPEED_CAMERA("speed_camera", "Κάμερα Ταχύτητας", "ic_speed_camera", 280.0, 1),
    TRAFFIC_LIGHT("traffic_signals", "Φανάρι", "ic_traffic_light", 160.0, 2),
    STOP_SIGN("stop", "STOP", "ic_stop_sign", 130.0, 3),
    CROSSING("crossing", "Διάβαση", "ic_crossing", 110.0, 4),
    GIVE_WAY("give_way", "Προτεραιότητα", "ic_give_way", 110.0, 5),
    SPEED_BUMP("traffic_calming", "Σαμαράκι", "ic_speed_bump", 100.0, 6),
}

@Serializable
data class RoadFeature(
    val id: Long,
    val lat: Double,
    val lon: Double,
    val type: RoadFeatureType,
    val name: String? = null,
    val maxSpeed: String? = null,
) {
    val point: LatLngPoint get() = LatLngPoint(lat, lon)
}

data class UpcomingHazard(
    val feature: RoadFeature,
    val distanceMeters: Double,
    val etaSeconds: Double,
)

@Serializable
data class LayerVisibility(
    val liveTraffic: Boolean = true,
    val trafficLights: Boolean = true,
    val stopSigns: Boolean = true,
    val crossings: Boolean = true,
    val giveWay: Boolean = true,
    val speedCameras: Boolean = true,
    val speedBumps: Boolean = true,
) {
    fun isEnabled(type: RoadFeatureType): Boolean = when (type) {
        RoadFeatureType.TRAFFIC_LIGHT -> trafficLights
        RoadFeatureType.STOP_SIGN -> stopSigns
        RoadFeatureType.CROSSING -> crossings
        RoadFeatureType.GIVE_WAY -> giveWay
        RoadFeatureType.SPEED_CAMERA -> speedCameras
        RoadFeatureType.SPEED_BUMP -> speedBumps
    }

    fun anyRoadFeatureEnabled(): Boolean =
        trafficLights || stopSigns || crossings || giveWay || speedCameras || speedBumps
}
