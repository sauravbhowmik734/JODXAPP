package com.jodx.videomusic.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.os.HandlerThread
import java.io.File
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import android.os.Process
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.widget.Toast
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import com.jodx.videomusic.data.CanvasClip
import com.jodx.videomusic.data.ChunkedStreamDataSource
import com.jodx.videomusic.data.IncognitoMode
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.SongSource
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.VideoCanvasMedia
import com.jodx.videomusic.data.VideoCanvasPlan
import com.jodx.videomusic.data.WaveformStore
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Video Canvas: the playing song's own video, cut to a few of its best moments and dissolved
 * into one another, drawn in place of the cover in the full player.
 *
 * Opt-in (Settings > Player and audio). The still cover is always drawn underneath, so a song
 * with no usable video, a slow connection or any failure simply keeps its cover.
 */
internal val LocalVideoCanvas = staticCompositionLocalOf<VideoCanvasSession?> { null }

/** Fixed for one app launch, new on the next: the cut of every song differs between launches. */
private val LAUNCH_SEED: Int = kotlin.random.Random.nextInt()

/**
 * A short on-screen note saying where the Video Canvas stopped, because "nothing happens" is
 * otherwise impossible to tell apart from "not tried". Flip [ENABLED] off once it is trusted.
 */
internal object VideoCanvasDiagnostics {
    private const val ENABLED = true
    private var lastMessage = ""
    private var lastAt = 0L

    fun report(context: Context, message: String) {
        KLog.w("VideoCanvas", message)
        if (!ENABLED) return
        val now = System.currentTimeMillis()
        if (message == lastMessage && now - lastAt < 30_000) return
        lastMessage = message
        lastAt = now
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, "Video Canvas: $message", Toast.LENGTH_LONG).show()
        }
    }

    /** A weak link: the system's own downstream estimate is under 8 Mbit/s (0 means unknown). */
    fun isSlowNetwork(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return true
        return capabilities.linkDownstreamBandwidthKbps in 1..7_999
    }

    /** Why the shared motion gate says no, in words; null when nothing obvious blocks it. */
    fun blockReason(context: Context, wifiOnly: Boolean): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?: return "no internet connection"
        return when {
            !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "no working internet"
            wifiOnly && !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) -> "Wi-Fi only is on and this is not unmetered Wi-Fi"
            connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED -> "Data Saver is on"
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f -> "animations are turned off"
            else -> null
        }
    }
}

/**
 * The 3-dot menu's temporary Video Canvas switch. It lives only in memory: it applies to every
 * song at once, survives song changes and the player closing, and is back to on the next time
 * the app starts. The Settings switch stays the master; this can only turn a canvas that
 * Settings allows off for a while.
 */
internal object TemporaryVideoCanvas {
    private val _enabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val enabled: kotlinx.coroutines.flow.StateFlow<Boolean> = _enabled
    fun set(on: Boolean) { _enabled.value = on }
}

@Composable
internal fun rememberVideoCanvasSession(
    song: Song,
    active: Boolean,
    viewModel: PlayerViewModel,
): VideoCanvasSession? {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) { ThemePreferences(context) }
    val settings by preferences.musicPlayer.collectAsState()
    val localOnly by preferences.localOnlyMode.collectAsState()
    val incognito by remember(context) { IncognitoMode.enabled(context) }.collectAsState()
    val temporaryOn by TemporaryVideoCanvas.enabled.collectAsState()
    // No lookup, network observer or decoder until the feature is switched on.
    if (!settings.videoCanvas || !temporaryOn || !active || localOnly || incognito) return null
    // A device file has no video to cut up.
    if (song.source != SongSource.YOUTUBE) return null
    val allowed = rememberMotionArtworkAllowed(settings.videoCanvasWifiOnly, respectSavers = false, respectDataSaver = true)
    if (!allowed) {
        // The gate is evaluated a moment after composition, so say why only once it has settled.
        LaunchedEffect(song.id, settings.videoCanvasWifiOnly) {
            delay(1_500)
            VideoCanvasDiagnostics.blockReason(context, settings.videoCanvasWifiOnly)?.let {
                VideoCanvasDiagnostics.report(context, "off because $it")
            }
        }
        return null
    }
    var media by remember(song.id, settings.videoCanvasResolution) { mutableStateOf<VideoCanvasMedia?>(null) }
    LaunchedEffect(song.id, settings.videoCanvasResolution) {
        // Let the song start and settle first; the canvas is decoration and must not compete
        // with the audio for its first couple of seconds. Then it starts as soon as the first
        // clip has loaded, and each later clip joins the loop as it arrives.
        delay(2_000)
        media = viewModel.resolveVideoCanvas(song, settings.videoCanvasResolution)
        if (media == null) {
            VideoCanvasDiagnostics.report(context, "no playable video found for this song")
        } else if (settings.videoCanvasResolution > 0 && media!!.height != settings.videoCanvasResolution) {
            // Say so instead of silently playing something else than what was chosen.
            VideoCanvasDiagnostics.report(
                context,
                "${settings.videoCanvasResolution}p is not offered for this video, playing ${media!!.height}p"
            )
        }
    }
    val resolved = media ?: return null
    var session by remember(song.id, resolved) { mutableStateOf<VideoCanvasSession?>(null) }
    DisposableEffect(song.id, resolved) {
        // The measured waveform, when this song has one, says where the loud moments are.
        val energy = WaveformStore.cachedReadySnapshot(song.id)?.bars(100)
        // 3 to 10 clips, each a random 4 to 6 s, picked at random for each app launch, but at most 5 when the connection is weak.
        val maxClips = if (VideoCanvasDiagnostics.isSlowNetwork(context)) {
            VideoCanvasPlan.SLOW_NETWORK_MAX_CLIPS
        } else {
            VideoCanvasPlan.MAX_CLIPS
        }
        val clips = VideoCanvasPlan.clips(resolved.videoDurationMs, song.id.hashCode() * 31 + LAUNCH_SEED, energy, maxClips)
        val created = VideoCanvasSession.create(context, song.id, resolved, clips)
        if (created == null) VideoCanvasDiagnostics.report(context, "video too short or player could not start")
        session = created
        onDispose { created?.release() }
    }
    return session
}

