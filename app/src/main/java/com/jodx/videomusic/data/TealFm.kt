package com.jodx.videomusic.data

import java.io.IOException
import java.time.Instant
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

internal class TealError(val status: Int, message: String) : IOException(message)

/**
 * teal.fm writes plays into the user's own ATProto repository with an app password.
 * Ported from Meld's TealFm.kt (Metrolist project, GPL-3.0). Blocking: call off the main thread.
 */
internal class TealFm(private val client: OkHttpClient) {
    data class Session(val did: String, val handle: String, val pds: String)

    private var cached: Pair<String, String>? = null

    fun login(identifier: String, password: String): Session {
        val input = identifier.trim().removePrefix("@")
        if (input.isBlank()) throw TealError(400, "Enter your teal.fm handle")
        val did = if (input.startsWith("did:")) input else call(Request.Builder().url(
            "https://public.api.bsky.app/xrpc/com.atproto.identity.resolveHandle".toHttpUrl()
                .newBuilder().addQueryParameter("handle", input).build()).build()).getString("did")
        val pds = resolvePds(did)
        val session = createSession(pds, did, password)
        if (session.optString("did", did) != did) throw TealError(401, "Session belongs to another account")
        cached = "$did\n$password" to session.getString("accessJwt")
        return Session(did, session.optString("handle", input), pds)
    }

    fun scrobble(s: Session, password: String, artist: String, track: String, album: String, duration: Long, started: Long) {
        val played = Instant.ofEpochSecond(started)
        val record = play(artist, track, album, duration, played).put("\$type", PLAY)
        // Same start time gives the same key, so a retry never adds a second play.
        put(s, password, PLAY, tid(played), record)
    }

    fun nowPlaying(s: Session, password: String, artist: String, track: String, album: String, duration: Long) {
        val now = Instant.now()
        val record = JSONObject().put("\$type", STATUS).put("time", now.toString())
            .put("expiry", now.plusSeconds(if (duration > 0) duration else 600).toString())
            .put("item", play(artist, track, album, duration, now))
        put(s, password, STATUS, "self", record)
    }

    private fun play(artist: String, track: String, album: String, duration: Long, at: Instant): JSONObject {
        val json = JSONObject().put("trackName", track.limit())
            .put("artists", JSONArray().put(JSONObject().put("artistName", artist.limit())))
            .put("playedTime", at.toString())
            .put("submissionClientAgent", "JODX")
            .put("musicServiceUri", "https://music.youtube.com")
        if (duration > 0) json.put("duration", duration)
        if (album.isNotBlank()) json.put("releaseName", album.limit())
        return json
    }

    @Synchronized
    private fun put(s: Session, password: String, collection: String, rkey: String, record: JSONObject) {
        val body = JSONObject().put("repo", s.did).put("collection", collection).put("rkey", rkey).put("record", record)
        val key = "${s.did}\n$password"
        fun send(token: String) = call(Request.Builder().url("${s.pds}/xrpc/com.atproto.repo.putRecord")
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(JSON)).build())
        cached?.takeIf { it.first == key }?.let {
            try { send(it.second); return }
            catch (e: TealError) { if (e.status != 401 && e.message != "ExpiredToken" && e.message != "Token has expired") throw e }
        }
        // Only send the password to the server the account lives on now.
        if (resolvePds(s.did) != s.pds) throw TealError(401, "Account moved, connect teal.fm again")
        val token = createSession(s.pds, s.did, password).getString("accessJwt")
        cached = key to token
        send(token)
    }

    private fun resolvePds(did: String): String {
        val url = when {
            did.startsWith("did:plc:") -> "https://plc.directory/$did"
            did.startsWith("did:web:") -> "https://${did.removePrefix("did:web:")}/.well-known/did.json"
            else -> throw TealError(400, "Unsupported account type")
        }
        val services = call(Request.Builder().url(url).build()).getJSONArray("service")
        val endpoint = (0 until services.length()).map { services.getJSONObject(it) }
            .firstOrNull { it.optString("id").endsWith("#atproto_pds") }?.optString("serviceEndpoint")?.trimEnd('/')
        if (endpoint == null || !endpoint.startsWith("https://")) throw TealError(400, "Account has no data server")
        return endpoint
    }

    private fun createSession(pds: String, did: String, password: String) = call(
        Request.Builder().url("$pds/xrpc/com.atproto.server.createSession")
            .post(JSONObject().put("identifier", did).put("password", password).toString().toRequestBody(JSON)).build())

    private fun call(request: Request): JSONObject = client.newCall(request).execute().use { response ->
        val json = runCatching { JSONObject(response.peekBody(1L shl 20).string()) }.getOrNull()
        if (!response.isSuccessful || json == null) throw TealError(response.code,
            json?.optString("message")?.takeIf { it.isNotBlank() } ?: "teal.fm returned HTTP ${response.code}")
        json
    }

    private fun tid(at: Instant): String {
        val value = (at.epochSecond * 1_000_000L) shl 10
        return String(CharArray(13) { "234567abcdefghijklmnopqrstuvwxyz"[((value ushr (5 * (12 - it))) and 31L).toInt()] })
    }

    private fun String.limit(): String {
        var text = trim()
        while (text.toByteArray().size > 256) text = text.dropLast(1)
        return if (text.lastOrNull()?.isHighSurrogate() == true) text.dropLast(1) else text
    }

    private companion object {
        const val PLAY = "fm.teal.feed.play"
        const val STATUS = "fm.teal.actor.status"
        val JSON = "application/json".toMediaType()
    }
}
