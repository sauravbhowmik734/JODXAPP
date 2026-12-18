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
)

data class ChatState(
    val messages: List<ChatMessage> = emptyList(),
    /** message id -> emoji -> ids of the people who reacted */
    val reactions: Map<String, Map<String, Set<String>>> = emptyMap(),
    val error: String = "",
)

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
    private val client = OkHttpClient()

    private class Room(val topic: String, val key: SecretKeySpec)

    @Volatile private var room: Room? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var ready = false
    private var lastPacketId = 0

    /** Sent but not yet acknowledged: packet id -> message id (null for a reaction). */
    private val pending = ConcurrentHashMap<Int, String>()

    private val _state = MutableStateFlow(ChatState())
    val state = _state.asStateFlow()

    init {
        // Follows the room: connects on create / join, clears on leave.
        scope.launch {
            ListenTogether.ui.map { it.roomCode }.distinctUntilChanged().collectLatest { code ->
                room = null
                _state.value = ChatState()
                if (code != null) listen(derive(code).also { room = it })
            }
        }
    }

    /** Call when the room screen opens, so messages are collected from then on. */
    fun start() = Unit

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
                ws.cancel()
                pending.values.toList().forEach { markFailed(it) }
                pending.clear()
            }
            if (room === r) _state.update { it.copy(error = "Chat offline, reconnecting…") }
            delay(3_000)
        }
    }

    /** Handles every complete MQTT packet in [buffer]; a partial one waits for the next frame. */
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
                    _state.update { it.copy(error = "") }
                }
                3 -> { // PUBLISH
                    body.readMqtt()
                    if (header and 0x06 != 0) {
                        val packetId = body.readShort().toInt()
                        ws.sendPacket(0x40) { writeShort(packetId) }
                    }
                    body.skip((body.readVarInt() ?: 0).toLong())
                    // Anyone can write to a public topic: skip whatever does not decrypt.
                    runCatching { apply(decrypt(r, body.readByteArray())) }
                }
                4 -> { // PUBACK
                    val messageId = pending.remove(body.readShort().toInt() and 0xFFFF)
                    val reason = if (body.exhausted()) 0 else body.readByte().toInt() and 0xFF
                    if (reason >= 0x80) {
                        markFailed(messageId)
                        _state.update { it.copy(error = "Not sent (server refused).") }
                    }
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

    fun send(userId: String, name: String, avatar: String?, text: String) {
        val message = ChatMessage(
            UUID.randomUUID().toString(), userId, name.take(30),
            avatar?.takeIf { it.length <= 500 }, text.trim().take(2000),
            System.currentTimeMillis(),
        )
        if (message.text.isEmpty()) return
        _state.update { it.copy(messages = it.messages + message) }
        publish(
            JSONObject().put("t", "m").put("id", message.id).put("u", userId)
                .put("n", message.name).put("a", message.avatar.orEmpty()).put("x", message.text).put("ts", message.time),
            message.id, message.id,
        )
    }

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
            if (json.getString("t") == "m") {
                if (s.messages.any { it.id == id }) s
                else s.copy(
                    messages = (s.messages + ChatMessage(
                        id, user, json.getString("n"), json.optString("a").ifEmpty { null }, json.getString("x"),
                        json.optLong("ts"),
                    )).sortedBy { it.time },
                )
            } else {
                val emoji = json.getString("e")
                val all = s.reactions[id].orEmpty()
                val users = if (json.getBoolean("on")) all[emoji].orEmpty() + user else all[emoji].orEmpty() - user
                val next = if (users.isEmpty()) all - emoji else all + (emoji to users)
                s.copy(reactions = s.reactions + (id to next))
            }
        }
    }

    /** Retained on its own sub-topic, so a later change of the same reaction replaces it. */
    private fun publish(json: JSONObject, key: String, messageId: String?) {
        val r = room ?: return
        val ws = socket
        val packetId = nextPacketId()
        if (messageId != null) pending[packetId] = messageId
        val sent = ready && ws != null && ws.sendPacket(0x33) { // PUBLISH, QoS 1, retain
            writeMqtt("${r.topic}/$key").writeShort(packetId)
            writeByte(5).writeByte(0x02).writeInt(HISTORY_SECONDS) // message expiry
            write(encrypt(r, json))
        }
        if (!sent) {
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

    private fun encrypt(r: Room, json: JSONObject): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, r.key, GCMParameterSpec(128, iv))
        return iv + cipher.doFinal(json.toString().toByteArray())
    }

    private fun decrypt(r: Room, data: ByteArray): JSONObject {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, r.key, GCMParameterSpec(128, data, 0, 12))
        return JSONObject(String(cipher.doFinal(data, 12, data.size - 12)))
    }
}
