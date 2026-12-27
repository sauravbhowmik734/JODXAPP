package com.jodx.videomusic.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Scrobbling services beside Last.fm (ported from Meld). Sonosphere speaks the
 * ListenBrainz API, so both share one client and differ by API root.
 */
enum class ScrobbleService(val id: String, val label: String, val apiRoot: String, val tokenUrl: String) {
    LISTENBRAINZ("listenbrainz", "ListenBrainz", "https://api.listenbrainz.org/1", "https://listenbrainz.org/settings/"),
    SONOSPHERE("sonosphere", "Sonosphere", "https://sonosphere.fm/1", "https://sonosphere.fm/settings/applications"),
    TEAL("teal", "teal.fm", "", "https://bsky.app/settings/app-passwords");

    companion object {
        fun fromId(id: String) = entries.firstOrNull { it.id == id }
    }
}

data class ScrobbleProfile(val name: String, val avatar: String? = null, val count: Long? = null, val url: String)

data class ServiceState(
    val enabled: Boolean = false,
    val user: String = "",
    val connected: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null
)

data class ExtraScrobbleState(
    val services: Map<ScrobbleService, ServiceState> = ScrobbleService.entries.associateWith { ServiceState() },
    val queued: Int = 0
)

/** Options shared by every scrobbler, Last.fm included. Plain prefs: nothing secret, read on every player tick. */
object ScrobbleOptions {
    private const val PREFS = "scrobble_options"
    private const val KEY_NOW_PLAYING = "now_playing"
    private const val KEY_DELAY_PERCENT = "delay_percent"
    const val MIN_PERCENT = 30
    const val MAX_PERCENT = 95

    fun minSongSeconds(context: Context) = prefs(context).getInt("min_song_seconds", 30).coerceIn(30, 120)
    fun setMinSongSeconds(context: Context, seconds: Int) =
        prefs(context).edit().putInt("min_song_seconds", seconds.coerceIn(30, 120)).apply()

    fun maxDelaySeconds(context: Context) = prefs(context).getInt("max_delay_seconds", 180).coerceIn(30, 360)
    fun setMaxDelaySeconds(context: Context, seconds: Int) =
        prefs(context).edit().putInt("max_delay_seconds", seconds.coerceIn(30, 360)).apply()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun nowPlaying(context: Context) = prefs(context).getBoolean(KEY_NOW_PLAYING, true)
    fun setNowPlaying(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_NOW_PLAYING, on).apply()

    /** Share of a song that must be heard before it counts as a scrobble. */
    fun delayPercent(context: Context) =
        prefs(context).getInt(KEY_DELAY_PERCENT, 50).coerceIn(MIN_PERCENT, MAX_PERCENT)
    fun setDelayPercent(context: Context, percent: Int) =
        prefs(context).edit().putInt(KEY_DELAY_PERCENT, percent.coerceIn(MIN_PERCENT, MAX_PERCENT)).apply()
}

private class PermanentFailure(message: String) : Exception(message)
private class AuthFailure(message: String) : Exception(message)

