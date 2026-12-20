package gr.chrishack.backroadnav.data

import gr.chrishack.backroadnav.model.LatLngPoint
import gr.chrishack.backroadnav.model.PlaceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 100% Free geocoding using Photon (primary, fast autocomplete biased to map center)
 * with automatic Nominatim fallback, plus reverse geocoding for long-pressed pins.
 */
class GeocodingClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val USER_AGENT = "BackroadNav/1.0 (+https://github.com/Chrishack13/BackroadNav)"
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    suspend fun search(
        query: String,
        biasLocation: LatLngPoint? = null,
        limit: Int = 8,
    ): List<PlaceResult> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()

        val photonResults = searchPhoton(q, biasLocation, limit)
        if (photonResults.isNotEmpty()) return@withContext photonResults
        searchNominatim(q, limit)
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
            subtitle = "%.5f, %.5f".format(java.util.Locale.US, point.lat, point.lon),
            point = point,
        )
    }

    private fun searchPhoton(query: String, bias: LatLngPoint?, limit: Int): List<PlaceResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val biasParam = if (bias != null) "&lat=${bias.lat}&lon=${bias.lon}" else ""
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

    private fun searchNominatim(query: String, limit: Int): List<PlaceResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?q=$encoded&format=json&addressdetails=1&accept-language=el,en&limit=$limit"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        return runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
                arr.mapNotNull { elem ->
                    val obj = elem.jsonObject
                    val lat = obj["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                    val lon = obj["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: return@mapNotNull null
                    val display = obj["display_name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val parts = display.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: parts.firstOrNull() ?: display
                    val subtitle = parts.drop(1).take(3).joinToString(", ")
                    PlaceResult(
                        id = "nom_${obj["place_id"]?.jsonPrimitive?.contentOrNull ?: "${lat}_$lon"}",
                        name = name,
                        subtitle = subtitle,
                        point = LatLngPoint(lat, lon),
                        category = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun parsePhoton(body: String): List<PlaceResult> {
        val features = json.parseToJsonElement(body).jsonObject["features"]?.jsonArray ?: return emptyList()
        return features.mapNotNull { elem ->
            val obj = elem.jsonObject
            val props = obj["properties"]?.jsonObject ?: return@mapNotNull null
            val coords = obj["geometry"]?.jsonObject?.get("coordinates")?.jsonArray ?: return@mapNotNull null
            if (coords.size < 2) return@mapNotNull null
            val lon = coords[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
            val lat = coords[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null

            val name = props["name"]?.jsonPrimitive?.contentOrNull
                ?: props["street"]?.jsonPrimitive?.contentOrNull
                ?: return@mapNotNull null
            val subtitleParts = listOfNotNull(
                props["street"]?.jsonPrimitive?.contentOrNull?.takeIf { it != name },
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
