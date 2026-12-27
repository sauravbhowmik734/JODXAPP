package com.jodx.videomusic.ui.video

import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.jodx.videomusic.data.CacheManager
import com.jodx.videomusic.data.LocalVideo
import com.jodx.videomusic.data.RetryBackoff
import com.jodx.videomusic.data.RetryBackoffs
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.VideoItem
import com.jodx.videomusic.data.VideoQuality
import com.jodx.videomusic.data.YouTubeRateLimit
import com.jodx.videomusic.data.YouTubeRepository
import com.jodx.videomusic.data.defaultForPreference
import com.jodx.videomusic.data.deviceVideoHeightCap
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A card must be at least this visible before it can claim the preview, and
 * falls below the second number to give it up.
 *
 * Two thresholds rather than one on purpose: with a single figure a card
 * resting exactly on it flaps between claiming and releasing on every frame of
 * a slow drag, which is a preview starting and stopping several times a second.
 */
private const val CLAIM_VISIBILITY = 0.6f
private const val RELEASE_VISIBILITY = 0.4f

/**
 * While the list is being scrolled, a preview that is ALREADY playing keeps
 * going until its card is almost off screen (or the user flings hard). Before,
 * the first touch on the list killed it, so every small scroll stopped video.
 */
private const val SCROLL_KEEP_VISIBILITY = 0.2f

/**
 * How long a card has to sit still before it starts.
 *
 * The timer only runs while the list is settled and restarts on any touch, so
 * this is dwell rather than elapsed time. Much below half a second the feed
 * starts playing things while the eye is still moving down it; much above a
 * second and resting on a card feels like nothing happened.
 */
private const val DWELL_MS = 700L

/**
 * Resolution starts before the dwell is up, so the picture can appear at the
 * dwell mark instead of a network round trip after it. A card that loses the
 * claim before then simply drops the work.
 */
private const val RESOLVE_AFTER_MS = 300L

/** With the delay setting on, a card must rest this long, untouched, before it starts playing. */
private const val PREVIEW_START_DELAY_MS = 2_000L

/** How often visibility is sampled and the holder reconsidered. */
private const val POLL_MS = 150L

/** Beyond this the video is not worth waiting for; the card stays a thumbnail. */
private const val RESOLVE_BUDGET_MS = 6_000L

/**
 * How long a video whose preview failed is passed over, doubling on each
 * further failure up to the second figure. The feed has moved on long before.
 */
private const val FAILED_PREVIEW_RETRY_MS = 5 * 60 * 1000L
private const val FAILED_PREVIEW_RETRY_MAX_MS = 30 * 60 * 1000L

/** Failed previews remembered at once; more than a feed puts on screen in a session. */
private const val FAILED_PREVIEW_MEMORY = 64

/**
 * Plays one video card in place, silently, while it is rested on.
 *
 * **One player, one card.** The coordinator owns a single [ExoPlayer] and a
 * single [previewingId]; a card draws a surface only when it is that id. Two
 * cards playing at once is therefore not a bug that can happen, it is a state
 * that cannot be represented - the same reason the Shorts overlay keeps one
 * player following its pager rather than one per page.
 *
 * **Previews are muted, and that is what keeps them out of the way of
 * everything else.** No audio focus is requested, so music keeps playing while
 * a card previews under it, and the preview needs no place in the
 * mutual-exclusion effects that pause the music, video and Shorts pipelines
 * against each other. A preview is a moving thumbnail, not a fourth playback
 * pipeline, and the moment the user wants it to be playback they tap it and get
 * the real player.
 *
 * Previews never run on a metered connection: this is discretionary traffic
 * spent on something nobody asked for, and a feed quietly downloading video on
 * mobile data is the kind of thing people uninstall an app over. Resolution is
 * discretionary too, so it stands down behind [YouTubeRateLimit].
 */
