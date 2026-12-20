package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.data.GeocodingClient
import gr.chrishack.backroadnav.model.LatLngPoint
import gr.chrishack.backroadnav.model.PlaceResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeocodingRankingTest {
    @Test
    fun stripsGreekAccentsForMatching() {
        assertEquals("αθηνα", GeocodingClient.normalizeText("Αθήνα"))
        assertEquals("παρνηθα", GeocodingClient.normalizeText("Πάρνηθα"))
        assertEquals("κωνσταντινουπολεωσ", GeocodingClient.normalizeText("Κωνσταντινουπόλεως"))
    }

    @Test
    fun ranksGreekLocalResultAboveDistantForeignMatchAndDeduplicates() {
        val athensCenter = LatLngPoint(37.9838, 23.7275)
        val candidates = listOf(
            PlaceResult(
                id = "foreign_1",
                name = "Athens",
                subtitle = "Georgia, USA",
                point = LatLngPoint(33.9519, -83.3576),
            ),
            PlaceResult(
                id = "nom_gr",
                name = "Αθήνα",
                subtitle = "Αττική, Ελλάδα",
                point = LatLngPoint(37.9838, 23.7275),
                category = "city",
            ),
            PlaceResult(
                id = "ph_dup",
                name = "Αθηνα",
                subtitle = "Greece",
                point = LatLngPoint(37.9840, 23.7277), // ~28m away -> duplicate!
                category = "city",
            ),
        )

        val ranked = GeocodingClient.rankAndDeduplicate("αθηνα", candidates, biasLocation = athensCenter)
        assertEquals(2, ranked.size) // Photon duplicate collapsed with Nominatim
        assertEquals("nom_gr", ranked.first().id)
        assertTrue(ranked.first().distanceKm!! < 0.5)
    }
}
