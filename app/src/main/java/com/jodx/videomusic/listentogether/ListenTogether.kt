package com.jodx.videomusic.listentogether

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

data class RoomUi(
    val status: String = "",
    val roomCode: String? = null,
    val userId: String = "",
    val hostId: String = "",
    val users: List<UserInfo> = emptyList(),
    val requests: List<JoinRequestPayload> = emptyList(),
    val suggestions: List<SuggestionReceivedPayload> = emptyList(),
    val connected: Boolean = true,
    val volume: Float? = null,
) {
    val isHost get() = roomCode != null && userId == hostId
}

/** What the host is playing. [at] is the local elapsedRealtime when [position] was true. */
data class Remote(val track: TrackInfo, val playing: Boolean, val position: Long, val at: Long, val revision: Long) {
    fun positionNow() = if (playing) position + SystemClock.elapsedRealtime() - at else position
}

object ListenTogether {
    const val DEFAULT_SERVER = "wss://metroserverx.meowery.eu/ws"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val codec = createListenTogetherMessageCodec()
    private val client = OkHttpClient()
    private var socket: WebSocket? = null
    private var pingJob: Job? = null
    private var token: String? = null
    private var retries = 0
    private var pingSequence = 0L
    private var url = DEFAULT_SERVER

    private val _ui = MutableStateFlow(RoomUi())
    val ui = _ui.asStateFlow()
    private val _remote = MutableStateFlow<Remote?>(null)
    val remote = _remote.asStateFlow()

    /** Set by the bridge: the track this phone is playing now (for "Suggest song"). */
    @Volatile var trackProvider: (() -> TrackInfo?)? = null

    /** Bumped when someone joins, so the host sends its current track again. */
    val resend = MutableStateFlow(0)

    fun create(server: String, name: String) =
        connect(server) { send(MessageTypes.CREATE_ROOM, CreateRoomPayload(name)) }

    fun join(server: String, code: String, name: String) =
        connect(server) { send(MessageTypes.JOIN_ROOM, JoinRoomPayload(code.trim().uppercase(), name)) }

    fun leave() {
        send(MessageTypes.LEAVE_ROOM, null)
        close("")
    }

    fun answer(userId: String, approve: Boolean) {
        if (approve) send(MessageTypes.APPROVE_JOIN, ApproveJoinPayload(userId))
        else send(MessageTypes.REJECT_JOIN, RejectJoinPayload(userId))
        _ui.update { s -> s.copy(requests = s.requests.filterNot { it.userId == userId }) }
    }

    fun answerSuggestion(id: String, approve: Boolean) {
        if (approve) send(MessageTypes.APPROVE_SUGGESTION, ApproveSuggestionPayload(id))
        else send(MessageTypes.REJECT_SUGGESTION, RejectSuggestionPayload(id))
        _ui.update { s -> s.copy(suggestions = s.suggestions.filterNot { it.suggestionId == id }) }
    }

    fun suggest(track: TrackInfo) = send(MessageTypes.SUGGEST_TRACK, SuggestTrackPayload(track))

    fun kick(userId: String, reason: String? = null) = send(MessageTypes.KICK_USER, KickUserPayload(userId, reason))

    fun kickAndBlock(user: UserInfo) {
        ListenTogetherPrefs.block(BlockedUser(user.userId, user.username))
        kick(user.userId, RejectionReasons.BLOCKED_BY_HOST)
    }

    fun transferHost(userId: String) = send(MessageTypes.TRANSFER_HOST, TransferHostPayload(userId))

    fun sendVolume(volume: Float) =
        send(MessageTypes.PLAYBACK_ACTION, PlaybackActionPayload(PlaybackActions.SET_VOLUME, volume = volume))

    fun send(type: String, payload: Any?) {
        if (type != MessageTypes.PING) ListenTogetherLog.add("→ $type")
        runCatching { socket?.send(codec.encode(type, payload).toByteString()) }
    }

    private fun close(status: String) {
        ListenTogetherLog.add("closed${if (status.isNotEmpty()) ": $status" else ""}")
        pingJob?.cancel()
        socket?.close(1000, null)
        socket = null
        token = null
        _remote.value = null
        _ui.value = RoomUi(status = status)
    }

    private fun connect(server: String, onOpen: () -> Unit) {
        close("Connecting…")
        retries = 0
        url = server.trim().ifEmpty { DEFAULT_SERVER }
        open(onOpen)
    }

    private fun open(onOpen: () -> Unit) {
        val request = runCatching { Request.Builder().url(url).build() }.getOrNull()
            ?: return close("Invalid server URL")
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== socket) return
                send(
                    MessageTypes.CLIENT_CAPABILITIES,
                    ClientCapabilities(true, true, "JODX", ProtocolFeatures.supported),
                )
                onOpen()
                pingJob?.cancel()
                pingJob = scope.launch {
                    while (isActive) {
                        send(MessageTypes.PING, PingPayload(System.currentTimeMillis(), ++pingSequence))
                        delay(10_000)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (webSocket !== socket) return
                runCatching {
                    val (type, data) = codec.decode(bytes.toByteArray())
                    handle(type, codec.decodePayload(type, data))
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = lost(webSocket)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = lost(webSocket)
        })
    }

