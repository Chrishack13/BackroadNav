package gr.chrishack.backroadnav.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import gr.chrishack.backroadnav.model.GeoUtils
import gr.chrishack.backroadnav.model.LatLngPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class LocationFix(
    val point: LatLngPoint,
    val speedKmh: Double,
    val bearingDeg: Float,
    val accuracyMeters: Float,
    val timestampMs: Long,
    val isSimulated: Boolean = false,
)

/**
 * Pure Android LocationManager tracker (GPS + Network best-location fusion)
 * with ZERO Google Play Services dependency — works on every Android & de-Googled phone.
 */
class LocationTracker(context: Context) {
    private val locationManager = context.applicationContext
        .getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private val _location = MutableStateFlow<LocationFix?>(null)
    val location: StateFlow<LocationFix?> = _location.asStateFlow()

    private var active = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            val prev = _location.value
            if (prev != null && !prev.isSimulated) {
                val ageDiff = loc.time - prev.timestampMs
                if (ageDiff < 4000L && loc.accuracy > prev.accuracyMeters * 2.2f) {
                    return
                }
            }
            val bearing = if (loc.hasBearing() && loc.speed > 0.8f) {
                loc.bearing
            } else if (prev != null && GeoUtils.haversineMeters(prev.point, LatLngPoint(loc.latitude, loc.longitude)) > 4.0) {
                GeoUtils.bearingDegrees(prev.point, LatLngPoint(loc.latitude, loc.longitude)).toFloat()
            } else {
                prev?.bearingDeg ?: 0f
            }
            _location.value = LocationFix(
                point = LatLngPoint(loc.latitude, loc.longitude),
                speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6).coerceAtLeast(0.0) else 0.0,
                bearingDeg = bearing,
                accuracyMeters = loc.accuracy,
                timestampMs = loc.time,
                isSimulated = false,
            )
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (active) return
        active = true
        runCatching {
            val lastGps = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            val lastNet = locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            val best = listOfNotNull(lastGps, lastNet).maxByOrNull { it.time }
            if (best != null) listener.onLocationChanged(best)

            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    750L,
                    2f,
                    listener,
                    Looper.getMainLooper(),
                )
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    2000L,
                    10f,
                    listener,
                    Looper.getMainLooper(),
                )
            }
        }
    }

    fun stop() {
        if (!active) return
        active = false
        runCatching { locationManager.removeUpdates(listener) }
    }
}

/**
 * Smooth GPS simulator that drives along any calculated polyline so users can immediately
 * test 3D navigation, voice turns, road-signal alerts, and dynamic traffic rerouting.
 */
class SimulatedGpsDriver {
    private var job: Job? = null

    fun start(
        scope: CoroutineScope,
        routeShape: List<LatLngPoint>,
        baseSpeedKmh: Double = 46.0,
        speedMultiplier: Double = 1.5,
        onFix: (LocationFix) -> Unit,
        onFinished: () -> Unit,
    ) {
        stop()
        if (routeShape.size < 2) return
        val cumDist = GeoUtils.cumulativeDistancesMeters(routeShape)
        val totalDist = cumDist.last()

        job = scope.launch {
            var traveled = 0.0
            var segIdx = 0
            val tickMs = 250L
            while (traveled < totalDist) {
                while (segIdx < routeShape.lastIndex - 1 && cumDist[segIdx + 1] < traveled) {
                    segIdx++
                }
                val segStart = cumDist[segIdx]
                val segEnd = cumDist[segIdx + 1]
                val segLen = (segEnd - segStart).coerceAtLeast(0.01)
                val t = ((traveled - segStart) / segLen).coerceIn(0.0, 1.0)
                val a = routeShape[segIdx]
                val b = routeShape[segIdx + 1]
                val pos = LatLngPoint(
                    lat = a.lat + (b.lat - a.lat) * t,
                    lon = a.lon + (b.lon - a.lon) * t,
                )
                val bearing = GeoUtils.bearingDegrees(a, b).toFloat()
                onFix(
                    LocationFix(
                        point = pos,
                        speedKmh = baseSpeedKmh,
                        bearingDeg = bearing,
                        accuracyMeters = 3.0f,
                        timestampMs = System.currentTimeMillis(),
                        isSimulated = true,
                    )
                )
                delay(tickMs)
                val metersPerTick = (baseSpeedKmh / 3.6) * speedMultiplier * (tickMs / 1000.0)
                traveled += metersPerTick
            }
            val finalPt = routeShape.last()
            val prevPt = routeShape[routeShape.lastIndex - 1]
            onFix(
                LocationFix(
                    point = finalPt,
                    speedKmh = 0.0,
                    bearingDeg = GeoUtils.bearingDegrees(prevPt, finalPt).toFloat(),
                    accuracyMeters = 3.0f,
                    timestampMs = System.currentTimeMillis(),
                    isSimulated = true,
                )
            )
            onFinished()
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
