package com.jodx.videomusic.listentogether

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.media.AudioManager
import androidx.media3.common.Player
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.SongSource
import com.jodx.videomusic.data.VideoItem
import com.jodx.videomusic.ui.player.PlayerViewModel
import com.jodx.videomusic.ui.video.VideoPlayerViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

private const val VIDEO = "jodx:video"
private val youtubeId = Regex("[A-Za-z0-9_-]{11}")

/** Connects the room to JODX's song player and video player. */
@Composable
fun ListenTogetherBridge(music: PlayerViewModel, video: VideoPlayerViewModel) {
    val ui by ListenTogether.ui.collectAsState()
    val resend by ListenTogether.resend.collectAsState()
    val cfg by ListenTogetherPrefs.state.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(Unit) { ListenTogetherPrefs.init(context) }
    androidx.compose.runtime.SideEffect {
        ListenTogether.trackProvider = {
            val v = video.currentVideo.value
            val s = music.currentSong.value
            val song = if (s != null && music.isPlaying.value) s else null
            when {
                song != null -> TrackInfo(song.id, song.title, song.artist, song.album, song.duration, song.thumbnailUrl)
                v != null -> TrackInfo(v.videoId, v.title, v.channelName, VIDEO, v.duration * 1000, v.thumbnailUrl)
                s != null -> TrackInfo(s.id, s.title, s.artist, s.album, s.duration, s.thumbnailUrl)
                else -> null
            }?.takeIf { youtubeId.matches(it.id) }
        }
    }

    // Host: broadcast the phone's media volume so guests can follow it.
    LaunchedEffect(ui.isHost, cfg.syncHostVolume) {
        if (!ui.isHost || !cfg.syncHostVolume) return@LaunchedEffect
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        var last = -1
        while (true) {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (cur != last) {
                last = cur
                ListenTogether.sendVolume(cur.toFloat() / max)
            }
            delay(1000)
        }
    }

    // Guest: follow the host volume (when enabled).
    LaunchedEffect(ui.volume, ui.isHost, cfg.syncHostVolume) {
        val v = ui.volume ?: return@LaunchedEffect
        if (ui.isHost || !cfg.syncHostVolume || ui.roomCode == null) return@LaunchedEffect
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, (v * max).toInt().coerceIn(0, max), 0) }
    }

    // Host: watch whichever player is active and tell the room.
    LaunchedEffect(ui.isHost, resend) {
        if (!ui.isHost) return@LaunchedEffect
        var sentId: String? = null
        var sentPlaying = false
        var anchorPosition = 0L
        var anchorTime = 0L
        var videoActive = false
        while (true) {
            delay(500)
            val v = video.currentVideo.value
            val s = music.currentSong.value
            if (v != null && video.isPlaying.value) videoActive = true
            else if (s != null && music.isPlaying.value) videoActive = false
            if (v == null) videoActive = false

            val track = if (videoActive && v != null) {
                TrackInfo(v.videoId, v.title, v.channelName, VIDEO, v.duration * 1000, v.thumbnailUrl)
            } else if (s != null) {
                TrackInfo(s.id, s.title, s.artist, s.album, s.duration, s.thumbnailUrl)
            } else continue
            // Files on this phone do not exist on anyone else's.
            if (!youtubeId.matches(track.id)) continue

            val playing = if (videoActive) video.isPlaying.value else music.isPlaying.value
            val position = if (videoActive) video.exoPlayer?.currentPosition ?: 0L else music.progress.value
            val now = SystemClock.elapsedRealtime()
            val expected = anchorPosition + if (sentPlaying) now - anchorTime else 0L
            val changed = track.id != sentId

            fun action(name: String) = ListenTogether.send(
                MessageTypes.PLAYBACK_ACTION,
                PlaybackActionPayload(name, track.id, position, trackInfo = track),
            )

            if (changed) action(PlaybackActions.CHANGE_TRACK)
            if (changed || playing != sentPlaying) {
                action(if (playing) PlaybackActions.PLAY else PlaybackActions.PAUSE)
            } else if (abs(position - expected) > 2500) {
                action(PlaybackActions.SEEK)
            } else continue
            sentId = track.id
            sentPlaying = playing
            anchorPosition = position
            anchorTime = now
        }
    }

    // Guest: follow the host.
    LaunchedEffect(ui.roomCode, ui.isHost) {
        if (ui.roomCode == null || ui.isHost) return@LaunchedEffect
        var loadedId: String? = null
        var readyId: String? = null
        ListenTogether.remote.collectLatest { remote ->
            if (remote == null) return@collectLatest
            val track = remote.track
            val isVideo = track.album == VIDEO

            if (track.id != loadedId) {
                loadedId = track.id
                readyId = null
                if (isVideo) {
                    music.pause()
                    video.playVideo(
                        VideoItem(
                            videoId = track.id, title = track.title, channelName = track.artist,
                            thumbnailUrl = track.thumbnail, duration = track.duration / 1000, viewCount = "",
                        ),
                    )
                } else {
                    video.pause()
                    music.playSong(
                        Song(
                            id = track.id, title = track.title, artist = track.artist,
                            album = track.album.orEmpty(), duration = track.duration,
                            thumbnailUrl = track.thumbnail, source = SongSource.YOUTUBE,
                        ),
                    )
                }
            }
            if (readyId != track.id) {
                // Wait (at most 20 s) until this phone has the track ready.
                for (i in 0 until 100) {
                    delay(200)
                    val ready = if (isVideo) {
                        video.currentVideo.value?.videoId == track.id &&
                            video.exoPlayer?.playbackState == Player.STATE_READY
                    } else {
                        music.currentSong.value?.id == track.id && music.isPlaying.value
                    }
                    if (ready) break
                }
                readyId = track.id
                ListenTogether.send(MessageTypes.BUFFER_READY, BufferReadyPayload(track.id, remote.revision))
            }

            // Keep in step: same play state, and never more than 3 s apart.
            var first = true
            while (true) {
                val current = if (isVideo) video.currentVideo.value?.videoId else music.currentSong.value?.id
                if (current == track.id) {
                    val playing = if (isVideo) video.isPlaying.value else music.isPlaying.value
                    val position = if (isVideo) video.exoPlayer?.currentPosition ?: 0L else music.progress.value
                    val target = remote.positionNow()
                    if (abs(position - target) > if (first) 1000 else 3000) {
                        if (isVideo) video.seekTo(target) else music.seekTo(target)
                    }
                    if (remote.playing && !playing) {
                        if (isVideo) video.exoPlayer?.play() else music.togglePlayPause()
                    } else if (!remote.playing && playing) {
                        if (isVideo) video.pause() else music.pause()
                    }
                    first = false
                }
                delay(1500)
            }
        }
    }
}
