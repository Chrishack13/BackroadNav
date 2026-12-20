package gr.chrishack.backroadnav.rally

import gr.chrishack.backroadnav.model.LatLngPoint
import gr.chrishack.backroadnav.model.RoadFeatureType
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Serializable
enum class RallyDirection(val labelEl: String, val labelEn: String) {
    LEFT("Αριστερά", "Left"),
    RIGHT("Δεξιά", "Right"),
}

@Serializable
enum class RallyCornerGrade(
    val numericGrade: Int,
    val labelEl: String,
    val badgeText: String,
    val colorHex: String,
    val iconKey: String,
) {
    HAIRPIN(0, "Φουρκέτα", "H", "#DC2626", "ic_rally_h"),
    SQUARE_90(1, "90άρα", "90°", "#EF4444", "ic_rally_1"),
    GRADE_1(1, "1", "1", "#EF4444", "ic_rally_1"),
    GRADE_2(2, "2", "2", "#F97316", "ic_rally_2"),
    GRADE_3(3, "3", "3", "#F59E0B", "ic_rally_3"),
    GRADE_4(4, "4", "4", "#EAB308", "ic_rally_4"),
    GRADE_5(5, "5", "5", "#84CC16", "ic_rally_5"),
    GRADE_6(6, "6", "6", "#22C55E", "ic_rally_6"),
}

@Serializable
enum class RallyAggressionMode(
    val labelEl: String,
    val lateralG: Double,
    val maxSpeedKmh: Double,
    val accentHex: String,
) {
    SAFE("Ασφαλής", 0.35, 110.0, "#38BDF8"),
    SPORT("Sport", 0.55, 140.0, "#F59E0B"),
    ATTACK("Rally Attack", 0.72, 165.0, "#EF4444"),
}

enum class CornerEvolution(
    val labelEl: String,
    val spokenEl: String,
    val spokenEn: String,
) {
    STEADY("", "", ""),
    TIGHTENS("ΚΛΕΙΝΕΙ!", "προσοχή κλείνει!", "tightens!"),
    OPENS("Ανοίγει", "ανοίγει", "opens"),
}

enum class ThrottleAdvice(
    val titleEl: String,
    val spokenEl: String,
    val spokenEn: String,
    val throttleFraction: Float,
    val colorHex: String,
    val isBraking: Boolean,
) {
    FULL_THROTTLE("ΤΕΡΜΑ ΓΚΑΖΙ", "Τέρμα γκάζι", "Flat out", 1.0f, "#22C55E", false),
    APEX_POWER("ΠΑΤΑ ΓΚΑΖΙ ΕΞΟΔΟ", "Ανοίγει, πάτα γκάζι", "Power out", 0.90f, "#10B981", false),
    HOLD_THROTTLE("ΚΡΑΤΑ ΠΟΛΥ ΓΚΑΖΙ", "Κράτα το γκάζι", "Hold strong throttle", 0.75f, "#84CC16", false),
    PARTIAL_THROTTLE("ΚΡΑΤΑ ΛΙΓΟ ΓΚΑΖΙ", "Κράτα λίγο γκάζι σταθερά", "Hold light throttle", 0.45f, "#38BDF8", false),
    LIFT("ΣΗΚΩΣΕ ΤΟ ΓΚΑΖΙ", "Σήκωσε το γκάζι", "Lift off throttle", 0.15f, "#F59E0B", false),
    BRAKE("ΦΡΕΝΟ!", "Φρένο", "Brake", 0.0f, "#F97316", true),
    HARD_BRAKE("ΔΥΝΑΤΟ ΦΡΕΝΟ!", "Προσοχή, δυνατό φρένο", "Hard brake", 0.0f, "#EF4444", true),
}