class ExtraScrobbleRepository private constructor(private val context: Context) {
    private val prefs = openPrivatePrefs(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val client = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    private val mutable = MutableStateFlow(snapshot())
    val state = mutable.asStateFlow()
    private var retryAfter = 0L
    private val teal = TealFm(client)

    init {
        scope.launch {
            state.map { s -> s.services.values.any { it.enabled && it.connected } }
                .distinctUntilChanged()
                .collect { any -> hintPrefs(context).edit().putBoolean(KEY_HINT_ANY, any).apply() }
        }
    }

    private fun str(key: String) = prefs.getString(key, "").orEmpty()
    private fun queue() = JSONArray(str("queue").ifEmpty { "[]" })

    private fun snapshot(error: Map<ScrobbleService, String?> = emptyMap(), busy: ScrobbleService? = null) =
        ExtraScrobbleState(
            services = ScrobbleService.entries.associateWith {
                ServiceState(
                    enabled = prefs.getBoolean("${it.id}_enabled", false),
                    user = str("${it.id}_user"),
                    connected = str("${it.id}_token").isNotEmpty(),
                    busy = it == busy,
                    error = error[it]
                )
            },
            queued = queue().length()
        )

    private fun allowed() = !IncognitoMode.isEnabled(context) && !ThemePreferences.isLocalOnly(context)
    private fun active(): List<ScrobbleService> = ScrobbleService.entries.filter {
        val s = state.value.services.getValue(it)
        s.enabled && s.connected
    }

    fun canScrobble() = allowed() && active().isNotEmpty()

    /** Changes when an account is switched, so the tracker drops a half-counted play. */
    val identity: String get() = active().joinToString(",") { it.id + ":" + str("${it.id}_user") }

    /** Connected ListenBrainz, Sonosphere and teal.fm logins for the passkey, or null when none. */
    fun exportCredentials(): JSONObject? {
        val root = JSONObject()
        for (s in ScrobbleService.entries) {
            val token = str("${s.id}_token")
            if (token.isEmpty()) continue
            root.put(s.id, JSONObject().put("token", token).put("user", str("${s.id}_user"))
                .put("did", str("${s.id}_did")).put("pds", str("${s.id}_pds"))
                .put("enabled", prefs.getBoolean("${s.id}_enabled", false)))
        }
        return root.takeIf { it.length() > 0 }
    }

    /** Puts the logins saved by the passkey back. */
    fun importCredentials(root: JSONObject) {
        val edit = prefs.edit()
        for (s in ScrobbleService.entries) {
            val o = root.optJSONObject(s.id) ?: continue
            for (key in listOf("token", "user", "did", "pds")) edit.putString("${s.id}_$key", o.optString(key))
            edit.putBoolean("${s.id}_enabled", o.optBoolean("enabled", true))
        }
        edit.commit()
        mutable.value = snapshot()
    }

    fun setEnabled(service: ScrobbleService, enabled: Boolean) {
        prefs.edit().putBoolean("${service.id}_enabled", enabled).apply()
        mutable.value = snapshot()
    }

    fun disconnect(service: ScrobbleService) {
        prefs.edit().remove("${service.id}_token").remove("${service.id}_user")
            .remove("${service.id}_did").remove("${service.id}_pds")
            .putBoolean("${service.id}_enabled", false).apply()
        val kept = JSONArray()
        val entries = queue()
        for (i in 0 until entries.length()) {
            val e = entries.getJSONObject(i)
            if (e.optString("service") != service.id) kept.put(e)
        }
        prefs.edit().putString("queue", kept.toString()).apply()
        mutable.value = snapshot()
    }

    fun connect(service: ScrobbleService, token: String, handle: String = "") {
        val clean = token.trim()
        if (clean.isEmpty()) {
            mutable.value = snapshot(mapOf(service to "Token is empty"))
            return
        }
        mutable.value = snapshot(busy = service)
        scope.launch {
            try {
                val user = if (service == ScrobbleService.TEAL) connectTeal(handle, clean) else validate(service, clean)
                prefs.edit().putString("${service.id}_token", clean).putString("${service.id}_user", user)
                    .putBoolean("${service.id}_enabled", true).apply()
                mutable.value = snapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutable.value = snapshot(mapOf(service to (e.message ?: "Could not connect")))
            }
        }
    }

    /** Public profile of the connected account. Missing details stay empty rather than failing. */
    suspend fun profile(service: ScrobbleService): ScrobbleProfile = withContext(Dispatchers.IO) {
        val user = str("${service.id}_user")
        val encoded = android.net.Uri.encode(user)
        val base = ScrobbleProfile(user, url = when (service) {
            ScrobbleService.LISTENBRAINZ -> "https://listenbrainz.org/user/$encoded/"
            ScrobbleService.SONOSPHERE -> "https://sonosphere.fm/user/$encoded"
            ScrobbleService.TEAL -> "https://bsky.app/profile/$encoded"
        })
        if (!allowed()) return@withContext base
        fun json(url: String) = client.newCall(Request.Builder().url(url).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            JSONObject(it.peekBody(1L shl 20).string())
        }
        try {
            if (service == ScrobbleService.TEAL) {
                val p = json("https://public.api.bsky.app/xrpc/app.bsky.actor.getProfile?actor=" +
                    android.net.Uri.encode(str("teal_did")))
                base.copy(name = p.optString("displayName").ifBlank { user },
                    avatar = p.optString("avatar").takeIf { it.startsWith("https://") })
            } else {
                base.copy(count = json("${service.apiRoot}/user/$encoded/listen-count")
                    .getJSONObject("payload").getLong("count"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "Profile unavailable for ${service.id}", e)
            base
        }
    }

    fun nowPlaying(artist: String, track: String, album: String, durationMs: Long) {
        if (!canScrobble()) return
        for (service in active()) scope.launch {
            try { submit(service, "playing_now", artist, track, album, durationMs / 1000, null) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* now playing is best effort */ }
        }
    }

    fun enqueue(artist: String, track: String, album: String, durationMs: Long, started: Long) {
        if (!canScrobble()) return
        val entries = queue()
        for (service in active()) {
            if (entries.length() >= 1000) break
            entries.put(JSONObject().put("service", service.id).put("artist", artist).put("track", track)
                .put("album", album).put("duration", durationMs / 1000).put("timestamp", started))
        }
        prefs.edit().putString("queue", entries.toString()).apply()
        mutable.value = snapshot()
        syncPending()
    }

    fun syncPending() {
        if (!canScrobble() || state.value.queued == 0) return
        if (System.currentTimeMillis() < retryAfter) return
        scope.launch { flush() }
    }

    private suspend fun flush() = mutex.withLock {
        val blocked = mutableSetOf<String>()
        var index = 0
        while (canScrobble()) {
            val entries = queue()
            if (index >= entries.length()) break
            val e = entries.getJSONObject(index)
            val service = ScrobbleService.fromId(e.optString("service"))
            if (service == null || service.id in blocked) { index++; continue }
            try {
                submit(service, "single", e.getString("artist"), e.getString("track"), e.optString("album"),
                    e.optLong("duration"), e.getLong("timestamp"))
                removeAt(index)
            } catch (c: CancellationException) {
                throw c
            } catch (f: PermanentFailure) {
                removeAt(index) // the service refused this play for good
            } catch (a: AuthFailure) {
                blocked += service.id
                mutable.value = snapshot(mapOf(service to a.message))
                index++
            } catch (ex: Exception) {
                blocked += service.id
                retryAfter = System.currentTimeMillis() + 300_000
                index++
            }
        }
        mutable.value = snapshot(mutable.value.services.mapValues { it.value.error })
    }

    private fun removeAt(index: Int) {
        val entries = queue()
        entries.remove(index)
        prefs.edit().putString("queue", entries.toString()).apply()
    }

    private fun connectTeal(handle: String, password: String): String {
        val session = teal.login(handle, password)
        prefs.edit().putString("teal_did", session.did).putString("teal_pds", session.pds).apply()
        return session.handle
    }

    private fun submitTeal(type: String, artist: String, track: String, album: String, durationSec: Long, timestamp: Long?) {
        val password = str("teal_token")
        if (password.isEmpty()) throw AuthFailure("teal.fm is not connected")
        val session = TealFm.Session(str("teal_did"), str("teal_user"), str("teal_pds"))
        try {
            if (timestamp == null) teal.nowPlaying(session, password, artist, track, album, durationSec)
            else teal.scrobble(session, password, artist, track, album, durationSec, timestamp)
        } catch (e: TealError) {
            when {
                e.status == 401 -> throw AuthFailure(e.message ?: "teal.fm login failed, connect again")
                e.status == 429 || e.status >= 500 -> throw e
                else -> throw PermanentFailure(e.message ?: "HTTP ${e.status}")
            }
        }
    }

    // --- ListenBrainz-compatible API -------------------------------------------------

    private fun validate(service: ScrobbleService, token: String): String {
        val request = Request.Builder().url("${service.apiRoot}/validate-token")
            .header("Authorization", "Token $token").build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!response.isSuccessful || json == null) {
                throw IOException(json?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "${service.label} returned HTTP ${response.code}")
            }
            if (!json.optBoolean("valid", false)) throw IOException("${service.label} token is invalid")
            return json.optString("user_name").ifBlank { throw IOException("${service.label} did not return a username") }
        }
    }

    private fun submit(
        service: ScrobbleService, type: String, artist: String, track: String,
        album: String, durationSec: Long, timestamp: Long?
    ) {
        if (service == ScrobbleService.TEAL) return submitTeal(type, artist, track, album, durationSec, timestamp)
        val token = str("${service.id}_token")
        if (token.isEmpty()) throw AuthFailure("${service.label} is not connected")
        val meta = JSONObject().put("artist_name", artist).put("track_name", track)
        if (album.isNotBlank()) meta.put("release_name", album)
        val info = JSONObject().put("submission_client", "JODX")
        if (durationSec > 0) info.put("duration_ms", durationSec * 1000)
        meta.put("additional_info", info)
        val listen = JSONObject().put("track_metadata", meta)
        if (timestamp != null) listen.put("listened_at", timestamp)
        val body = JSONObject().put("listen_type", type).put("payload", JSONArray().put(listen))
        val request = Request.Builder().url("${service.apiRoot}/submit-listens")
            .header("Authorization", "Token $token")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            when {
                response.isSuccessful -> return
                response.code == 401 -> throw AuthFailure("${service.label} token expired, connect again")
                response.code == 429 || response.code >= 500 -> throw IOException("HTTP ${response.code}")
                else -> throw PermanentFailure("HTTP ${response.code}")
            }
        }
    }

