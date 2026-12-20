package gr.chrishack.backroadnav.myspoti

/**
 * Pure JVM package/service filter guaranteeing BackroadNav's music plugin connects
 * EXCLUSIVELY to MySpoti / Orpheon (never Spotify, YouTube Music, or any other player).
 */
object MySpotiFilter {
    const val PLAYBACK_SERVICE_CLASS = "app.myspoti.host.android.PlaybackService"
    const val ACTION_LIKE = "like"
    const val ACTION_SHUFFLE = "shuffle"
    const val ORPHEON_GITHUB_URL = "https://github.com/kota-zo/Orpheon"

    val KNOWN_PACKAGES: List<String> = listOf(
        "app.myspoti",
        "app.myspoti.stable",
        "app.myspoti.beta",
        "app.myspoti.dev",
        "app.orpheon",
        "app.orpheon.beta",
        "app.orpheon.dev",
    )

    /** Returns true ONLY for authentic MySpoti / Orpheon packages. */
    fun isAllowedPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return packageName in KNOWN_PACKAGES ||
            packageName.startsWith("app.myspoti.") ||
            packageName.startsWith("app.orpheon.")
    }

    /** Returns true ONLY when both package and MediaBrowserService class match MySpoti / Orpheon. */
    fun isAllowedService(packageName: String?, serviceClassName: String?): Boolean {
        return isAllowedPackage(packageName) && serviceClassName == PLAYBACK_SERVICE_CLASS
    }
}
