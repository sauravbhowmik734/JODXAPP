package com.jodx.videomusic.presence

import android.content.Context
import android.os.SystemClock
import com.jodx.videomusic.data.IncognitoMode
import com.jodx.videomusic.discord.DiscordActivity
import com.jodx.videomusic.discord.DiscordRpcManager
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.hasWatchableVideo
import com.jodx.videomusic.util.KLog
import com.jodx.videomusic.widget.PlayerWidgetSnapshot
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Publishes what is playing in the music player to Discord as a Rich Presence
 * activity. Video playback never reaches this class.
 *
 * JODX has no DI framework, so this is a process singleton started from
 * `IvorMusicApplication`, and its playback feed is the widget snapshot
 * `MusicService` already publishes on every player event - the one place that
 * cannot be wrong about it - rather than a new MediaController bind per push.
 *
 * When a card is on the profile:
 * - Only while the switch is on (it is off by default) and Incognito is off.
 *   Incognito is read again at the push itself, so a card cannot slip out
 *   between the toggle and the flow that reports it.
 * - A playing track shows straight away. A frame is sent when something the
 *   card shows changes, or when the progress bar has drifted (a seek, a long
 *   buffer) - never on the position ticker and never on a timer.
 * - A pause swaps the card for a paused one, which is taken down after
 *   [DiscordPresence.PAUSE_LINGER_MS]. A pause never puts a card up on its own:
 *   a session restored paused at launch stays off the profile until it plays.
 * - Stopping the playback service takes the card down at once.
 *
 * Whenever no card is showing the connection is released too. A bound service
 * holds the Discord app's process up, and JODX must not be the reason Discord
 * stays alive while nothing is being shown.
 *
 * Connection attempts are throttled by [DiscordPresence.RETRY_INTERVAL_MS],
 * because the common case is a user who simply does not have Discord installed.
 *
 * Playback is never touched, delayed or gated by anything in here: every
 * failure is swallowed and every frame is fire-and-forget.
 */
object DiscordPresenceManager {

    private const val TAG = "DiscordPresence"

    private val lock = Mutex()

    private var scope: CoroutineScope? = null
    private var appContext: Context? = null
    private var started = false

    /** The switch is on and Incognito is off. False until the flows report. */
    @Volatile private var allowed = false
    @Volatile private var lastSnapshot: PlayerWidgetSnapshot? = null

    // Everything below is guarded by [lock].
    private var transport: DiscordTransport? = null
    /** Signature of the card on the profile; empty when none is showing. */
    private var lastKey = ""
    private var lastPushMs = 0L
    /** Wall-clock end of the progress bar last sent; 0 when it had none. */
    private var lastEndMs = 0L
    /** When the last connection attempt failed; 0 when the next may go now. */
    private var lastAttemptMs = 0L
    /** When the current pause began; 0 while playing. */
    private var pausedSinceMs = 0L
    private var pauseExpiry: Job? = null

    /**
     * What the video player is showing, as the gateway card needs it. Null from
     * the player means no video is open. [positionMs] is where playback was at
     * the moment of the report; a card is only rebuilt on a change or a seek.
     */
    data class VideoPresence(
        val videoId: String,
        val title: String,
        val channel: String,
        val thumbnailUrl: String?,
        val isPlaying: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val isLive: Boolean,
    )

    @Volatile private var lastVideo: VideoPresence? = null
    private var gatewayKey = ""
    private var gatewayEpoch = 0
    private var gatewayLastEndMs = 0L
    private var gatewayLastPushMs = 0L
    private var gatewayActive = false

