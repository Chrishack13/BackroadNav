package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.GeoUtils
import gr.chrishack.backroadnav.model.LatLngPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoUtilsTest {
    @Test
    fun haversineSyntagmaToOmoniaIsApprox1km() {
        val syntagma = LatLngPoint(37.9755, 23.7348)
        val omonia = LatLngPoint(37.9841, 23.7281)
        val dist = GeoUtils.haversineMeters(syntagma, omonia)
        assertTrue("Expected ~1100m, got $dist", dist in 950.0..1300.0)
    }

    @Test
    fun avoidPolygonIsClosedAndUsesLonLatOrder() {
        val center = LatLngPoint(37.98, 23.73)
        val ring = GeoUtils.createAvoidPolygon(center, radiusMeters = 100.0, sides = 8)
        assertEquals(9, ring.size)
        assertEquals(ring.first(), ring.last())
        // First element of each coordinate must be longitude (~23.73), second latitude (~37.98)
        for (coord in ring) {
            assertEquals(2, coord.size)
            assertTrue("Expected lon near 23.73, got ${coord[0]}", coord[0] in 23.72..23.74)
            assertTrue("Expected lat near 37.98, got ${coord[1]}", coord[1] in 37.97..37.99)
        }
    }

    @Test
    fun originDestinationClearanceBlocksClosePolygons() {
        val origin = LatLngPoint(37.9755, 23.7348)
        val dest = LatLngPoint(37.9950, 23.7500)
        val nearOrigin = LatLngPoint(37.9760, 23.7350)
        val middle = LatLngPoint(37.9850, 23.7420)

        assertFalse(GeoUtils.isSafeToExclude(nearOrigin, origin, dest, 250.0))
        assertTrue(GeoUtils.isSafeToExclude(middle, origin, dest, 250.0))
    }

    @Test
    fun snapToPolylineProjectsOntoNearestSegment() {
        val line = listOf(
            LatLngPoint(37.9700, 23.7300),
            LatLngPoint(37.9800, 23.7300),
            LatLngPoint(37.9800, 23.7400),
        )
        val nearFirst = LatLngPoint(37.9750, 23.7302)
        val (segIdx, dist, _) = GeoUtils.snapToPolyline(nearFirst, line)
        assertEquals(0, segIdx)
        assertTrue("Expected <25m, got $dist", dist < 25.0)
    }
}
