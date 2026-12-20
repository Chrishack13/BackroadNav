package gr.chrishack.backroadnav.routing

import gr.chrishack.backroadnav.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class TomTomRouteTrafficSummary(
    val travelTimeSeconds: Int,
    val trafficDelaySeconds: Int,
    val noTrafficTravelTimeSeconds: Int,
)

/**
 * TomTom Free-Tier Live Traffic client (no credit card required for developer free key):
 * - Traffic Incidents v5
 * - Traffic Flow Segment Data v4 (sampled along the route corridor)
 * - Optional TomTom Routing v1 live delay check for baseline comparison
 */
open class TrafficClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val baseUrl: String = "https://api.tomtom.com",
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** Quick key validation check against TomTom Traffic Flow API (Syntagma, Athens). */
    suspend fun testApiKey(apiKey: String): Result<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Κενό API Key"))
        }
        val url = "$baseUrl/traffic/services/4/flowSegmentData/relative0/10/json?point=37.9755,23.7348&key=$cleanKey"
        val req = Request.Builder().url(url).get().build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}: ${body.take(120)}")
                }
                val flow = json.parseToJsonElement(body).jsonObject["flowSegmentData"]?.jsonObject
                    ?: throw IllegalStateException("Μη αναμενόμενη απάντηση TomTom")
                val cur = flow["currentSpeed"]?.jsonPrimitive?.doubleOrNull?.roundToInt() ?: 0
                val free = flow["freeFlowSpeed"]?.jsonPrimitive?.doubleOrNull?.roundToInt() ?: 0
                "OK! Ζωντανή ροή: $cur/$free km/h"
            }
        }
    }

    open suspend fun fetchIncidents(
        bbox: BoundingBox,
        apiKey: String,
        language: String = "el-GR",
    ): List<TrafficIncident> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext emptyList()

        val fields = "{incidents{type,geometry{type,coordinates},properties{id,iconCategory,magnitudeOfDelay,events{description,code,iconCategory},from,to,delay}}}"
        val encodedFields = URLEncoder.encode(fields, "UTF-8")
        val url = "$baseUrl/traffic/services/5/incidentDetails" +
            "?key=$cleanKey" +
            "&bbox=${bbox.toTomTomParam()}" +
            "&fields=$encodedFields" +
            "&language=$language" +
            "&timeValidityFilter=present"

        val req = Request.Builder().url(url).get().build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                parseIncidentsJson(body)
            }
        }.getOrDefault(emptyList())
    }

    open suspend fun sampleFlowAlongRoute(
        routeShape: List<LatLngPoint>,
        apiKey: String,
        maxSamples: Int = 7,
    ): List<TrafficFlowSample> = coroutineScope {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty() || routeShape.size < 2) return@coroutineScope emptyList()

        val samplePoints = pickEvenlySpacedPoints(routeShape, maxSamples)
        samplePoints.map { pt ->
            async(Dispatchers.IO) {
                fetchFlowPoint(pt, cleanKey)
            }
        }.awaitAll().filterNotNull()
    }

    open suspend fun fetchRouteTrafficSummary(
        origin: LatLngPoint,
        destination: LatLngPoint,
        apiKey: String,
    ): TomTomRouteTrafficSummary? = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return@withContext null

        val url = "$baseUrl/routing/1/calculateRoute/" +
            "${origin.lat},${origin.lon}:${destination.lat},${destination.lon}/json" +
            "?traffic=true&computeTravelTimeFor=all&key=$cleanKey"
        val req = Request.Builder().url(url).get().build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val summary = json.parseToJsonElement(body).jsonObject["routes"]
                    ?.jsonArray?.firstOrNull()?.jsonObject?.get("summary")?.jsonObject
                    ?: return@use null
                TomTomRouteTrafficSummary(
                    travelTimeSeconds = summary["travelTimeInSeconds"]?.jsonPrimitive?.intOrNull ?: 0,
                    trafficDelaySeconds = summary["trafficDelayInSeconds"]?.jsonPrimitive?.intOrNull ?: 0,
                    noTrafficTravelTimeSeconds = summary["noTrafficTravelTimeInSeconds"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
        }.getOrNull()
    }

    private fun fetchFlowPoint(point: LatLngPoint, apiKey: String): TrafficFlowSample? {
        val url = "$baseUrl/traffic/services/4/flowSegmentData/relative0/10/json" +
            "?point=${point.lat},${point.lon}&unit=KMPH&key=$apiKey"
        val req = Request.Builder().url(url).get().build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                parseFlowSampleJson(body, point)
            }
        }.getOrNull()
    }

    internal fun parseFlowSampleJson(body: String, fallbackPoint: LatLngPoint): TrafficFlowSample? {
        val flow = json.parseToJsonElement(body).jsonObject["flowSegmentData"]?.jsonObject ?: return null
        val cur = flow["currentSpeed"]?.jsonPrimitive?.doubleOrNull ?: return null
        val free = flow["freeFlowSpeed"]?.jsonPrimitive?.doubleOrNull ?: cur
        val closed = flow["roadClosure"]?.jsonPrimitive?.booleanOrNull ?: false
        val conf = flow["confidence"]?.jsonPrimitive?.doubleOrNull ?: 1.0
        return TrafficFlowSample(
            point = fallbackPoint,
            currentSpeedKmh = cur,
            freeFlowSpeedKmh = free,
            roadClosure = closed,
            confidence = conf,
        )
    }

    internal fun parseIncidentsJson(body: String): List<TrafficIncident> {
        val root = json.parseToJsonElement(body).jsonObject
        val arr = root["incidents"]?.jsonArray ?: return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem.jsonObject
            val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
            val geom = obj["geometry"]?.jsonObject ?: return@mapNotNull null
            val geomType = geom["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val coordsJson = geom["coordinates"] ?: return@mapNotNull null
            val points = when (geomType) {
                "Point" -> {
                    val c = coordsJson.jsonArray
                    if (c.size >= 2) listOf(LatLngPoint(c[1].jsonPrimitive.double, c[0].jsonPrimitive.double)) else emptyList()
                }
                "LineString" -> {
                    coordsJson.jsonArray.mapNotNull { item ->
                        val c = item.jsonArray
                        if (c.size >= 2) LatLngPoint(c[1].jsonPrimitive.double, c[0].jsonPrimitive.double) else null
                    }
                }
                else -> emptyList()
            }
            if (points.isEmpty()) return@mapNotNull null
            val magnitude = props["magnitudeOfDelay"]?.jsonPrimitive?.intOrNull ?: 0
            val iconCat = props["iconCategory"]?.jsonPrimitive?.intOrNull ?: 0
            val isClosure = iconCat == 8 || magnitude == 4
            val delaySec = props["delay"]?.jsonPrimitive?.intOrNull ?: if (isClosure) 600 else magnitude * 120
            val desc = props["events"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("description")?.jsonPrimitive?.contentOrNull
                ?: if (isClosure) "Κλειστός δρόμος" else "Αυξημένη κίνηση"
            TrafficIncident(
                id = props["id"]?.jsonPrimitive?.contentOrNull ?: "${points.first().lat}_${points.first().lon}",
                coordinates = points,
                severity = magnitude.coerceIn(1, 4),
                delaySeconds = delaySec.coerceAtLeast(0),
                description = desc,
                fromRoad = props["from"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                toRoad = props["to"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                isClosure = isClosure,
            )
        }
    }

    internal fun pickEvenlySpacedPoints(shape: List<LatLngPoint>, maxSamples: Int): List<LatLngPoint> {
        if (shape.size <= 2 || maxSamples <= 0) return emptyList()
        // Skip first and last 12% so we sample the middle corridor of the trip
        val start = (shape.size * 0.12).toInt().coerceIn(0, shape.lastIndex)
        val end = (shape.size * 0.88).toInt().coerceIn(start, shape.lastIndex)
        val span = end - start
        if (span <= 0) return listOf(shape[shape.size / 2])
        val count = maxSamples.coerceAtMost(span + 1)
        if (count == 1) return listOf(shape[(start + end) / 2])
        return (0 until count).map { i ->
            val idx = start + (span.toDouble() * i / (count - 1)).roundToInt()
            shape[idx.coerceIn(0, shape.lastIndex)]
        }
    }
}

/**
 * Generates realistic synthetic traffic congestion along the middle section of a baseline route
 * when the user enables Traffic Demo Mode (so live rerouting can be demonstrated with zero API key).
 */
object SimulatedTrafficGenerator {
    fun generateAlongRoute(
        routeShape: List<LatLngPoint>,
    ): Pair<List<TrafficIncident>, List<TrafficFlowSample>> {
        if (routeShape.size < 6) return emptyList<TrafficIncident>() to emptyList()

        val startIdx = (routeShape.size * 0.30).toInt().coerceIn(1, routeShape.lastIndex - 2)
        val endIdx = (routeShape.size * 0.56).toInt().coerceIn(startIdx + 1, routeShape.lastIndex - 1)
        val jamSlice = routeShape.subList(startIdx, (endIdx + 1).coerceAtMost(routeShape.size))

        val incident = TrafficIncident(
            id = "sim_jam_1",
            coordinates = jamSlice,
            severity = 3,
            delaySeconds = 420,
            description = "Προσομοίωση: Βαριά κίνηση (7 λεπτά καθυστέρηση)",
            fromRoad = "Κύρια αρτηρία",
            toRoad = "Κόμβος",
            isClosure = false,
        )

        val midPt = jamSlice[jamSlice.size / 2]
        val flowSamples = listOf(
            TrafficFlowSample(
                point = jamSlice.first(),
                currentSpeedKmh = 14.0,
                freeFlowSpeedKmh = 52.0,
                confidence = 0.95,
            ),
            TrafficFlowSample(
                point = midPt,
                currentSpeedKmh = 9.0,
                freeFlowSpeedKmh = 50.0,
                confidence = 0.98,
            ),
            TrafficFlowSample(
                point = jamSlice.last(),
                currentSpeedKmh = 19.0,
                freeFlowSpeedKmh = 48.0,
                confidence = 0.92,
            ),
        )
        return listOf(incident) to flowSamples
    }
}