    private fun lost(webSocket: WebSocket) {
        if (webSocket !== socket) return
        socket = null
        pingJob?.cancel()
        val session = token
        if (session == null || retries >= 5) return close("Connection lost")
        retries++
        _ui.update { it.copy(status = "Reconnecting…", connected = false) }
        scope.launch {
            delay(2_000L * retries)
            if (token == session) open { send(MessageTypes.RECONNECT, ReconnectPayload(session)) }
        }
    }

    private fun handle(type: String, payload: Any?) {
        if (type != MessageTypes.PONG) ListenTogetherLog.add("← $type")
        when (payload) {
            is RoomCreatedPayload -> {
                token = payload.sessionToken
                _ui.value = RoomUi(roomCode = payload.roomCode, userId = payload.userId, hostId = payload.userId)
                _ui.update { it.copy(users = listOf(UserInfo(payload.userId, "You", true))) }
            }
            is JoinApprovedPayload -> {
                token = payload.sessionToken
                enter(payload.userId, payload.state)
            }
            is ReconnectedPayload -> {
                retries = 0
                enter(payload.userId, payload.state)
                _ui.update { it.copy(status = "", connected = true) }
            }
            is JoinRequestPayload -> {
                val cfg = ListenTogetherPrefs.state.value
                when {
                    cfg.blocked.any { it.userId == payload.userId } ->
                        send(MessageTypes.REJECT_JOIN, RejectJoinPayload(payload.userId, RejectionReasons.BLOCKED_BY_HOST))
                    cfg.autoApproveJoin -> send(MessageTypes.APPROVE_JOIN, ApproveJoinPayload(payload.userId))
                    else -> _ui.update { it.copy(requests = it.requests + payload) }
                }
            }
            is SuggestionReceivedPayload -> {
                if (ListenTogetherPrefs.state.value.autoApproveSuggestions)
                    send(MessageTypes.APPROVE_SUGGESTION, ApproveSuggestionPayload(payload.suggestionId))
                else _ui.update { it.copy(suggestions = it.suggestions + payload) }
            }
            is SuggestionApprovedPayload -> _ui.update { it.copy(status = "Suggestion approved") }
            is SuggestionRejectedPayload -> _ui.update { it.copy(status = "Suggestion rejected") }
            is UserDisconnectedPayload -> _ui.update { s ->
                s.copy(users = s.users.map { if (it.userId == payload.userId) it.copy(isConnected = false) else it })
            }
            is UserReconnectedPayload -> _ui.update { s ->
                s.copy(users = s.users.map { if (it.userId == payload.userId) it.copy(isConnected = true) else it })
            }
            is JoinRejectedPayload -> close("Rejected: ${payload.reason}")
            is UserJoinedPayload -> {
                _ui.update { s ->
                    s.copy(users = s.users.filterNot { it.userId == payload.userId } +
                        UserInfo(payload.userId, payload.username, false))
                }
                resend.update { it + 1 }
            }
            is UserLeftPayload -> _ui.update { s -> s.copy(users = s.users.filterNot { it.userId == payload.userId }) }
            is HostChangedPayload -> _ui.update { it.copy(hostId = payload.newHostId) }
            is KickedPayload -> close("Removed: ${payload.reason}")
            is ErrorPayload -> _ui.update { it.copy(status = payload.message) }
            is SyncStatePayload -> payload.currentTrack?.let {
                publish(it, payload.isPlaying, payload.position, payload.revision)
            }
            is PlaybackActionPayload -> apply(payload)
            is BufferCompletePayload -> _remote.update { it?.copy(at = SystemClock.elapsedRealtime()) }
            else -> Unit
        }
    }

    private fun enter(userId: String, state: RoomState) {
        _ui.value = RoomUi(roomCode = state.roomCode, userId = userId, hostId = state.hostId, users = state.users)
        state.currentTrack?.let { publish(it, state.isPlaying, state.position, state.revision) }
    }

    private fun publish(track: TrackInfo, playing: Boolean, position: Long, revision: Long) {
        _remote.value = Remote(track, playing, position, SystemClock.elapsedRealtime(), revision)
    }

    private fun apply(action: PlaybackActionPayload) {
        val old = _remote.value
        when (action.action) {
            PlaybackActions.SET_VOLUME -> action.volume?.let { v -> _ui.update { it.copy(volume = v) } }
            PlaybackActions.CHANGE_TRACK ->
                action.trackInfo?.let { publish(it, false, action.position ?: 0L, action.revision) }
            PlaybackActions.PLAY, PlaybackActions.PAUSE, PlaybackActions.SEEK -> old?.let {
                val playing = when (action.action) {
                    PlaybackActions.PLAY -> true
                    PlaybackActions.PAUSE -> false
                    else -> it.playing
                }
                publish(it.track, playing, action.position ?: it.positionNow(), it.revision)
            }
        }
    }
}
