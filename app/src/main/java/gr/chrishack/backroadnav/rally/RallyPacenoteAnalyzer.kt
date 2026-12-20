package gr.chrishack.backroadnav.rally

import gr.chrishack.backroadnav.model.*
import kotlin.math.*

/**
 * Pure Kotlin geometric curvature & Rally Pacenote extraction engine.
 * Resamples the route polyline evenly (10m stations), smooths OSM jitter,
 * computes signed Menger radius & heading delta, groups corners, detects
 * tightening/opening evolution, hairpins, 90° turns, long arcs, links,
 * junctions, and overlapping road hazards (STOP, traffic lights, cameras, bumps).
 */
object RallyPacenoteAnalyzer {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val RESAMPLE_STEP_M = 10.0
    private const val MAX_RADIUS_M = 5_000.0

    fun analyzeRoute(
        route: NavRoute,
        roadFeatures: List<RoadFeature> = emptyList(),
    ): RallyStagePlan {
        val rawPts = route.shape
        if (rawPts.size < 4) {
            return RallyStagePlan(
                routeId = route.id,
                corners = emptyList(),
                totalLengthMeters = route.totalLengthKm * 1000.0,
                hairpinCount = 0,
                tightCornerCount = 0,
                difficultyScore = 1,
                averageCornerSpeedKmh = 90,
            )
        }

        val stations = resamplePolyline(rawPts, RESAMPLE_STEP_M)
        if (stations.size < 4) {
            return RallyStagePlan(
                routeId = route.id,
                corners = emptyList(),
                totalLengthMeters = stations.lastOrNull()?.second ?: (route.totalLengthKm * 1000.0),
                hairpinCount = 0,
                tightCornerCount = 0,
                difficultyScore = 1,
                averageCornerSpeedKmh = 90,
            )
        }

        // Smooth interior stations with 3-point weighted filter (0.2 / 0.6 / 0.2)
        val smoothedPts = smoothPoints(stations.map { it.first })
        val dists = stations.map { it.second }
        val totalLen = dists.last()

        // Compute local curvature sample at each interior station
        data class CurvSample(
            val idx: Int,
            val distM: Double,
            val radiusM: Double,
            val sign: Int, // +1 = LEFT, -1 = RIGHT, 0 = straight
            val deltaDeg: Double,
        )

        val samples = ArrayList<CurvSample>(smoothedPts.size)
        for (i in 1 until smoothedPts.lastIndex) {
            val prev = smoothedPts[i - 1]
            val cur = smoothedPts[i]
            val next = smoothedPts[i + 1]

            val cosLat = cos(Math.toRadians(cur.lat)).coerceAtLeast(1e-6)
            val ax = Math.toRadians(prev.lon - cur.lon) * cosLat * EARTH_RADIUS_M
            val ay = Math.toRadians(prev.lat - cur.lat) * EARTH_RADIUS_M
            val bx = 0.0
            val by = 0.0
            val cx = Math.toRadians(next.lon - cur.lon) * cosLat * EARTH_RADIUS_M
            val cy = Math.toRadians(next.lat - cur.lat) * EARTH_RADIUS_M

            val abx = bx - ax
            val aby = by - ay
            val bcx = cx - bx
            val bcy = cy - by
            val acx = cx - ax
            val acy = cy - ay

            val sideA = hypot(abx, aby)
            val sideB = hypot(bcx, bcy)
            val sideC = hypot(acx, acy)
            val cross = abx * bcy - aby * bcx // > 0 means CCW = LEFT turn, < 0 means CW = RIGHT turn

            val radius = if (abs(cross) < 1e-3 || sideA < 0.1 || sideB < 0.1) {
                MAX_RADIUS_M
            } else {
                ((sideA * sideB * sideC) / (2.0 * abs(cross))).coerceAtMost(MAX_RADIUS_M)
            }

            val b1 = GeoUtils.bearingDegrees(prev, cur)
            val b2 = GeoUtils.bearingDegrees(cur, next)
            val signedDelta = signedBearingDeltaDeg(b1, b2) // CW positive (RIGHT), CCW negative (LEFT)

            val isTurning = radius < 380.0 || abs(signedDelta) >= 3.5
            val sign = when {
                !isTurning -> 0
                cross > 0.0 -> 1   // LEFT
                cross < 0.0 -> -1  // RIGHT
                else -> 0
            }

            samples.add(CurvSample(i, dists[i], radius, sign, abs(signedDelta)))
        }

        // Segment contiguous turning stations of the same sign
        data class RawSegment(val sign: Int, val items: MutableList<CurvSample>)

        val rawSegments = mutableListOf<RawSegment>()
        var currentSeg: RawSegment? = null
        for (s in samples) {
            if (s.sign == 0) {
                currentSeg = null
                continue
            }
            val cur = currentSeg
            if (cur != null && cur.sign == s.sign) {
                cur.items.add(s)
            } else {
                val created = RawSegment(s.sign, mutableListOf(s))
                rawSegments.add(created)
                currentSeg = created
            }
        }

        // Merge adjacent same-sign segments separated by <= 25m
        val mergedSegments = mutableListOf<RawSegment>()
        for (seg in rawSegments) {
            val prev = mergedSegments.lastOrNull()
            if (prev != null && prev.sign == seg.sign) {
                val gap = seg.items.first().distM - prev.items.last().distM
                if (gap <= 25.0) {
                    prev.items.addAll(seg.items)
                    continue
                }
            }
            mergedSegments.add(seg)
        }

        // Convert surviving segments into RallyCorner objects
        val corners = mutableListOf<RallyCorner>()
        for (seg in mergedSegments) {
            val items = seg.items
            if (items.isEmpty()) continue

            val totalAngle = items.sumOf { it.deltaDeg }
            val sortedRadii = items.map { it.radiusM }.sorted()
            val robustMinRadius = if (sortedRadii.size >= 5) {
                sortedRadii[1] // 2nd smallest resists single-vertex OSM spike
            } else {
                sortedRadii.first()
            }

            // Filter noise kinks
            if (totalAngle < 18.0 && robustMinRadius > 240.0) continue
            if (totalAngle < 12.0) continue

            val startIdx = items.first().idx
            val endIdx = items.last().idx
            val startDist = items.first().distM
            val endDist = items.last().distM
            val arcLen = (endDist - startDist).coerceAtLeast(RESAMPLE_STEP_M)

            val apexItem = items.minByOrNull { it.radiusM } ?: items[items.size / 2]
            val clampedAngle = totalAngle.coerceIn(15.0, 240.0)

            // Corner evolution: compare entry-half vs exit-half minimum radius
            val evolution = if (arcLen >= 30.0 && items.size >= 4) {
                val mid = items.size / 2
                val entryMinR = items.subList(0, mid).minOf { it.radiusM }
                val exitMinR = items.subList(mid, items.size).minOf { it.radiusM }
                when {
                    exitMinR < entryMinR * 0.72 -> CornerEvolution.TIGHTENS
                    exitMinR > entryMinR * 1.35 -> CornerEvolution.OPENS
                    else -> CornerEvolution.STEADY
                }
            } else {
                CornerEvolution.STEADY
            }

            val direction = if (seg.sign > 0) RallyDirection.LEFT else RallyDirection.RIGHT
            val grade = classifyGrade(robustMinRadius, clampedAngle)
            val isLong = arcLen >= 85.0
            val isVeryLong = arcLen >= 160.0

            val entryPoint = smoothedPts[startIdx]
            val apexPoint = smoothedPts[apexItem.idx]

            // Match overlapping Valhalla maneuvers for junctions
            val junctionManeuver = route.maneuvers.firstOrNull { m ->
                val isSignificantTurn = m.type in setOf(
                    9, 10, 11, 12, 13, 14, 15, 16, 18, 19, 20, 21, 26, 27
                )
                isSignificantTurn && (
                    GeoUtils.haversineMeters(m.location, entryPoint) <= 45.0 ||
                        GeoUtils.haversineMeters(m.location, apexPoint) <= 45.0
                    )
            }
            val junctionLabel = junctionManeuver?.let { m ->
                if (m.type == 26 || m.type == 27) "Κυκλικός κόμβος"
                else if (m.primaryStreet.isNotBlank()) "Διασταύρωση (${m.primaryStreet})"
                else "Διασταύρωση"
            }

            // Match nearby Overpass road features (STOP, traffic light, crossing, speed camera, bumps)
            val matchingHazards = roadFeatures.filter { f ->
                GeoUtils.haversineMeters(f.point, entryPoint) <= 25.0 ||
                    GeoUtils.haversineMeters(f.point, apexPoint) <= 25.0
            }.map { it.type }.distinct()

            corners.add(
                RallyCorner(
                    id = corners.size + 1,
                    direction = direction,
                    grade = grade,
                    startDistMeters = startDist,
                    apexDistMeters = apexItem.distM,
                    endDistMeters = endDist,
                    arcLengthMeters = arcLen,
                    minRadiusMeters = robustMinRadius,
                    totalAngleDeg = clampedAngle,
                    evolution = evolution,
                    isLong = isLong,
                    isVeryLong = isVeryLong,
                    linksIntoNext = false,
                    hasJunction = junctionManeuver != null,
                    junctionLabel = junctionLabel,
                    hazards = matchingHazards,
                    entryPoint = entryPoint,
                    apexPoint = apexPoint,
                )
            )
        }

        // Link consecutive corners separated by < 30m
        val linkedCorners = corners.mapIndexed { i, c ->
            val next = corners.getOrNull(i + 1)
            if (next != null && (next.startDistMeters - c.endDistMeters) < 30.0) {
                c.copy(linksIntoNext = true)
            } else {
                c
            }
        }

        val hairpins = linkedCorners.count { it.grade == RallyCornerGrade.HAIRPIN }
        val tight = linkedCorners.count {
            it.grade == RallyCornerGrade.HAIRPIN ||
                it.grade == RallyCornerGrade.SQUARE_90 ||
                it.grade.numericGrade <= 2
        }
        val km = (totalLen / 1000.0).coerceAtLeast(0.5)
        val cornersPerKm = linkedCorners.size / km
        val rawDifficulty = 1.0 + (cornersPerKm * 0.65) + (hairpins * 0.65) + (tight * 0.25)
        val difficultyScore = rawDifficulty.roundToInt().coerceIn(1, 10)
        val avgSportSpeed = if (linkedCorners.isNotEmpty()) {
            linkedCorners.map { it.targetSpeedKmh(RallyAggressionMode.SPORT) }.average().roundToInt()
        } else {
            95
        }

        return RallyStagePlan(
            routeId = route.id,
            corners = linkedCorners,
            totalLengthMeters = totalLen,
            hairpinCount = hairpins,
            tightCornerCount = tight,
            difficultyScore = difficultyScore,
            averageCornerSpeedKmh = avgSportSpeed,
        )
    }

