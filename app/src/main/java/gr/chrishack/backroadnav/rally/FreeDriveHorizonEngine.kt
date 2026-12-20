package gr.chrishack.backroadnav.rally

import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.routing.ValhallaClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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
import kotlin.math.*

@Serializable
data class OsmRoadWay(
    val id: Long,
    val highway: String,
    val name: String = "",
    val ref: String = "",
    val oneway: Boolean = false,
    val nodeIds: List<Long> = emptyList(),
    val geometry: List<LatLngPoint> = emptyList(),
)

data class FreeDriveHorizonResult(
    val roadName: String,
    val roadClassLabelEl: String,
    val route: NavRoute,
    val stagePlan: RallyStagePlan,
    val sourceLabel: String,
)

/**
 * Pure Kotlin Electronic Horizon tracer (Most-Probable-Path forward tracing).
 * Matches the driver's live GPS + heading onto an OSM road graph and chains connected
 * segments forward up to ~1.6 km ahead — with ZERO destination required!
 */
object OsmRoadHorizonTracer {
    private val HIGHWAY_RANK = mapOf(
        "motorway" to 7,
        "trunk" to 6,
        "primary" to 5,
        "secondary" to 4,
        "tertiary" to 3,
        "unclassified" to 2,
        "residential" to 1,
        "living_street" to 0,
    )

    fun roadClassLabelEl(highway: String): String = when (highway) {
        "motorway" -> "Εθνική Οδός"
        "trunk" -> "Ταχείας Κυκλοφορίας"
        "primary" -> "Κύριος Άξονας"
        "secondary" -> "Επαρχιακός"
        "tertiary" -> "Επαρχιακός / Τοπικός"
        "unclassified" -> "Ορεινός / Backroad"
        "residential" -> "Τοπική Οδός"
        "living_street" -> "Στενό"
        else -> "Δρόμος"
    }

