package gr.chrishack.backroadnav.data

import gr.chrishack.backroadnav.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.floor

/**
 * Fetches OSM road furniture (traffic lights, STOP signs, pedestrian crossings,
 * yield/give_way signs, speed cameras, and speed bumps) via Overpass API with
 * multi-mirror failover, strict JSON validation (rejects HTML-200 error pages),
 * and 0.025° grid tile caching (memory LRU + optional disk cache).
 */
class OverpassClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val mirrors: List<String> = DEFAULT_MIRRORS,
    private val cacheDir: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val tileCache = object : LinkedHashMap<String, List<RoadFeature>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<RoadFeature>>?): Boolean = size > 64
    }

    companion object {
        const val TILE_SIZE_DEG = 0.025
        const val CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        const val MAX_TILES_PER_FETCH = 16
        const val USER_AGENT = "BackroadNav/1.0 (+https://github.com/Chrishack13/BackroadNav)"
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()

        val DEFAULT_MIRRORS = listOf(
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass-api.de/api/interpreter",
            "https://lz4.overpass-api.de/api/interpreter",
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .build()

        fun buildQuery(bbox: BoundingBox): String {
            val s = "%.5f".format(java.util.Locale.US, bbox.south)
            val w = "%.5f".format(java.util.Locale.US, bbox.west)
            val n = "%.5f".format(java.util.Locale.US, bbox.north)
            val e = "%.5f".format(java.util.Locale.US, bbox.east)
            return "[out:json][timeout:12];(" +
                "node[\"highway\"~\"^(traffic_signals|stop|crossing|give_way|speed_camera)$\"]($s,$w,$n,$e);" +
                "node[\"traffic_calming\"~\"^(bump|hump|table|rumble_strip)$\"]($s,$w,$n,$e);" +
                ");out body;"
        }
    }

    suspend fun fetchFeaturesInBounds(bbox: BoundingBox): List<RoadFeature> = withContext(Dispatchers.IO) {
        // Compute tile coordinates covering bbox
        val minTx = floor(bbox.west / TILE_SIZE_DEG).toInt()
        val maxTx = floor(bbox.east / TILE_SIZE_DEG).toInt()
        val minTy = floor(bbox.south / TILE_SIZE_DEG).toInt()
        val maxTy = floor(bbox.north / TILE_SIZE_DEG).toInt()

        val allKeys = mutableListOf<String>()
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                allKeys.add("${ty}_$tx")
                if (allKeys.size >= MAX_TILES_PER_FETCH) break
            }
            if (allKeys.size >= MAX_TILES_PER_FETCH) break
        }

        val collected = LinkedHashMap<Long, RoadFeature>()
        val missingKeys = mutableListOf<String>()

        cacheMutex.withLock {
            for (key in allKeys) {
                val cached = tileCache[key] ?: readTileFromDisk(key)?.also { tileCache[key] = it }
                if (cached != null) {
                    cached.forEach { collected[it.id] = it }
                } else {
                    missingKeys.add(key)
                }
            }
        }

        if (missingKeys.isNotEmpty()) {
            // Query combined bbox of missing tiles in one efficient Overpass request
            var fetchS = Double.MAX_VALUE
            var fetchW = Double.MAX_VALUE
            var fetchN = -Double.MAX_VALUE
            var fetchE = -Double.MAX_VALUE
            for (key in missingKeys) {
                val parts = key.split("_")
                val ty = parts[0].toInt()
                val tx = parts[1].toInt()
                fetchS = minOf(fetchS, ty * TILE_SIZE_DEG)
                fetchW = minOf(fetchW, tx * TILE_SIZE_DEG)
                fetchN = maxOf(fetchN, (ty + 1) * TILE_SIZE_DEG)
                fetchE = maxOf(fetchE, (tx + 1) * TILE_SIZE_DEG)
            }
            val fetchBox = BoundingBox(fetchS, fetchW, fetchN, fetchE)
            val fetched = queryMirrors(fetchBox)

            if (fetched != null) {
                // Partition fetched nodes into tiles so future pans hit cache instantly
                val byTile = missingKeys.associateWith { mutableListOf<RoadFeature>() }
                for (f in fetched) {
                    collected[f.id] = f
                    val tx = floor(f.lon / TILE_SIZE_DEG).toInt()
                    val ty = floor(f.lat / TILE_SIZE_DEG).toInt()
                    byTile["${ty}_$tx"]?.add(f)
                }
                cacheMutex.withLock {
                    for ((key, list) in byTile) {
                        tileCache[key] = list
                        writeTileToDisk(key, list)
                    }
                }
            }
        }

        collected.values.filter { bbox.contains(it.point) }
    }

    /** Direct mirror query returning null if all mirrors failed. */
    private fun queryMirrors(bbox: BoundingBox): List<RoadFeature>? {
        val query = buildQuery(bbox)
        val encodedBody = "data=" + URLEncoder.encode(query, "UTF-8")

        for (mirror in mirrors) {
            val req = Request.Builder()
                .url(mirror)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .post(encodedBody.toRequestBody(FORM_MEDIA_TYPE))
                .build()

            val parsed = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    // Reject HTML error pages returned with HTTP 200 by busy mirrors
                    if (!body.trimStart().startsWith("{")) return@use null
                    parseOverpassJson(body)
                }
            }.getOrNull()

            if (parsed != null) return parsed
        }
        return null
    }

    internal fun parseOverpassJson(body: String): List<RoadFeature> {
        val root = json.parseToJsonElement(body).jsonObject
        val elements = root["elements"]?.jsonArray ?: return emptyList()
        val result = ArrayList<RoadFeature>(elements.size)

        for (elem in elements) {
            val obj = elem.jsonObject
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: continue
            val lat = obj["lat"]?.jsonPrimitive?.doubleOrNull ?: continue
            val lon = obj["lon"]?.jsonPrimitive?.doubleOrNull ?: continue
            val tags = obj["tags"]?.jsonObject ?: continue

            val highway = tags["highway"]?.jsonPrimitive?.contentOrNull
            val calming = tags["traffic_calming"]?.jsonPrimitive?.contentOrNull
            val type = when (highway) {
                "traffic_signals" -> RoadFeatureType.TRAFFIC_LIGHT
                "stop" -> RoadFeatureType.STOP_SIGN
                "crossing" -> RoadFeatureType.CROSSING
                "give_way" -> RoadFeatureType.GIVE_WAY
                "speed_camera" -> RoadFeatureType.SPEED_CAMERA
                else -> if (calming in setOf("bump", "hump", "table", "rumble_strip")) {
                    RoadFeatureType.SPEED_BUMP
                } else {
                    null
                }
            } ?: continue

            result.add(
                RoadFeature(
                    id = id,
                    lat = lat,
                    lon = lon,
                    type = type,
                    name = tags["name"]?.jsonPrimitive?.contentOrNull,
                    maxSpeed = tags["maxspeed"]?.jsonPrimitive?.contentOrNull,
                )
            )
        }
        return result
    }

    private fun readTileFromDisk(key: String): List<RoadFeature>? {
        val dir = cacheDir ?: return null
        val file = File(dir, "osm_tile_$key.json")
        if (!file.exists()) return null
        if (System.currentTimeMillis() - file.lastModified() > CACHE_TTL_MS) {
            file.delete()
            return null
        }
        return runCatching { json.decodeFromString<List<RoadFeature>>(file.readText()) }.getOrNull()
    }

    private fun writeTileToDisk(key: String, features: List<RoadFeature>) {
        val dir = cacheDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "osm_tile_$key.json")
            file.writeText(json.encodeToString(features))
        }
    }
}

