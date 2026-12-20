package gr.chrishack.backroadnav.rally

import gr.chrishack.backroadnav.model.RoadFeatureType
import gr.chrishack.backroadnav.model.VoiceLanguage
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Stateful real-time Rally Co-Driver engine:
 * - Tracks active & upcoming corners along cumulative route distance
 * - Computes dynamic physics target speed, required deceleration, lateral G, and throttle coaching
 * - Emits brisk, speed-adaptive Greek/English voice pacenotes, urgent braking alerts,
 *   and apex power-out callouts without repeating inside the same corner.
 */
class RallyCoDriverEngine {
    private var stageRouteId = ""
    private val calledPacenotes = mutableSetOf<Int>()
    private val calledUrgentBrakes = mutableSetOf<Int>()
    private val calledApexPower = mutableSetOf<Int>()

    fun reset(routeId: String) {
        stageRouteId = routeId
        calledPacenotes.clear()
        calledUrgentBrakes.clear()
        calledApexPower.clear()
    }

    fun onTick(
        stagePlan: RallyStagePlan,
        currentSpeedKmh: Double,
        alongDistMeters: Double,
        aggression: RallyAggressionMode,
        calloutLeadSec: Float,
        language: VoiceLanguage,
        recalculateCount: Int = 0,
    ): Pair<RallyHudState, String?> {
        if (stagePlan.routeId != stageRouteId) {
            reset(stagePlan.routeId)
        }

        val corners = stagePlan.corners
        val activeIdx = corners.indexOfFirst { c ->
            alongDistMeters <= c.endDistMeters
        }
        val activeCorner = if (activeIdx != -1) corners[activeIdx] else null
        val nextCorner = if (activeIdx != -1) corners.getOrNull(activeIdx + 1) else null

        val isInside = activeCorner != null &&
            alongDistMeters >= (activeCorner.startDistMeters - 8.0) &&
            alongDistMeters <= activeCorner.endDistMeters
        val inExitHalf = isInside && alongDistMeters >= activeCorner!!.apexDistMeters
        val distToActive = if (activeCorner != null) {
            (activeCorner.startDistMeters - alongDistMeters).coerceAtLeast(0.0)
        } else {
            (stagePlan.totalLengthMeters - alongDistMeters).coerceAtLeast(0.0)
        }

        val vCurMps = (currentSpeedKmh / 3.6).coerceAtLeast(0.0)
        val targetSpeedKmh = activeCorner?.targetSpeedKmh(aggression)
            ?: aggression.maxSpeedKmh.roundToInt()
        val vTargetMps = targetSpeedKmh / 3.6
        val speedDeltaKmh = (currentSpeedKmh - targetSpeedKmh).roundToInt()

        val requiredDecelMps2 = if (activeCorner != null && !isInside && vCurMps > vTargetMps) {
            val brakeDist = max(distToActive, 8.0)
            ((vCurMps * vCurMps) - (vTargetMps * vTargetMps)) / (2.0 * brakeDist)
        } else {
            0.0
        }

        val estimatedLateralG = if (isInside && activeCorner != null) {
            (vCurMps * vCurMps) / (activeCorner.minRadiusMeters.coerceAtLeast(10.0) * 9.81)
        } else {
            0.0
        }

        val leadDist = max(55.0, vCurMps * calloutLeadSec).coerceIn(55.0, 320.0)

        val throttleAdvice = when {
            activeCorner == null -> ThrottleAdvice.FULL_THROTTLE
            inExitHalf && activeCorner.evolution == CornerEvolution.OPENS -> ThrottleAdvice.APEX_POWER
            isInside -> when {
                speedDeltaKmh > 12 -> ThrottleAdvice.BRAKE
                speedDeltaKmh > 4 || activeCorner.evolution == CornerEvolution.TIGHTENS -> ThrottleAdvice.LIFT
                activeCorner.grade.numericGrade <= 3 -> ThrottleAdvice.PARTIAL_THROTTLE
                activeCorner.grade.numericGrade <= 5 -> ThrottleAdvice.HOLD_THROTTLE
                else -> ThrottleAdvice.FULL_THROTTLE
            }
            distToActive <= max(leadDist, 140.0) -> when {
                requiredDecelMps2 >= 4.6 -> ThrottleAdvice.HARD_BRAKE
                requiredDecelMps2 >= 2.3 -> ThrottleAdvice.BRAKE
                requiredDecelMps2 >= 0.85 -> ThrottleAdvice.LIFT
                speedDeltaKmh in -8..5 && activeCorner.grade.numericGrade <= 3 -> ThrottleAdvice.PARTIAL_THROTTLE
                activeCorner.grade == RallyCornerGrade.GRADE_4 || activeCorner.grade == RallyCornerGrade.GRADE_5 -> ThrottleAdvice.HOLD_THROTTLE
                else -> ThrottleAdvice.FULL_THROTTLE
            }
            else -> ThrottleAdvice.FULL_THROTTLE
        }

        val spokenCallout = resolveSpokenCallout(
            activeCorner = activeCorner,
            nextCorner = nextCorner,
            distToActive = distToActive,
            leadDist = leadDist,
            isInside = isInside,
            inExitHalf = inExitHalf,
            targetSpeedKmh = targetSpeedKmh,
            requiredDecelMps2 = requiredDecelMps2,
            throttleAdvice = throttleAdvice,
            language = language,
        )

        val liveText = if (activeCorner != null) {
            buildPacenoteSummary(
                corner = activeCorner,
                nextCorner = nextCorner,
                distMeters = if (isInside) 0.0 else distToActive,
                targetSpeedKmh = targetSpeedKmh,
                throttleAdvice = throttleAdvice,
                language = language,
            )
        } else {
            if (language == VoiceLanguage.GREEK) "Ευθεία — Τέρμα γκάζι" else "Straight — Flat out"
        }

        val tip = if (activeCorner != null) {
            activeCorner.techniqueTipEl()
        } else {
            "Ελεύθερη ευθεία — έλεγξε τα όρια ταχύτητας & την ορατότητα."
        }

        val junctionText = activeCorner?.let { c ->
            when {
                c.hasJunction -> c.junctionLabel ?: "Διασταύρωση"
                RoadFeatureType.STOP_SIGN in c.hazards -> "STOP στη στροφή"
                RoadFeatureType.TRAFFIC_LIGHT in c.hazards -> "Φανάρι στη στροφή"
                RoadFeatureType.CROSSING in c.hazards -> "Διάβαση πεζών"
                else -> null
            }
        }

        val hud = RallyHudState(
            stagePlan = stagePlan,
            aggression = aggression,
            calloutLeadSec = calloutLeadSec,
            activeCorner = activeCorner,
            nextCorner = nextCorner,
            distanceToActiveMeters = distToActive,
            isInsideCorner = isInside,
            inExitHalf = inExitHalf,
            recommendedSpeedKmh = targetSpeedKmh,
            speedDeltaKmh = speedDeltaKmh,
            throttleAdvice = throttleAdvice,
            requiredDecelMps2 = requiredDecelMps2,
            estimatedLateralG = estimatedLateralG,
            liveCalloutText = liveText,
            techniqueTip = tip,
            upcomingJunctionText = junctionText,
            recalculateCount = recalculateCount,
        )
        return hud to spokenCallout
    }

