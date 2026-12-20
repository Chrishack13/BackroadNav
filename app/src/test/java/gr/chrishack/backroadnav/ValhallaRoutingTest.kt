package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.routing.Polyline6Decoder
import gr.chrishack.backroadnav.routing.ValhallaClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ValhallaRoutingTest {
    private lateinit var server: MockWebServer
    private lateinit var client: ValhallaClient

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        client = ValhallaClient()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    private fun sampleValhallaJson(points: List<LatLngPoint>, timeSec: Double = 320.0): String {
        val shape = Polyline6Decoder.encode(points)
        return """
            {
              "trip": {
                "language": "el-GR",
                "summary": { "length": 2.4, "time": $timeSec },
                "legs": [{
                  "shape": "$shape",
                  "maneuvers": [{
                    "type": 1,
                    "instruction": "Οδηγήστε ανατολικά στη Όθωνος.",
                    "street_names": ["Όθωνος"],
                    "length": 2.4,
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
    fun requestJsonEncodesProfilesAndExcludePolygonsCorrectly() {
        val origin = LatLngPoint(37.9755, 23.7348)
        val dest = LatLngPoint(37.9910, 23.7315)
        val poly = GeoUtils.createAvoidPolygon(LatLngPoint(37.983, 23.733), 90.0)

        val payload = client.buildRequestJson(
            origin = origin,
            destination = dest,
            profile = RoutingProfile.SIDE_STREETS,
            tuning = RoutingTuning(highwayAvoidance = 1f, sideStreetPreference = 1f, avoidTolls = true),
            language = VoiceLanguage.GREEK,
            excludePolygons = listOf(poly),
        )
        val root = Json.parseToJsonElement(payload).jsonObject
        assertEquals("auto", root["costing"]!!.jsonPrimitive.content)
        val autoOpts = root["costing_options"]!!.jsonObject["auto"]!!.jsonObject
        assertEquals(0.0, autoOpts["use_highways"]!!.jsonPrimitive.double, 1e-6)
        assertEquals(1.0, autoOpts["use_living_streets"]!!.jsonPrimitive.double, 1e-6)
        assertEquals("el-GR", root["directions_options"]!!.jsonObject["language"]!!.jsonPrimitive.content)
        val exPoly = root["exclude_polygons"]!!.jsonArray[0].jsonArray
        assertEquals(9, exPoly.size)
        // Verify [lon, lat] order
        assertTrue(exPoly[0].jsonArray[0].jsonPrimitive.double in 23.72..23.74)
        assertTrue(exPoly[0].jsonArray[1].jsonPrimitive.double in 37.97..37.99)
    }

    @Test
    fun motoTwistyUsesMotorcycleCosting() {
        val payload = client.buildRequestJson(
            origin = LatLngPoint(37.9755, 23.7348),
            destination = LatLngPoint(37.9910, 23.7315),
            profile = RoutingProfile.MOTO_TWISTY,
            tuning = RoutingTuning(),
        )
        val root = Json.parseToJsonElement(payload).jsonObject
        assertEquals("motorcycle", root["costing"]!!.jsonPrimitive.content)
    }

    @Test
    fun retriesWithoutPolygonsWhenHttp400Occurs() = runTest {
        val pts = listOf(LatLngPoint(37.9755, 23.7348), LatLngPoint(37.9910, 23.7315))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"No path could be found"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody(sampleValhallaJson(pts)))

        val poly = GeoUtils.createAvoidPolygon(LatLngPoint(37.983, 23.733), 90.0)
        val routes = client.fetchRoutes(
            endpoint = server.url("/route").toString(),
            origin = pts.first(),
            destination = pts.last(),
            profile = RoutingProfile.BACKROADS,
            tuning = RoutingTuning(),
            excludePolygons = listOf(poly),
            isBypass = true,
        )

        assertEquals(1, routes.size)
        assertEquals(2, server.requestCount)
        assertFalse(routes.first().isBypass)
        assertEquals("Οδηγήστε ανατολικά στη Όθωνος.", routes.first().maneuvers.first().instruction)
    }
}