    /**
     * A streamed song's real music video, found once per song. A streamed song's
     * own id is usually an audio upload whose picture is the album art (the
     * "banner"), so the card's Watch video button needs the other video.
     * Value is the video id, or "" when no trustworthy match exists (the card
     * then keeps its Get JODX button). Guarded by itself.
     */
    private val realVideoIds = object : LinkedHashMap<String, String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 48
    }
    private val realVideoInFlight = HashSet<String>()
    private var realVideoRepo: com.jodx.videomusic.data.YouTubeRepository? = null

    /**
     * The id of [m]'s real music video if already known, else null - and starts
     * the lookup, which re-runs the card when it lands. Never blocks the card.
     */
    private fun realVideoFor(m: PlayerWidgetSnapshot, context: Context): String? {
        val id = m.mediaId?.trim().orEmpty()
        if (!DiscordPresence.isYouTubeId(id) || m.title.isNullOrBlank()) return null
        val song = com.jodx.videomusic.data.Song(
            id = id,
            title = m.title.orEmpty(),
            artist = m.artist.orEmpty(),
            album = m.album.orEmpty(),
            duration = m.durationMs,
        )
        if (!song.hasWatchableVideo(context)) return null
        synchronized(realVideoIds) {
            realVideoIds[id]?.let { return it.ifEmpty { null } }
            if (!realVideoInFlight.add(id)) return null
        }
        scope?.launch {
            val found = try {
                if (!com.jodx.videomusic.data.VideoCanvasSource.isOfficialRelease(song)) {
                    ""
                } else {
                    val repo = realVideoRepo
                        ?: com.jodx.videomusic.data.YouTubeRepository(context).also { realVideoRepo = it }
                    val hit = com.jodx.videomusic.data.VideoCanvasSource.pick(
                        song,
                        repo.searchVideos(com.jodx.videomusic.data.VideoCanvasSource.query(song)),
                    )
                    hit?.videoId?.takeIf { it != id && DiscordPresence.isYouTubeId(it) }.orEmpty()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                synchronized(realVideoIds) { realVideoInFlight.remove(id) }
                throw e
            } catch (e: Exception) {
                KLog.w(TAG, "Real video lookup failed: ${e.message}")
                synchronized(realVideoIds) { realVideoInFlight.remove(id) }
                return@launch // not cached: the next card may well work
            }
            synchronized(realVideoIds) {
                realVideoIds[id] = found
                realVideoInFlight.remove(id)
            }
            if (found.isNotEmpty()) evaluate()
        }
        return null
    }

    /** Feeds the video player's state in. Pass null when the player closes. */
    fun onVideo(video: VideoPresence?) {
        lastVideo = video
        scope?.launch { evaluate() }
    }

    /** Starts the observer. Safe to call once from the Application. */
    @Synchronized
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        appContext = app
        val s = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope = s
        // ThemePreferences fans every write out to all instances through its
        // SharedPreferences listener, so this flow stays current no matter
        // which screen's instance the toggle was flipped through.
        val prefs = ThemePreferences(app)
        s.launch {
            combine(prefs.discordPresence, IncognitoMode.enabled(app)) { on, incognito ->
                on && !incognito
            }.distinctUntilChanged().collect {
                allowed = it
                // The Discord account login (gateway) restores itself from the
                // stored token once initialised.
                if (it) runCatching { DiscordRpcManager.init(app) }
                evaluate()
            }
        }
        // A gateway that finishes connecting (or drops) re-runs the decision.
        s.launch {
            DiscordRpcManager.connectionStatus.collect { evaluate() }
        }
        com.jodx.videomusic.discord.DiscordSettings.init(app)
        s.launch {
            com.jodx.videomusic.discord.DiscordSettings.state.collect { evaluate() }
        }
    }

    /**
     * Feeds one playback snapshot in. Called from `MusicService` beside the
     * widget publish; never blocks the caller.
     */
    fun onSnapshot(snapshot: PlayerWidgetSnapshot) {
        lastSnapshot = snapshot
        scope?.launch { evaluate() }
    }

    /** Takes the card down and lets go of Discord when the playback service goes away. */
    fun onServiceStopped() {
        // Forgotten, not just cleared: a snapshot left behind would be
        // republished by the next evaluation as a track still playing.
        lastSnapshot = null
        scope?.launch { evaluate() }
    }

    /**
     * Brings the profile in line with the newest snapshot. It reads
     * [lastSnapshot] rather than taking one, because evaluations are launched
     * per player event and are not guaranteed to run in the order they were
     * launched - an argument could be an older state than the one on screen.
     */
    private suspend fun evaluate() {
        lock.withLock {
            // Signed in to Discord inside JODX: the account's gateway carries
            // music and video. Otherwise the Discord app's own endpoint (music
            // only) is used, as before.
            if (allowed && DiscordRpcManager.isAuthorized()) {
                if (transport != null) hideAndRelease()
                evaluateGateway()
                return
            } else if (gatewayActive) {
                gatewayHide()
            }
            val now = SystemClock.elapsedRealtime()
            val context = appContext
            val snapshot = lastSnapshot
            if (
                !allowed || context == null || IncognitoMode.isEnabled(context) ||
                !DiscordPresence.isConfigured() ||
                snapshot == null || !snapshot.hasMedia || snapshot.title.isNullOrBlank()
            ) {
                endPause()
                hideAndRelease()
                return
            }

            if (snapshot.isPlaying) {
                endPause()
            } else {
                // Nothing on the profile: a pause has no card to replace.
                if (lastKey.isEmpty()) return
                if (pausedSinceMs == 0L) {
                    pausedSinceMs = now
                    // Paused players stop publishing, so the linger needs its
                    // own wake-up to take the card down.
                    pauseExpiry?.cancel()
                    pauseExpiry = scope?.launch {
                        delay(DiscordPresence.PAUSE_LINGER_MS)
                        evaluate()
                    }
                }
                if (now - pausedSinceMs >= DiscordPresence.PAUSE_LINGER_MS) {
                    hideAndRelease()
                    return
                }
            }

            val key = DiscordPresence.signature(snapshot)
            val wallNow = System.currentTimeMillis()
            val endMs = DiscordPresence.endTimeMs(snapshot, wallNow)
            if (key == lastKey && transport?.isOpen == true) {
                // Same card, live connection: only a moved progress bar is
                // worth a frame, and not more often than the push interval.
                val drifted = endMs != 0L && abs(endMs - lastEndMs) > DiscordPresence.SEEK_DRIFT_MS
                if (!drifted || now - lastPushMs < DiscordPresence.PUSH_INTERVAL_MS) return
            }

            val active = ensureConnected(context, now) ?: return
            val sent = runCatching {
                active.setActivity(DiscordPresence.buildActivity(snapshot, wallNow))
            }.onFailure {
                KLog.w(TAG, "Discord presence push failed: ${it.message}")
            }.getOrDefault(false)
            if (!sent) {
                // Transport died mid-push: drop it so the next evaluation
                // reconnects instead of writing into a dead connection.
                KLog.w(TAG, "Discord push rejected; dropping connection")
                runCatching { active.close() }
                transport = null
                lastAttemptMs = SystemClock.elapsedRealtime()
                return
            }
            lastKey = key
            lastPushMs = now
            lastEndMs = endMs
        }
    }

    /** Existing connection, or a new one if the retry throttle allows it. */
    private suspend fun ensureConnected(context: Context, now: Long): DiscordTransport? {
        val existing = transport
        if (existing != null) {
            if (existing.isOpen) return existing
            KLog.d(TAG, "Discord transport dead; reconnecting")
            runCatching { existing.close() }
            transport = null
        }
        if (lastAttemptMs != 0L && now - lastAttemptMs < DiscordPresence.RETRY_INTERVAL_MS) return null
        val fresh = DiscordIpcTransport.connectOrNull(context)
        if (fresh == null) {
            lastAttemptMs = SystemClock.elapsedRealtime()
            KLog.w(TAG, "Discord connect failed (app missing/signed-out/refusing?); retrying later")
            return null
        }
        lastAttemptMs = 0L
        transport = fresh
        return fresh
    }

    /** Brings the account's card in line with the newest music/video state. */
    private fun evaluateGateway() {
        val context = appContext
        val now = SystemClock.elapsedRealtime()
        val video = lastVideo
        val music = lastSnapshot?.takeIf { it.hasMedia && !it.title.isNullOrBlank() }
        if (context == null || IncognitoMode.isEnabled(context) || !DiscordRpcManager.isReady()) {
            if (context == null || IncognitoMode.isEnabled(context)) gatewayHide()
            return
        }
        // Video wins while it plays, or while it is the only thing there is.
        val useVideo = video != null && (video.isPlaying || music?.isPlaying != true)
        val playing = if (useVideo) video!!.isPlaying else music?.isPlaying == true
        if (!useVideo && music == null) {
            endPause(); gatewayHide(); return
        }
        if (playing) {
            endPause()
        } else {
            if (!gatewayActive) return
            if (pausedSinceMs == 0L) {
                pausedSinceMs = now
                pauseExpiry?.cancel()
                pauseExpiry = scope?.launch {
                    delay(DiscordPresence.PAUSE_LINGER_MS)
                    evaluate()
                }
            }
            if (now - pausedSinceMs >= DiscordPresence.PAUSE_LINGER_MS) {
                gatewayHide(); return
            }
        }

        val wallNow = System.currentTimeMillis()
        var key: String
        var activity: DiscordActivity
        val endMs: Long
        if (useVideo) {
            val v = video!!
            key = "v|${v.videoId}|${v.title}|${v.isPlaying}|${v.durationMs / 1000L}"
            val hasBar = v.isPlaying && !v.isLive && v.durationMs > 0L
            val start = wallNow - v.positionMs.coerceAtLeast(0L)
            endMs = if (hasBar) start + v.durationMs else 0L
            activity = DiscordActivity(
                activityType = DiscordActivity.TYPE_WATCHING,
                name = "JODX",
                state = v.channel.ifBlank { "YouTube" },
                details = v.title,
                startTimestamp = if (v.isPlaying) start else 0L,
                endTimestamp = endMs.takeIf { it != 0L },
                // The video's own picture, by its id: the feed's thumbnail URL
                // carries a long signed query that Discord's external-assets
                // call refuses, which left the card with a "?" image.
                largeImage = if (DiscordPresence.isYouTubeId(v.videoId)) {
                    "https://i.ytimg.com/vi/${v.videoId}/hqdefault.jpg"
                } else {
                    v.thumbnailUrl?.takeIf { it.startsWith("http") }
                },
                largeText = v.title,
                smallImage = null,
                smallText = null,
                button1Label = "Watch on YouTube",
                button1Url = "https://www.youtube.com/watch?v=${v.videoId}",
                button2Label = "Get JODX",
                button2Url = DiscordPresence.RELEASES_URL,
            )
        } else {
            val m = music!!
            key = "m|" + DiscordPresence.signature(m)
            val end = DiscordPresence.endTimeMs(m, wallNow)
            endMs = end
            val songUrl = DiscordPresence.link(DiscordPresence.songUrl(m))
            // Two ways in from the card: the first button opens the song as it
            // is (its banner, the album art), the second its real music video.
            val realVideo = realVideoFor(m, context)
            if (realVideo != null) key += "|wv=$realVideo"
            activity = DiscordActivity(
                activityType = DiscordActivity.TYPE_LISTENING,
                name = "JODX",
                state = m.artist?.takeIf { it.isNotBlank() } ?: "JODX",
                details = m.title,
                startTimestamp = if (end != 0L) end - m.durationMs else if (m.isPlaying) wallNow else 0L,
                endTimestamp = end.takeIf { it != 0L },
                largeImage = DiscordPresence.link(
                    com.jodx.videomusic.data.googleImageAtSize(m.artworkUri?.toString(), DiscordPresence.ARTWORK_PX),
                    DiscordPresence.MAX_IMAGE
                ),
                largeText = m.album,
                smallImage = null,
                smallText = null,
                button1Label = songUrl?.let { "Listen on YouTube Music" },
                button1Url = songUrl,
                button2Label = if (realVideo != null) "Watch video" else "Get JODX",
                button2Url = if (realVideo != null) "https://www.youtube.com/watch?v=$realVideo"
                else DiscordPresence.RELEASES_URL,
            )
        }

        val ui = com.jodx.videomusic.discord.DiscordSettings
        activity = if (useVideo) ui.apply(activity, video!!.title, video.channel, null)
        else ui.apply(activity, music!!.title, music.artist, music.album)
        key += "|" + ui.state.value.hashCode()

        if (key == gatewayKey) {
            // Same card: only a moved progress bar (a seek) earns another frame.
            val drifted = endMs != 0L && gatewayLastEndMs != 0L &&
                abs(endMs - gatewayLastEndMs) > DiscordPresence.SEEK_DRIFT_MS
            if (!drifted || now - gatewayLastPushMs < DiscordPresence.PUSH_INTERVAL_MS) return
            gatewayEpoch++
        }
        DiscordRpcManager.setActivity(
            activity = activity,
            songId = "$key#$gatewayEpoch",
            isPlaying = playing,
            status = ui.statusOf(),
        )
        gatewayKey = key
        gatewayLastEndMs = endMs
        gatewayLastPushMs = now
        gatewayActive = true
    }

    private fun gatewayHide() {
        gatewayKey = ""
        gatewayLastEndMs = 0L
        gatewayActive = false
        runCatching { DiscordRpcManager.clear() }
    }

    private fun endPause() {
        pausedSinceMs = 0L
        pauseExpiry?.cancel()
        pauseExpiry = null
    }

    /**
     * Takes the card down and releases the connection, and forgets the last
     * signature so the next real track is never deduped away as "unchanged".
     */
    private fun hideAndRelease() {
        lastKey = ""
        lastEndMs = 0L
        val active = transport ?: return
        transport = null
        runCatching { active.clearActivity() }
            .onFailure { KLog.d(TAG, "Discord presence clear ignored: ${it.message}") }
        runCatching { active.close() }
    }
}