    private fun resolveSpokenCallout(
        activeCorner: RallyCorner?,
        nextCorner: RallyCorner?,
        distToActive: Double,
        leadDist: Double,
        isInside: Boolean,
        inExitHalf: Boolean,
        targetSpeedKmh: Int,
        requiredDecelMps2: Double,
        throttleAdvice: ThrottleAdvice,
        language: VoiceLanguage,
    ): String? {
        if (activeCorner == null) return null

        // 1. Urgent dynamic braking intervention (fires even if initial pacenote already played)
        if (!isInside && requiredDecelMps2 >= 2.8 && distToActive in 12.0..120.0) {
            if (calledUrgentBrakes.add(activeCorner.id)) {
                return if (language == VoiceLanguage.GREEK) {
                    if (requiredDecelMps2 >= 4.6) "Προσοχή! Δυνατό φρένο στα $targetSpeedKmh!"
                    else "Προσοχή! Φρένο στα $targetSpeedKmh!"
                } else {
                    if (requiredDecelMps2 >= 4.6) "Caution! Hard brake to $targetSpeedKmh!"
                    else "Brake to $targetSpeedKmh!"
                }
            }
        }

        // 2. Apex power-out callout on opening tight corners
        if (inExitHalf && activeCorner.evolution == CornerEvolution.OPENS && activeCorner.grade.numericGrade <= 3) {
            if (calledApexPower.add(activeCorner.id)) {
                return if (language == VoiceLanguage.GREEK) "Ανοίγει, πάτα γκάζι!" else "Opens, power out!"
            }
        }

        // 3. Speed-adaptive approaching pacenote
        if (!isInside && distToActive <= leadDist && calledPacenotes.add(activeCorner.id)) {
            return buildPacenoteSummary(
                corner = activeCorner,
                nextCorner = nextCorner,
                distMeters = distToActive,
                targetSpeedKmh = targetSpeedKmh,
                throttleAdvice = throttleAdvice,
                language = language,
            )
        }

        return null
    }

