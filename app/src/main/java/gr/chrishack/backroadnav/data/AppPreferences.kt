package gr.chrishack.backroadnav.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import gr.chrishack.backroadnav.model.*
import gr.chrishack.backroadnav.rally.RallyAggressionMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "backroadnav_prefs")

data class UserSettings(
    val tomTomApiKey: String = "",
    val valhallaEndpoint: String = DEFAULT_VALHALLA_ENDPOINT,
    val selectedProfile: RoutingProfile = RoutingProfile.SIDE_STREETS,
    val tuning: RoutingTuning = RoutingTuning(),
    val layers: LayerVisibility = LayerVisibility(),
    val mapTheme: MapThemeStyle = MapThemeStyle.DARK,
    val voiceLanguage: VoiceLanguage = VoiceLanguage.GREEK,
    val voiceMuted: Boolean = false,
    val trafficDemoMode: Boolean = false,
    val showMySpotiOverlay: Boolean = true,
    val rallyModeEnabled: Boolean = false,
    val rallyAggression: RallyAggressionMode = RallyAggressionMode.SPORT,
    val rallyCalloutLeadSec: Float = 4.2f,
    val rallyDisclaimerAccepted: Boolean = false,
    val savedPlaces: List<PlaceResult> = emptyList(),
    val recentPlaces: List<PlaceResult> = emptyList(),
    val homePlace: PlaceResult? = null,
    val workPlace: PlaceResult? = null,
) {
    companion object {
        const val DEFAULT_VALHALLA_ENDPOINT = "https://valhalla1.openstreetmap.de/route"
    }
}