    /**
     * Traces forward up to [maxHorizonMeters] starting from [position] along [headingDeg].
     * Returns `(OsmRoadWayMatched, tracedPoints)` or null if no aligned drivable way is within 45 m.
     */
    fun traceForward(
        position: LatLngPoint,
        headingDeg: Double,
        ways: List<OsmRoadWay>,
        maxHorizonMeters: Double = 1600.0,
    ): Pair<OsmRoadWay, List<LatLngPoint>>? {
        val drivable = ways.filter { it.highway in HIGHWAY_RANK && it.geometry.size >= 2 }
        if (drivable.isEmpty()) return null

        // Build adjacency: nodeId -> list of ways touching that node
        val adjacency = HashMap<Long, MutableList<OsmRoadWay>>(drivable.size * 2)
        for (w in drivable) {
            if (w.nodeIds.size == w.geometry.size && w.nodeIds.isNotEmpty()) {
                val startNode = w.nodeIds.first()
                val endNode = w.nodeIds.last()
                adjacency.getOrPut(startNode) { mutableListOf() }.add(w)
                if (endNode != startNode) {
                    adjacency.getOrPut(endNode) { mutableListOf() }.add(w)
                }
            }
        }

        // 1. Map-match driver position + heading onto closest aligned segment
        data class Match(
            val way: OsmRoadWay,
            val segIdx: Int,
            val forward: Boolean,
            val proj: LatLngPoint,
            val distM: Double,
            val headingErrDeg: Double,
            val score: Double,
        )

        var bestMatch: Match? = null
        for (w in drivable) {
            val g = w.geometry
            for (i in 0 until g.lastIndex) {
                val (dist, _) = GeoUtils.pointToSegmentDistanceMeters(position, g[i], g[i + 1])
                if (dist > 45.0) continue

                val fwdBearing = GeoUtils.bearingDegrees(g[i], g[i + 1])
                val fwdErr = angleDiffDeg(headingDeg, fwdBearing)
                val revBearing = (fwdBearing + 180.0) % 360.0
                val revErr = angleDiffDeg(headingDeg, revBearing)

                val candidateDirs = mutableListOf<Pair<Boolean, Double>>()
                if (fwdErr <= 90.0) candidateDirs.add(true to fwdErr)
                if (!w.oneway && revErr <= 90.0) candidateDirs.add(false to revErr)

                for ((forward, err) in candidateDirs) {
                    val (_, t) = GeoUtils.pointToSegmentDistanceMeters(position, g[i], g[i + 1])
                    val proj = LatLngPoint(
                        lat = g[i].lat + (g[i + 1].lat - g[i].lat) * t,
                        lon = g[i].lon + (g[i + 1].lon - g[i].lon) * t,
                    )
                    // Favor closer distance, closer heading alignment (<= 60° strong bonus), and higher road class
                    val headingPenalty = if (err <= 60.0) err * 0.45 else err * 1.2 + 18.0
                    val rankBonus = (HIGHWAY_RANK[w.highway] ?: 0) * 1.5
                    val score = dist + headingPenalty - rankBonus
                    if (bestMatch == null || score < bestMatch!!.score) {
                        bestMatch = Match(w, i, forward, proj, dist, err, score)
                    }
                }
            }
        }

        val start = bestMatch ?: return null

        // 2. Walk forward along matched way from projected point to its end node
        val traced = mutableListOf<LatLngPoint>()
        traced.add(start.proj)
        var traveled = 0.0

        val startGeom = start.way.geometry
        if (start.forward) {
            for (k in (start.segIdx + 1) until startGeom.size) {
                traveled += appendPoint(traced, startGeom[k])
                if (traveled >= maxHorizonMeters) return start.way to traced
            }
        } else {
            for (k in start.segIdx downTo 0) {
                traveled += appendPoint(traced, startGeom[k])
                if (traveled >= maxHorizonMeters) return start.way to traced
            }
        }

        // 3. Chain connected ways at junction nodes using Most-Probable-Path scoring
        val visited = mutableSetOf(start.way.id)
        var currentWay = start.way
        var currentForward = start.forward

        while (traveled < maxHorizonMeters) {
            if (currentWay.nodeIds.size != currentWay.geometry.size || currentWay.nodeIds.isEmpty()) break
            val exitNodeId = if (currentForward) currentWay.nodeIds.last() else currentWay.nodeIds.first()
            val curHeading = if (traced.size >= 2) {
                GeoUtils.bearingDegrees(traced[traced.lastIndex - 1], traced.last())
            } else {
                headingDeg
            }

            val candidates = adjacency[exitNodeId].orEmpty()
                .filter { it.id !in visited }
                .mapNotNull { nextWay ->
                    if (nextWay.nodeIds.size != nextWay.geometry.size || nextWay.geometry.size < 2) return@mapNotNull null
                    val enterAtStart = nextWay.nodeIds.first() == exitNodeId
                    val enterAtEnd = nextWay.nodeIds.last() == exitNodeId
                    if (!enterAtStart && !enterAtEnd) return@mapNotNull null
                    if (!enterAtStart && nextWay.oneway) return@mapNotNull null // Cannot enter oneway backwards

                    val nextForward = enterAtStart
                    val nextBearing = if (nextForward) {
                        GeoUtils.bearingDegrees(nextWay.geometry[0], nextWay.geometry[1])
                    } else {
                        val last = nextWay.geometry.lastIndex
                        GeoUtils.bearingDegrees(nextWay.geometry[last], nextWay.geometry[last - 1])
                    }
                    val turnAngle = angleDiffDeg(curHeading, nextBearing)
                    val mppScore = scoreContinuation(currentWay, nextWay, turnAngle)
                    Triple(nextWay, nextForward, turnAngle to mppScore)
                }

            if (candidates.isEmpty()) break
            val filtered = candidates.filter { it.third.first <= 135.0 }.ifEmpty { candidates }
            val chosen = filtered.maxByOrNull { it.third.second } ?: break

            val (nextWay, nextForward, _) = chosen
            visited.add(nextWay.id)
            val ng = nextWay.geometry
            if (nextForward) {
                for (k in 1 until ng.size) {
                    traveled += appendPoint(traced, ng[k])
                    if (traveled >= maxHorizonMeters) break
                }
            } else {
                for (k in (ng.lastIndex - 1) downTo 0) {
                    traveled += appendPoint(traced, ng[k])
                    if (traveled >= maxHorizonMeters) break
                }
            }
            currentWay = nextWay
            currentForward = nextForward
        }

        if (traced.size < 2) return null
        return start.way to traced
    }

    private fun scoreContinuation(from: OsmRoadWay, to: OsmRoadWay, turnAngleDeg: Double): Double {
        var score = 0.0
        if (from.ref.isNotBlank() && from.ref.equals(to.ref, ignoreCase = true)) {
            score += 55.0
        }
        if (from.name.isNotBlank() && from.name.equals(to.name, ignoreCase = true)) {
            score += 45.0
        }
        val fromRank = HIGHWAY_RANK[from.highway] ?: 0
        val toRank = HIGHWAY_RANK[to.highway] ?: 0
        if (fromRank == toRank || abs(fromRank - toRank) == 1) {
            score += 35.0
        }
        // Straightness continuation bonus
        score += 40.0 * cos(Math.toRadians(turnAngleDeg))
        // Penalize dropping off a main/provincial road into a residential side street
        if (fromRank >= 3 && toRank <= 1) {
            score -= 45.0
        }
        return score
    }

