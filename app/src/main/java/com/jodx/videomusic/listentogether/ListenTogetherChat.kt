package com.jodx.videomusic.listentogether

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.BufferedSource
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class ChatMessage(
    val id: String,
    val userId: String,
    val name: String,
    val avatar: String?,
    val text: String,
    val time: Long = 0L,
    val failed: Boolean = false,
    val images: List<ChatImage> = emptyList(),
    val song: TrackInfo? = null,
    val voice: ChatVoice? = null,
    val edited: Boolean = false,
    val replyId: String? = null,
    val replyName: String = "",
    val replyText: String = "",
    val sticker: Boolean = false,
    val momentMs: Long = -1L,
    val dedicatedTo: String = "",
    val lyric: String = "",
)

data class QueueItem(
    val id: String, val userId: String, val name: String, val time: Long, val song: TrackInfo,
    val approved: Boolean = false, val done: Boolean = false,
)

data class Poll(val id: String, val question: String, val options: List<String>, val open: Boolean)

data class NowPlaying(val song: TrackInfo, val by: String, val at: Long)

fun ChatMessage.mentions(name: String) = name.isNotBlank() && text.contains("@$name", ignoreCase = true)

/** One line that stands for a message in quotes, banners and notifications. */
fun ChatMessage.preview(): String = when {
    sticker -> "Sticker $text"
    text.isNotEmpty() -> text
    lyric.isNotEmpty() -> "Lyrics: $lyric"
    momentMs >= 0 -> "Shared a moment from ${song?.title.orEmpty()}"
    dedicatedTo.isNotEmpty() -> "Dedicated a song to $dedicatedTo"
    voice != null -> "Voice message"
    images.isNotEmpty() -> if (images.size == 1) "Photo" else "${images.size} photos"
    song != null -> "Suggested ${song.title}"
    else -> "Message"
}

/** [thumb] is a tiny base64 preview; the full JPEG is fetched only when tapped. */
/** A voice note; the audio itself travels like a photo and is kept in memory. */
data class ChatVoice(val id: String, val durationMs: Long, val size: Int)

/** What the host lets guests send. The host can always send everything. */
data class ChatRules(val photos: Boolean = true, val text: Boolean = true, val voice: Boolean = true)

data class ChatImage(val id: String, val thumb: String, val size: Int)

/** Edit and unsend are allowed this long after sending. */
const val EDIT_WINDOW_MS = 5 * 60 * 1000L

data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    /** message id -> emoji -> ids of the people who reacted */
    val reactions: Map<String, Map<String, Set<String>>> = emptyMap(),
    val error: String = "",
    /** image id -> downloaded JPEG. Memory only, so it goes with the room. */
    val files: Map<String, ByteArray> = emptyMap(),
    val loading: Set<String> = emptySet(),
    val unsent: Set<String> = emptySet(),
    val rules: ChatRules = ChatRules(),
    val seen: Set<String> = emptySet(),
    val typing: Map<String, Pair<String, Long>> = emptyMap(),
    val pinned: String = "",
    val muted: Set<String> = emptySet(),
    val queue: Map<String, QueueItem> = emptyMap(),
    val votes: Map<String, Set<String>> = emptyMap(),
    val skips: Map<String, Long> = emptyMap(),
    val now: NowPlaying? = null,
    val avatars: Map<String, String> = emptyMap(),
    val seenBy: Map<String, Long> = emptyMap(),
    val live: List<Pair<Long, String>> = emptyList(),
    val cohosts: Set<String> = emptySet(),
    val poll: Poll? = null,
    val pollVotes: Map<String, Pair<String, Int>> = emptyMap(),
) {
    fun canControl(me: String) = me == ListenTogether.ui.value.hostId || me in cohosts

    fun unread(me: String) = messages.count { it.userId != me && it.id !in seen }

    fun orderedQueue() = queue.values.filter { !it.done }
        .sortedWith(compareByDescending<QueueItem> { votes[it.id]?.size ?: 0 }.thenBy { it.time })

    /** The next song to play: approved by the host, or voted by more than half of the room. */
    fun nextInQueue(members: Int) = orderedQueue().firstOrNull { it.approved || (votes[it.id]?.size ?: 0) * 2 > members }

    fun skipVotes() = now?.let { n -> skips.count { it.value == n.at } } ?: 0
}