data class RallyCorner(
    val id: Int,
    val direction: RallyDirection,
    val grade: RallyCornerGrade,
    val startDistMeters: Double,
    val apexDistMeters: Double,
    val endDistMeters: Double,
    val arcLengthMeters: Double,
    val minRadiusMeters: Double,
    val totalAngleDeg: Double,
    val evolution: CornerEvolution,
    val isLong: Boolean,
    val isVeryLong: Boolean,
    val linksIntoNext: Boolean,
    val hasJunction: Boolean,
    val junctionLabel: String?,
    val hazards: List<RoadFeatureType>,
    val entryPoint: LatLngPoint,
    val apexPoint: LatLngPoint,
) {
    /** Physics-based target corner speed rounded to nearest 5 km/h. */
    fun targetSpeedKmh(aggression: RallyAggressionMode): Int {
        var rawKmh = sqrt(aggression.lateralG * 9.81 * minRadiusMeters.coerceAtLeast(10.0)) * 3.6
        if (evolution == CornerEvolution.TIGHTENS) {
            rawKmh *= 0.88
        }
        if (hasJunction) {
            rawKmh = minOf(rawKmh, 55.0)
        }
        if (RoadFeatureType.STOP_SIGN in hazards || RoadFeatureType.TRAFFIC_LIGHT in hazards) {
            rawKmh = minOf(rawKmh, 45.0)
        }
        val clamped = rawKmh.coerceIn(20.0, aggression.maxSpeedKmh)
        return ((clamped / 5.0).roundToInt() * 5).coerceIn(20, aggression.maxSpeedKmh.roundToInt())
    }

    fun shortTitleEl(): String = when (grade) {
        RallyCornerGrade.HAIRPIN -> "Φουρκέτα ${direction.labelEl}"
        RallyCornerGrade.SQUARE_90 -> "${direction.labelEl} 90°"
        else -> "${direction.labelEl} ${grade.labelEl}"
    }

    fun shortTitleEn(): String = when (grade) {
        RallyCornerGrade.HAIRPIN -> "Hairpin ${direction.labelEn}"
        RallyCornerGrade.SQUARE_90 -> "Square ${direction.labelEn}"
        else -> "${direction.labelEn} ${grade.numericGrade}"
    }

    /** Concrete Greek rally line & pedal coaching tip. */
    fun techniqueTipEl(): String = when {
        RoadFeatureType.STOP_SIGN in hazards -> "Προσοχή STOP πάνω στη στροφή — έτοιμος για πλήρη ακινητοποίηση!"
        RoadFeatureType.TRAFFIC_LIGHT in hazards -> "Προσοχή φανάρι στη στροφή — κράτα περιθώριο φρεναρίσματος."
        evolution == CornerEvolution.TIGHTENS -> "Κράτα εξωτερική στην είσοδο — η στροφή κλείνει απότομα στην έξοδο!"
        grade == RallyCornerGrade.HAIRPIN -> "Αργή είσοδος, δυνατό φρένο ευθεία, γκάζι νωρίς στην έξοδο."
        grade == RallyCornerGrade.SQUARE_90 -> "Καθαρό φρένο πριν το γύρισμα, σταθερή γραμμή στη γωνία."
        evolution == CornerEvolution.OPENS -> "Κόψε κορυφή & πάτα γκάζι δυνατά καθώς ανοίγει η έξοδος."
        grade.numericGrade <= 2 -> "Φρένο πριν την είσοδο, λίγο γκάζι στην κορυφή, άνοιγμα στην έξοδο."
        grade.numericGrade == 3 -> "Σήκωσε ή ελαφρύ φρένο, σταθερό γκάζι μέσα στη στροφή."
        grade.numericGrade == 4 -> "Μικρό σήκωμα στην είσοδο, κράτα σταθερή γραμμή στην κορυφή."
        else -> "Κράτα πολύ γκάζι, καθαρή & ομαλή γραμμή στην κορυφή."
    }
}

data class RallyStagePlan(
    val routeId: String,
    val corners: List<RallyCorner>,
    val totalLengthMeters: Double,
    val hairpinCount: Int,
    val tightCornerCount: Int,
    val difficultyScore: Int, // 1..10
    val averageCornerSpeedKmh: Int,
)

data class RallyHudState(
    val stagePlan: RallyStagePlan,
    val aggression: RallyAggressionMode,
    val calloutLeadSec: Float,
    val activeCorner: RallyCorner?,
    val nextCorner: RallyCorner?,
    val distanceToActiveMeters: Double,
    val isInsideCorner: Boolean,
    val inExitHalf: Boolean,
    val recommendedSpeedKmh: Int,
    val speedDeltaKmh: Int,
    val throttleAdvice: ThrottleAdvice,
    val requiredDecelMps2: Double,
    val estimatedLateralG: Double,
    val liveCalloutText: String,
    val techniqueTip: String,
    val upcomingJunctionText: String?,
    val recalculateCount: Int = 0,
)
