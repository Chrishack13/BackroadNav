package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.rally.*
import org.junit.Assert.*
import org.junit.Test

class FreeDriveHorizonTest {
    private val pt0 = LatLngPoint(38.0500, 23.8600)
    private val pt1 = LatLngPoint(38.0550, 23.8600) // ~556m North
    private val pt2 = LatLngPoint(38.0600, 23.8600) // ~556m North continuation
    private val ptSide = LatLngPoint(38.0550, 23.8660) // residential side street turning East

    @Test
    fun tracesSameProvincialRoadInsteadOfTurningIntoResidentialSideStreet() {
        val ways = listOf(
            OsmRoadWay(
                id = 1L,
                highway = "secondary",
                name = "Επ.Ο. Πεντέλης",
                ref = "ΕΟ83",
                oneway = false,
                nodeIds = listOf(100L, 101L),
                geometry = listOf(pt0, pt1),
            ),
            OsmRoadWay(
                id = 2L,
                highway = "secondary",
                name = "Επ.Ο. Πεντέλης",
                ref = "ΕΟ83",
                oneway = false,
                nodeIds = listOf(101L, 102L),
                geometry = listOf(pt1, pt2),
            ),
            OsmRoadWay(
                id = 3L,
                highway = "residential",
                name = "Στενό",
                oneway = false,
                nodeIds = listOf(101L, 103L),
                geometry = listOf(pt1, ptSide),
            ),
        )

        val result = OsmRoadHorizonTracer.traceForward(
            position = LatLngPoint(38.0510, 23.8600),
            headingDeg = 0.0, // North
            ways = ways,
            maxHorizonMeters = 1500.0,
        )
        assertNotNull("Expected matched horizon", result)
        val (matchedWay, traced) = result!!
        assertEquals("Επ.Ο. Πεντέλης", matchedWay.name)
        assertTrue("Expected horizon to reach continuation pt2", GeoUtils.haversineMeters(traced.last(), pt2) < 5.0)
    }

    @Test
    fun respectsOnewayDirectionOnMatch() {
        val onewayNorth = OsmRoadWay(
            id = 10L,
            highway = "primary",
            name = "Μονόδρομος",
            oneway = true,
            nodeIds = listOf(1L, 2L),
            geometry = listOf(pt0, pt1),
        )
        // Driver heading SOUTH against a northbound oneway must NOT match
        val wrongDir = OsmRoadHorizonTracer.traceForward(
            position = LatLngPoint(38.0525, 23.8600),
            headingDeg = 180.0,
            ways = listOf(onewayNorth),
        )
        assertNull("Must reject opposite direction on oneway road", wrongDir)

        // Driver heading NORTH matches cleanly
        val rightDir = OsmRoadHorizonTracer.traceForward(
            position = LatLngPoint(38.0525, 23.8600),
            headingDeg = 0.0,
            ways = listOf(onewayNorth),
        )
        assertNotNull(rightDir)
    }

    @Test
    fun detectsStaleHorizonOnTurnOffOrExhaustion() {
        val route = NavRoute(
            id = "h1",
            profile = RoutingProfile.BACKROADS,
            shape = listOf(pt0, pt1, pt2),
            maneuvers = emptyList(),
            totalLengthKm = 1.11,
            baseDurationSec = 60.0,
        )
        // On route with > 800m remaining -> fresh
        assertFalse(FreeDriveHorizonClient.isHorizonStale(LatLngPoint(38.0510, 23.8600), 0.0, route))
        // Turned 80m off route -> stale!
        assertTrue(FreeDriveHorizonClient.isHorizonStale(LatLngPoint(38.0520, 23.8610), 0.0, route))
        // Near end (< 450m remaining) -> stale!
        assertTrue(FreeDriveHorizonClient.isHorizonStale(LatLngPoint(38.0580, 23.8600), 0.0, route))
        // Heading diverged 90° -> stale!
        assertTrue(FreeDriveHorizonClient.isHorizonStale(LatLngPoint(38.0510, 23.8600), 90.0, route))
    }
}
