package gr.chrishack.backroadnav.data

import gr.chrishack.backroadnav.model.GeoUtils
import gr.chrishack.backroadnav.model.LatLngPoint
import gr.chrishack.backroadnav.model.PlaceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Dual-engine 100% Free geocoding running **Nominatim** (strong Greek addresses, villages, POIs)
 * AND **Photon** (fast autocomplete) in parallel, followed by accent-insensitive Greek ranking,
 * strong proximity weighting, and 120 m deduplication.
 */
class GeocodingClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val USER_AGENT = "BackroadNav/1.2 (+https://github.com/Chrishack13/BackroadNav)"
        private const val DEDUP_DISTANCE_METERS = 120.0

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()

        fun isInsideGreece(p: LatLngPoint): Boolean =
            p.lat in 34.5..42.0 && p.lon in 19.0..29.8

        /** Lowercases and strips Greek diacritics/accents for robust fuzzy matching. */
        fun normalizeText(input: String): String {
            val lower = input.trim().lowercase(Locale("el", "GR"))
            val sb = StringBuilder(lower.length)
            for (ch in lower) {
                val mapped = when (ch) {
                    'ά', 'ὰ', 'ᾶ', 'ἀ', 'ἁ', 'ἄ', 'ἅ' -> 'α'
                    'έ', 'ὲ', 'ἐ', 'ἑ', 'ἔ', 'ἕ' -> 'ε'
                    'ή', 'ὴ', 'ῆ', 'ἠ', 'ἡ', 'ἤ', 'ἥ' -> 'η'
                    'ί', 'ὶ', 'ῖ', 'ϊ', 'ΐ', 'ἰ', 'ἱ', 'ἴ', 'ἵ' -> 'ι'
                    'ό', 'ὸ', 'ὀ', 'ὁ', 'ὄ', 'ὅ' -> 'ο'
                    'ύ', 'ὺ', 'ῦ', 'ϋ', 'ΰ', 'ὐ', 'ὑ', 'ὔ', 'ὕ' -> 'υ'
                    'ώ', 'ὼ', 'ῶ', 'ὠ', 'ω' -> 'ω'
                    'ς' -> 'σ'
                    else -> ch
                }
                sb.append(mapped)
            }
            return sb.toString().replace(Regex("\\s+"), " ").trim()
        }

        /**
         * Pure ranking & deduplication engine:
         * - Accent-insensitive exact / prefix / substring scoring
         * - Strong proximity boost so Greek/local hits always beat distant foreign matches
         * - 120 m deduplication across Photon & Nominatim
         */
        fun rankAndDeduplicate(
            query: String,
            candidates: List<PlaceResult>,
            biasLocation: LatLngPoint?,
            limit: Int = 10,
        ): List<PlaceResult> {
            val normQ = normalizeText(query)
            val userInGreece = biasLocation != null && isInsideGreece(biasLocation)

            val scored = candidates.map { place ->
                val normName = normalizeText(place.name)
                val normSub = normalizeText(place.subtitle)
                var score = 0.0

                // Name / subtitle relevance
                when {
                    normName == normQ -> score += 60.0
                    normName.startsWith(normQ) -> score += 38.0
                    normName.contains(normQ) -> score += 22.0
                    normSub.contains(normQ) -> score += 10.0
                }

                // Token match bonus (handles reversed address order like "Κηφισίας 120")
                val tokens = normQ.split(" ").filter { it.length >= 2 }
                if (tokens.size > 1) {
                    val matched = tokens.count { t -> normName.contains(t) || normSub.contains(t) }
                    score += (matched.toDouble() / tokens.size) * 24.0
                }

                // Proximity weighting
                val distKm = biasLocation?.let { GeoUtils.haversineMeters(it, place.point) / 1000.0 }
                if (distKm != null) {
                    score += when {
                        distKm < 10.0 -> 45.0
                        distKm < 40.0 -> 30.0
                        distKm < 150.0 -> 18.0
                        distKm < 500.0 -> 8.0
                        distKm > 1200.0 -> -25.0
                        else -> 0.0
                    }
                }

                // Greece home-country boost when user is in Greece
                if (userInGreece && isInsideGreece(place.point)) {
                    score += 12.0
                }

                // Structured metadata bonus
                if (place.subtitle.isNotBlank()) score += 6.0
                if (place.category.isNotBlank()) score += 2.0

                val enriched = place.copy(distanceKm = distKm)
                enriched to score
            }.sortedByDescending { it.second }

            // Deduplicate within 120 m with overlapping normalized names
            val kept = mutableListOf<PlaceResult>()
            for ((place, _) in scored) {
                val pNorm = normalizeText(place.name)
                val isDup = kept.any { existing ->
                    val eNorm = normalizeText(existing.name)
                    val namesSimilar = pNorm == eNorm || pNorm.contains(eNorm) || eNorm.contains(pNorm)
                    namesSimilar && GeoUtils.haversineMeters(existing.point, place.point) < DEDUP_DISTANCE_METERS
                }
                if (!isDup) {
                    kept.add(place)
                }
                if (kept.size >= limit) break
            }
            return kept
        }
    }

    suspend fun search(
        query: String,
        biasLocation: LatLngPoint? = null,
        limit: Int = 10,
    ): List<PlaceResult> = coroutineScope {
        val q = query.trim()
        if (q.length < 2) return@coroutineScope emptyList()

        val nominatimDeferred = async(Dispatchers.IO) { searchNominatim(q, biasLocation, limit = 10) }
        val photonDeferred = async(Dispatchers.IO) { searchPhoton(q, biasLocation, limit = 10) }

        val nomResults = nominatimDeferred.await()
        val phResults = photonDeferred.await()

        val combined = mutableListOf<PlaceResult>()
        combined.addAll(nomResults)
        combined.addAll(phResults)

        // If Greece-restricted Nominatim returned sparse hits, run a quick global fallback
        if (combined.size < 3 && biasLocation != null && isInsideGreece(biasLocation)) {
            combined.addAll(withContext(Dispatchers.IO) { searchNominatim(q, null, limit = 8, forceGlobal = true) })
        }

        rankAndDeduplicate(q, combined, biasLocation, limit)
    }

    suspend fun reverseGeocode(point: LatLngPoint): PlaceResult? = withContext(Dispatchers.IO) {
        val url = "https://photon.komoot.io/reverse?lat=${point.lat}&lon=${point.lon}"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                parsePhoton(body).firstOrNull()?.copy(point = point)
            }
        }.getOrNull() ?: PlaceResult(
            id = "pin_${point.lat}_${point.lon}",
            name = "Επιλεγμένο σημείο",
            subtitle = "%.5f, %.5f".format(Locale.US, point.lat, point.lon),
            point = point,
        )
    }

    private fun searchPhoton(query: String, bias: LatLngPoint?, limit: Int): List<PlaceResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val biasParam = if (bias != null) {
            "&lat=${bias.lat}&lon=${bias.lon}&location_bias_scale=0.5"
        } else {
            ""
        }
        val url = "https://photon.komoot.io/api/?q=$encoded&limit=$limit$biasParam"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parsePhoton(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    private fun searchNominatim(
        query: String,
        bias: LatLngPoint?,
        limit: Int,
        forceGlobal: Boolean = false,
    ): List<PlaceResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val regionParams = if (!forceGlobal && bias != null && isInsideGreece(bias)) {
            val vbMinLon = "%.4f".format(Locale.US, bias.lon - 0.45)
            val vbMaxLat = "%.4f".format(Locale.US, bias.lat + 0.45)
            val vbMaxLon = "%.4f".format(Locale.US, bias.lon + 0.45)
            val vbMinLat = "%.4f".format(Locale.US, bias.lat - 0.45)
            "&countrycodes=gr&viewbox=$vbMinLon,$vbMaxLat,$vbMaxLon,$vbMinLat"
        } else {
            ""
        }
        val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&accept-language=el,en&limit=$limit$regionParams"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseNominatim(resp.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseNominatim(body: String): List<PlaceResult> {
        val arr = json.parseToJsonElement(body).jsonArray
        return arr.mapNotNull { elem ->
            val obj = elem.jsonObject
            val lat = obj["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = obj["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
            val display = obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val addr = obj["address"]?.jsonObject

            val road = addr?.get("road")?.jsonPrimitive?.contentOrNull
            val houseNum = addr?.get("house_number")?.jsonPrimitive?.contentOrNull
            val rawName = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val name = when {
                rawName != null && houseNum != null && rawName == road -> "$road $houseNum"
                rawName != null -> rawName
                road != null && houseNum != null -> "$road $houseNum"
                road != null -> road
                else -> display.split(",").firstOrNull()?.trim() ?: display
            }

            val subtitleParts = listOfNotNull(
                addr?.get("suburb")?.jsonPrimitive?.contentOrNull
                    ?: addr?.get("neighbourhood")?.jsonPrimitive?.contentOrNull
                    ?: addr?.get("quarter")?.jsonPrimitive?.contentOrNull,
                addr?.get("municipality")?.jsonPrimitive?.contentOrNull
                    ?: addr?.get("city_district")?.jsonPrimitive?.contentOrNull,
                addr?.get("city")?.jsonPrimitive?.contentOrNull
                    ?: addr?.get("town")?.jsonPrimitive?.contentOrNull
                    ?: addr?.get("village")?.jsonPrimitive?.contentOrNull,
                addr?.get("state")?.jsonPrimitive?.contentOrNull?.takeIf { !it.contains("Αποκεντρωμένη") },
            ).filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }.distinct()

            PlaceResult(
                id = "nom_${obj["place_id"]?.jsonPrimitive?.contentOrNull ?: "${lat}_$lon"}",
                name = name,
                subtitle = subtitleParts.take(3).joinToString(", "),
                point = LatLngPoint(lat, lon),
                category = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }
    }

    internal fun parsePhoton(body: String): List<PlaceResult> {
        val features = json.parseToJsonElement(body).jsonObject["features"]?.jsonArray ?: return emptyList()
        return features.mapNotNull { elem ->
            val obj = elem.jsonObject
            val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
            val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
            if (coords.size < 2) return@mapNotNull null
            val lon = coords[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
            val lat = coords[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null

            val rawName = props["name"]?.jsonPrimitive?.contentOrNull
            val street = props["street"]?.jsonPrimitive?.contentOrNull
            val houseNum = props["housenumber"]?.jsonPrimitive?.contentOrNull
            val name = when {
                rawName != null -> rawName
                street != null && houseNum != null -> "$street $houseNum"
                street != null -> street
                else -> return@mapNotNull null
            }
            val subtitleParts = listOfNotNull(
                street?.takeIf { it != name }?.let { if (houseNum != null) "$it $houseNum" else it },
                props["district"]?.jsonPrimitive?.contentOrNull,
                props["city"]?.jsonPrimitive?.contentOrNull ?: props["town"]?.jsonPrimitive?.contentOrNull,
                props["country"]?.jsonPrimitive?.contentOrNull,
            ).distinct()
            val osmId = props["osm_id"]?.jsonPrimitive?.contentOrNull ?: "${lat}_$lon"
            PlaceResult(
                id = "ph_$osmId",
                name = name,
                subtitle = subtitleParts.joinToString(", "),
                point = LatLngPoint(lat, lon),
                category = props["osm_value"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
        }
    }
}

fun PlaceResult.formattedDistance(): String? = distanceKm?.let { km ->
    if (km < 1.0) "${(km * 1000).roundToInt()} μ"
    else if (km < 10.0) "%.1f χλμ".format(km)
    else "${km.roundToInt()} χλμ"
}