/**
 * Room chat. The Listen Together server has no chat message, so chat goes through
 * a public MQTT 5 broker (no daily message quota, no uptime promise). Topic and AES
 * key are both derived from the room code. Messages are retained for 12 hours so
 * late joiners get the history.
 */
object ListenTogetherChat {
    private const val BROKER = "wss://broker.emqx.io:8084/mqtt"
    private const val HISTORY_SECONDS = 12 * 60 * 60

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder().pingInterval(20, java.util.concurrent.TimeUnit.SECONDS).build()

    private class Room(val topic: String, val key: SecretKeySpec)

    @Volatile private var room: Room? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var wake: CompletableDeferred<Unit>? = null
    private var fails = 0

    /** Network is back or the app came to the front: reconnect now. */
    fun kick() { wake?.complete(Unit) }
    private var lastPacketId = 0

    /** Every sub-topic seen or written, so the room's history can be erased. */
    private val keys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Sent but not yet acknowledged: packet id -> message id (null for a reaction). */
    private val pending = ConcurrentHashMap<Int, String>()

    private val _state = MutableStateFlow(ChatState())
    val state = _state.asStateFlow()

    /** Set by the bridge: used for notifications while the app is in the background. */
    @Volatile var appContext: android.content.Context? = null
    @Volatile var appVisible = true

    /** Every song the room played, kept after leaving so it can still be saved. */
    private val _played = MutableStateFlow<List<TrackInfo>>(emptyList())
    val played = _played.asStateFlow()

    /** Who suggested a song, by track id (host side). */
    val suggestedBy = ConcurrentHashMap<String, String>()
    private var lastTyping = 0L

    /** Requests from co-hosts, carried out by the host phone: command to argument. */
    val commands = kotlinx.coroutines.flow.MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    private var lastLive = 0L

    /** Songs each person got played, as seen by this phone: name to count. */
    private val _stats = MutableStateFlow<Map<String, Int>>(emptyMap())
    val stats = _stats.asStateFlow()

    @Volatile private var sentSeen = 0L

    init {
        // Follows the room: connects on create / join, clears on leave.
        scope.launch {
            ListenTogether.ui.map { it.roomCode }.distinctUntilChanged().collectLatest { code ->
                room = null
                keys.clear()
                _state.value = ChatState()
                suggestedBy.clear()
                sentSeen = 0L
                if (code != null) { _played.value = emptyList(); _stats.value = emptyMap() }
                if (code != null) listen(derive(code).also { room = it })
            }
        }
    }

    /** Call when the room screen opens, so messages are collected from then on. */
    fun start() = Unit

    /** Sends something that only matters to phones connected right now. */
    private fun fire(key: String, json: JSONObject) {
        val r = room ?: return
        publishRaw(r, key, encrypt(r, json), null, retain = false)
    }