@OptIn(UnstableApi::class)
class InlinePreviewController(
    private val context: Context,
    private val repository: YouTubeRepository,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    /** The card currently allowed to draw a moving picture, if any. */
    var previewingId: String? by mutableStateOf(null)
        private set

    /** 0f..1f through the preview, for the card's own progress line. */
    var progress: Float by mutableFloatStateOf(0f)
        private set

    /** True once the picture is actually moving, so the card can cross-fade. */
    var isRendering: Boolean by mutableStateOf(false)
        private set

    /**
     * Previews start silent and stay that way until the user says otherwise.
     * Silence is what keeps a preview a moving thumbnail rather than a fourth
     * playback pipeline: it takes no audio focus, so music keeps playing
     * underneath and the preview needs no place in the mutual-exclusion
     * effects. Unmuting is always an explicit tap on the card's toggle.
     */
    // One choice for every card: muting or unmuting once applies to all the
    // previews after it, and is remembered across restarts.
    var isMuted: Boolean by mutableStateOf(
        context.getSharedPreferences("inline_preview_prefs", Context.MODE_PRIVATE)
            .getBoolean("muted", true)
    )
        private set

    /** Silent or audible. Explicit user choice - nothing calls this on its own. */
    fun setPreviewMuted(muted: Boolean) {
        isMuted = muted
        context.getSharedPreferences("inline_preview_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("muted", muted).apply()
        player?.volume = if (muted) 0f else 1f
    }

    /**
     * Global autoplay switch. Pausing on any card turns previews off for every
     * card (each thumbnail then offers a Play button) until the user taps Play
     * on one of them. Remembered across restarts.
     */
    var autoplayOff: Boolean by mutableStateOf(
        context.getSharedPreferences("inline_preview_prefs", Context.MODE_PRIVATE)
            .getBoolean("autoplay_off", false)
    )
        private set

    private fun persistAutoplayOff(off: Boolean) {
        autoplayOff = off
        context.getSharedPreferences("inline_preview_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("autoplay_off", off).apply()
    }

    /**
     * True while a song is playing or a video is open in the player. Nothing
     * previews by itself then: every card shows Play, and only a tap starts one.
     */
    var mediaActive: Boolean by mutableStateOf(false)
        private set

    /** The card the user tapped Play on while [mediaActive]. */
    private var manualId: String? = null

    fun updateMediaActive(active: Boolean) {
        if (mediaActive == active) return
        mediaActive = active
        manualId = null
        release()
    }

    /** Whether [videoId]'s thumbnail should offer a Play button. */
    fun showsPlay(videoId: String): Boolean =
        (mediaActive || autoplayOff) && previewingId != videoId

    /** Kept for the card UI; a preview is never "paused" in place any more. */
    var isPaused: Boolean by mutableStateOf(false)
        private set

    /** Where the preview is, for the card's time label and seek bar. */
    var positionMs: Long by mutableStateOf(0L)
        private set
    var durationMs: Long by mutableStateOf(0L)
        private set

    /** Storyboard of the running preview, for the frame box while dragging. */
    var seekPreview: com.jodx.videomusic.data.VideoSeekPreview? by mutableStateOf(null)
        private set

    /** Pause pressed: stop the running preview and stop previews on all cards. */
    fun pauseAll() {
        // Stopping a tapped preview during playback leaves the autoplay choice alone.
        if (!mediaActive) persistAutoplayOff(true)
        manualId = null
        release()
    }

    /** Play pressed on [video]'s thumbnail: previews are back on, starting with this card now. */
    fun resumeFor(video: VideoItem) {
        if (mediaActive) manualId = video.videoId else persistAutoplayOff(false)
        claim(video, immediate = true)
    }

    /** Seeks the preview to [fraction] (0f..1f) of its length. */
    fun seekToFraction(fraction: Float) {
        val active = player ?: return
        val duration = active.duration.takeIf { it > 0L } ?: return
        val target = (duration * fraction.coerceIn(0f, 1f)).toLong()
        active.seekTo(target)
        positionMs = target
        durationMs = duration
        progress = fraction.coerceIn(0f, 1f)
    }

    /**
     * Whether the feed is sitting still. Held here rather than passed to every
     * card so that a card, which may be drawn on surfaces that have no feed at
     * all, does not have to know which list it is in.
     */
    var isListSettled: Boolean by mutableStateOf(true)

    /**
     * Set by the feed when the user flings hard. A playing preview survives
     * ordinary scrolling but not this; cleared once the list settles.
     */
    @Volatile
    var isHardScroll: Boolean = false

    /**
     * The card the user's finger went down on, if it was on a card. While the
     * finger scrolls the list, THIS card plays as long as it stays on screen
     * (like a video in a web page), without waiting for the list to settle.
     * A touch that lands on no card clears it, and then whatever is already
     * playing simply carries on.
     */
    @Volatile
    var touchedId: String? = null

    /**
     * False while the app is not in front (home, recents, another app, screen
     * off). The feed is still composed then and its cards still report
     * themselves as visible, so without this gate the poll below re-claimed
     * the card 150 ms after every pause and the preview kept playing in the
     * background.
     */
    @Volatile
    var isAppForeground: Boolean = true
        private set

    fun setAppForeground(foreground: Boolean) {
        isAppForeground = foreground
        if (!foreground) release()
    }

    private val cardBounds = HashMap<String, androidx.compose.ui.geometry.Rect>()

    /** A card's on-screen rectangle (window coordinates), for touch lookup. */
    fun noteBounds(videoId: String, bounds: androidx.compose.ui.geometry.Rect) {
        synchronized(onScreen) { cardBounds[videoId] = bounds }
    }

    /** A finger went down at [window]; remember which card (if any) is under it. */
    fun touchDown(window: androidx.compose.ui.geometry.Offset) {
        touchedId = synchronized(onScreen) {
            cardBounds.entries.firstOrNull { it.value.contains(window) }?.key
        }
    }

    private var player: ExoPlayer? = null
    private var claimJob: Job? = null
    private var progressJob: Job? = null
    // Fresh pref read per resolve (same reason as the video player VMs: Settings
    // toggles through its own ThemePreferences instance). getDefaultVideoQuality
    // reads SharedPreferences directly, so this never goes stale.
    private val themePreferences = ThemePreferences(context)

    init {
        // One loop for the whole feed rather than one per card, because the
        // decision is about the cards as a set: which of them is most visible.
        scope.launch {
            while (isActive) {
                arbitrate()
                delay(POLL_MS)
            }
        }
    }

    /** The id whose dwell timer is running; not yet the one playing. */
    private var claimedId: String? = null

    /**
     * Videos whose preview just failed to resolve, so they are not asked for
     * again by themselves. [scar] A failure cleared the claim and the next
     * poll, 150ms later, claimed the same card: a full failing resolution -
     * visionOS, NewPipe's three new visitor ids, the native pair - about once
     * a second for as long as the card sat on screen, and a failed ladder is
     * not cached to stop it. A tap on the card still opens it normally.
     */
    private val failedPreviews = RetryBackoffs(capacity = FAILED_PREVIEW_MEMORY) {
        RetryBackoff(initialDelayMs = FAILED_PREVIEW_RETRY_MS, maxDelayMs = FAILED_PREVIEW_RETRY_MAX_MS)
    }

    /** What every card on screen currently reports about itself. */
    private val onScreen = LinkedHashMap<String, Pair<VideoItem, Float>>()

    val exoPlayer: ExoPlayer? get() = player

    /**
     * A card reports how visible it is. Cards do not claim the preview
     * themselves.
     *
     * **This arbitration is the whole reason the feature works.** [scar] Cards
     * used to call `claim` directly whenever they were over the threshold, and
     * a 16:9 feed routinely has two cards more than 60% on screen at once - so
     * both claimed, every poll, and each claim cancelled the other's dwell
     * timer. Neither ever survived to the end of its 700ms, resolution never
     * started, and the feature did nothing while looking, in the log, like it
     * was constantly about to.
     */
    fun report(video: VideoItem, fraction: Float) {
        synchronized(onScreen) { onScreen[video.videoId] = video to fraction }
    }

    /** A card left the screen; it stops being a candidate. */
    fun forget(videoId: String) {
        synchronized(onScreen) {
            onScreen.remove(videoId)
            cardBounds.remove(videoId)
        }
        if (touchedId == videoId) touchedId = null
        releaseIfHeldBy(videoId)
    }

    private fun fractionOf(videoId: String): Float =
        synchronized(onScreen) { onScreen[videoId]?.second ?: 0f }

    /**
     * Pick who holds the preview. One holder, chosen here and nowhere else.
     *
     * **The holder keeps it while it stays above the release threshold**, even
     * if another card is momentarily more visible. Handing the preview to
     * whichever card is highest at each tick would restart playback every time
     * two cards traded places by a percent, which on a settled list is
     * constant.
     */
    private fun arbitrate() {
        if (!isAppForeground) {
            if (claimedId != null || previewingId != null) release()
            return
        }
        if (mediaActive) {
            val held = claimedId ?: previewingId ?: return
            if (held != manualId || fractionOf(held) < SCROLL_KEEP_VISIBILITY) {
                manualId = null
                release()
            }
            return
        }
        if (autoplayOff) {
            if (claimedId != null || previewingId != null) release()
            return
        }
        if (!isListSettled) {
            // A preview that is already playing is left alone while the user
            // scrolls: it stops only on a hard fling, or once its card has
            // (almost) left the screen. A card still dwelling - not yet
            // playing - is dropped as before, so nothing new starts mid-scroll.
            // The card the finger went down on takes the preview at once and
            // keeps it while it is on screen, even mid-scroll.
            val touched = touchedId
            if (touched != null && !isHardScroll) {
                val card = synchronized(onScreen) { onScreen[touched]?.first }
                val nowMs = SystemClock.elapsedRealtime()
                if (card != null && fractionOf(touched) >= SCROLL_KEEP_VISIBILITY &&
                    failedPreviews.allows(touched, nowMs)
                ) {
                    if (previewingId != touched && claimedId != touched) claim(card, immediate = true)
                    return
                }
                if (card == null || fractionOf(touched) < SCROLL_KEEP_VISIBILITY) touchedId = null
            }
            val playing = previewingId
            if (playing != null && !isHardScroll && fractionOf(playing) >= SCROLL_KEEP_VISIBILITY) return
            release()
            return
        }
        claimedId?.let { holder ->
            if (fractionOf(holder) >= RELEASE_VISIBILITY) return
            release()
        }
        // A card whose preview just failed is passed over, so the next most
        // visible one gets the preview instead of nobody.
        val now = SystemClock.elapsedRealtime()
        val best = synchronized(onScreen) {
            onScreen.values
                .filter { it.second >= CLAIM_VISIBILITY && failedPreviews.allows(it.first.videoId, now) }
                // The card the finger was on wins over a slightly more visible one.
                .maxByOrNull { if (it.first.videoId == touchedId) it.second + 1f else it.second }
        } ?: return
        claim(best.first)
    }

    private fun claim(video: VideoItem, immediate: Boolean = false) {
        if (claimedId == video.videoId) return
        if (!isPreviewable(video)) {
            KLog.d(TAG, "Not previewing ${video.videoId}: ${skipReason(video)}")
            return
        }
        release()
        claimedId = video.videoId
        KLog.d(TAG, "Claimed ${video.videoId}, dwelling")
        val claimedAtMs = SystemClock.elapsedRealtime()
        claimJob = scope.launch {
            delay(RESOLVE_AFTER_MS)
            val quality = resolve(video.videoId) ?: run {
                KLog.d(TAG, "No playable rendition for ${video.videoId}")
                failedPreviews.failed(video.videoId, SystemClock.elapsedRealtime())
                claimedId = null
                return@launch
            }
            failedPreviews.succeeded(video.videoId)
            KLog.d(TAG, "Resolved ${video.videoId}: ${quality.resolution} dash=${quality.isDASH}")
            // The dwell is counted from the claim, not from the end of the
            // resolve: a slow network round trip used to be added on top, so
            // the card waited the dwell *plus* however long resolving took.
            // The setting is read fresh each time so a change in Settings
            // applies to the very next card.
            val dwell = if (immediate) 0L else if (themePreferences.isInlinePreviewDelayed()) PREVIEW_START_DELAY_MS else DWELL_MS
            val remaining = dwell - (SystemClock.elapsedRealtime() - claimedAtMs)
            KLog.d(TAG, "Dwell ${dwell}ms for ${video.videoId}, ${remaining.coerceAtLeast(0L)}ms left")
            if (remaining > 0L) delay(remaining)
            if (claimedId != video.videoId || !isAppForeground) return@launch
            start(video.videoId, quality)
        }
    }

    /** The card is no longer eligible: scrolled away, or something opened over it. */
    fun release() {
        claimJob?.cancel()
        claimJob = null
        progressJob?.cancel()
        progressJob = null
        claimedId = null
        previewingId = null
        isRendering = false
        progress = 0f
        isPaused = false
        positionMs = 0L
        durationMs = 0L
        player?.volume = 0f
        player?.stop()
        player?.clearMediaItems()
    }

    /** Only the card that holds the preview can give it up, so a card leaving the
     * screen cannot cancel a preview that has already moved on to another. */
    fun releaseIfHeldBy(videoId: String) {
        if (claimedId == videoId || previewingId == videoId) release()
    }

    fun destroy() {
        release()
        player?.release()
        player = null
        CacheManager.setVideoPlaybackActive(CACHE_OWNER, false)
    }

    private fun skipReason(video: VideoItem): String = when {
        video.isLive -> "live"
        LocalVideo.isDeviceVideoId(video.videoId) -> "device file"
        video.videoId.startsWith("external:") -> "external"
        YouTubeRateLimit.isHeld() -> "rate limited"
        YouTubeRepository.isBotCheckVerdictActive() -> "bot check"
        isMetered() -> "metered connection"
        else -> "eligible"
    }

    private fun isPreviewable(video: VideoItem): Boolean {
        if (video.isLive) return false
        if (LocalVideo.isDeviceVideoId(video.videoId)) return false
        if (video.videoId.startsWith("external:")) return false
        if (YouTubeRateLimit.isHeld()) return false
        // A preview resolution is not marked automatic - it runs in the shared
        // resolution cache's own scope - so the verdict is checked here.
        if (YouTubeRepository.isBotCheckVerdictActive()) return false
        if (isMetered()) return false
        return true
    }

    /**
     * Data Saver and mobile data both count as metered. Asked per claim rather
     * than cached: this is exactly the setting that changes while the app is
     * open, walking out of the house with the feed already on screen.
     */
    private fun isMetered(): Boolean = runCatching {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        // Mobile data counts as metered, and refusing every metered network
        // meant previews never played on 5G/4G - which looked exactly like the
        // feature not working. Now only an active Data Saver blocks them: its
        // status says ENABLED only on a metered network, so Wi-Fi is never
        // affected by it.
        manager.isActiveNetworkMetered &&
            manager.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }.getOrDefault(false)

    /**
     * The rendition matching the user's default video quality preference,
     * never HDR (previews exclude HDR at resolve time) and never live.
     *
     * Ranked on the `resolution` label via [defaultForPreference] - the same
     * rule the watch page and Shorts use - never on [VideoQuality.height],
     * which is 0 for entries whose resolver never declared both dimensions.
     * Ordering by height silently treated "unknown" as "smallest" and handed
     * back a 1440p VP9 stream the decoder refused to initialise.
     */
    private suspend fun resolve(videoId: String): VideoQuality? = withTimeoutOrNull(RESOLVE_BUDGET_MS) {
        runCatching {
            val streams = repository.getVideoStreamResult(videoId, includeHdr = false)
            seekPreview = streams.seekPreview
            val playable = streams.qualities
                .filterNot { it.isHdr || it.isLive }
            // Same pick as opening the video: the user's default quality for
            // this network, highest-first ladder, first entry at or below the
            // target - capped at what this panel can show, so a preview never
            // opens a 4K stream on a 720p phone. Adaptive manifests stay
            // eligible - most videos resolve to an adaptive ladder and nothing
            // else, so excluding them left an empty list and a preview that
            // silently never started.
            playable.defaultForPreference(
                themePreferences.getDefaultVideoQuality(),
                context.deviceVideoHeightCap()
            )
        }.onFailure { error ->
            if (error is kotlinx.coroutines.CancellationException) throw error
            KLog.w(TAG, "Preview resolve failed for $videoId", error)
        }.getOrNull()
    }

    private fun start(videoId: String, quality: VideoQuality) {
        KLog.d(TAG, "Starting preview of $videoId")
        val active = player ?: buildPlayer().also { player = it }
        previewingId = videoId
        progress = 0f
        isRendering = false
        // The mute choice is global: every preview follows the last toggle.
        isPaused = false
        positionMs = 0L
        durationMs = 0L
        active.volume = if (isMuted) 0f else 1f

        if (quality.isDASH) {
            // Feeding a manifest to ProgressiveMediaSource fails extraction
            // outright; the MediaSourceFactory on the player builds the right
            // source from the MIME type.
            active.setMediaItem(
                MediaItem.Builder()
                    .setUri(quality.url)
                    .setMimeType(adaptivePreviewMimeType(quality))
                    .build()
            )
            active.prepare()
            active.play()
            trackProgress(active, videoId)
            return
        }

        val factory = CacheManager.createVideoPlaybackDataSourceFactory(context, shorts = false)
        val videoSource = ProgressiveMediaSource.Factory(factory)
            .createMediaSource(MediaItem.fromUri(quality.url))
        val audioUrl = quality.audioUrl
        // The audio track is loaded and then silenced rather than dropped: a
        // video-only rendition of a merged stream desynchronises its own
        // timeline on some sources, and volume 0 costs a few kilobytes against
        // a preview that stutters.
        if (audioUrl != null) {
            active.setMediaSource(
                MergingMediaSource(
                    true,
                    videoSource,
                    ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(audioUrl)),
                )
            )
        } else {
            active.setMediaSource(videoSource)
        }
        active.prepare()
        active.play()
        trackProgress(active, videoId)
    }

    /** MIME for an adaptive quality; both DASH and HLS arrive with isDASH set. */
    private fun adaptivePreviewMimeType(quality: VideoQuality): String =
        if (quality.url.contains(".m3u8")) androidx.media3.common.MimeTypes.APPLICATION_M3U8
        else androidx.media3.common.MimeTypes.APPLICATION_MPD

    private fun trackProgress(active: ExoPlayer, videoId: String) {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive && previewingId == videoId) {
                val duration = active.duration
                val position = active.currentPosition.coerceAtLeast(0L)
                progress = if (duration > 0) {
                    (position.toFloat() / duration).coerceIn(0f, 1f)
                } else 0f
                positionMs = position
                durationMs = duration.takeIf { it > 0L } ?: 0L
                PreviewResume.record(videoId, position, durationMs)
                delay(250)
            }
        }
    }

    private fun buildPlayer(): ExoPlayer {
        CacheManager.setVideoPlaybackActive(CACHE_OWNER, true)
        val loadControl = DefaultLoadControl.Builder()
            // A preview only ever plays the opening, so a long buffer is data
            // spent on seconds nobody reaches.
            .setBufferDurationsMs(2_000, 8_000, 500, 1_000)
            .build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(CacheManager.createVideoPlaybackDataSourceFactory(context, shorts = false)))
            .setLoadControl(loadControl)
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        KLog.d(TAG, "First frame for $previewingId")
                        isRendering = true
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        // A preview that cannot play is a thumbnail. Nothing is
                        // shown to the user: they did not ask for this.
                        KLog.w(TAG, "Preview playback failed", error)
                        release()
                    }
                })
            }
    }

    private companion object {
        const val TAG = "InlinePreview"
        const val CACHE_OWNER = "inline_preview"
    }
}

