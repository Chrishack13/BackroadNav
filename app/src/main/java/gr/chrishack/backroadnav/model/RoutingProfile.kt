package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable

@Serializable
enum class VehicleMode(val labelEl: String, val labelEn: String) {
    CAR("Αυτοκίνητο", "Car"),
    MOTORCYCLE("Μηχανή", "Motorcycle"),
}

@Serializable
enum class RoutingProfile(
    val labelEl: String,
    val labelEn: String,
    val shortLabelEl: String,
    val descriptionEl: String,
    val useHighways: Double,
    val useTolls: Double,
    val useFerry: Double,
    val useLivingStreets: Double,
    val useTracksCar: Double,
    val useTracksMoto: Double,
    val useTrailsMoto: Double,
    val maneuverPenalty: Int,
    val alleyFactor: Double,
    val trafficThresholdRatio: Double,
    val routeColorHex: String,
    val preferMotorcycleCosting: Boolean = false,
) {
    SIDE_STREETS(
        labelEl = "Στενά / Bypass",
        labelEn = "Side Streets",
        shortLabelEl = "Στενά",
        descriptionEl = "Προτιμά τοπικούς & παράδρομους για να γλιτώνεις μποτιλιάρισμα",
        useHighways = 0.0,
        useTolls = 0.0,
        useFerry = 0.0,
        useLivingStreets = 1.0,
        useTracksCar = 0.05,
        useTracksMoto = 0.25,
        useTrailsMoto = 0.1,
        maneuverPenalty = 0,
        alleyFactor = 0.5,
        trafficThresholdRatio = 0.72,
        routeColorHex = "#A855F7",
    ),
    BACKROADS(
        labelEl = "Επαρχιακοί / Backroads",
        labelEn = "Backroads",
        shortLabelEl = "Επαρχιακοί",
        descriptionEl = "Αποφεύγει εθνικές & διόδια — ελεύθερη επαρχιακή οδήγηση",
        useHighways = 0.0,
        useTolls = 0.0,
        useFerry = 0.0,
        useLivingStreets = 0.3,
        useTracksCar = 0.15,
        useTracksMoto = 0.45,
        useTrailsMoto = 0.2,
        maneuverPenalty = 3,
        alleyFactor = 1.0,
        trafficThresholdRatio = 0.65,
        routeColorHex = "#10B981",
    ),
    FASTEST(
        labelEl = "Γρήγορη",
        labelEn = "Fastest",
        shortLabelEl = "Γρήγορη",
        descriptionEl = "Η πιο γρήγορη διαδρομή με αυτόματη αποφυγή κίνησης",
        useHighways = 0.9,
        useTolls = 0.8,
        useFerry = 0.5,
        useLivingStreets = 0.1,
        useTracksCar = 0.0,
        useTracksMoto = 0.05,
        useTrailsMoto = 0.0,
        maneuverPenalty = 5,
        alleyFactor = 2.0,
        trafficThresholdRatio = 0.50,
        routeColorHex = "#38BDF8",
    ),
    NO_TOLLS(
        labelEl = "Χωρίς Διόδια",
        labelEn = "No Tolls",
        shortLabelEl = "Χωρίς Διόδια",
        descriptionEl = "Οικονομική διαδρομή χωρίς διόδια",
        useHighways = 0.65,
        useTolls = 0.0,
        useFerry = 0.0,
        useLivingStreets = 0.2,
        useTracksCar = 0.0,
        useTracksMoto = 0.1,
        useTrailsMoto = 0.0,
        maneuverPenalty = 4,
        alleyFactor = 1.5,
        trafficThresholdRatio = 0.55,
        routeColorHex = "#F59E0B",
    ),
    MOTO_TWISTY(
        labelEl = "Μηχανή / Στροφές",
        labelEn = "Moto Twisty",
        shortLabelEl = "Μηχανή",
        descriptionEl = "Διαδρομή για μηχανή χωρίς εθνικές, με στροφές & ελεύθερο ρυθμό",
        useHighways = 0.0,
        useTolls = 0.0,
        useFerry = 0.0,
        useLivingStreets = 0.25,
        useTracksCar = 0.0,
        useTracksMoto = 0.35,
        useTrailsMoto = 0.25,
        maneuverPenalty = 2,
        alleyFactor = 1.0,
        trafficThresholdRatio = 0.62,
        routeColorHex = "#F97316",
        preferMotorcycleCosting = true,
    ),
}

@Serializable
data class RoutingTuning(
    val highwayAvoidance: Float = 0.7f,      // 0 = allow highways freely, 1 = strictly avoid
    val sideStreetPreference: Float = 0.6f,  // 0 = avoid living/local streets, 1 = strongly prefer
    val avoidTolls: Boolean = true,
    val avoidUnpaved: Boolean = true,
    val trafficSensitivity: Float = 0.7f,    // 0.3..1.0 higher triggers bypass sooner
    val autoRerouteOnTraffic: Boolean = true,
    val vehicleMode: VehicleMode = VehicleMode.CAR,
) {
    /** Computes the effective speed ratio threshold below which a segment is flagged as congested. */
    fun effectiveTrafficThreshold(profile: RoutingProfile): Double {
        val base = profile.trafficThresholdRatio
        val delta = (trafficSensitivity - 0.5f) * 0.25
        return (base + delta).coerceIn(0.35, 0.85)
    }
}
