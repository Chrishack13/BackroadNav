package gr.chrishack.backroadnav.model

import kotlinx.serialization.Serializable

@Serializable
data class PlaceResult(
    val id: String,
    val name: String,
    val subtitle: String = "",
    val point: LatLngPoint,
    val category: String = "",
    val distanceKm: Double? = null,
)

@Serializable
enum class MapThemeStyle(val labelEl: String, val styleUrl: String) {
    LIBERTY("Ημέρας (Liberty)", "https://tiles.openfreemap.org/styles/liberty"),
    BRIGHT("Φωτεινός (Bright)", "https://tiles.openfreemap.org/styles/bright"),
    DARK("Νύχτας (Dark)", "https://tiles.openfreemap.org/styles/dark"),
}

@Serializable
enum class VoiceLanguage(val code: String, val valhallaLang: String, val labelEl: String) {
    GREEK("el-GR", "el-GR", "Ελληνικά"),
    ENGLISH("en-US", "en-US", "English"),
}