/**
 * Null when previews are off, which is the whole of the feature's cost when it
 * is disabled: cards read a null local and draw exactly what they drew before.
 */
val LocalInlinePreview = compositionLocalOf<InlinePreviewController?> { null }

/**
 * Builds the controller for a feed, and tears it down with the screen.
 *
 * Also stops on every lifecycle pause, so backgrounding the app or turning the
 * screen off cannot leave a video decoding behind a locked screen.
 */
@Composable
fun rememberInlinePreviewController(enabled: Boolean): InlinePreviewController? {
    // Built either way and returned only when enabled, rather than returning
    // early on the flag: an early return before the remembers below changes the
    // shape of the composition when the setting is toggled with the feed open,
    // which is exactly when someone turning it on is looking at it. Nothing is
    // spent while it is off - the player is built on the first preview, not
    // here.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context) {
        InlinePreviewController(
            context = context.applicationContext,
            repository = YouTubeRepository(context.applicationContext),
            scope = scope,
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> controller.setAppForeground(false)
                Lifecycle.Event.ON_RESUME -> controller.setAppForeground(true)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // The screen's own lifecycle owner may not see the app being left, so
        // the Activity's is watched too.
        var ctx: Context? = context
        while (ctx is android.content.ContextWrapper && ctx !is LifecycleOwner) ctx = ctx.baseContext
        val activityOwner = (ctx as? LifecycleOwner)?.takeIf { it !== lifecycleOwner }
        activityOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            activityOwner?.lifecycle?.removeObserver(observer)
            controller.destroy()
        }
    }
    LaunchedEffect(controller, enabled) {
        KLog.d("InlinePreview", "Controller enabled=$enabled")
        if (!enabled) controller.release()
    }
    return controller.takeIf { enabled }
}

