package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.rally.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class RallyPacenoteTest {
    private val originLat = 37.9800
    private val originLon = 23.7300
    private val metersPerDegLat = 111_320.0
    private val metersPerDegLon = 111_320.0 * cos(Math.toRadians(originLat))

    /** Converts local ENU meters (x=East, y=North) into LatLngPoint. */
    private fun enu(xMeters: Double, yMeters: Double): LatLngPoint = LatLngPoint(
        lat = originLat + yMeters / metersPerDegLat,
        lon = originLon + xMeters / metersPerDegLon,
    )

    /** Builds a synthetic track: straight North -> circular arc (left or right) -> straight exit. */
    private fun buildArcTrack(
        entryLenM: Double = 140.0,
        radiusM: Double,
        turnAngleDeg: Double,
        turnLeft: Boolean,
        exitLenM: Double = 140.0,
        stepM: Double = 6.0,
    ): NavRoute {
        val pts = mutableListOf<LatLngPoint>()
        var y = 0.0
        while (y < entryLenM) {
            pts.add(enu(0.0, y))
            y += stepM
        }
        val cx = if (turnLeft) -radiusM else radiusM
        val cy = entryLenM
        val arcLen = radiusM * Math.toRadians(turnAngleDeg)
        val steps = (arcLen / stepM).toInt().coerceAtLeast(6)
        for (i in 0..steps) {
            val frac = i.toDouble() / steps
            val theta = if (turnLeft) {
                Math.toRadians(turnAngleDeg * frac) // CCW from +X axis toward +Y
            } else {
                Math.toRadians(180.0 - turnAngleDeg * frac) // CW from -X axis toward +Y
            }
            val px = cx + radiusM * cos(theta)
            val py = cy + radiusM * sin(theta)
            pts.add(enu(px, py))
        }
        val lastPt = pts.last()
        val prevPt = pts[pts.lastIndex - 1]
        val exitBearingRad = Math.toRadians(GeoUtils.bearingDegrees(prevPt, lastPt))
        val dx = sin(exitBearingRad)
        val dy = cos(exitBearingRad)
        val startX = (lastPt.lon - originLon) * metersPerDegLon
        val startY = (lastPt.lat - originLat) * metersPerDegLat
        var d = stepM
        while (d <= exitLenM) {
            pts.add(enu(startX + dx * d, startY + dy * d))
            d += stepM
        }
        return NavRoute(
            id = "test_arc_${radiusM}_${turnAngleDeg}_$turnLeft",
            profile = RoutingProfile.BACKROADS,
            shape = pts,
            maneuvers = emptyList(),
            totalLengthKm = GeoUtils.cumulativeDistancesMeters(pts).last() / 1000.0,
            baseDurationSec = 60.0,
        )
    }

    /** Builds a two-radius compound turn (e.g., R=90m -> R=28m tightening, or reverse opening). */
    private fun buildCompoundTurn(r1: Double, angle1Deg: Double, r2: Double, angle2Deg: Double): NavRoute {
        val pts = mutableListOf<LatLngPoint>()
        var x = 0.0
        var y = 0.0
        var headingRad = 0.0 // 0 = North (+Y), CW positive
        val stepM = 5.0

        // Entry straight
        repeat(28) {
            pts.add(enu(x, y))
            x += sin(headingRad) * stepM
            y += cos(headingRad) * stepM
        }
        // Arc 1 (turn LEFT -> heading decreases)
        val n1 = ((r1 * Math.toRadians(angle1Deg)) / stepM).toInt().coerceAtLeast(6)
        val dHead1 = -Math.toRadians(angle1Deg) / n1
        repeat(n1) {
            headingRad += dHead1
            x += sin(headingRad) * stepM
            y += cos(headingRad) * stepM
            pts.add(enu(x, y))
        }
        // Arc 2 (same direction LEFT)
        val n2 = ((r2 * Math.toRadians(angle2Deg)) / stepM).toInt().coerceAtLeast(6)
        val dHead2 = -Math.toRadians(angle2Deg) / n2
        repeat(n2) {
            headingRad += dHead2
            x += sin(headingRad) * stepM
            y += cos(headingRad) * stepM
            pts.add(enu(x, y))
        }
        // Exit straight
        repeat(28) {
            x += sin(headingRad) * stepM
            y += cos(headingRad) * stepM
            pts.add(enu(x, y))
        }
        return NavRoute(
            id = "test_compound_${r1}_$r2",
            profile = RoutingProfile.BACKROADS,
            shape = pts,
            maneuvers = emptyList(),
            totalLengthKm = GeoUtils.cumulativeDistancesMeters(pts).last() / 1000.0,
            baseDurationSec = 60.0,
        )
    }

    @Test
    fun detectsLeft90DegreeCorner() {
        val route = buildArcTrack(radiusM = 30.0, turnAngleDeg = 90.0, turnLeft = true)
        val plan = RallyPacenoteAnalyzer.analyzeRoute(route)
        assertTrue("Expected at least 1 corner", plan.corners.isNotEmpty())
        val main = plan.corners.maxByOrNull { it.totalAngleDeg }!!
        assertEquals(RallyDirection.LEFT, main.direction)
        assertTrue("Expected angle ~90°, got ${main.totalAngleDeg}", main.totalAngleDeg in 70.0..115.0)
        assertTrue(
            "Expected SQUARE_90 or GRADE_1/2, got ${main.grade}",
            main.grade in setOf(RallyCornerGrade.SQUARE_90, RallyCornerGrade.GRADE_1, RallyCornerGrade.GRADE_2),
        )
    }

    @Test
    fun detectsRightHairpin180() {
        val route = buildArcTrack(radiusM = 16.0, turnAngleDeg = 180.0, turnLeft = false)
        val plan = RallyPacenoteAnalyzer.analyzeRoute(route)
        assertTrue("Expected hairpin corner", plan.corners.isNotEmpty())
        val main = plan.corners.maxByOrNull { it.totalAngleDeg }!!
        assertEquals(RallyDirection.RIGHT, main.direction)
        assertEquals(RallyCornerGrade.HAIRPIN, main.grade)
        assertTrue("Expected angle >= 135°, got ${main.totalAngleDeg}", main.totalAngleDeg >= 135.0)
        assertEquals(1, plan.hairpinCount)
    }

    @Test
    fun detectsTighteningAndOpeningCompoundCorners() {
        val tightRoute = buildCompoundTurn(r1 = 100.0, angle1Deg = 45.0, r2 = 26.0, angle2Deg = 60.0)
        val tightPlan = RallyPacenoteAnalyzer.analyzeRoute(tightRoute)
        val tightCorner = tightPlan.corners.maxByOrNull { it.totalAngleDeg }!!
        assertEquals("Expected TIGHTENS", CornerEvolution.TIGHTENS, tightCorner.evolution)

        val openRoute = buildCompoundTurn(r1 = 26.0, angle1Deg = 60.0, r2 = 100.0, angle2Deg = 45.0)
        val openPlan = RallyPacenoteAnalyzer.analyzeRoute(openRoute)
        val openCorner = openPlan.corners.maxByOrNull { it.totalAngleDeg }!!
        assertEquals("Expected OPENS", CornerEvolution.OPENS, openCorner.evolution)

        // Tightening corner gets stricter target speed than opening corner of similar radius
        assertTrue(tightCorner.targetSpeedKmh(RallyAggressionMode.SPORT) <= openCorner.targetSpeedKmh(RallyAggressionMode.SPORT))
    }

    @Test
    fun targetSpeedScalesWithAggressionMode() {
        val route = buildArcTrack(radiusM = 65.0, turnAngleDeg = 75.0, turnLeft = true)
        val corner = RallyPacenoteAnalyzer.analyzeRoute(route).corners.maxByOrNull { it.totalAngleDeg }!!
        val safe = corner.targetSpeedKmh(RallyAggressionMode.SAFE)
        val sport = corner.targetSpeedKmh(RallyAggressionMode.SPORT)
        val attack = corner.targetSpeedKmh(RallyAggressionMode.ATTACK)
        assertTrue("Expected SAFE($safe) < SPORT($sport) < ATTACK($attack)", safe < sport && sport < attack)
    }

    @Test
    fun coDriverTransitionsThrottleAdviceAndGeneratesGreekPacenote() {
        val openRoute = buildCompoundTurn(r1 = 26.0, angle1Deg = 60.0, r2 = 100.0, angle2Deg = 45.0)
        val plan = RallyPacenoteAnalyzer.analyzeRoute(openRoute)
        val corner = plan.corners.first()
        val coDriver = RallyCoDriverEngine()

        // 1. Far away straight -> FULL_THROTTLE
        val (farHud, _) = coDriver.onTick(
            stagePlan = plan,
            currentSpeedKmh = 60.0,
            alongDistMeters = 0.0,
            aggression = RallyAggressionMode.SPORT,
            calloutLeadSec = 4.0f,
            language = VoiceLanguage.GREEK,
        )
        assertEquals(ThrottleAdvice.FULL_THROTTLE, farHud.throttleAdvice)

        // 2. Approaching too fast at 95 km/h into tight corner -> BRAKE / HARD_BRAKE + Greek callout
        val (approachHud, callout) = coDriver.onTick(
            stagePlan = plan,
            currentSpeedKmh = 95.0,
            alongDistMeters = (corner.startDistMeters - 65.0).coerceAtLeast(0.0),
            aggression = RallyAggressionMode.SPORT,
            calloutLeadSec = 4.5f,
            language = VoiceLanguage.GREEK,
        )
        assertTrue("Expected braking advice, got ${approachHud.throttleAdvice}", approachHud.throttleAdvice.isBraking)
        assertNotNull("Expected Greek voice callout", callout)
        assertTrue("Callout should mention direction/brake/target speed: $callout",
            callout!!.contains("Αριστερά") || callout.contains("φρένο", ignoreCase = true))

        // 3. Inside exit half of opening corner -> APEX_POWER
        val (exitHud, _) = coDriver.onTick(
            stagePlan = plan,
            currentSpeedKmh = corner.targetSpeedKmh(RallyAggressionMode.SPORT).toDouble(),
            alongDistMeters = (corner.apexDistMeters + corner.endDistMeters) / 2.0,
            aggression = RallyAggressionMode.SPORT,
            calloutLeadSec = 4.5f,
            language = VoiceLanguage.GREEK,
        )
        assertEquals(ThrottleAdvice.APEX_POWER, exitHud.throttleAdvice)
    }
}
