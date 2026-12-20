package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class LatLngPoint(
    val lat: Double,
    val lon: Double,
)

@Serializable
data class BoundingBox(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
) {
    fun expandedByDegrees(deg: Double): BoundingBox = BoundingBox(
        south = south - deg,
        west = west - deg,
        north = north + deg,
        east = east + deg,
    )

    fun center(): LatLngPoint = LatLngPoint(
        lat = (south + north) / 2.0,
        lon = (west + east) / 2.0,
    )

    fun contains(p: LatLngPoint): Boolean =
        p.lat in south..north && p.lon in west..east

    fun toTomTomParam(): String = "$west,$south,$east,$north"
}

/**
 * Geographic helpers (Haversine distance, point-to-segment projection, bearing,
 * and GeoJSON [lon, lat] exclusion polygon builders for Valhalla).
 */
object GeoUtils {
    private const val EARTH_RADIUS_M = 6_371_000.0

    fun haversineMeters(a: LatLngPoint, b: LatLngPoint): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val sinDLat = sin(dLat / 2.0)
        val sinDLon = sin(dLon / 2.0)
        val h = sinDLat * sinDLat + cos(lat1) * cos(lat2) * sinDLon * sinDLon
        val c = 2.0 * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
        return EARTH_RADIUS_M * c
    }

    /** Returns initial compass bearing in degrees [0, 360). */
    fun bearingDegrees(from: LatLngPoint, to: LatLngPoint): Double {
        val lat1 = Math.toRadians(from.lat)
        val lat2 = Math.toRadians(to.lat)
        val dLon = Math.toRadians(to.lon - from.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /**
     * Local equirectangular projection distance from point [p] to segment [a]-[b] in meters.
     * Also returns the clamped interpolation parameter t in [0, 1].
     */
    fun pointToSegmentDistanceMeters(
        p: LatLngPoint,
        a: LatLngPoint,
        b: LatLngPoint,
    ): Pair<Double, Double> {
        val refLat = Math.toRadians(p.lat)
        val cosLat = cos(refLat).coerceAtLeast(1e-6)
        val ax = Math.toRadians(a.lon - p.lon) * cosLat * EARTH_RADIUS_M
        val ay = Math.toRadians(a.lat - p.lat) * EARTH_RADIUS_M
        val bx = Math.toRadians(b.lon - p.lon) * cosLat * EARTH_RADIUS_M
        val by = Math.toRadians(b.lat - p.lat) * EARTH_RADIUS_M

        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) {
            return hypot(ax, ay) to 0.0
        }
        val t = (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        return hypot(projX, projY) to t
    }

    fun boundingBoxOf(points: List<LatLngPoint>, paddingMeters: Double = 0.0): BoundingBox {
        require(points.isNotEmpty()) { "points must not be empty" }
        var south = points[0].lat
        var north = points[0].lat
        var west = points[0].lon
        var east = points[0].lon
        for (p in points) {
            if (p.lat < south) south = p.lat
            if (p.lat > north) north = p.lat
            if (p.lon < west) west = p.lon
            if (p.lon > east) east = p.lon
        }
        if (paddingMeters > 0.0) {
            val midLat = (south + north) / 2.0
            val dLat = Math.toDegrees(paddingMeters / EARTH_RADIUS_M)
            val dLon = Math.toDegrees(paddingMeters / (EARTH_RADIUS_M * cos(Math.toRadians(midLat)).coerceAtLeast(0.05)))
            south -= dLat
            north += dLat
            west -= dLon
            east += dLon
        }
        return BoundingBox(south, west, north, east)
    }

    /**
     * Generates a closed polygon ring approximating a circle around [center] with radius [radiusMeters].
     * IMPORTANT: Coordinates are returned in GeoJSON / Valhalla `exclude_polygons` order: `[lon, lat]`.
     */
    fun createAvoidPolygon(
        center: LatLngPoint,
        radiusMeters: Double,
        sides: Int = 8,
    ): List<List<Double>> {
        val safeSides = sides.coerceAtLeast(4)
        val latRad = Math.toRadians(center.lat)
        val dLat = Math.toDegrees(radiusMeters / EARTH_RADIUS_M)
        val dLon = Math.toDegrees(radiusMeters / (EARTH_RADIUS_M * cos(latRad).coerceAtLeast(0.05)))

        val ring = ArrayList<List<Double>>(safeSides + 1)
        for (i in 0 until safeSides) {
            val angle = 2.0 * PI * i / safeSides
            val lon = center.lon + dLon * cos(angle)
            val lat = center.lat + dLat * sin(angle)
            ring.add(listOf(lon, lat))
        }
        // Close ring
        ring.add(ring.first())
        return ring
    }

    /** Returns true if a polygon center is safe to exclude (not overlapping origin or destination). */
    fun isSafeToExclude(
        center: LatLngPoint,
        origin: LatLngPoint,
        destination: LatLngPoint,
        minClearanceMeters: Double = 250.0,
    ): Boolean {
        return haversineMeters(center, origin) >= minClearanceMeters &&
            haversineMeters(center, destination) >= minClearanceMeters
    }

    /** Computes cumulative distances along a polyline in meters (index 0 = 0.0). */
    fun cumulativeDistancesMeters(points: List<LatLngPoint>): DoubleArray {
        val dists = DoubleArray(points.size)
        for (i in 1 until points.size) {
            dists[i] = dists[i - 1] + haversineMeters(points[i - 1], points[i])
        }
        return dists
    }

    /** Finds the closest point on [polyline] to [target]. Returns (segmentStartIndex, distanceMeters, projectedPoint). */
    fun snapToPolyline(
        target: LatLngPoint,
        polyline: List<LatLngPoint>,
        startIndex: Int = 0,
    ): Triple<Int, Double, LatLngPoint> {
        if (polyline.isEmpty()) return Triple(0, Double.MAX_VALUE, target)
        if (polyline.size == 1) return Triple(0, haversineMeters(target, polyline[0]), polyline[0])

        val from = startIndex.coerceIn(0, polyline.lastIndex - 1)
        var bestIdx = from
        var bestDist = Double.MAX_VALUE
        var bestPoint = polyline[from]

        for (i in from until polyline.lastIndex) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val (dist, t) = pointToSegmentDistanceMeters(target, a, b)
            if (dist < bestDist) {
                bestDist = dist
                bestIdx = i
                bestPoint = LatLngPoint(
                    lat = a.lat + (b.lat - a.lat) * t,
                    lon = a.lon + (b.lon - a.lon) * t,
                )
            }
        }
        return Triple(bestIdx, bestDist, bestPoint)
    }

    /** Computes polygon center from a GeoJSON [lon, lat] ring. */
    fun polygonCenter(ring: List<List<Double>>): LatLngPoint {
        val pts = if (ring.size > 1 && ring.first() == ring.last()) ring.dropLast(1) else ring
        val avgLat = pts.map { it[1] }.average()
        val avgLon = pts.map { it[0] }.average()
        return LatLngPoint(avgLat, avgLon)
    }
}
