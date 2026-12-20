package gr.chrishack.backroadnav.routing

import gr.chrishack.backroadnav.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

class ValhallaException(
    message: String,
    val httpCode: Int = -1,
    val body: String = "",
) : IOException(message)

/**
 * Open-source Valhalla routing API client supporting custom backroad / side-street / motorcycle
 * costing profiles, Greek turn-by-turn directions, alternates, and GeoJSON `exclude_polygons`
 * with automatic graceful retry if exclusion blocks every path.
 */
class ValhallaClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val USER_AGENT = "BackroadNav/1.0 (+https://github.com/Chrishack13/BackroadNav)"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Builds the Valhalla `/route` POST JSON payload.
     * Note: `exclude_polygons` strictly uses `[lon, lat]` closed rings per Valhalla spec.
     */
    fun buildRequestJson(
        origin: LatLngPoint,
        destination: LatLngPoint,
        profile: RoutingProfile,
        tuning: RoutingTuning,
        language: VoiceLanguage = VoiceLanguage.GREEK,
        excludePolygons: List<List<List<Double>>> = emptyList(),
        alternates: Int = 2,
        ignoreUserTuning: Boolean = false,
        shortest: Boolean = false,
        headingDeg: Double? = null,
    ): String {
        val useMoto = profile.preferMotorcycleCosting ||
            (tuning.vehicleMode == VehicleMode.MOTORCYCLE && profile != RoutingProfile.FASTEST)
        val costingName = if (useMoto) "motorcycle" else "auto"

        val baseHighways = profile.useHighways
        val baseLiving = profile.useLivingStreets
        val effectiveHighways = if (ignoreUserTuning) {
            baseHighways
        } else {
            when (profile) {
                RoutingProfile.FASTEST -> (baseHighways * (1.0 - tuning.highwayAvoidance * 0.45)).coerceIn(0.15, 1.0)
                RoutingProfile.NO_TOLLS -> (baseHighways * (1.0 - tuning.highwayAvoidance * 0.5)).coerceIn(0.05, 1.0)
                else -> (baseHighways * (1.0 - tuning.highwayAvoidance)).coerceIn(0.0, 1.0)
            }
        }
        val effectiveLiving = if (ignoreUserTuning) {
            baseLiving
        } else {
            ((baseLiving + tuning.sideStreetPreference) / 2.0).coerceIn(0.05, 1.0)
        }
        val effectiveTolls = if (!ignoreUserTuning && tuning.avoidTolls && profile != RoutingProfile.FASTEST) {
            0.0
        } else {
            profile.useTolls
        }
        val effectiveTracks = if (!ignoreUserTuning && tuning.avoidUnpaved) {
            0.0
        } else {
            if (useMoto) profile.useTracksMoto else profile.useTracksCar
        }

        val root = buildJsonObject {
            putJsonArray("locations") {
                addJsonObject {
                    put("lat", origin.lat)
                    put("lon", origin.lon)
                    put("type", "break")
                    if (headingDeg != null) {
                        put("heading", ((headingDeg % 360.0 + 360.0) % 360.0).toInt())
                        put("heading_tolerance", 55)
                    }
                }
                addJsonObject {
                    put("lat", destination.lat)
                    put("lon", destination.lon)
                    put("type", "break")
                }
            }
            put("costing", costingName)
            putJsonObject("costing_options") {
                putJsonObject(costingName) {
                    put("use_highways", round2(effectiveHighways))
                    put("use_tolls", round2(effectiveTolls))
                    put("use_ferry", round2(profile.useFerry))
                    put("use_living_streets", round2(effectiveLiving))
                    put("use_tracks", round2(effectiveTracks))
                    put("maneuver_penalty", if (shortest) 0 else profile.maneuverPenalty)
                    put("alley_factor", profile.alleyFactor)
                    if (shortest) {
                        put("shortest", true)
                    }
                    if (useMoto) {
                        val trails = if (!ignoreUserTuning && tuning.avoidUnpaved) 0.0 else profile.useTrailsMoto
                        put("use_trails", round2(trails))
                    }
                }
            }
            putJsonObject("directions_options") {
                put("units", "kilometers")
                put("language", language.valhallaLang)
            }
            if (alternates > 0) {
                put("alternates", alternates)
            }
            if (excludePolygons.isNotEmpty()) {
                putJsonArray("exclude_polygons") {
                    for (ring in excludePolygons) {
                        addJsonArray {
                            for (coord in ring) {
                                addJsonArray {
                                    add(coord[0]) // lon
                                    add(coord[1]) // lat
                                }
                            }
                        }
                    }
                }
            }
        }
        return root.toString()
    }

    /**
     * Fetches primary + alternate routes from Valhalla.
     * Automatically trims `exclude_polygons` and retries on HTTP 400 / no-path errors so routing never dead-ends.
     */
    suspend fun fetchRoutes(
        endpoint: String,
        origin: LatLngPoint,
        destination: LatLngPoint,
        profile: RoutingProfile,
        tuning: RoutingTuning,
        language: VoiceLanguage = VoiceLanguage.GREEK,
        excludePolygons: List<List<List<Double>>> = emptyList(),
        alternates: Int = 2,
        isBypass: Boolean = false,
        ignoreUserTuning: Boolean = false,
        shortest: Boolean = false,
        headingDeg: Double? = null,
    ): List<NavRoute> = withContext(Dispatchers.IO) {
        val attemptPolygons = mutableListOf<List<List<List<Double>>>>()
        attemptPolygons.add(excludePolygons)
        if (excludePolygons.size > 1) {
            // Graceful fallback 1: keep top half most severe polygons
            attemptPolygons.add(excludePolygons.take((excludePolygons.size + 1) / 2))
        }
        if (excludePolygons.isNotEmpty()) {
            // Graceful fallback 2: drop polygons completely so user always gets a route
            attemptPolygons.add(emptyList())
        }

        var lastError: Throwable? = null
        for ((attemptIdx, polys) in attemptPolygons.withIndex()) {
            val payload = buildRequestJson(
                origin = origin,
                destination = destination,
                profile = profile,
                tuning = tuning,
                language = language,
                excludePolygons = polys,
                alternates = alternates,
                ignoreUserTuning = ignoreUserTuning,
                shortest = shortest,
                headingDeg = headingDeg,
            )
            val request = Request.Builder()
                .url(endpoint)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                val (code, bodyText) = httpClient.newCall(request).execute().use { resp ->
                    resp.code to resp.body?.string().orEmpty()
                }
                if (code in 200..299 && bodyText.trimStart().startsWith("{")) {
                    val bypassUsed = isBypass && polys.isNotEmpty()
                    return@withContext parseRoutes(
                        responseJson = bodyText,
                        profile = profile,
                        isBypass = bypassUsed,
                    )
                }
                lastError = ValhallaException(
                    message = "Valhalla HTTP $code: ${bodyText.take(220)}",
                    httpCode = code,
                    body = bodyText,
                )
                // Only retry on 400 (no path due to exclude_polygons) or 422
                val retryable = (code == 400 || code == 422) && attemptIdx < attemptPolygons.lastIndex
                if (!retryable) {
                    throw lastError
                }
            } catch (e: ValhallaException) {
                if (attemptIdx == attemptPolygons.lastIndex) throw e
                lastError = e
            } catch (e: IOException) {
                throw e
            }
        }
        throw lastError ?: ValhallaException("Αποτυχία υπολογισμού διαδρομής")
    }

    internal fun parseRoutes(
        responseJson: String,
        profile: RoutingProfile,
        isBypass: Boolean = false,
    ): List<NavRoute> {
        val root = json.parseToJsonElement(responseJson).jsonObject
        val results = mutableListOf<NavRoute>()

        root["trip"]?.jsonObject?.let { trip ->
            results.add(
                parseTrip(
                    trip = trip,
                    profile = profile,
                    isBypass = isBypass,
                    isAlternate = false,
                )
            )
        }

        root["alternates"]?.jsonArray?.forEachIndexed { idx, elem ->
            elem.jsonObject["trip"]?.jsonObject?.let { altTrip ->
                results.add(
                    parseTrip(
                        trip = altTrip,
                        profile = profile,
                        isBypass = false,
                        isAlternate = true,
                        altIndex = idx + 1,
                    )
                )
            }
        }

        if (results.isEmpty()) {
            throw ValhallaException("Η απάντηση Valhalla δεν περιέχει διαδρομή")
        }
        return results
    }

    private fun parseTrip(
        trip: JsonObject,
        profile: RoutingProfile,
        isBypass: Boolean,
        isAlternate: Boolean,
        altIndex: Int = 0,
    ): NavRoute {
        val summary = trip["summary"]?.jsonObject
        val totalLengthKm = summary?.get("length")?.jsonPrimitive?.doubleOrNull ?: 0.0
        val totalTimeSec = summary?.get("time")?.jsonPrimitive?.doubleOrNull ?: 0.0

        val allPoints = mutableListOf<LatLngPoint>()
        val allManeuvers = mutableListOf<RouteManeuver>()

        val legs = trip["legs"]?.jsonArray ?: JsonArray(emptyList())
        for (legElem in legs) {
            val leg = legElem.jsonObject
            val shapeStr = leg["shape"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val legPoints = Polyline6Decoder.decode(shapeStr)
            val offset = if (allPoints.isNotEmpty() && legPoints.isNotEmpty()) {
                allPoints.size - 1
            } else {
                allPoints.size
            }
            if (allPoints.isNotEmpty() && legPoints.isNotEmpty()) {
                allPoints.addAll(legPoints.drop(1))
            } else {
                allPoints.addAll(legPoints)
            }

            val maneuversArr = leg["maneuvers"]?.jsonArray ?: JsonArray(emptyList())
            for (mElem in maneuversArr) {
                val m = mElem.jsonObject
                val beginIdx = (m["begin_shape_index"]?.jsonPrimitive?.intOrNull ?: 0) + offset
                val endIdx = (m["end_shape_index"]?.jsonPrimitive?.intOrNull ?: beginIdx) + offset
                val safeLoc = allPoints.getOrNull(beginIdx.coerceIn(0, (allPoints.size - 1).coerceAtLeast(0)))
                    ?: LatLngPoint(0.0, 0.0)
                val streetNames = m["street_names"]?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
                allManeuvers.add(
                    RouteManeuver(
                        index = allManeuvers.size,
                        type = m["type"]?.jsonPrimitive?.intOrNull ?: 0,
                        instruction = m["instruction"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        verbalAlert = m["verbal_transition_alert_instruction"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        verbalPreTransition = m["verbal_pre_transition_instruction"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        streetNames = streetNames,
                        lengthKm = m["length"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        timeSec = m["time"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        beginShapeIndex = beginIdx.coerceAtLeast(0),
                        endShapeIndex = endIdx.coerceAtLeast(beginIdx),
                        location = safeLoc,
                    )
                )
            }
        }

        val label = when {
            isBypass -> "${profile.shortLabelEl} (Παράκαμψη)"
            isAlternate -> "Εναλλακτική $altIndex"
            else -> profile.labelEl
        }

        return NavRoute(
            id = UUID.randomUUID().toString(),
            profile = profile,
            shape = allPoints,
            maneuvers = allManeuvers,
            totalLengthKm = totalLengthKm,
            baseDurationSec = totalTimeSec,
            label = label,
            isBypass = isBypass,
            isAlternate = isAlternate,
        )
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0
}
