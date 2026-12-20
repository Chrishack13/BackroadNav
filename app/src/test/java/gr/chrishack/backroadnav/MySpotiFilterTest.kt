package gr.chrishack.backroadnav

import gr.chrishack.backroadnav.myspoti.MySpotiFilter
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MySpotiFilterTest {
    @Test
    fun acceptsOnlyMySpotiAndOrpheonPackages() {
        assertTrue(MySpotiFilter.isAllowedPackage("app.myspoti"))
        assertTrue(MySpotiFilter.isAllowedPackage("app.myspoti.stable"))
        assertTrue(MySpotiFilter.isAllowedPackage("app.myspoti.beta"))
        assertTrue(MySpotiFilter.isAllowedPackage("app.orpheon"))
        assertTrue(MySpotiFilter.isAllowedPackage("app.orpheon.beta"))

        assertFalse(MySpotiFilter.isAllowedPackage("com.spotify.music"))
        assertFalse(MySpotiFilter.isAllowedPackage("com.google.android.apps.youtube.music"))
        assertFalse(MySpotiFilter.isAllowedPackage("com.apple.android.music"))
        assertFalse(MySpotiFilter.isAllowedPackage("com.example.fakemyspoti"))
        assertFalse(MySpotiFilter.isAllowedPackage(null))
    }

    @Test
    fun requiresExactPlaybackServiceClassName() {
        assertTrue(MySpotiFilter.isAllowedService("app.myspoti", MySpotiFilter.PLAYBACK_SERVICE_CLASS))
        assertTrue(MySpotiFilter.isAllowedService("app.orpheon.beta", MySpotiFilter.PLAYBACK_SERVICE_CLASS))
        assertFalse(MySpotiFilter.isAllowedService("app.myspoti", "com.other.FakeService"))
        assertFalse(MySpotiFilter.isAllowedService("com.spotify.music", MySpotiFilter.PLAYBACK_SERVICE_CLASS))
    }
}