/**
 * Wires one card to the coordinator: claims the preview when the card is
 * settled and visible enough, gives it up when it is not.
 *
 * [visibility] is a lambda rather than a value so the card can report a
 * fraction that changes every frame of a scroll without recomposing itself to
 * do it.
 */
@Composable
fun InlinePreviewClaim(
    video: VideoItem,
    visibility: () -> Float,
) {
    val controller = LocalInlinePreview.current ?: return
    val settled = controller.isListSettled
    DisposableEffect(controller, video.videoId) {
        onDispose { controller.forget(video.videoId) }
    }
    LaunchedEffect(controller, video.videoId, settled) {
        if (!settled && controller.previewingId != video.videoId &&
            controller.touchedId != video.videoId
        ) {
            // A card still waiting out its dwell gives up the claim when the
            // list moves; the dwell starts again from zero once it settles.
            // The card that is already PLAYING keeps reporting instead, so the
            // controller can keep it running through a scroll.
            controller.releaseIfHeldBy(video.videoId)
            return@LaunchedEffect
        }
        // Polled rather than driven by the layout pass: the card reports its
        // visibility into a state nothing reads during composition, so a scroll
        // moves the number without recomposing ten cards a frame to do it.
        // Reporting only - the controller decides who plays, because that
        // decision needs every card's number and a card only knows its own.
        while (isActive) {
            controller.report(video, visibility())
            delay(POLL_MS)
        }
    }
}

