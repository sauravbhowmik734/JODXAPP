package com.jodx.videomusic.service

import android.os.SystemClock
import androidx.media3.common.Player
import com.jodx.videomusic.data.ExtraScrobbleRepository
import com.jodx.videomusic.data.LastFmListeningClock
import com.jodx.videomusic.data.LastFmRepository

/** Main-thread snapshots of the audible player also follow crossfade engine swaps. */
internal class LastFmPlaybackTracker(
    private val repository: LastFmRepository,
    private val monotonicMillis: () -> Long = SystemClock::elapsedRealtime,
    private val unixSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
    /** ListenBrainz and Sonosphere, scrobbled alongside Last.fm. */
    private val extras: ExtraScrobbleRepository? = null,
    private val nowPlayingEnabled: () -> Boolean = { true },
    private val delayPercent: () -> Int = { 50 },
    private val minSongSeconds: () -> Int = { 30 },
    private val maxDelaySeconds: () -> Int = { 240 }
) {
    private val clock = LastFmListeningClock()
    private var announced: String? = null
    private var lastRetry = 0L
    private var identity = ""
    private var generation = -1

    fun reset() { clock.reset(); announced = null }

    fun sample(player: Player) {
        val session = repository.state.value
        if (generation != repository.recordingGeneration) {
            reset(); generation = repository.recordingGeneration
        }
        val lastFmOn = repository.canScrobble()
        val extrasOn = extras?.canScrobble() == true
        if (!lastFmOn && !extrasOn) { reset(); return }
        val who = session.user + "|" + (extras?.identity ?: "")
        if (identity != who) { reset(); identity = who }
        val item = player.currentMediaItem ?: run { reset(); return }
        val artist = item.mediaMetadata.artist?.toString().orEmpty().trim()
        val title = item.mediaMetadata.title?.toString().orEmpty().trim()
        if (artist.isBlank() || title.isBlank() || player.isCurrentMediaItemLive || item.isUpload) { reset(); return }
        val id = item.queueItemId ?: item.mediaId
        val elapsed = monotonicMillis()
        val album = item.mediaMetadata.albumTitle?.toString().orEmpty()
        if (player.isPlaying && announced != id && !(lastFmOn && session.busy)) {
            if (nowPlayingEnabled()) {
                if (lastFmOn) repository.nowPlaying(artist, title, album, player.duration)
                if (extrasOn) extras?.nowPlaying(artist, title, album, player.duration)
            }
            announced = id
        }
        if (clock.sample(id, player.isPlaying, elapsed, unixSeconds(), player.duration, delayPercent(),
                minSongSeconds(), maxDelaySeconds())) {
            if (lastFmOn) repository.enqueue(artist, title, album, player.duration, clock.startedAt)
            if (extrasOn) extras?.enqueue(artist, title, album, player.duration, clock.startedAt)
        }
        if (elapsed - lastRetry >= 300_000) {
            lastRetry = elapsed
            repository.syncPending()
            extras?.syncPending()
        }
    }
}
