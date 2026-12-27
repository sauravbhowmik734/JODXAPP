package com.jodx.videomusic.cast

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage

/**
 * Google Cast for the video player: finds Chromecasts and Cast-enabled TVs on
 * the same Wi-Fi, connects, loads the current video on the device and drives
 * play / pause / seek there. Everything is guarded, so a phone without Google
 * Play services just reports Cast as unavailable instead of crashing.
 */
object CastManager {
    var available by mutableStateOf(false)
        private set
    var showPicker by mutableStateOf(false)
    var devices by mutableStateOf<List<MediaRouter.RouteInfo>>(emptyList())
        private set
    var session by mutableStateOf<CastSession?>(null)
        private set
    var deviceName by mutableStateOf<String?>(null)
        private set
    var remotePlaying by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** Called when casting ends, with the position the TV had reached. */
    var onEnded: ((Long) -> Unit)? = null

    private var castContext: CastContext? = null
    private var router: MediaRouter? = null
    private var failed = false
    private var lastPosition = 0L
    private var registeredClient: RemoteMediaClient? = null

    private val selector: MediaRouteSelector by lazy {
        MediaRouteSelector.Builder()
            .addControlCategory(
                CastMediaControlIntent.categoryForCast(CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            )
            .build()
    }

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }

    private val remoteCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            remotePlaying = registeredClient?.isPlaying == true
        }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionStarted(s: CastSession, sessionId: String) = attach(s)
        override fun onSessionStartFailed(s: CastSession, error: Int) {
            message = "Could not connect to the device."
        }
        override fun onSessionEnding(s: CastSession) {
            lastPosition = s.remoteMediaClient?.approximateStreamPosition ?: lastPosition
        }
        override fun onSessionEnded(s: CastSession, error: Int) {
            detach()
            onEnded?.invoke(lastPosition)
        }
        override fun onSessionResuming(s: CastSession, sessionId: String) {}
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = attach(s)
        override fun onSessionResumeFailed(s: CastSession, error: Int) { detach() }
        override fun onSessionSuspended(s: CastSession, reason: Int) {}
    }

    fun init(context: Context) {
        if (castContext != null || failed) return
        try {
            val app = context.applicationContext
            val cc = CastContext.getSharedInstance(app)
            castContext = cc
            router = MediaRouter.getInstance(app)
            cc.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            cc.sessionManager.currentCastSession?.let { attach(it) }
            available = true
        } catch (t: Throwable) {
            failed = true
            available = false
        }
    }

    private fun attach(s: CastSession) {
        session = s
        deviceName = s.castDevice?.friendlyName
        registeredClient?.unregisterCallback(remoteCallback)
        registeredClient = s.remoteMediaClient?.also { it.registerCallback(remoteCallback) }
        remotePlaying = registeredClient?.isPlaying == true
        message = null
    }

    private fun detach() {
        registeredClient?.unregisterCallback(remoteCallback)
        registeredClient = null
        session = null
        deviceName = null
        remotePlaying = false
    }

    fun startDiscovery() {
        val r = router ?: return
        r.addCallback(
            selector, routeCallback,
            MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
        )
        refresh()
    }

    fun stopDiscovery() {
        router?.removeCallback(routeCallback)
    }

    private fun refresh() {
        val r = router ?: return
        devices = r.routes.filter { it.matchesSelector(selector) && it.isEnabled }
    }

    fun connect(route: MediaRouter.RouteInfo) {
        message = null
        router?.selectRoute(route)
    }

    fun disconnect() {
        castContext?.sessionManager?.endCurrentSession(true)
        router?.unselect(MediaRouter.UNSELECT_REASON_STOPPED)
    }

    /** Loads [url] on the connected device, starting at [positionMs]. */
    fun load(
        url: String,
        contentType: String,
        title: String,
        thumbnail: String?,
        positionMs: Long,
        live: Boolean,
    ): Boolean {
        val client = session?.remoteMediaClient ?: return false
        val meta = MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE).apply {
            putString(MediaMetadata.KEY_TITLE, title)
            if (!thumbnail.isNullOrBlank()) addImage(WebImage(Uri.parse(thumbnail)))
        }
        val info = MediaInfo.Builder(url)
            .setStreamType(if (live) MediaInfo.STREAM_TYPE_LIVE else MediaInfo.STREAM_TYPE_BUFFERED)
            .setContentType(contentType)
            .setMetadata(meta)
            .build()
        val request = MediaLoadRequestData.Builder()
            .setMediaInfo(info)
            .setAutoplay(true)
            .setCurrentTime(positionMs.coerceAtLeast(0L))
            .build()
        client.load(request)
        return true
    }

    fun togglePlay() {
        registeredClient?.togglePlayback()
    }

    fun seekBy(deltaMs: Long) {
        val client = registeredClient ?: return
        val target = (client.approximateStreamPosition + deltaMs).coerceAtLeast(0L)
        client.seek(MediaSeekOptions.Builder().setPosition(target).build())
    }
}