/**
 * How much of this card is on screen, vertically.
 *
 * Written into a float state the card does not read in composition - only the
 * claim's polling lambda does - so a scroll updates it without recomposing
 * every card on every frame.
 */
fun LayoutCoordinates.visibleVerticalFraction(): Float {
    val height = size.height.toFloat()
    if (height <= 0f) return 0f
    val bounds = boundsInWindow()
    return ((bounds.bottom - bounds.top) / height).coerceIn(0f, 1f)
}

/**
 * The moving picture itself, drawn over the card's thumbnail.
 *
 * Only the one card holding the preview composes this, which is what keeps a
 * single player attached to a single surface - handing an ExoPlayer to a second
 * PlayerView detaches it from the first, and both cards would end up blank.
 */
@OptIn(UnstableApi::class)
@Composable
fun InlinePreviewSurface(
    controller: InlinePreviewController,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
) {
    val player = controller.exoPlayer ?: return
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            // A TextureView, through the mini player's layout (surface_type has
            // no setter). [scar] PlayerView's default SurfaceView is composited
            // behind the window, outside Compose's drawing order, so fullscreen
            // video - a SurfaceView too - could end up beneath a card's preview
            // and show it on top of the picture. In-window, the preview is
            // covered by whatever is drawn over the feed, like any other view.
            (android.view.LayoutInflater.from(ctx)
                .inflate(com.jodx.videomusic.R.layout.mini_video_surface, null) as androidx.media3.ui.PlayerView)
                .apply {
                    useController = false
                    resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
        },
        update = { view -> view.player = player },
        onRelease = { view -> view.player = null },
        modifier = modifier,
    )
}