    companion object {
        private const val TAG = "ExtraScrobbleRepository"
        private const val PRIVATE_PREFS = "scrobblers_private"
        private const val HINT_PREFS = "scrobblers_hint"
        private const val KEY_HINT_ANY = "any"

        @Volatile private var instance: ExtraScrobbleRepository? = null
        fun get(context: Context): ExtraScrobbleRepository = instance ?: synchronized(this) {
            instance ?: ExtraScrobbleRepository(context.applicationContext).also { instance = it }
        }

        /** False means certainly nothing is connected; answered without opening the encrypted store. */
        fun mayBeEnabled(context: Context): Boolean {
            val hints = hintPrefs(context)
            if (hints.contains(KEY_HINT_ANY)) return hints.getBoolean(KEY_HINT_ANY, false)
            val exists = File(context.applicationContext.dataDir, "shared_prefs/$PRIVATE_PREFS.xml").exists()
            if (!exists) hints.edit().putBoolean(KEY_HINT_ANY, false).apply()
            return exists
        }

        private fun hintPrefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)

        @Suppress("DEPRECATION")
        private fun buildPrivatePrefs(context: Context): SharedPreferences =
            EncryptedSharedPreferences.create(context, PRIVATE_PREFS,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)

        /** Same recovery as the Last.fm store: drop only this file, never the shared master key. */
        private fun openPrivatePrefs(context: Context): SharedPreferences = try {
            buildPrivatePrefs(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Encrypted scrobbler store unreadable, resetting", e)
            try {
                context.deleteSharedPreferences(PRIVATE_PREFS)
                buildPrivatePrefs(context)
            } catch (retry: CancellationException) {
                throw retry
            } catch (retry: Exception) {
                KLog.e(TAG, "Encrypted scrobbler store unavailable; using volatile store", retry)
                VolatileSharedPreferences()
            }
        }
    }
}
