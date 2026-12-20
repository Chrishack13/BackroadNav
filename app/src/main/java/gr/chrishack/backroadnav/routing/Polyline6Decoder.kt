package gr.chrishack.backroadnav.routing

import gr.chrishack.backroadnav.model.LatLngPoint
import kotlin.math.roundToLong

/**
 * Valhalla precision-6 (1e6) encoded polyline decoder & encoder.
 */
object Polyline6Decoder {
    private const val FACTOR = 1_000_000.0

    fun decode(encoded: String): List<LatLngPoint> {
        val points = ArrayList<LatLngPoint>(encoded.length / 4 + 1)
        var index = 0
        var lat = 0L
        var lon = 0L
        val len = encoded.length

        while (index < len) {
            var shift = 0
            var result = 0L
            var b: Int
            do {
                if (index >= len) break
                b = encoded[index++].code - 63
                result = result or ((b and 0x1F).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLat = if ((result and 1L) != 0L) (result shr 1).inv() else result shr 1
            lat += dLat

            shift = 0
            result = 0L
            do {
                if (index >= len) break
                b = encoded[index++].code - 63
                result = result or ((b and 0x1F).toLong() shl shift)
                shift += 5
            } while (b >= 0x20)
            val dLon = if ((result and 1L) != 0L) (result shr 1).inv() else result shr 1
            lon += dLon

            points.add(LatLngPoint(lat / FACTOR, lon / FACTOR))
        }
        return points
    }

    fun encode(points: List<LatLngPoint>): String {
        val sb = StringBuilder(points.size * 8)
        var prevLat = 0L
        var prevLon = 0L
        for (p in points) {
            val lat = (p.lat * FACTOR).roundToLong()
            val lon = (p.lon * FACTOR).roundToLong()
            encodeValue(lat - prevLat, sb)
            encodeValue(lon - prevLon, sb)
            prevLat = lat
            prevLon = lon
        }
        return sb.toString()
    }

    private fun encodeValue(value: Long, sb: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else (value shl 1)
        while (v >= 0x20) {
            sb.append((((0x20L or (v and 0x1FL)) + 63L)).toInt().toChar())
            v = v shr 5
        }
        sb.append((v + 63L).toInt().toChar())
    }
}
