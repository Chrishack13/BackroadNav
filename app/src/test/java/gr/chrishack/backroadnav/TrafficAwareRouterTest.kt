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

class TrafficAwareRouterTest {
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

    private fun routeResponse(points: List<LatLngPoint>, timeSec: Double): String {
        val shape = Polyline6Decoder.encode(points)
        return """
            {
              "trip": {
                "summary": { "length": 3.0, "time": $timeSec },
                "legs": [{
                  "shape": "$shape",
                  "maneuvers": [{
                    "type": 1,
                    "instruction": "Ευθεία",
                    "length": 3.0,
                    "time": $timeSec,
                    "begin_shape_index": 0,
                    "end_shape_index": ${points.lastIndex}
                  }]
                }]
              }
            }
        """.trimIndent()
    }

    @Test
    fun congestedFlowTriggersPass2BypassAndPositiveTimeSavings() = runTest {
        val origin = LatLngPoint(37.9700, 23.7300)
        val dest = LatLngPoint(37.9950, 23.7300)
        val congestedMid = LatLngPoint(37.9825, 23.7300)

        val mainPts = listOf(origin, LatLngPoint(37.9760, 23.7300), congestedMid, LatLngPoint(37.9890, 23.7300), dest)
        val bypassPts = listOf(origin, LatLngPoint(37.9760, 23.7350), LatLngPoint(37.9825, 23.7365), LatLngPoint(37.9890, 23.7350), dest)

        // Call 1: initial profile route (base 300s)
        server.enqueue(MockResponse().setResponseCode(200).setBody(routeResponse(mainPts, 300.0)))
        // Call 2: baseline fastest route (base 300s)
        server.enqueue(MockResponse().setResponseCode(200).setBody(routeResponse(mainPts, 300.0)))
        // Call 3: pass 2 bypass route (base 360s, avoids 600s incident delay!)
        server.enqueue(MockResponse().setResponseCode(200).setBody(routeResponse(bypassPts, 360.0)))

        val fakeTraffic = object : TrafficClient() {
            override suspend fun fetchIncidents(bbox: BoundingBox, apiKey: String, language: String): List<TrafficIncident> =
                listOf(
                    TrafficIncident(
                        id = "inc_1",
                        coordinates = listOf(congestedMid),
                        severity = 3,
                        delaySeconds = 600,
                        description = "Μποτιλιάρισμα",
                    )
                )

            override suspend fun sampleFlowAlongRoute(routeShape: List<LatLngPoint>, apiKey: String, maxSamples: Int): List<TrafficFlowSample> =
                listOf(TrafficFlowSample(congestedMid, currentSpeedKmh = 10.0, freeFlowSpeedKmh = 55.0))

            override suspend fun fetchRouteTrafficSummary(origin: LatLngPoint, destination: LatLngPoint, apiKey: String): TomTomRouteTrafficSummary? =
                TomTomRouteTrafficSummary(travelTimeSeconds = 900, trafficDelaySeconds = 600, noTrafficTravelTimeSeconds = 300)
        }

        val router = TrafficAwareRouter(ValhallaClient(), fakeTraffic)
        val comparison = router.computeRoute(
            endpoint = server.url("/route").toString(),
            origin = origin,
            destination = dest,
            profile = RoutingProfile.SIDE_STREETS,
            tuning = RoutingTuning(),
            language = VoiceLanguage.GREEK,
            tomTomApiKey = "FAKE_TEST_KEY",
            trafficDemoMode = false,
            enableMultiStrategy = false,
        )

        assertTrue("Expected bypass route to be selected", comparison.activeRoute.isBypass)
        assertTrue("Expected positive time savings, got ${comparison.trafficAnalysis.estimatedSavedSeconds}", comparison.trafficAnalysis.estimatedSavedSeconds >= 500)
        assertEquals(3, server.requestCount)
        val thirdReqBody = server.takeRequest().let { server.takeRequest(); server.takeRequest().body.readUtf8() }
        assertTrue("Pass 2 request must contain exclude_polygons", thirdReqBody.contains("exclude_polygons"))
    }
}