class AppPreferences(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val TOMTOM_KEY = stringPreferencesKey("tomtom_api_key")
        val VALHALLA_URL = stringPreferencesKey("valhalla_endpoint")
        val PROFILE = stringPreferencesKey("selected_profile")
        val TUNING = stringPreferencesKey("routing_tuning")
        val LAYERS = stringPreferencesKey("layer_visibility")
        val MAP_THEME = stringPreferencesKey("map_theme")
        val VOICE_LANG = stringPreferencesKey("voice_language")
        val VOICE_MUTED = booleanPreferencesKey("voice_muted")
        val TRAFFIC_DEMO = booleanPreferencesKey("traffic_demo_mode")
        val SHOW_MYSPOTI = booleanPreferencesKey("show_myspoti_overlay")
        val RALLY_MODE = booleanPreferencesKey("rally_mode_enabled")
        val RALLY_AGGRESSION = stringPreferencesKey("rally_aggression")
        val RALLY_LEAD_SEC = androidx.datastore.preferences.core.floatPreferencesKey("rally_callout_lead_sec")
        val RALLY_DISCLAIMER = booleanPreferencesKey("rally_disclaimer_accepted")
        val SAVED_PLACES = stringPreferencesKey("saved_places")
        val RECENT_PLACES = stringPreferencesKey("recent_places")
        val HOME_PLACE = stringPreferencesKey("home_place")
        val WORK_PLACE = stringPreferencesKey("work_place")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            tomTomApiKey = prefs[Keys.TOMTOM_KEY].orEmpty(),
            valhallaEndpoint = prefs[Keys.VALHALLA_URL]
                ?.takeIf { it.isNotBlank() }
                ?: UserSettings.DEFAULT_VALHALLA_ENDPOINT,
            selectedProfile = prefs[Keys.PROFILE]
                ?.let { runCatching { RoutingProfile.valueOf(it) }.getOrNull() }
                ?: RoutingProfile.SIDE_STREETS,
            tuning = prefs[Keys.TUNING]
                ?.let { runCatching { json.decodeFromString<RoutingTuning>(it) }.getOrNull() }
                ?: RoutingTuning(),
            layers = prefs[Keys.LAYERS]
                ?.let { runCatching { json.decodeFromString<LayerVisibility>(it) }.getOrNull() }
                ?: LayerVisibility(),
            mapTheme = prefs[Keys.MAP_THEME]
                ?.let { runCatching { MapThemeStyle.valueOf(it) }.getOrNull() }
                ?: MapThemeStyle.DARK,
            voiceLanguage = prefs[Keys.VOICE_LANG]
                ?.let { runCatching { VoiceLanguage.valueOf(it) }.getOrNull() }
                ?: VoiceLanguage.GREEK,
            voiceMuted = prefs[Keys.VOICE_MUTED] ?: false,
            trafficDemoMode = prefs[Keys.TRAFFIC_DEMO] ?: false,
            showMySpotiOverlay = prefs[Keys.SHOW_MYSPOTI] ?: true,
            rallyModeEnabled = prefs[Keys.RALLY_MODE] ?: false,
            rallyAggression = prefs[Keys.RALLY_AGGRESSION]
                ?.let { runCatching { RallyAggressionMode.valueOf(it) }.getOrNull() }
                ?: RallyAggressionMode.SPORT,
            rallyCalloutLeadSec = (prefs[Keys.RALLY_LEAD_SEC] ?: 4.2f).coerceIn(2.5f, 6.5f),
            rallyDisclaimerAccepted = prefs[Keys.RALLY_DISCLAIMER] ?: false,
            savedPlaces = prefs[Keys.SAVED_PLACES]
                ?.let { runCatching { json.decodeFromString<List<PlaceResult>>(it) }.getOrNull() }
                ?: emptyList(),
            recentPlaces = prefs[Keys.RECENT_PLACES]
                ?.let { runCatching { json.decodeFromString<List<PlaceResult>>(it) }.getOrNull() }
                ?: emptyList(),
            homePlace = prefs[Keys.HOME_PLACE]
                ?.let { runCatching { json.decodeFromString<PlaceResult>(it) }.getOrNull() },
            workPlace = prefs[Keys.WORK_PLACE]
                ?.let { runCatching { json.decodeFromString<PlaceResult>(it) }.getOrNull() },
        )
    }

    suspend fun setTomTomApiKey(key: String) {
        context.dataStore.edit { it[Keys.TOMTOM_KEY] = key.trim() }
    }

    suspend fun setValhallaEndpoint(url: String) {
        val cleaned = url.trim().ifBlank { UserSettings.DEFAULT_VALHALLA_ENDPOINT }
        context.dataStore.edit { it[Keys.VALHALLA_URL] = cleaned }
    }

    suspend fun setSelectedProfile(profile: RoutingProfile) {
        context.dataStore.edit { it[Keys.PROFILE] = profile.name }
    }

    suspend fun setTuning(tuning: RoutingTuning) {
        context.dataStore.edit { it[Keys.TUNING] = json.encodeToString(tuning) }
    }

    suspend fun setLayers(layers: LayerVisibility) {
        context.dataStore.edit { it[Keys.LAYERS] = json.encodeToString(layers) }
    }

    suspend fun setMapTheme(theme: MapThemeStyle) {
        context.dataStore.edit { it[Keys.MAP_THEME] = theme.name }
    }

    suspend fun setVoiceLanguage(lang: VoiceLanguage) {
        context.dataStore.edit { it[Keys.VOICE_LANG] = lang.name }
    }

    suspend fun setVoiceMuted(muted: Boolean) {
        context.dataStore.edit { it[Keys.VOICE_MUTED] = muted }
    }

    suspend fun setTrafficDemoMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.TRAFFIC_DEMO] = enabled }
    }

    suspend fun setShowMySpotiOverlay(show: Boolean) {
        context.dataStore.edit { it[Keys.SHOW_MYSPOTI] = show }
    }

    suspend fun setRallyModeEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.RALLY_MODE] = enabled }
    }

    suspend fun setRallyAggression(mode: RallyAggressionMode) {
        context.dataStore.edit { it[Keys.RALLY_AGGRESSION] = mode.name }
    }

    suspend fun setRallyCalloutLeadSec(sec: Float) {
        context.dataStore.edit { it[Keys.RALLY_LEAD_SEC] = sec.coerceIn(2.5f, 6.5f) }
    }

    suspend fun setRallyDisclaimerAccepted(accepted: Boolean) {
        context.dataStore.edit { it[Keys.RALLY_DISCLAIMER] = accepted }
    }

    suspend fun addRecentPlace(place: PlaceResult) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.RECENT_PLACES]
                ?.let { runCatching { json.decodeFromString<List<PlaceResult>>(it) }.getOrNull() }
                .orEmpty()
            val updated = (listOf(place) + current.filterNot { it.id == place.id || (it.name == place.name && it.subtitle == place.subtitle) })
                .take(12)
            prefs[Keys.RECENT_PLACES] = json.encodeToString(updated)
        }
    }

    suspend fun toggleSavedPlace(place: PlaceResult) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SAVED_PLACES]
                ?.let { runCatching { json.decodeFromString<List<PlaceResult>>(it) }.getOrNull() }
                .orEmpty()
            val exists = current.any { it.id == place.id }
            val updated = if (exists) current.filterNot { it.id == place.id } else listOf(place) + current
            prefs[Keys.SAVED_PLACES] = json.encodeToString(updated.take(30))
        }
    }

    suspend fun setHomePlace(place: PlaceResult?) {
        context.dataStore.edit { prefs ->
            if (place == null) prefs.remove(Keys.HOME_PLACE)
            else prefs[Keys.HOME_PLACE] = json.encodeToString(place)
        }
    }

    suspend fun setWorkPlace(place: PlaceResult?) {
        context.dataStore.edit { prefs ->
            if (place == null) prefs.remove(Keys.WORK_PLACE)
            else prefs[Keys.WORK_PLACE] = json.encodeToString(place)
        }
    }
}