    private fun appendPoint(list: MutableList<LatLngPoint>, pt: LatLngPoint): Double {
        val last = list.last()
        val d = GeoUtils.haversineMeters(last, pt)
        if (d < 1.0) return 0.0
        list.add(pt)
        return d
    }

    fun angleDiffDeg(a: Double, b: Double): Double {
        var d = abs((a - b + 540.0) % 360.0 - 180.0)
        if (d > 180.0) d = 360.0 - d
        return d
    }
}

/**
 * Dual-tier Electronic Horizon client for Free-Drive Rally Mode (NO destination required):
 *   1. Cached Overpass OSM road graph (`0.025°` tiles, memory LRU + disk 24h TTL) -> MPP tracer
 *   2. Instant Valhalla heading-projection seed (~300 ms) whenever Overpass tile isn't cached yet
 */
class FreeDriveHorizonClient(
    private val valhallaClient: ValhallaClient = ValhallaClient(),
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val mirrors: List<String> = DEFAULT_MIRRORS,
    private val cacheDir: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val tileCache = object : LinkedHashMap<String, List<OsmRoadWay>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<OsmRoadWay>>?): Boolean = size > 32
    }

    companion object {
        const val TILE_SIZE_DEG = 0.025
        const val CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_HORIZON_M = 1650.0
        const val USER_AGENT = "BackroadNav/1.2 (+https://github.com/Chrishack13/BackroadNav)"
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
        private const val EARTH_RADIUS_M = 6_371_000.0

        val DEFAULT_MIRRORS = listOf(
            "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
            "https://overpass-api.de/api/interpreter",
            "https://lz4.overpass-api.de/api/interpreter",
        )

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()

        /** Returns true when driver turned off the horizon, heading diverged, or < 450m remain ahead. */
        fun isHorizonStale(
            position: LatLngPoint,
            headingDeg: Double,
            horizonRoute: NavRoute?,
            minRemainingMeters: Double = 450.0,
            maxDeviationMeters: Double = 38.0,
            maxHeadingDiffDeg: Double = 65.0,
        ): Boolean {
            if (horizonRoute == null || horizonRoute.shape.size < 2) return true
            val shape = horizonRoute.shape
            val (segIdx, distToLine, proj) = GeoUtils.snapToPolyline(position, shape)
            if (distToLine > maxDeviationMeters) return true

            val cum = GeoUtils.cumulativeDistancesMeters(shape)
            val along = cum[segIdx] + GeoUtils.haversineMeters(shape[segIdx], proj)
            val remaining = cum.last() - along
            if (remaining < minRemainingMeters) return true

            val segBearing = GeoUtils.bearingDegrees(shape[segIdx], shape[(segIdx + 1).coerceAtMost(shape.lastIndex)])
            if (OsmRoadHorizonTracer.angleDiffDeg(headingDeg, segBearing) > maxHeadingDiffDeg) return true

            return false
        }

        /** Computes destination point given origin, bearing (deg) and distance (meters). */
        fun projectPoint(origin: LatLngPoint, bearingDeg: Double, distanceMeters: Double): LatLngPoint {
            val d = distanceMeters / EARTH_RADIUS_M
            val brng = Math.toRadians(bearingDeg)
            val lat1 = Math.toRadians(origin.lat)
            val lon1 = Math.toRadians(origin.lon)
            val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(brng))
            val lon2 = lon1 + atan2(sin(brng) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
            return LatLngPoint(Math.toDegrees(lat2), Math.toDegrees(lon2))
        }

        fun buildRoadWaysQuery(bbox: BoundingBox): String {
            val s = "%.5f".format(java.util.Locale.US, bbox.south)
            val w = "%.5f".format(java.util.Locale.US, bbox.west)
            val n = "%.5f".format(java.util.Locale.US, bbox.north)
            val e = "%.5f".format(java.util.Locale.US, bbox.east)
            return "[out:json][timeout:10];way[\"highway\"~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential)$\"]($s,$w,$n,$e);out tags geom;"
        }
    }

    suspend fun computeHorizon(
        valhallaEndpoint: String,
        position: LatLngPoint,
        headingDeg: Double,
        roadFeatures: List<RoadFeature> = emptyList(),
        preferCachedOsm: Boolean = true,
    ): FreeDriveHorizonResult? = withContext(Dispatchers.IO) {
        // Tier 1: Cached OSM road graph (instant if cached)
        if (preferCachedOsm) {
            val cachedWays = readNearbyCachedWays(position)
            if (cachedWays.isNotEmpty()) {
                val traced = OsmRoadHorizonTracer.traceForward(position, headingDeg, cachedWays, DEFAULT_HORIZON_M)
                if (traced != null && traced.second.size >= 3) {
                    return@withContext buildHorizonResult(
                        roadName = traced.first.name.ifBlank { traced.first.ref.ifBlank { OsmRoadHorizonTracer.roadClassLabelEl(traced.first.highway) } },
                        roadClassLabel = OsmRoadHorizonTracer.roadClassLabelEl(traced.first.highway),
                        shape = traced.second,
                        roadFeatures = roadFeatures,
                        sourceLabel = "OSM Graph",
                    )
                }
            }
        }

        // Tier 2: Fast Valhalla heading-projection seed (~300ms)
        val valhallaSeed = runCatching {
            val target = projectPoint(position, headingDeg, 1900.0)
            val routes = valhallaClient.fetchRoutes(
                endpoint = valhallaEndpoint,
                origin = position,
                destination = target,
                profile = RoutingProfile.BACKROADS,
                tuning = RoutingTuning(highwayAvoidance = 0.0f, sideStreetPreference = 0.0f, avoidTolls = false, avoidUnpaved = true),
                alternates = 0,
                ignoreUserTuning = true,
                headingDeg = headingDeg,
            )
            routes.firstOrNull()
        }.getOrNull()

        if (valhallaSeed != null && valhallaSeed.shape.size >= 3) {
            val truncated = truncateBeforeReversal(valhallaSeed.shape, DEFAULT_HORIZON_M)
            val streetName = valhallaSeed.maneuvers.firstOrNull()?.primaryStreet.orEmpty()
                .ifBlank { "Εμπρός διαδρομή" }
            return@withContext buildHorizonResult(
                roadName = streetName,
                roadClassLabel = "Ορίζοντας",
                shape = truncated,
                roadFeatures = roadFeatures,
                sourceLabel = "Valhalla Horizon",
            )
        }

        // Tier 3: Live Overpass tile fetch fallback
        val fetched = fetchWaysAround(position)
        if (fetched.isNotEmpty()) {
            val traced = OsmRoadHorizonTracer.traceForward(position, headingDeg, fetched, DEFAULT_HORIZON_M)
            if (traced != null && traced.second.size >= 3) {
                return@withContext buildHorizonResult(
                    roadName = traced.first.name.ifBlank { traced.first.ref.ifBlank { OsmRoadHorizonTracer.roadClassLabelEl(traced.first.highway) } },
                    roadClassLabel = OsmRoadHorizonTracer.roadClassLabelEl(traced.first.highway),
                    shape = traced.second,
                    roadFeatures = roadFeatures,
                    sourceLabel = "OSM Live",
                )
            }
        }
        null
    }

    /** Warms the local OSM road graph tile cache in background so future turn-offs re-trace instantaneously. */
    suspend fun warmTileCacheAround(position: LatLngPoint) = withContext(Dispatchers.IO) {
        val tx = floor(position.lon / TILE_SIZE_DEG).toInt()
        val ty = floor(position.lat / TILE_SIZE_DEG).toInt()
        val key = "${ty}_$tx"
        val hasTile = cacheMutex.withLock { tileCache.containsKey(key) || diskFile(key)?.exists() == true }
        if (!hasTile) {
            fetchWaysAround(position)
        }
    }

    private suspend fun readNearbyCachedWays(position: LatLngPoint): List<OsmRoadWay> {
        val tx = floor(position.lon / TILE_SIZE_DEG).toInt()
        val ty = floor(position.lat / TILE_SIZE_DEG).toInt()
        val collected = LinkedHashMap<Long, OsmRoadWay>()
        cacheMutex.withLock {
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val key = "${ty + dy}_${tx + dx}"
                    val ways = tileCache[key] ?: readTileFromDisk(key)?.also { tileCache[key] = it }
                    ways?.forEach { collected[it.id] = it }
                }
            }
        }
        return collected.values.toList()
    }

    private suspend fun fetchWaysAround(position: LatLngPoint): List<OsmRoadWay> {
        val bbox = BoundingBox(
            south = position.lat - 0.018,
            west = position.lon - 0.020,
            north = position.lat + 0.018,
            east = position.lon + 0.020,
        )
        val query = buildRoadWaysQuery(bbox)
        val body = "data=" + URLEncoder.encode(query, "UTF-8")

        for (mirror in mirrors) {
            val req = Request.Builder()
                .url(mirror)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .post(body.toRequestBody(FORM_MEDIA_TYPE))
                .build()

            val parsed = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val text = resp.body?.string().orEmpty()
                    if (!text.trimStart().startsWith("{")) return@use null
                    parseOverpassWays(text)
                }
            }.getOrNull()

            if (parsed != null) {
                val tx = floor(position.lon / TILE_SIZE_DEG).toInt()
                val ty = floor(position.lat / TILE_SIZE_DEG).toInt()
                val key = "${ty}_$tx"
                cacheMutex.withLock {
                    tileCache[key] = parsed
                    writeTileToDisk(key, parsed)
                }
                return parsed
            }
        }
        return emptyList()
    }

    internal fun parseOverpassWays(body: String): List<OsmRoadWay> {
        val elements = json.parseToJsonElement(body).jsonObject["elements"]?.jsonArray ?: return emptyList()
        val result = mutableListOf<OsmRoadWay>()
        for (elem in elements) {
            val obj = elem.jsonObject
            if (obj["type"]?.jsonPrimitive?.contentOrNull != "way") continue
            val id = obj["id"]?.jsonPrimitive?.longOrNull ?: continue
            val tags = obj["tags"]?.jsonObject ?: continue
            val highway = tags["highway"]?.jsonPrimitive?.contentOrNull ?: continue
            val geomArr = obj["geometry"]?.jsonArray ?: continue
            val geom = geomArr.mapNotNull { g ->
                val go = g.jsonObject
                val lat = go["lat"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                val lon = go["lon"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
                LatLngPoint(lat, lon)
            }
            if (geom.size < 2) continue
            val nodes = obj["nodes"]?.jsonArray?.mapNotNull { it.jsonPrimitive.longOrNull }.orEmpty()
            val oneway = tags["oneway"]?.jsonPrimitive?.contentOrNull in setOf("yes", "1", "true")
            result.add(
                OsmRoadWay(
                    id = id,
                    highway = highway,
                    name = tags["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ref = tags["ref"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    oneway = oneway,
                    nodeIds = nodes,
                    geometry = geom,
                )
            )
        }
        return result
    }

    private fun truncateBeforeReversal(shape: List<LatLngPoint>, maxMeters: Double): List<LatLngPoint> {
        if (shape.size < 3) return shape
        val out = mutableListOf(shape[0])
        var dist = 0.0
        var prevBearing = GeoUtils.bearingDegrees(shape[0], shape[1])
        for (i in 1 until shape.size) {
            val d = GeoUtils.haversineMeters(shape[i - 1], shape[i])
            if (d < 0.5) continue
            val brg = GeoUtils.bearingDegrees(shape[i - 1], shape[i])
            if (i >= 3 && OsmRoadHorizonTracer.angleDiffDeg(prevBearing, brg) > 145.0) {
                break
            }
            out.add(shape[i])
            dist += d
            prevBearing = brg
            if (dist >= maxMeters) break
        }
        return out
    }

    private fun buildHorizonResult(
        roadName: String,
        roadClassLabel: String,
        shape: List<LatLngPoint>,
        roadFeatures: List<RoadFeature>,
        sourceLabel: String,
    ): FreeDriveHorizonResult {
        val lenKm = GeoUtils.cumulativeDistancesMeters(shape).last() / 1000.0
        val route = NavRoute(
            id = "horizon_${System.currentTimeMillis()}",
            profile = RoutingProfile.BACKROADS,
            shape = shape,
            maneuvers = emptyList(),
            totalLengthKm = lenKm,
            baseDurationSec = (lenKm / 55.0) * 3600.0,
            label = roadName,
        )
        val stagePlan = RallyPacenoteAnalyzer.analyzeRoute(route, roadFeatures)
        return FreeDriveHorizonResult(
            roadName = roadName,
            roadClassLabelEl = roadClassLabel,
            route = route,
            stagePlan = stagePlan,
            sourceLabel = sourceLabel,
        )
    }

    private fun diskFile(key: String): File? = cacheDir?.let { File(it, "osm_road_tile_$key.json") }

    private fun readTileFromDisk(key: String): List<OsmRoadWay>? {
        val f = diskFile(key) ?: return null
        if (!f.exists()) return null
        if (System.currentTimeMillis() - f.lastModified() > CACHE_TTL_MS) {
            f.delete()
            return null
        }
        return runCatching { json.decodeFromString<List<OsmRoadWay>>(f.readText()) }.getOrNull()
    }

    private fun writeTileToDisk(key: String, ways: List<OsmRoadWay>) {
        val f = diskFile(key) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(ways))
        }
    }
}