    fun buildPacenoteSummary(
        corner: RallyCorner,
        nextCorner: RallyCorner?,
        distMeters: Double,
        targetSpeedKmh: Int,
        throttleAdvice: ThrottleAdvice,
        language: VoiceLanguage,
    ): String {
        val distRounded = ((distMeters / 10.0).roundToInt() * 10).coerceAtLeast(10)
        val angleRounded = ((corner.totalAngleDeg / 5.0).roundToInt() * 5).coerceIn(15, 240)

        return if (language == VoiceLanguage.GREEK) {
            val parts = mutableListOf<String>()
            if (distMeters >= 15.0) parts.add("Σε $distRounded μέτρα,")
            val longPrefix = when {
                corner.isVeryLong -> "πολύ μακριά "
                corner.isLong -> "μακριά "
                else -> ""
            }
            parts.add("$longPrefix${corner.shortTitleEl()}, $angleRounded μοίρες")
            if (corner.evolution != CornerEvolution.STEADY) {
                parts.add(corner.evolution.spokenEl)
            }
            parts.add("${throttleAdvice.spokenEl} στα $targetSpeedKmh")
            if (corner.linksIntoNext && nextCorner != null) {
                parts.add("μέσα σε ${nextCorner.shortTitleEl()}")
            }
            if (corner.hasJunction) {
                parts.add("Προσοχή διασταύρωση!")
            } else if (RoadFeatureType.STOP_SIGN in corner.hazards) {
                parts.add("Προσοχή στοπ!")
            } else if (RoadFeatureType.TRAFFIC_LIGHT in corner.hazards) {
                parts.add("Προσοχή φανάρι!")
            }
            parts.joinToString(" ")
        } else {
            val parts = mutableListOf<String>()
            if (distMeters >= 15.0) parts.add("In $distRounded meters,")
            parts.add("${corner.shortTitleEn()}, $angleRounded degrees")
            if (corner.evolution != CornerEvolution.STEADY) {
                parts.add(corner.evolution.spokenEn)
            }
            parts.add("${throttleAdvice.spokenEn} to $targetSpeedKmh")
            if (corner.linksIntoNext && nextCorner != null) {
                parts.add("into ${nextCorner.shortTitleEn()}")
            }
            if (corner.hasJunction) parts.add("Caution junction!")
            parts.joinToString(" ")
        }
    }
}