/**
 * Matches road furniture features (traffic lights, STOP signs, crossings, speed cameras,
 * speed bumps) against the driver's remaining route polyline and sorts upcoming hazards
 * by along-route distance.
 */
object RouteHazardMatcher {
    fun findUpcomingHazards(
        routeShape: List<LatLngPoint>,
        currentShapeIndex: Int,
        allFeatures: List<RoadFeature>,
        enabledLayers: LayerVisibility,
        speedKmh: Double,
        maxLookaheadMeters: Double = 600.0,
        corridorWidthMeters: Double = 22.0,
        maxResults: Int = 4,
    ): List<UpcomingHazard> {
        if (routeShape.size < 2 || allFeatures.isEmpty()) return emptyList()
        val safeStart = currentShapeIndex.coerceIn(0, routeShape.lastIndex - 1)
        val cumDist = GeoUtils.cumulativeDistancesMeters(routeShape)
        val startDist = cumDist[safeStart]
        val safeSpeedMps = (speedKmh.coerceAtLeast(25.0)) / 3.6

        val hazards = mutableListOf<UpcomingHazard>()
        for (f in allFeatures) {
            if (!enabledLayers.isEnabled(f.type)) continue
            val (segIdx, distToRoute, proj) = GeoUtils.snapToPolyline(
                target = f.point,
                polyline = routeShape,
                startIndex = safeStart,
            )
            if (distToRoute > corridorWidthMeters) continue
            val alongOffset = GeoUtils.haversineMeters(routeShape[segIdx], proj)
            val alongDist = (cumDist[segIdx] + alongOffset) - startDist
            if (alongDist < 8.0 || alongDist > maxLookaheadMeters) continue

            hazards.add(
                UpcomingHazard(
                    feature = f,
                    distanceMeters = alongDist,
                    etaSeconds = alongDist / safeSpeedMps,
                )
            )
        }
        return hazards
            .sortedBy { it.distanceMeters }
            .distinctBy { "${it.feature.type}_${(it.distanceMeters / 25.0).toInt()}" }
            .take(maxResults)
    }

    /** Counts features along an entire route for the Route Preview summary badges. */
    fun countOnRoute(
        routeShape: List<LatLngPoint>,
        allFeatures: List<RoadFeature>,
        corridorWidthMeters: Double = 22.0,
    ): Map<RoadFeatureType, Int> {
        if (routeShape.size < 2 || allFeatures.isEmpty()) return emptyMap()
        val bbox = GeoUtils.boundingBoxOf(routeShape, paddingMeters = 50.0)
        val counts = mutableMapOf<RoadFeatureType, Int>()
        for (f in allFeatures) {
            if (!bbox.contains(f.point)) continue
            val (_, dist, _) = GeoUtils.snapToPolyline(f.point, routeShape)
            if (dist <= corridorWidthMeters) {
                counts[f.type] = (counts[f.type] ?: 0) + 1
            }
        }
        return counts
    }
}