/**
 * How far into a card's preview the viewer got, so opening that video carries
 * on from there instead of from zero. Taken once by the player on open.
 */
object PreviewResume {
    private var videoId: String? = null
    private var positionMs = 0L
    private var durationMs = 0L
    private var at = 0L

    @Synchronized
    fun record(id: String, position: Long, duration: Long) {
        videoId = id
        positionMs = position
        durationMs = duration
        at = SystemClock.elapsedRealtime()
    }

    /** The preview position for [id] if it was just watched, else null. Consumed on read. */
    @Synchronized
    fun take(id: String): Long? {
        if (videoId != id) return null
        val fresh = SystemClock.elapsedRealtime() - at < 60_000L
        val usable = positionMs >= 1_500L && (durationMs <= 0L || positionMs < durationMs - 3_000L)
        videoId = null
        return positionMs.takeIf { fresh && usable }
    }
}

internal fun previewTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0L)
    return "%d:%02d".format(total / 60, total % 60)
}

/** Thin draggable seek bar for a card's preview; taps and drags both seek. */
@Composable
fun PreviewSeekBar(
    fraction: Float,
    onSeek: (Float) -> Unit,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    seekPreview: com.jodx.videomusic.data.VideoSeekPreview? = null,
    durationMs: Long = 0L,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragFraction else fraction
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = modifier) {
    if (dragging && durationMs > 0L) {
        val cardWidth = if (seekPreview?.isUsable == true) 144.dp else 72.dp
        SeekPreviewCard(
            preview = seekPreview,
            positionMs = (durationMs * dragFraction).toLong(),
            modifier = androidx.compose.ui.Modifier
                .align(androidx.compose.ui.Alignment.TopStart)
                .wrapContentSize(androidx.compose.ui.Alignment.TopStart, unbounded = true)
                .offset(
                    x = (maxWidth * dragFraction - cardWidth / 2)
                        .coerceIn(0.dp, (maxWidth - cardWidth).coerceAtLeast(0.dp)),
                    y = if (seekPreview?.isUsable == true) (-112).dp else (-34).dp,
                ),
        )
    }
    androidx.compose.foundation.Canvas(
        modifier = androidx.compose.ui.Modifier
            .fillMaxSize()
            .androidx_pointerInputSeek(
                onStart = { f -> dragging = true; dragFraction = f; onSeek(f) },
                onMove = { f -> dragFraction = f; onSeek(f) },
                onEnd = { dragging = false },
            )
    ) {
        val centerY = size.height / 2f
        val barH = 3.dp.toPx()
        drawRoundRect(
            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f),
            topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barH / 2),
            size = androidx.compose.ui.geometry.Size(size.width, barH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barH),
        )
        drawRoundRect(
            color = accent,
            topLeft = androidx.compose.ui.geometry.Offset(0f, centerY - barH / 2),
            size = androidx.compose.ui.geometry.Size(size.width * shown.coerceIn(0f, 1f), barH),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(barH),
        )
        drawCircle(
            color = accent,
            radius = if (dragging) 8.dp.toPx() else 6.dp.toPx(),
            center = androidx.compose.ui.geometry.Offset(size.width * shown.coerceIn(0f, 1f), centerY),
        )
    }
    }
}

private fun androidx.compose.ui.Modifier.androidx_pointerInputSeek(
    onStart: (Float) -> Unit,
    onMove: (Float) -> Unit,
    onEnd: () -> Unit,
): androidx.compose.ui.Modifier = this.pointerInput(Unit) {
    detectTapGestures { offset -> onStart((offset.x / size.width).coerceIn(0f, 1f)); onEnd() }
}.pointerInput(Unit) {
    detectHorizontalDragGestures(
        onDragStart = { offset -> onStart((offset.x / size.width).coerceIn(0f, 1f)) },
        onDragEnd = { onEnd() },
        onDragCancel = { onEnd() },
    ) { change, _ ->
        change.consume()
        onMove((change.position.x / size.width).coerceIn(0f, 1f))
    }
}