    internal fun classifyGrade(minRadiusMeters: Double, totalAngleDeg: Double): RallyCornerGrade = when {
        minRadiusMeters < 22.0 || (totalAngleDeg >= 135.0 && minRadiusMeters < 42.0) -> RallyCornerGrade.HAIRPIN
        minRadiusMeters < 38.0 && totalAngleDeg in 75.0..135.0 -> RallyCornerGrade.SQUARE_90
        minRadiusMeters < 35.0 -> RallyCornerGrade.GRADE_1
        minRadiusMeters < 60.0 -> RallyCornerGrade.GRADE_2
        minRadiusMeters < 100.0 -> RallyCornerGrade.GRADE_3
        minRadiusMeters < 165.0 -> RallyCornerGrade.GRADE_4
        minRadiusMeters < 260.0 -> RallyCornerGrade.GRADE_5
        else -> RallyCornerGrade.GRADE_6
    }

    fun resamplePolyline(
        points: List<LatLngPoint>,
        stepMeters: Double = RESAMPLE_STEP_M,
    ): List<Pair<LatLngPoint, Double>> {
        if (points.size < 2) return points.map { it to 0.0 }
        val cumDist = GeoUtils.cumulativeDistancesMeters(points)
        val total = cumDist.last()
        if (total < stepMeters) {
            return listOf(points.first() to 0.0, points.last() to total)
        }

        val out = ArrayList<Pair<LatLngPoint, Double>>((total / stepMeters).toInt() + 2)
        var segIdx = 0
        var targetD = 0.0
        while (targetD < total) {
            while (segIdx < points.lastIndex - 1 && cumDist[segIdx + 1] < targetD) {
                segIdx++
            }
            val d0 = cumDist[segIdx]
            val d1 = cumDist[segIdx + 1]
            val segLen = (d1 - d0).coerceAtLeast(1e-6)
            val t = ((targetD - d0) / segLen).coerceIn(0.0, 1.0)
            val a = points[segIdx]
            val b = points[segIdx + 1]
            out.add(
                LatLngPoint(
                    lat = a.lat + (b.lat - a.lat) * t,
                    lon = a.lon + (b.lon - a.lon) * t,
                ) to targetD
            )
            targetD += stepMeters
        }
        out.add(points.last() to total)
        return out
    }

    private fun smoothPoints(pts: List<LatLngPoint>): List<LatLngPoint> {
        if (pts.size < 3) return pts
        val out = ArrayList<LatLngPoint>(pts.size)
        out.add(pts.first())
        for (i in 1 until pts.lastIndex) {
            val prev = pts[i - 1]
            val cur = pts[i]
            val next = pts[i + 1]
            out.add(
                LatLngPoint(
                    lat = prev.lat * 0.2 + cur.lat * 0.6 + next.lat * 0.2,
                    lon = prev.lon * 0.2 + cur.lon * 0.6 + next.lon * 0.2,
                )
            )
        }
        out.add(pts.last())
        return out
    }

    /** Signed bearing delta in [-180, 180]. Positive = clockwise (RIGHT), negative = CCW (LEFT). */
    private fun signedBearingDeltaDeg(fromDeg: Double, toDeg: Double): Double {
        var d = (toDeg - fromDeg + 540.0) % 360.0 - 180.0
        if (d == -180.0) d = 180.0
        return d
    }
}
