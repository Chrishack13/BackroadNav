package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.model.LatLngPoint
import gr.chrishack.backroadnav.routing.Polyline6Decoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Polyline6DecoderTest {
    @Test
    fun roundTripAthensAndNegativeCoordinates() {
        val original = listOf(
            LatLngPoint(37.975500, 23.734800),
            LatLngPoint(37.983810, 23.727539),
            LatLngPoint(37.991234, 23.731567),
            LatLngPoint(-12.345678, -45.678901),
        )
        val encoded = Polyline6Decoder.encode(original)
        val decoded = Polyline6Decoder.decode(encoded)

        assertEquals(original.size, decoded.size)
        for (i in original.indices) {
            assertEquals(original[i].lat, decoded[i].lat, 1e-6)
            assertEquals(original[i].lon, decoded[i].lon, 1e-6)
        }
    }

    @Test
    fun emptyStringReturnsEmptyList() {
        assertTrue(Polyline6Decoder.decode("").isEmpty())
    }
}
