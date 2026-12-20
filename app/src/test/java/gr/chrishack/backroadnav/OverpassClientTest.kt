package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.data.OverpassClient
import gr.chrishack.backroadnav.data.RouteHazardMatcher
import gr.chrishack.backroadnav.model.*
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverpassClientTest {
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

    @Test
    fun rejectsHtml200AndFailsOverToNextMirror() = runTest {
        val sampleJson = """
            {
              "version": 0.6,
              "elements": [
                { "type": "node", "id": 101, "lat": 37.9760, "lon": 23.7350, "tags": { "highway": "traffic_signals" } },
                { "type": "node", "id": 102, "lat": 37.9770, "lon": 23.7350, "tags": { "highway": "stop" } },
                { "type": "node", "id": 103, "lat": 37.9780, "lon": 23.7350, "tags": { "highway": "crossing" } },
                { "type": "node", "id": 104, "lat": 37.9790, "lon": 23.7350, "tags": { "highway": "speed_camera", "maxspeed": "50" } },
                { "type": "node", "id": 105, "lat": 37.9800, "lon": 23.7350, "tags": { "traffic_calming": "bump" } }
              ]
            }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody("<html><body>Server busy</body></html>"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(sampleJson))

        val client = OverpassClient(
            mirrors = listOf(server.url("/m1").toString(), server.url("/m2").toString()),
            cacheDir = null,
        )
        val features = client.fetchFeaturesInBounds(BoundingBox(37.97, 23.73, 37.99, 23.74))
        assertEquals(2, server.requestCount)
        assertEquals(5, features.size)
        assertTrue(features.any { it.type == RoadFeatureType.TRAFFIC_LIGHT })
        assertTrue(features.any { it.type == RoadFeatureType.STOP_SIGN })
        assertTrue(features.any { it.type == RoadFeatureType.CROSSING })
        assertTrue(features.any { it.type == RoadFeatureType.SPEED_CAMERA && it.maxSpeed == "50" })
        assertTrue(features.any { it.type == RoadFeatureType.SPEED_BUMP })
    }

    @Test
    fun hazardMatcherOrdersUpcomingSignalsByRouteDistance() {
        val route = listOf(
            LatLngPoint(37.9750, 23.7350),
            LatLngPoint(37.9775, 23.7350),
            LatLngPoint(37.9800, 23.7350),
        )
        val features = listOf(
            RoadFeature(2, 37.9782, 23.7350, RoadFeatureType.STOP_SIGN),
            RoadFeature(1, 37.9762, 23.7350, RoadFeatureType.TRAFFIC_LIGHT),
            RoadFeature(3, 37.9770, 23.7390, RoadFeatureType.CROSSING), // too far off route (>22m)
        )
        val upcoming = RouteHazardMatcher.findUpcomingHazards(
            routeShape = route,
            currentShapeIndex = 0,
            allFeatures = features,
            enabledLayers = LayerVisibility(),
            speedKmh = 40.0,
            maxLookaheadMeters = 600.0,
        )
        assertEquals(2, upcoming.size)
        assertEquals(RoadFeatureType.TRAFFIC_LIGHT, upcoming[0].feature.type)
        assertEquals(RoadFeatureType.STOP_SIGN, upcoming[1].feature.type)
        assertTrue(upcoming[0].distanceMeters < upcoming[1].distanceMeters)
    }
}
