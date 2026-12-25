package com.jodx.videomusic.listentogether

import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    LaunchedEffect(Unit) {
        ListenTogetherPrefs.init(context)
        ListenTogetherChat.appContext = context.applicationContext
    }
    androidx.compose.runtime.SideEffect {
        ListenTogether.positionProvider = {
            if (ListenTogether.trackProvider?.invoke()?.album == VIDEO) video.exoPlayer?.currentPosition ?: 0L
            else music.positionNow()
        }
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

    val appContext = androidx.compose.ui.platform.LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        fun kickAll() { ListenTogether.kick(); ListenTogetherChat.kick() }
        val cm = appContext.getSystemService(android.net.ConnectivityManager::class.java)
        val callback = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = kickAll()
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                ListenTogetherChat.appVisible = true
                kickAll()
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                ListenTogetherChat.appVisible = false
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            runCatching { cm?.unregisterNetworkCallback(callback) }
            lifecycle.removeObserver(observer)
        }
    }

    val solo by ListenTogether.solo.collectAsState()
    val blocked by ListenTogether.blocked.collectAsState()
    var openChat by remember { mutableStateOf(false) }
    fun goToRoom(track: TrackInfo?) {
        ListenTogether.blocked.value = null
        ListenTogether.draftSong.value = track
        ListenTogether.solo.value = false
        openChat = true
    }
    blocked?.let { b ->
        AlertDialog(
            onDismissRequest = { ListenTogether.blocked.value = null },
            title = { Text("Listening together") },
            text = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("You are in a live room, so the host picks what plays.")
                    if (b.track != null) Button({ goToRoom(b.track) }, Modifier.fillMaxWidth()) { Text("Suggest music") }
                    OutlinedButton(
                        {
                            ListenTogether.blocked.value = null
                            ListenTogether.solo.value = true
                            ListenTogether.asLocal { b.play() }
                        },
                        Modifier.fillMaxWidth(),
                    ) { Text("Play on my phone") }
                    OutlinedButton({ goToRoom(null) }, Modifier.fillMaxWidth()) { Text("Go to live room") }
                }
            },
            confirmButton = { TextButton({ ListenTogether.blocked.value = null }) { Text("Cancel") } },
        )
    }
    if (openChat && ui.roomCode != null) ListenTogetherDialog(onDismiss = { openChat = false }, openChat = true)

    // Listening alone: still report ready, so the room never waits for this phone.
    LaunchedEffect(solo) {
        if (!solo) return@LaunchedEffect
        ListenTogether.remote.collect {
            if (it != null) ListenTogether.send(MessageTypes.BUFFER_READY, BufferReadyPayload(it.track.id, it.revision))
        }
    }

    // Host: play a song that was picked from the chat.
    val playRequest by ListenTogether.playRequest.collectAsState()
    LaunchedEffect(playRequest) {
        val t = playRequest ?: return@LaunchedEffect
        ListenTogether.playRequest.value = null
        if (!ui.isHost) return@LaunchedEffect
        if (t.album == VIDEO) {
            music.pause()
            video.playVideo(
                VideoItem(
                    videoId = t.id, title = t.title, channelName = t.artist,
                    thumbnailUrl = t.thumbnail, duration = t.duration / 1000, viewCount = "",
                ),
            )
        } else {
            video.pause()
            music.playSong(
                Song(
                    id = t.id, title = t.title, artist = t.artist, album = t.album.orEmpty(),
                    duration = t.duration, thumbnailUrl = t.thumbnail, source = SongSource.YOUTUBE,
                ),
            )
        }
    }

    // Notification tap and invite links.
    val chatRequest by ListenTogether.openChatRequest.collectAsState()
    LaunchedEffect(chatRequest) {
        if (chatRequest) { ListenTogether.openChatRequest.value = false; openChat = true }
    }
    val invite by ListenTogether.invite.collectAsState()
    var openRoom by remember { mutableStateOf(false) }
    invite?.let { code ->
        AlertDialog(
            onDismissRequest = { ListenTogether.invite.value = null },
            title = { Text("Join this room?") },
            text = { Text("Room code $code" + if (ui.roomCode != null) ". You will leave your current room." else "") },
            confirmButton = {
                TextButton({
                    ListenTogether.invite.value = null
                    ListenTogetherPrefs.init(context)
                    val s = ListenTogetherPrefs.state.value
                    if (!s.enabled) {
                        android.widget.Toast.makeText(context, "Listen Together is turned off in settings", android.widget.Toast.LENGTH_SHORT).show()
                    } else if (ui.roomCode != code) {
                        if (ui.roomCode != null) ListenTogether.leave()
                        ListenTogether.join(s.server, code, s.username)
                    }
                    openRoom = true
                }) { Text("Join") }
            },
            dismissButton = { TextButton({ ListenTogether.invite.value = null }) { Text("Cancel") } },
        )
    }
    if (openRoom) ListenTogetherDialog(onDismiss = { openRoom = false })

    // Co-host requests (host phone) and "room closed" (guests).
    LaunchedEffect(ui.roomCode) {
        if (ui.roomCode == null) return@LaunchedEffect
        ListenTogetherChat.commands.collect { (command, arg) ->
            val chat = ListenTogetherChat.state.value
            val isVideo = chat.now?.song?.album == VIDEO
            val members = ListenTogether.ui.value.users.count { it.isConnected }.coerceAtLeast(1)
            fun play(item: QueueItem) {
                ListenTogetherChat.suggestedBy[item.song.id] = item.name
                ListenTogetherChat.updateQueue(item, done = true)
                ListenTogether.playRequest.value = item.song
            }
            when (command) {
                "toggle" -> if (!isVideo) music.togglePlayPause()
                else if (video.isPlaying.value) video.pause() else video.exoPlayer?.play()
                "skip" -> chat.nextInQueue(members)?.let { play(it) } ?: run { if (!isVideo) music.skipToNext() }
                "play" -> chat.queue[arg]?.takeIf { !it.done }?.let { play(it) }
                "end" -> {
                    music.pause()
                    video.pause()
                    ListenTogether.leave()
                    android.widget.Toast.makeText(context, "The host closed the room", android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Host: sleep timer.
    val sleepAt by ListenTogether.sleepAt.collectAsState()
    LaunchedEffect(sleepAt, ui.isHost) {
        if (sleepAt <= 0L || !ui.isHost) return@LaunchedEffect
        delay((sleepAt - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        music.pause()
        video.pause()
        ListenTogetherChat.endRoom()
        delay(1_500)
        ListenTogether.leave()
    }

    // Host: announce the song on air, then run the shared queue and skip votes.
    LaunchedEffect(ui.roomCode, ui.isHost) {
        if (ui.roomCode == null || !ui.isHost) return@LaunchedEffect
        var announced: String? = null
        var advancedAt = 0L
        while (true) {
            delay(700)
            val track = ListenTogether.trackProvider?.invoke() ?: continue
            if (track.id != announced) {
                if (ListenTogetherChat.announce(track)) {
                    announced = track.id
                    ListenTogether.upNext.value = null
                }
                continue
            }
            val chat = ListenTogetherChat.state.value
            val now = chat.now ?: continue
            if (now.song.id != track.id || advancedAt == now.at) continue
            val members = ListenTogether.ui.value.users.count { it.isConnected }.coerceAtLeast(1)
            val isVideo = track.album == VIDEO
            val position = if (isVideo) video.exoPlayer?.currentPosition ?: 0L else music.positionNow()
            val playing = if (isVideo) video.isPlaying.value else music.isPlaying.value
            val ending = playing && track.duration > 10_000 && track.duration - position in 0L..2_500L
            val skip = chat.skipVotes() * 2 > members
            if (!ending && !skip) continue
            val lined = ListenTogether.upNext.value
            val next = chat.nextInQueue(members)
            if (lined != null) {
                advancedAt = now.at
                if (lined.album != VIDEO && !isVideo) {
                    if (skip) music.skipToNext()
                } else ListenTogether.playRequest.value = lined
            } else if (next != null) {
                advancedAt = now.at
                ListenTogetherChat.suggestedBy[next.song.id] = next.name
                ListenTogetherChat.updateQueue(next, done = true)
                ListenTogether.playRequest.value = next.song
            } else if (skip && !isVideo) {
                advancedAt = now.at
                music.skipToNext()
            }
        }
    }

    // Host: "Play next".
    val nextRequest by ListenTogether.nextRequest.collectAsState()
    LaunchedEffect(nextRequest) {
        val t = nextRequest ?: return@LaunchedEffect
        ListenTogether.nextRequest.value = null
        if (!ui.isHost) return@LaunchedEffect
        ListenTogether.upNext.value = t
        // Songs after a song use the player's own queue; anything with video is started when this one ends.
        if (t.album != VIDEO && ListenTogether.trackProvider?.invoke()?.album != VIDEO) {
            music.playNext(
                Song(
                    id = t.id, title = t.title, artist = t.artist, album = t.album.orEmpty(),
                    duration = t.duration, thumbnailUrl = t.thumbnail, source = SongSource.YOUTUBE,
                ),
            )
        }
        android.widget.Toast.makeText(context, "Plays next: ${t.title}", android.widget.Toast.LENGTH_SHORT).show()
    }

    // Host: jump to a moment someone shared.
    val moment by ListenTogether.momentRequest.collectAsState()
    LaunchedEffect(moment) {
        val (track, at) = moment ?: return@LaunchedEffect
        if (ui.isHost) {
            val isVideo = track.album == VIDEO
            fun current() = if (isVideo) video.currentVideo.value?.videoId else music.currentSong.value?.id
            if (current() != track.id) {
                ListenTogether.playRequest.value = track
                for (i in 0 until 50) {
                    delay(300)
                    val ready = current() == track.id && if (isVideo) video.exoPlayer?.playbackState == Player.STATE_READY
                    else music.isPlaying.value
                    if (ready) break
                }
            }
            if (current() == track.id) { if (isVideo) video.seekTo(at) else music.seekTo(at) }
        }
        ListenTogether.momentRequest.value = null
    }

    // Guest: follow the host volume (when enabled).
    LaunchedEffect(ui.volume, ui.isHost, cfg.syncHostVolume) {
        val v = ui.volume ?: return@LaunchedEffect
        if (solo || ui.isHost || !cfg.syncHostVolume || ui.roomCode == null) return@LaunchedEffect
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
            delay(200)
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
            val position = if (videoActive) video.exoPlayer?.currentPosition ?: 0L else music.positionNow()
            val now = SystemClock.elapsedRealtime()
            val expected = anchorPosition + if (sentPlaying) now - anchorTime else 0L
            val changed = track.id != sentId

            fun action(name: String) = ListenTogether.send(
                MessageTypes.PLAYBACK_ACTION,
                PlaybackActionPayload(
                    name, track.id, position, trackInfo = track, capturedAtServerTime = ListenTogether.serverNow(),
                ),
            )

            if (changed) action(PlaybackActions.CHANGE_TRACK)
            if (changed || playing != sentPlaying) {
                action(if (playing) PlaybackActions.PLAY else PlaybackActions.PAUSE)
            } else if (abs(position - expected) > 1000) {
                action(PlaybackActions.SEEK)
            } else continue
            sentId = track.id
            sentPlaying = playing
            anchorPosition = position
            anchorTime = now
        }
    }

    // Guest: tell the Reconnect button whether this phone matches the room.
    LaunchedEffect(ui.roomCode, ui.isHost, solo) {
        while (ui.roomCode != null && !ui.isHost) {
            val r = ListenTogether.remote.value
            ListenTogether.inSync.value = if (solo || r == null) r == null && !solo else {
                val isVid = r.track.album == VIDEO
                val current = if (isVid) video.currentVideo.value?.videoId else music.currentSong.value?.id
                val playing = if (isVid) video.isPlaying.value else music.isPlaying.value
                current == r.track.id && playing == r.playing
            }
            delay(700)
        }
        ListenTogether.inSync.value = true
    }

    // New chat message: a small banner at the top, unless the chat is already open.
    val chatState by ListenTogetherChat.state.collectAsState()
    val settings by ListenTogetherPrefs.state.collectAsState()
    val chatOnScreen by ListenTogether.chatOpen.collectAsState()
    var banner by remember { mutableStateOf<ChatMessage?>(null) }
    var lastSeen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(chatState.messages.lastOrNull()?.id) {
        val m = chatState.messages.lastOrNull() ?: return@LaunchedEffect
        if (m.id == lastSeen) return@LaunchedEffect
        lastSeen = m.id
        // Skip my own and old messages replayed when joining.
        if (m.userId != ui.userId && System.currentTimeMillis() - m.time < 15_000 && (settings.chatPopup || m.mentions(settings.username)) && !chatOnScreen) banner = m
    }
    LaunchedEffect(ui.roomCode) { banner = null }
    banner?.let { m ->
        if (!chatOnScreen) ChatBanner(m, onOpen = { banner = null; openChat = true }, onDismiss = { banner = null })
    }

    // Guest: follow the host.
    val resyncTick by ListenTogether.resyncTick.collectAsState()
    LaunchedEffect(ui.roomCode, ui.isHost, solo, resyncTick) {
        if (ui.roomCode == null || ui.isHost || solo) return@LaunchedEffect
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
                    ListenTogether.asRoom { video.playVideo(
                        VideoItem(
                            videoId = track.id, title = track.title, channelName = track.artist,
                            thumbnailUrl = track.thumbnail, duration = track.duration / 1000, viewCount = "",
                        ),
                    ) }
                } else {
                    video.pause()
                    ListenTogether.asRoom { music.playSong(
                        Song(
                            id = track.id, title = track.title, artist = track.artist,
                            album = track.album.orEmpty(), duration = track.duration,
                            thumbnailUrl = track.thumbnail, source = SongSource.YOUTUBE,
                        ),
                    ) }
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

            // Keep in step: same play state, and position within 0.7 s.
            var first = true
            var lastSeek = 0L
            while (true) {
                val current = if (isVideo) video.currentVideo.value?.videoId else music.currentSong.value?.id
                if (current == track.id) {
                    val playing = if (isVideo) video.isPlaying.value else music.isPlaying.value
                    val position = if (isVideo) video.exoPlayer?.currentPosition ?: 0L else music.positionNow()
                    val target = remote.positionNow()
                    // Correct above 0.7 s; wait between seeks so a slow phone can finish buffering.
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (abs(position - target) > 700 && (first || now - lastSeek > 4000)) {
                        val aim = if (remote.playing) target + 250 else target
                        if (isVideo) video.seekTo(aim) else music.seekTo(aim)
                        lastSeek = now
                    }
                    if (remote.playing && !playing) {
                        if (isVideo) video.exoPlayer?.play() else music.togglePlayPause()
                    } else if (!remote.playing && playing) {
                        if (isVideo) video.pause() else music.pause()
                    }
                    first = false
                }
                delay(500)
            }
        }
    }
}
