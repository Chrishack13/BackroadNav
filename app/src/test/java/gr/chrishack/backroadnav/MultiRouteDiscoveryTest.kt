package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.routing.*
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MultiRouteDiscoveryTest {
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun route(id: String, points: List<LatLngPoint>, label: String = id): NavRoute = NavRoute(
        id = id,
        profile = RoutingProfile.BACKROADS,
        shape = points,
        maneuvers = emptyList(),
        totalLengthKm = 4.0,
        baseDurationSec = 420.0,
        label = label,
    )

    @Test
    fun deduplicateRoutesCollapsesIdenticalCorridorsAndKeepsDistinctOnes() {
        val base = listOf(
            LatLngPoint(37.970, 23.730),
            LatLngPoint(37.975, 23.730),
            LatLngPoint(37.980, 23.730),
            LatLngPoint(37.985, 23.730),
            LatLngPoint(37.990, 23.730),
        )
        val duplicate = base.map { LatLngPoint(it.lat, it.lon + 0.0002) } // ~18m shift -> duplicate
        val eastCorridor = listOf(
            LatLngPoint(37.970, 23.730),
            LatLngPoint(37.975, 23.734),
            LatLngPoint(37.980, 23.738),
            LatLngPoint(37.985, 23.734),
            LatLngPoint(37.990, 23.730),
        )
        val westCorridor = listOf(
            LatLngPoint(37.970, 23.730),
            LatLngPoint(37.975, 23.726),
            LatLngPoint(37.980, 23.722),
            LatLngPoint(37.985, 23.726),
            LatLngPoint(37.990, 23.730),
        )

        val unique = TrafficAwareRouter.deduplicateRoutes(
            listOf(
                route("r1", base),
                route("r_dup", duplicate),
                route("r2", eastCorridor),
                route("r3", westCorridor),
            )
        )
        assertEquals(3, unique.size)
        assertEquals(listOf("r1", "r2", "r3"), unique.map { it.id })
    }

    @Test
    fun multiStrategyReturnsThreePlusDistinctSelectableRoutes() = runTest {
        fun makeResp(midLon: Double, timeSec: Double): MockResponse {
            val pts = listOf(
                LatLngPoint(37.970, 23.730),
                LatLngPoint(37.975, midLon),
                LatLngPoint(37.980, midLon + 0.001),
                LatLngPoint(37.985, midLon),
                LatLngPoint(37.990, 23.730),
            )
            val shape = Polyline6Decoder.encode(pts)
            val json = """{"trip":{"summary":{"length":3.8,"time":$timeSec},"legs":[{"shape":"$shape","maneuvers":[{"type":1,"instruction":"Ευθεία","length":3.8,"time":$timeSec,"begin_shape_index":0,"end_shape_index":4}]}]}}"""
            return MockResponse().setResponseCode(200).setBody(json)
        }

        // Queue distinct corridors for primary + baseline + complementary strategies
        server.enqueue(makeResp(23.730, 420.0))
        server.enqueue(makeResp(23.740, 300.0))
        server.enqueue(makeResp(23.720, 480.0))
        server.enqueue(makeResp(23.750, 360.0))
        server.enqueue(makeResp(23.710, 520.0))

        val router = TrafficAwareRouter(ValhallaClient(), TrafficClient())
        val comp = router.computeRoute(
            endpoint = server.url("/route").toString(),
            origin = LatLngPoint(37.970, 23.730),
            destination = LatLngPoint(37.990, 23.730),
            profile = RoutingProfile.SIDE_STREETS,
            tuning = RoutingTuning(),
            language = VoiceLanguage.GREEK,
            tomTomApiKey = "",
            trafficDemoMode = false,
            enableMultiStrategy = true,
        )
        assertTrue("Expected >= 3 distinct routes, got ${comp.allSelectableRoutes.size}", comp.allSelectableRoutes.size >= 3)
    }
}
