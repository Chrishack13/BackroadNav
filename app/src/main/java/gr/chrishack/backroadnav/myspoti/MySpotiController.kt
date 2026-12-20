package gr.chrishack.backroadnav.myspoti

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaControllerCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MySpotiConnectionStatus {
    NOT_INSTALLED,
    INSTALLED_IDLE,
    CONNECTING,
    CONNECTED,
}

data class MySpotiQueueItem(
    val id: Long,
    val title: String,
    val artist: String,
)

data class MySpotiState(
    val status: MySpotiConnectionStatus = MySpotiConnectionStatus.NOT_INSTALLED,
    val installedPackage: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val artworkBitmap: Bitmap? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isLiked: Boolean = false,
    val isShuffle: Boolean = false,
    val queue: List<MySpotiQueueItem> = emptyList(),
    val activeQueueId: Long = -1L,
    val lastError: String? = null,
) {
    val hasTrack: Boolean get() = title.isNotBlank()
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Direct MediaBrowserCompat / MediaControllerCompat client that binds EXCLUSIVELY
 * to MySpoti / Orpheon's exported `app.myspoti.host.android.PlaybackService`.
 * Requires ZERO NotificationListener or overlay permissions.
 */
class MySpotiController(private val context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(MySpotiState())
    val state: StateFlow<MySpotiState> = _state.asStateFlow()

    private var browser: MediaBrowserCompat? = null
    private var controller: MediaControllerCompat? = null
    private var tickerJob: Job? = null
    private var lastPlaybackPositionMs = 0L
    private var lastPlaybackElapsedMs = 0L
    private var lastPlaybackSpeed = 0f

    private val controllerCallback = object : MediaControllerCompat.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackStateCompat?) {
            applyPlaybackState(state)
        }

        override fun onMetadataChanged(metadata: MediaMetadataCompat?) {
            applyMetadata(metadata)
        }

        override fun onQueueChanged(queue: MutableList<android.support.v4.media.session.MediaSessionCompat.QueueItem>?) {
            applyQueue(queue)
        }

        override fun onShuffleModeChanged(shuffleMode: Int) {
            _state.update {
                it.copy(isShuffle = shuffleMode != PlaybackStateCompat.SHUFFLE_MODE_NONE)
            }
        }

        override fun onSessionDestroyed() {
            Log.d(TAG, "MySpoti session destroyed")
            disconnectInternal(keepInstalledStatus = true)
        }
    }

    fun startOrReconnect() {
        val detectedPkg = detectInstalledMySpotiPackage()
        if (detectedPkg == null) {
            disconnectInternal(keepInstalledStatus = false)
            _state.value = MySpotiState(
                status = MySpotiConnectionStatus.NOT_INSTALLED,
                installedPackage = null,
            )
            return
        }

        if (browser?.isConnected == true && _state.value.installedPackage == detectedPkg) {
            return
        }

        disconnectInternal(keepInstalledStatus = true)
        _state.update {
            it.copy(
                status = MySpotiConnectionStatus.CONNECTING,
                installedPackage = detectedPkg,
                lastError = null,
            )
        }

        val component = ComponentName(detectedPkg, MySpotiFilter.PLAYBACK_SERVICE_CLASS)
        val newBrowser = MediaBrowserCompat(
            appContext,
            component,
            object : MediaBrowserCompat.ConnectionCallback() {
                override fun onConnected() {
                    val activeBrowser = browser ?: return
                    if (!activeBrowser.isConnected) return
                    runCatching {
                        val mc = MediaControllerCompat(appContext, activeBrowser.sessionToken)
                        controller = mc
                        mc.registerCallback(controllerCallback)
                        _state.update {
                            it.copy(
                                status = MySpotiConnectionStatus.CONNECTED,
                                installedPackage = detectedPkg,
                                lastError = null,
                            )
                        }
                        applyMetadata(mc.metadata)
                        applyPlaybackState(mc.playbackState)
                        applyQueue(mc.queue)
                        startTicker()
                    }.onFailure { err ->
                        Log.w(TAG, "Failed attaching MediaController: ${err.message}")
                        _state.update {
                            it.copy(
                                status = MySpotiConnectionStatus.INSTALLED_IDLE,
                                installedPackage = detectedPkg,
                                lastError = err.message,
                            )
                        }
                    }
                }

                override fun onConnectionSuspended() {
                    _state.update {
                        it.copy(status = MySpotiConnectionStatus.INSTALLED_IDLE, isPlaying = false)
                    }
                }

                override fun onConnectionFailed() {
                    _state.update {
                        it.copy(
                            status = MySpotiConnectionStatus.INSTALLED_IDLE,
                            installedPackage = detectedPkg,
                        )
                    }
                }
            },
            null,
        )
        browser = newBrowser
        runCatching { newBrowser.connect() }.onFailure { err ->
            Log.w(TAG, "MediaBrowser connect error: ${err.message}")
            _state.update {
                it.copy(
                    status = MySpotiConnectionStatus.INSTALLED_IDLE,
                    installedPackage = detectedPkg,
                    lastError = err.message,
                )
            }
        }
    }

    fun release() {
        disconnectInternal(keepInstalledStatus = false)
        scope.cancel()
    }

    private fun disconnectInternal(keepInstalledStatus: Boolean) {
        tickerJob?.cancel()
        tickerJob = null
        runCatching { controller?.unregisterCallback(controllerCallback) }
        controller = null
        runCatching {
            if (browser?.isConnected == true) browser?.disconnect()
        }
        browser = null
        if (keepInstalledStatus) {
            _state.update {
                it.copy(
                    status = if (it.installedPackage != null) {
                        MySpotiConnectionStatus.INSTALLED_IDLE
                    } else {
                        MySpotiConnectionStatus.NOT_INSTALLED
                    },
                    isPlaying = false,
                    isBuffering = false,
                )
            }
        }
    }

    private fun detectInstalledMySpotiPackage(): String? {
        val pm = appContext.packageManager
        // 1. Dynamic MediaBrowserService query strictly filtered to MySpoti/Orpheon
        val intent = Intent("android.media.browse.MediaBrowserService")
        val services = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, 0)
            }
        }.getOrDefault(emptyList())

        for (ri in services) {
            val svc = ri.serviceInfo ?: continue
            if (MySpotiFilter.isAllowedService(svc.packageName, svc.name)) {
                return svc.packageName
            }
        }

        // 2. Direct whitelist probe fallback
        for (pkg in MySpotiFilter.KNOWN_PACKAGES) {
            val found = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(pkg, 0)
                }
            }.isSuccess
            if (found) return pkg
        }
        return null
    }

    private fun applyMetadata(metadata: MediaMetadataCompat?) {
        if (metadata == null) return
        val title = metadata.getString(MediaMetadataCompat.METADATA_KEY_TITLE).orEmpty()
        val artist = metadata.getString(MediaMetadataCompat.METADATA_KEY_ARTIST).orEmpty()
        val album = metadata.getString(MediaMetadataCompat.METADATA_KEY_ALBUM).orEmpty()
        val duration = metadata.getLong(MediaMetadataCompat.METADATA_KEY_DURATION).coerceAtLeast(0L)
        val art = metadata.getBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART)
            ?: metadata.getBitmap(MediaMetadataCompat.METADATA_KEY_ART)
        _state.update {
            it.copy(
                title = title,
                artist = artist,
                album = album,
                durationMs = duration,
                artworkBitmap = art ?: it.artworkBitmap,
            )
        }
    }

    private fun applyPlaybackState(playbackState: PlaybackStateCompat?) {
        if (playbackState == null) return
        val playing = playbackState.state == PlaybackStateCompat.STATE_PLAYING
        val buffering = playbackState.state == PlaybackStateCompat.STATE_BUFFERING
        lastPlaybackPositionMs = playbackState.position.coerceAtLeast(0L)
        lastPlaybackElapsedMs = playbackState.lastPositionUpdateTime.takeIf { it > 0L }
            ?: SystemClock.elapsedRealtime()
        lastPlaybackSpeed = playbackState.playbackSpeed

        val likeAction = playbackState.customActions?.firstOrNull { it.action == MySpotiFilter.ACTION_LIKE }
        val isLiked = likeAction?.name?.toString()?.let { label ->
            label.contains("Unlike", ignoreCase = true) ||
                label.contains("Αφαίρεση", ignoreCase = true) ||
                label.contains("Αγαπημένο", ignoreCase = true)
        } ?: _state.value.isLiked

        val isShuffle = controller?.shuffleMode?.let { it != PlaybackStateCompat.SHUFFLE_MODE_NONE }
            ?: _state.value.isShuffle

        _state.update {
            it.copy(
                isPlaying = playing,
                isBuffering = buffering,
                positionMs = lastPlaybackPositionMs,
                isLiked = isLiked,
                isShuffle = isShuffle,
                activeQueueId = playbackState.activeQueueItemId,
            )
        }
    }

    private fun applyQueue(queue: List<android.support.v4.media.session.MediaSessionCompat.QueueItem>?) {
        val mapped = queue.orEmpty().map { item ->
            MySpotiQueueItem(
                id = item.queueId,
                title = item.description.title?.toString().orEmpty(),
                artist = item.description.subtitle?.toString().orEmpty(),
            )
        }
        _state.update { it.copy(queue = mapped) }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (true) {
                delay(500L)
                val cur = _state.value
                if (cur.status == MySpotiConnectionStatus.CONNECTED && cur.isPlaying && !cur.isBuffering) {
                    val elapsed = (SystemClock.elapsedRealtime() - lastPlaybackElapsedMs).coerceAtLeast(0L)
                    val speed = if (lastPlaybackSpeed > 0f) lastPlaybackSpeed else 1f
                    val extrapolated = (lastPlaybackPositionMs + (elapsed * speed).toLong())
                        .let { if (cur.durationMs > 0L) it.coerceAtMost(cur.durationMs) else it }
                    _state.update { it.copy(positionMs = extrapolated) }
                }
            }
        }
    }

    // ---- Transport Controls ----

    fun playPause() {
        val tc = controller?.transportControls ?: run {
            launchMySpoti()
            return
        }
        if (_state.value.isPlaying) tc.pause() else tc.play()
    }

    fun nextTrack() {
        controller?.transportControls?.skipToNext() ?: startOrReconnect()
    }

    fun previousTrack() {
        controller?.transportControls?.skipToPrevious() ?: startOrReconnect()
    }

    fun seekTo(positionMs: Long) {
        val tc = controller?.transportControls ?: return
        val clamped = positionMs.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        tc.seekTo(clamped)
        lastPlaybackPositionMs = clamped
        lastPlaybackElapsedMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(positionMs = clamped) }
    }

    fun toggleLike() {
        controller?.transportControls?.sendCustomAction(MySpotiFilter.ACTION_LIKE, null)
        _state.update { it.copy(isLiked = !it.isLiked) }
    }

    fun toggleShuffle() {
        controller?.transportControls?.sendCustomAction(MySpotiFilter.ACTION_SHUFFLE, null)
        _state.update { it.copy(isShuffle = !it.isShuffle) }
    }

    fun skipToQueueItem(id: Long) {
        controller?.transportControls?.skipToQueueItem(id)
    }

    fun launchMySpoti() {
        val pkg = _state.value.installedPackage ?: detectInstalledMySpotiPackage() ?: return
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return
        runCatching { appContext.startActivity(launchIntent) }
    }

    companion object {
        private const val TAG = "MySpotiController"
    }
}
