package gr.chrishack.backroadnav

import android.app.Application
import org.maplibre.android.MapLibre

class BackroadNavApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
    }
}