    fun react(userId: String, emoji: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLive < 400) return
        lastLive = now
        val json = JSONObject().put("u", userId).put("e", emoji)
        control("lr-$userId", json, userId)
        fire("lr-$userId", json)
    }

    fun command(userId: String, command: String, arg: String = "") =
        fire("cmd-$userId", JSONObject().put("u", userId).put("c", command).put("a", arg))

    fun setCohost(userId: String, on: Boolean) {
        if (!ListenTogether.ui.value.isHost) return
        val next = if (on) _state.value.cohosts + userId else _state.value.cohosts - userId
        control("co", hostJson().put("m", JSONArray(next.toList())))
    }

    fun createPoll(question: String, options: List<String>) {
        if (!_state.value.canControl(ListenTogether.ui.value.userId)) return
        control("poll", hostJson().put("id", UUID.randomUUID().toString()).put("q", question.take(200))
            .put("o", JSONArray(options.map { it.take(100) })).put("open", true))
    }

    fun closePoll() {
        val p = _state.value.poll ?: return
        if (!_state.value.canControl(ListenTogether.ui.value.userId)) return
        control("poll", hostJson().put("id", p.id).put("q", p.question).put("o", JSONArray(p.options)).put("open", false))
    }

    fun deletePoll() {
        if (!_state.value.canControl(ListenTogether.ui.value.userId)) return
        control("poll", hostJson().put("del", true))
    }

    /** Tells the room which picture this person chose ("" for none). */
    fun shareAvatar() {
        val me = ListenTogether.ui.value.userId
        if (!ready || me.isEmpty()) return
        control("av-$me", JSONObject().put("u", me).put("a", MyAvatar.state.value))
    }

    fun votePoll(userId: String, index: Int) {
        val p = _state.value.poll?.takeIf { it.open } ?: return
        control("pv-$userId", JSONObject().put("u", userId).put("id", p.id).put("i", index))
    }

    /** Host only: stops playback on every phone and closes the room for them. */
    fun endRoom() {
        if (ListenTogether.ui.value.isHost) fire("end", hostJson())
    }

    fun markSeen() {
        val me = ListenTogether.ui.value.userId
        val latest = _state.value.messages.lastOrNull { it.userId != me }?.time ?: 0L
        if (appVisible && ready && latest > sentSeen) {
            sentSeen = latest
            val json = JSONObject().put("u", me).put("ts", latest)
            publish(json, "seen-$me", null)
        }
        _state.update { s -> s.copy(seen = s.messages.mapTo(HashSet()) { it.id }) }
        appContext?.let { ChatNotifier.cancel(it) }
    }

    fun typing(userId: String, name: String) {
        val now = System.currentTimeMillis()
        if (now - lastTyping < 3_000) return
        lastTyping = now
        val r = room ?: return
        publishRaw(r, "ty-$userId", encrypt(r, JSONObject().put("u", userId).put("n", name.take(30))), null, retain = false)
    }

    private fun hostId() = ListenTogether.ui.value.hostId
    private fun hostJson() = JSONObject().put("u", ListenTogether.ui.value.userId)

    private fun control(key: String, json: JSONObject) {
        control(key, json, ListenTogether.ui.value.userId)
        publish(json, key, null)
    }

    fun pin(id: String) {
        if (ListenTogether.ui.value.isHost) control("pin", hostJson().put("id", id))
    }

    fun setMuted(userId: String, on: Boolean) {
        if (!ListenTogether.ui.value.isHost) return
        val next = if (on) _state.value.muted + userId else _state.value.muted - userId
        control("mute", hostJson().put("m", JSONArray(next.toList())))
    }

    fun addToQueue(userId: String, name: String, song: TrackInfo) {
        val item = QueueItem(UUID.randomUUID().toString(), userId, name.take(30), System.currentTimeMillis(), song)
        control("q-${item.id}", queueJson(item))
    }

    /** Host only: approve, or take out of the queue (played or rejected). */
    fun updateQueue(item: QueueItem, approved: Boolean = item.approved, done: Boolean = item.done) {
        if (_state.value.canControl(ListenTogether.ui.value.userId)) control("q-${item.id}", queueJson(item.copy(approved = approved, done = done)))
    }

    private fun queueJson(i: QueueItem) = JSONObject().put("id", i.id).put("u", i.userId).put("n", i.name)
        .put("ts", i.time).put("s", songJson(i.song)).put("ok", i.approved).put("done", i.done)
        .put("by", ListenTogether.ui.value.userId)

    fun vote(itemId: String, userId: String) {
        val on = userId !in _state.value.votes[itemId].orEmpty()
        control("qv-$itemId-$userId", JSONObject().put("id", itemId).put("u", userId).put("on", on))
    }

    fun voteSkip(userId: String) {
        val now = _state.value.now ?: return
        val on = _state.value.skips[userId] != now.at
        control("sk-$userId", JSONObject().put("u", userId).put("at", if (on) now.at else 0L))
    }

    /** Host only: tells the room what is on. */
    fun announce(song: TrackInfo): Boolean {
        if (!ListenTogether.ui.value.isHost || !ready) return false
        control("now", hostJson().put("s", songJson(song)).put("by", suggestedBy[song.id].orEmpty())
            .put("at", System.currentTimeMillis()))
        return true
    }

    /** Room-wide settings and the song queue. [sender] is checked where only the host may write. */
    private fun control(key: String, j: JSONObject, sender: String) {
        val user = j.optString("u")
        if (key.startsWith("cmd-")) {
            if (ListenTogether.ui.value.isHost && user in _state.value.cohosts) {
                commands.tryEmit(j.optString("c") to j.optString("a"))
            }
            return
        }
        if (key == "end") {
            if (user == hostId() && !ListenTogether.ui.value.isHost) commands.tryEmit("end" to "")
            return
        }
        val playedBefore = _state.value.now
        _state.update { s ->
            when {
                key.startsWith("ty-") ->
                    s.copy(typing = s.typing + (user to (j.optString("n") to android.os.SystemClock.elapsedRealtime())))
                key == "pin" -> if (user == hostId()) s.copy(pinned = j.optString("id")) else s
                key == "mute" -> if (user != hostId()) s else {
                    val a = j.optJSONArray("m") ?: JSONArray()
                    s.copy(muted = (0 until a.length()).mapTo(HashSet()) { a.getString(it) })
                }
                key.startsWith("lr-") -> s.copy(
                    live = (s.live + (System.nanoTime() to j.optString("e").take(8))).takeLast(12),
                )
                key.startsWith("av-") -> s.copy(avatars = s.avatars + (user to j.optString("a").take(MAX_AVATAR_CHARS)))
                key.startsWith("seen-") -> s.copy(seenBy = s.seenBy + (user to j.optLong("ts")))
                key == "co" -> if (user != hostId()) s else {
                    val a = j.optJSONArray("m") ?: JSONArray()
                    s.copy(cohosts = (0 until a.length()).mapTo(HashSet()) { a.getString(it) })
                }
                key == "poll" -> if (!s.canControl(user)) s else if (j.optBoolean("del")) {
                    s.copy(poll = null, pollVotes = emptyMap())
                } else {
                    val a = j.getJSONArray("o")
                    s.copy(poll = Poll(j.getString("id"), j.getString("q"), (0 until minOf(a.length(), 4)).map { a.getString(it) }, j.optBoolean("open")))
                }
                key.startsWith("pv-") -> s.copy(pollVotes = s.pollVotes + (user to (j.optString("id") to j.optInt("i"))))
                key == "now" -> if (user != hostId()) s else
                    s.copy(now = NowPlaying(songFrom(j.getJSONObject("s")), j.optString("by"), j.optLong("at")))
                key.startsWith("qv-") -> {
                    val id = j.getString("id")
                    val set = s.votes[id].orEmpty()
                    s.copy(votes = s.votes + (id to if (j.optBoolean("on")) set + user else set - user))
                }
                key.startsWith("q-") -> {
                    val host = s.canControl(j.optString("by"))
                    val item = QueueItem(
                        j.getString("id"), user, j.optString("n"), j.optLong("ts"), songFrom(j.getJSONObject("s")),
                        approved = host && j.optBoolean("ok"), done = host && j.optBoolean("done"),
                    )
                    s.copy(queue = s.queue + (item.id to item))
                }
                key.startsWith("sk-") -> s.copy(skips = s.skips + (user to j.optLong("at")))
                else -> s
            }
        }
        if (key == "now") _state.value.now?.let { n ->
            if (n.by.isNotEmpty() && n.at != playedBefore?.at) _stats.update { it + (n.by to (it[n.by] ?: 0) + 1) }
        }
        if (key == "now") _state.value.now?.song?.let { song ->
            _played.update { list -> if (list.any { it.id == song.id }) list else list + song }
        }
    }

    private fun isControl(key: String) = key == "pin" || key == "mute" || key == "now" ||
        key.startsWith("av-") || key.startsWith("seen-") || key == "co" || key == "poll" || key == "end" || key.startsWith("lr-") || key.startsWith("cmd-") ||
        key.startsWith("pv-") || key.startsWith("ty-") || key.startsWith("q-") || key.startsWith("qv-") || key.startsWith("sk-")

    private fun songJson(it: TrackInfo) = JSONObject().put("i", it.id).put("ti", it.title).put("ar", it.artist)
        .put("al", it.album.orEmpty()).put("d", it.duration).put("th", it.thumbnail.orEmpty())

    private fun songFrom(it: JSONObject) = TrackInfo(it.getString("i"), it.getString("ti"), it.getString("ar"),
        it.optString("al").ifEmpty { null }, it.getLong("d"), it.optString("th").ifEmpty { null })

    private fun derive(code: String): Room {
        val spec = PBEKeySpec(code.toCharArray(), "jodx-lt-chat".toByteArray(), 20_000, 384)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val topic = "jodx" + bytes.copyOfRange(32, 48).joinToString("") { "%02x".format(it) }
        return Room(topic, SecretKeySpec(bytes.copyOfRange(0, 32), "AES"))
    }

    /** Stays connected until cancelled. Each (re)subscribe replays history; duplicates are dropped by id. */
    private suspend fun listen(r: Room) {
        while (true) {
            val closed = CompletableDeferred<Unit>()
            val incoming = Buffer()
            val request = Request.Builder().url(BROKER).header("Sec-WebSocket-Protocol", "mqtt").build()
            val ws = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val id = "jodx" + UUID.randomUUID().toString().replace("-", "").take(18)
                    // CONNECT: protocol 5, clean start, 60 s keep alive, no properties.
                    webSocket.sendPacket(0x10) {
                        writeMqtt("MQTT").writeByte(5).writeByte(2).writeShort(60).writeByte(0).writeMqtt(id)
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    if (room !== r) return
                    incoming.write(bytes)
                    runCatching { drain(r, webSocket, incoming) }.onFailure { closed.complete(Unit) }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    closed.complete(Unit)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    closed.complete(Unit)
                }
            })
            socket = ws
            try {
                while (withTimeoutOrNull(30_000) { closed.await() } == null) {
                    ws.sendPacket(0xC0) {} // PINGREQ
                }
            } finally {
                ready = false
                ws.close(1000, null) // flushes queued packets (the wipe) first
                pending.values.toList().forEach { markFailed(it) }
                pending.clear()
            }
            // Short drops (phone in the background, network switch) heal quietly.
            fails++
            if (room === r && fails >= 4) _state.update { it.copy(error = "Chat offline, reconnecting…") }
            val w = CompletableDeferred<Unit>().also { wake = it }
            withTimeoutOrNull(minOf(1_000L * fails, 6_000L)) { w.await() }
            wake = null
        }
    }

    /** Handles every complete MQTT packet in [buffer]; a partial one waits for the next frame. */
    /** A message from the network: drop muted senders and notify when the app is hidden. */
    private fun receive(j: JSONObject) {
        val before = _state.value
        val isNew = j.optString("t") == "m" && before.messages.none { it.id == j.optString("id") }
        val from = j.optString("u")
        if (isNew && from in before.muted) return
        apply(j)
        if (!isNew) return
        _state.update { it.copy(typing = it.typing - from) }
        val context = appContext ?: return
        val message = _state.value.messages.firstOrNull { it.id == j.optString("id") } ?: return
        if (!appVisible && from != ListenTogether.ui.value.userId && System.currentTimeMillis() - message.time < 60_000) {
            ChatNotifier.show(context, message, message.mentions(ListenTogetherPrefs.state.value.username))
        }
    }

    private fun drain(r: Room, ws: WebSocket, buffer: Buffer) {
        while (buffer.size >= 2) {
            val peek = buffer.peek()
            val header = peek.readByte().toInt() and 0xFF
            val length = peek.readVarInt() ?: return
            if (!peek.request(length.toLong())) return
            buffer.readByte()
            buffer.readVarInt()
            val body = Buffer().apply { write(buffer, length.toLong()) }
            when (header shr 4) {
                2 -> { // CONNACK
                    body.readByte()
                    check(body.readByte().toInt() == 0)
                    ws.sendPacket(0x82) {
                        writeShort(nextPacketId()).writeByte(0).writeMqtt("${r.topic}/+").writeByte(1)
                    }
                    ready = true
                    appContext?.let { MyAvatar.load(it) }
                    if (MyAvatar.state.value.isNotEmpty()) scope.launch { shareAvatar() }
                    fails = 0
                    _state.update { it.copy(error = "") }
                }
                3 -> { // PUBLISH
                    val topic = body.readMqtt()
                    if (header and 0x06 != 0) {
                        val packetId = body.readShort().toInt()
                        ws.sendPacket(0x40) { writeShort(packetId) }
                    }
                    body.skip((body.readVarInt() ?: 0).toLong())
                    // Anyone can write to a public topic: skip whatever does not decrypt.
                    val data = body.readByteArray()
                    val key = topic.removePrefix("${r.topic}/")
                    if (data.isNotEmpty()) {
                        if (!key.startsWith("ty-") && !key.startsWith("lr-") && !key.startsWith("cmd-") && key != "end") keys.add(key)
                        runCatching {
                            if (key == "cfg") {
                                val j = decrypt(r, data)
                                if (j.optString("u") == ListenTogether.ui.value.hostId) {
                                    _state.update {
                                        it.copy(rules = ChatRules(j.optBoolean("p", true), j.optBoolean("t", true), j.optBoolean("v", true)))
                                    }
                                }
                            } else if (key.startsWith("img-") || key.startsWith("vo-")) {
                                val id = key.substringAfter('-')
                                val bytes = open(r, data)
                                _state.update { it.copy(files = it.files + (id to bytes), loading = it.loading - id) }
                            } else if (isControl(key)) {
                                val j = decrypt(r, data)
                                if (!(key.startsWith("ty-") || key.startsWith("lr-")) || j.optString("u") != ListenTogether.ui.value.userId) {
                                    control(key, j, j.optString("u"))
                                }
                            } else receive(decrypt(r, data))
                        }
                    }
                }
                4 -> { // PUBACK
                    val messageId = pending.remove(body.readShort().toInt() and 0xFFFF)
                    val reason = if (body.exhausted()) 0 else body.readByte().toInt() and 0xFF
                    if (reason >= 0x80) {
                        markFailed(messageId)
                        _state.update { it.copy(error = "Not sent (server refused, code $reason).") }
                    }
                }
                9 -> { // SUBACK
                    body.readShort()
                    body.skip((body.readVarInt() ?: 0).toLong())
                    val reason = if (body.exhausted()) 0 else body.readByte().toInt() and 0xFF
                    if (reason >= 0x80) _state.update { it.copy(error = "Server refused to open this (code $reason).") }
                }
                14 -> { // DISCONNECT
                    val reason = if (body.exhausted()) 0 else body.readByte().toInt() and 0xFF
                    if (reason >= 0x80) _state.update { it.copy(error = "Server closed the chat (code $reason).") }
                }
            }
        }
    }

    private fun Buffer.writeMqtt(text: String): Buffer {
        val bytes = text.toByteArray()
        writeShort(bytes.size)
        write(bytes)
        return this
    }

    private fun BufferedSource.readMqtt(): String = readUtf8((readShort().toInt() and 0xFFFF).toLong())

    /** MQTT variable length integer, or null when not all of it has arrived. */
    private fun BufferedSource.readVarInt(): Int? {
        var value = 0
        var shift = 0
        while (shift <= 21) {
            if (!request(1)) return null
            val byte = readByte().toInt()
            value = value or ((byte and 0x7F) shl shift)
            if (byte and 0x80 == 0) return value
            shift += 7
        }
        error("Bad length")
    }

    private fun WebSocket.sendPacket(header: Int, write: Buffer.() -> Unit): Boolean {
        val body = Buffer().apply(write)
        val packet = Buffer().writeByte(header)
        var length = body.size.toInt()
        do {
            val byte = length % 128
            length /= 128
            packet.writeByte(if (length > 0) byte or 0x80 else byte)
        } while (length > 0)
        packet.writeAll(body)
        return send(packet.readByteString())
    }

    @Synchronized
    private fun nextPacketId(): Int {
        lastPacketId = lastPacketId % 0xFFFF + 1
        return lastPacketId
    }

    fun send(
        userId: String, name: String, avatar: String?, text: String,
        photos: List<PreparedPhoto> = emptyList(), song: TrackInfo? = null, voice: PreparedVoice? = null,
        reply: ChatMessage? = null,
        decorate: (ChatMessage) -> ChatMessage = { it },
    ) {
        if (userId in _state.value.muted) return
        val message = decorate(ChatMessage(
            UUID.randomUUID().toString(), userId, name.take(30),
            avatar?.takeIf { it.length <= 500 || (it.startsWith("data:") && it.length <= MAX_AVATAR_CHARS) }, text.trim().take(2000),
            System.currentTimeMillis(),
            images = photos.take(10).map { ChatImage(UUID.randomUUID().toString(), it.thumb, it.bytes.size) },
            song = song,
            voice = voice?.let { ChatVoice(UUID.randomUUID().toString(), it.durationMs, it.bytes.size) },
            replyId = reply?.id,
            replyName = reply?.name.orEmpty(),
            replyText = reply?.preview()?.take(120).orEmpty(),
        ))
        if (message.text.isEmpty() && message.images.isEmpty() && song == null && voice == null) return
        _state.update { s ->
            s.copy(
                messages = s.messages + message,
                files = s.files + message.images.mapIndexed { i, img -> img.id to photos[i].bytes } +
                    listOfNotNull(message.voice?.let { it.id to voice!!.bytes }),
            )
        }
        scope.launch {
            val r = room ?: return@launch markFailed(message.id)
            message.images.forEachIndexed { i, img -> publishRaw(r, "img-${img.id}", seal(r, photos[i].bytes), message.id) }
            message.voice?.let { publishRaw(r, "vo-${it.id}", seal(r, voice!!.bytes), message.id) }
            publish(toJson(message), message.id, message.id)
        }
    }

    /** Host only: choose what guests may send. */
    fun setRules(rules: ChatRules) {
        if (!ListenTogether.ui.value.isHost) return
        _state.update { it.copy(rules = rules) }
        publish(
            JSONObject().put("u", ListenTogether.ui.value.userId)
                .put("p", rules.photos).put("t", rules.text).put("v", rules.voice),
            "cfg", null,
        )
    }

    private fun editable(id: String, userId: String) = _state.value.messages.firstOrNull {
        it.id == id && it.userId == userId && System.currentTimeMillis() - it.time < EDIT_WINDOW_MS
    }

    fun edit(id: String, userId: String, text: String) {
        val old = editable(id, userId) ?: return
        val new = old.copy(text = text.trim().take(2000), edited = true, failed = false)
        if (new.text.isEmpty() && new.images.isEmpty() && new.song == null && new.voice == null) return
        val json = toJson(new)
        apply(json)
        publish(json, id, id)
    }

    fun unsend(id: String, userId: String) {
        val old = editable(id, userId) ?: return
        val json = JSONObject().put("t", "d").put("id", id).put("u", userId)
        apply(json)
        publish(json, id, null)
        old.images.forEach { erase("img-${it.id}") }
        old.voice?.let { erase("vo-${it.id}") }
    }

    /** An empty retained message removes the stored one from the broker. */
    private fun erase(key: String) {
        val r = room ?: return
        publishRaw(r, key, ByteArray(0), null)
    }

    /** Call when the last person leaves: nothing of the chat stays behind. */
    fun wipe() {
        keys.toList().forEach(::erase)
        keys.clear()
        _state.value = ChatState()
    }

    private fun toJson(m: ChatMessage): JSONObject {
        val json = JSONObject().put("t", "m").put("id", m.id).put("u", m.userId)
            .put("n", m.name).put("a", m.avatar.orEmpty()).put("x", m.text).put("ts", m.time).put("ed", m.edited)
        if (m.images.isNotEmpty()) json.put("im", JSONArray().apply {
            m.images.forEach { put(JSONObject().put("i", it.id).put("p", it.thumb).put("s", it.size)) }
        })
        m.voice?.let { json.put("vo", JSONObject().put("i", it.id).put("d", it.durationMs).put("s", it.size)) }
        m.song?.let {
            json.put("sg", JSONObject().put("i", it.id).put("ti", it.title).put("ar", it.artist)
                .put("al", it.album.orEmpty()).put("d", it.duration).put("th", it.thumbnail.orEmpty()))
        }
        m.replyId?.let { json.put("ri", it).put("rn", m.replyName).put("rx", m.replyText) }
        if (m.sticker) json.put("sk", true)
        if (m.momentMs >= 0) json.put("at", m.momentMs)
        if (m.dedicatedTo.isNotEmpty()) json.put("to", m.dedicatedTo)
        if (m.lyric.isNotEmpty()) json.put("ly", m.lyric.take(300))
        return json
    }

    private fun fromJson(j: JSONObject) = ChatMessage(
        j.getString("id"), j.getString("u"), j.getString("n"), j.optString("a").ifEmpty { null }, j.getString("x"),
        j.optLong("ts"),
        images = j.optJSONArray("im")?.let { a ->
            (0 until minOf(a.length(), 10)).map {
                val o = a.getJSONObject(it)
                ChatImage(o.getString("i"), o.getString("p"), o.getInt("s"))
            }
        }.orEmpty(),
        song = j.optJSONObject("sg")?.let {
            TrackInfo(it.getString("i"), it.getString("ti"), it.getString("ar"), it.optString("al").ifEmpty { null },
                it.getLong("d"), it.optString("th").ifEmpty { null })
        },
        voice = j.optJSONObject("vo")?.let { ChatVoice(it.getString("i"), it.getLong("d"), it.getInt("s")) },
        edited = j.optBoolean("ed"),
        replyId = j.optString("ri").ifEmpty { null },
        replyName = j.optString("rn"),
        replyText = j.optString("rx"),
        sticker = j.optBoolean("sk"),
        momentMs = j.optLong("at", -1L),
        dedicatedTo = j.optString("to").take(30),
        lyric = j.optString("ly").take(300),
    )

    fun toggleReaction(messageId: String, emoji: String, userId: String) {
        val on = userId !in _state.value.reactions[messageId]?.get(emoji).orEmpty()
        val json = JSONObject().put("t", "r").put("id", messageId).put("u", userId).put("e", emoji).put("on", on)
        apply(json)
        publish(json, UUID.nameUUIDFromBytes("$messageId|$userId|$emoji".toByteArray()).toString(), null)
    }

    private fun apply(json: JSONObject) {
        val id = json.getString("id")
        val user = json.getString("u")
        _state.update { s ->
            val type = json.getString("t")
            if (type == "d") {
                if (s.messages.any { it.id == id && it.userId != user }) s
                else s.copy(messages = s.messages.filterNot { it.id == id }, reactions = s.reactions - id, unsent = s.unsent + id)
            } else if (type == "m") {
                val new = fromJson(json)
                val old = s.messages.firstOrNull { it.id == id }
                when {
                    id in s.unsent -> s
                    old == null -> s.copy(messages = (s.messages + new).sortedBy { it.time })
                    old.userId == user && new.edited ->
                        s.copy(messages = s.messages.map { if (it.id == id) new.copy(time = old.time) else it })
                    else -> s
                }
            } else {
                val emoji = json.getString("e")
                val all = s.reactions[id].orEmpty()
                val users = if (json.getBoolean("on")) all[emoji].orEmpty() + user else all[emoji].orEmpty() - user
                val next = if (users.isEmpty()) all - emoji else all + (emoji to users)
                s.copy(reactions = s.reactions + (id to next))
            }
        }
    }

    /** Retained on its own sub-topic, so a later change of the same key replaces it. */
    private fun publish(json: JSONObject, key: String, messageId: String?) {
        val r = room ?: return
        publishRaw(r, key, encrypt(r, json), messageId)
    }

    private fun publishRaw(r: Room, key: String, data: ByteArray, messageId: String?, retain: Boolean = true) {
        val ws = socket
        val packetId = nextPacketId()
        if (messageId != null) pending[packetId] = messageId
        if (retain) keys.add(key)
        val sent = ready && ws != null && ws.sendPacket(if (retain) 0x33 else 0x32) { // PUBLISH, QoS 1
            writeMqtt("${r.topic}/$key").writeShort(packetId)
            writeByte(5).writeByte(0x02).writeInt(HISTORY_SECONDS) // message expiry
            write(data)
        }
        if (!sent && retain) {
            pending.remove(packetId)
            markFailed(messageId)
            _state.update { it.copy(error = "Not sent. Chat is offline.") }
        }
    }

    private fun markFailed(messageId: String?) {
        if (messageId == null) return
        _state.update { s ->
            s.copy(messages = s.messages.map { if (it.id == messageId) it.copy(failed = true) else it })
        }
    }

    private fun encrypt(r: Room, json: JSONObject) = seal(r, json.toString().toByteArray())

    private fun decrypt(r: Room, data: ByteArray) = JSONObject(String(open(r, data)))

    private fun seal(r: Room, plain: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, r.key, GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(plain)
    }

    private fun open(r: Room, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, r.key, GCMParameterSpec(128, data, 0, 12))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