/**
 * Two muted decoders that take turns. While one plays its clip the other is already prepared on
 * the next one; just before the clip ends the next fades in over it, which is what makes the cut
 * a dissolve instead of a hiccup. Everything runs on the main thread.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class VideoCanvasSession private constructor(
    context: Context,
    val songId: String,
    private val url: String,
    private val clips: List<CanvasClip>,
    private val aspect: Float,
    private val chunkBytes: Long,
) {
    /** True once the first clip is on screen. */
    var ready by mutableStateOf(false)
        private set

    /** True when the video could not be played; the cover simply stays. */
    var failed by mutableStateOf(false)
        private set

    private class Slot(val player: ExoPlayer) {
        var frame: AspectRatioFrameLayout? = null
        var texture: TextureView? = null
        @Volatile var firstFrame = false
        @Volatile var error = false
    }

    private val appContext = context.applicationContext
    private val slots: List<Slot> = List(2) { Slot(buildPlayer(appContext)).also { listen(it) } }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private var liveIndex = 0
    private var playing = true
    private var lastError: String? = null
    private val cacheKey: String = android.net.Uri.parse(url).let {
        "vc:$songId:${it.getQueryParameter("itag").orEmpty()}:${it.getQueryParameter("id").orEmpty()}"
    }

    private fun buildPlayer(context: Context): ExoPlayer {
        // Small ranges: a five second clip of 360p is a few hundred KB, so a big range is mostly
        // thrown away. Everything fetched is kept in a small disk cache (below), so a clip that
        // comes round again, or a song opened again, costs no data at all.
        val network = ChunkedStreamDataSource.Factory(
            chunkBytes = chunkBytes,
            allowNetwork = { !ThemePreferences.isLocalOnly(context) },
        )
        val data: DataSource.Factory = sharedCache(context)?.let { cache ->
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(network)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: network
        return ExoPlayer.Builder(context)
            // Own thread at normal priority: ExoPlayer's default playback thread runs at audio
            // priority, which is what made the music stutter while the canvas loaded.
            .setPlaybackLooper(looperThread.looper)
            .setMediaSourceFactory(DefaultMediaSourceFactory(data))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Never read further ahead than the longest clip (6 s) plus a hair.
                    .setBufferDurationsMs(1_500, 6_500, 300, 600)
                    // Sized for a 6 s clip of up to 720p, and time wins over size so the clip is
                    // read to its end rather than stopping short at a byte limit and stalling.
                    .setTargetBufferBytes(16 * 1024 * 1024)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .build().apply {
                volume = 0f
                setAudioAttributes(AudioAttributes.DEFAULT, false)
                setHandleAudioBecomingNoisy(false)
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
                repeatMode = Player.REPEAT_MODE_OFF
            }
    }

    private fun listen(slot: Slot) {
        slot.player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { slot.firstFrame = true }
            override fun onPlayerError(error: PlaybackException) {
                KLog.w(TAG, "Canvas clip failed to play", error)
                lastError = error.errorCodeName
                slot.error = true
            }
        })
    }

    /** Hand over the two surfaces and start the loop. Called when the view is created. */
    fun attach(frames: List<AspectRatioFrameLayout>, startPlaying: Boolean) {
        if (failed || clips.isEmpty()) {
            fail()
            return
        }
        playing = startPlaying
        frames.forEachIndexed { i, frame ->
            val texture = frame.getChildAt(0) as TextureView
            slots[i].frame = frame
            slots[i].texture = texture
            frame.setAspectRatio(aspect)
            frame.alpha = HIDDEN
            slots[i].player.setVideoTextureView(texture)
        }
        loop?.cancel()
        loop = scope.launch { run() }
    }

    fun detach() {
        loop?.cancel()
        loop = null
        slots.forEach { slot ->
            slot.texture?.let { slot.player.clearVideoTextureView(it) }
            slot.player.stop()
            slot.frame = null
            slot.texture = null
            slot.firstFrame = false
        }
        ready = false
    }

    /** Freeze the clip on its current frame, or let it carry on, without tearing anything down. */
    fun setPlaying(value: Boolean) {
        playing = value
        if (failed) return
        slots[liveIndex].player.playWhenReady = value
    }

    fun release() {
        loop?.cancel()
        scope.cancel()
        slots.forEach { it.player.release() }
    }

    private fun fail(reason: String = "video would not load") {
        VideoCanvasDiagnostics.report(appContext, reason)
        failed = true
        ready = false
        loop?.cancel()
        slots.forEach { it.player.stop() }
    }


    private var lastZoom = 1f

    /**
     * Many music videos carry black bars inside the picture. Read a tiny copy of the frame, count
     * the near-black rows at the top and bottom, and zoom the clip just enough to push them out.
     */
    private fun zoomFor(slot: Slot) {
        val zoom = try {
            val size = 32
            val bitmap = slot.texture?.getBitmap(Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888))
            if (bitmap == null) FALLBACK_ZOOM else {
                val pixels = IntArray(size * size)
                bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
                fun rowIsBlack(row: Int): Boolean {
                    for (x in 0 until size) {
                        val c = pixels[row * size + x]
                        val luma = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
                        if (luma > 24) return false
                    }
                    return true
                }
                var top = 0
                while (top < size && rowIsBlack(top)) top++
                var bottom = 0
                while (bottom < size && rowIsBlack(size - 1 - bottom)) bottom++
                when {
                    // A black frame (a fade, a cut) says nothing about the bars: keep the last answer.
                    top + bottom >= size * 3 / 4 -> lastZoom
                    else -> {
                        val bars = minOf(top, bottom) / size.toFloat()
                        if (bars < 0.03f) 1f else (1.03f / (1f - 2f * bars)).coerceIn(1f, MAX_ZOOM)
                    }
                }
            }
        } catch (_: RuntimeException) {
            FALLBACK_ZOOM
        }
        lastZoom = zoom
        slot.frame?.let { it.scaleX = zoom; it.scaleY = zoom }
    }

    private fun load(slot: Slot, clip: CanvasClip) {
        slot.firstFrame = false
        slot.error = false
        slot.player.setMediaItem(
            MediaItem.Builder()
                .setUri(url)
                // The stream URL changes every time it is resolved; the bytes do not.
                .setCustomCacheKey(cacheKey)
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setStartPositionMs(clip.startMs)
                        .setEndPositionMs(clip.endMs)
                        .build()
                )
                .build()
        )
        slot.player.playWhenReady = false
        slot.player.prepare()
    }

    private suspend fun awaitFirstFrame(slot: Slot, timeoutMs: Long): Boolean {
        var waited = 0L
        while (!slot.firstFrame && !slot.error) {
            if (waited >= timeoutMs) return false
            delay(50)
            waited += 50
        }
        return slot.firstFrame && !slot.error
    }

    private fun fade(slot: Slot, target: Float, durationMs: Long) {
        slot.frame?.animate()?.alpha(target)?.setDuration(durationMs)
            ?.setInterpolator(LinearInterpolator())?.start()
    }

    private suspend fun run() {
        var index = 0
        liveIndex = 0
        var failures = 0
        val first = slots[0]
        load(first, clips[0])
        if (!awaitFirstFrame(first, FIRST_FRAME_TIMEOUT_MS)) {
            fail(lastError?.let { "video failed ($it)" } ?: "video took too long to start")
            return
        }
        delay(200) // let the frame reach the texture before it is measured
        zoomFor(first)
        first.player.playWhenReady = playing
        fade(first, 1f, FADE_IN_MS)
        ready = true
        while (scope.isActive) {
            val current = slots[liveIndex]
            val nextIndex = (index + 1) % clips.size
            val other = slots[1 - liveIndex]
            load(other, clips[nextIndex])
            // Play this clip out until the dissolve is due. A clip that ends or errors early
            // must not hold the loop up.
            while (scope.isActive) {
                val position = current.player.currentPosition
                if (playing && position >= clips[index].lengthMs - VideoCanvasPlan.BLEND_MS) break
                if (current.player.playbackState == Player.STATE_ENDED || current.error) break
                delay(100)
            }
            if (!awaitFirstFrame(other, NEXT_CLIP_TIMEOUT_MS)) {
                // The next moment would not load in time: carry on with this one instead of
                // freezing, and give up for good only after repeated misses.
                if (++failures >= MAX_FAILURES) {
                    fail(lastError?.let { "video failed ($it)" } ?: "next clip would not load")
                    return
                }
                if (!current.error) {
                    current.player.seekTo(0)
                    current.player.playWhenReady = playing
                }
                continue
            }
            failures = 0
            zoomFor(other)
            other.player.playWhenReady = playing
            liveIndex = 1 - liveIndex
            // The incoming clip fades in ON TOP of the outgoing one, which stays fully opaque
            // underneath. Fading both at once leaves the picture only partly covered halfway
            // through, and the cover art below shows through faintly.
            other.frame?.bringToFront()
            fade(other, 1f, VideoCanvasPlan.BLEND_MS)
            delay(VideoCanvasPlan.BLEND_MS)
            current.frame?.let { it.animate().cancel(); it.alpha = HIDDEN }
            current.player.playWhenReady = false
            index = nextIndex
        }
    }

    companion object {
        private const val TAG = "VideoCanvas"
        private const val CHUNK_BYTES = 512_000L
        private const val SMALL_CHUNK_BYTES = 96_000L
        private const val LARGE_CHUNK_BYTES = 1_024_000L
        /** Least recently used clips go first. */
        private const val CACHE_BYTES = 48L * 1024 * 1024
        private var cacheInstance: SimpleCache? = null

        /** One cache for the whole process: a SimpleCache folder cannot be opened twice. */
        @Synchronized
        private fun sharedCache(context: Context): SimpleCache? {
            cacheInstance?.let { return it }
            return try {
                SimpleCache(
                    File(context.cacheDir, "video-canvas-media"),
                    LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
                    StandaloneDatabaseProvider(context),
                ).also { cacheInstance = it }
            } catch (_: RuntimeException) {
                null // No cache is slower, never a failure.
            }
        }
        /** Used when a frame cannot be measured: a little zoom beats showing a burned-in black bar. */
        private const val FALLBACK_ZOOM = 1.15f
        private const val MAX_ZOOM = 1.8f
        private val looperThread: HandlerThread by lazy {
            HandlerThread("VideoCanvas", Process.THREAD_PRIORITY_DEFAULT).apply { start() }
        }
        /** Not 0: a view at alpha 0 is skipped by the draw pass, and a TextureView that is never drawn never takes a frame. */
        private const val HIDDEN = 0.01f
        private const val FADE_IN_MS = 600L
        private const val FIRST_FRAME_TIMEOUT_MS = 15_000L
        private const val NEXT_CLIP_TIMEOUT_MS = 5_000L
        private const val MAX_FAILURES = 3

        fun create(
            context: Context,
            songId: String,
            media: VideoCanvasMedia,
            clips: List<CanvasClip>,
        ): VideoCanvasSession? {
            if (clips.isEmpty()) return null
            return try {
                VideoCanvasSession(
                    context, songId, media.url, clips, media.aspect,
                    // A small picture needs a small range: a 144p clip is tens of KB.
                    chunkBytes = when {
                        media.height <= 240 -> SMALL_CHUNK_BYTES
                        media.height >= 720 -> LARGE_CHUNK_BYTES
                        else -> CHUNK_BYTES
                    },
                )
            } catch (_: RuntimeException) {
                // A decoder that cannot be built must not break the music player.
                null
            }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun VideoCanvasSurface(
    session: VideoCanvasSession,
    playing: Boolean,
    contentScale: ContentScale,
    modifier: Modifier,
) {
    LaunchedEffect(session, playing) { session.setPlaying(playing) }
    AndroidView(
        // The zoomed frames are larger than the box they fill; without this they draw past it
        // (Hero has no clip of its own, so the picture ran down behind the controls).
        modifier = modifier.clipToBounds(),
        factory = { context ->
            FrameLayout(context).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                val frames = List(2) {
                    AspectRatioFrameLayout(context).also { frame ->
                        frame.addView(
                            TextureView(context).apply { isOpaque = false },
                            FrameLayout.LayoutParams(-1, -1),
                        )
                        addView(frame, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
                    }
                }
                session.attach(frames, startPlaying = playing)
            }
        },
        update = { view ->
            val mode = if (contentScale == ContentScale.Crop) {
                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            } else {
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            for (i in 0 until view.childCount) (view.getChildAt(i) as AspectRatioFrameLayout).resizeMode = mode
        },
        onRelease = { session.detach() },
    )
}
