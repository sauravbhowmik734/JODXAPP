package com.jodx.videomusic.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.jodx.videomusic.R
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class LastFmState(
    val enabled: Boolean = false,
    val user: String = "",
    val connected: Boolean = false,
    val hasCredentials: Boolean = false,
    val pendingAuth: Boolean = false,
    val busy: Boolean = false,
    val queued: Int = 0,
    /** Look up the album on Last.fm for a scrobble that has none. */
    val fillMissingAlbum: Boolean = true,
    val playCount: String = "",
    val profile: LastFmProfile = LastFmProfile(),
    val recent: List<LastFmTrack> = emptyList(),
    val refreshedAt: Long = 0,
    val error: String? = null,
    /** Last.fm refused a read with error 33; scrobbling is unaffected. */
    val proRequired: Boolean = false
)

/** One coordinator for Settings and the background service: disabling cancels both surfaces' calls. */
class LastFmRepository private constructor(private val context: Context) {
    private val prefs = openPrivatePrefs(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private var generation = 0
    internal val recordingGeneration get() = generation
    private var operation: Job? = null
    private var retryAfter = 0L
    private val client = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    private val mutable = MutableStateFlow(snapshot())
    val state = mutable.asStateFlow()
    private val privacyPreferences = ThemePreferences(context)

    init {
        // Covers every path that changes enabled - the toggle, disconnect, a
        // reset store - so the hint the service reads cannot drift from it.
        scope.launch {
            state.map { it.enabled }.distinctUntilChanged().collect { enabled ->
                hintPrefs(context).edit().putBoolean(KEY_HINT_ENABLED, enabled).apply()
            }
        }
        scope.launch {
            combine(IncognitoMode.enabled(context), privacyPreferences.localOnlyMode) { incognito, local -> incognito || local }
                .collect { paused ->
                    if (paused) {
                        generation++
                        operation?.cancel()
                        client.dispatcher.cancelAll()
                        mutable.value = state.value.copy(busy = false)
                    }
                }
        }
    }
    private fun value(key: String) = prefs.getString(key, "").orEmpty()
    private fun queue() = JSONArray(value("queue").ifEmpty { "[]" })
    private fun snapshot() = LastFmState(enabled = prefs.getBoolean("enabled", false),
        user = value("user"), connected = value("session").isNotEmpty(),
        hasCredentials = value("key").isNotEmpty() || value("session").isNotEmpty(),
        pendingAuth = value("token").isNotEmpty(), proRequired = prefs.getBoolean("pro_required", false), queued = queue().length(),
        fillMissingAlbum = prefs.getBoolean(KEY_FILL_ALBUM, true),
        playCount = value("playcount"), refreshedAt = prefs.getLong("refreshed", 0),
        profile = runCatching { LastFmProtocol.profile(JSONObject(value("profile"))) }.getOrDefault(LastFmProfile()),
        recent = runCatching { LastFmProtocol.recent(JSONObject(value("recent"))) }.getOrDefault(emptyList()))
    fun allowed() = state.value.enabled && !IncognitoMode.isEnabled(context) && !ThemePreferences.isLocalOnly(context)
    fun canScrobble() = allowed() && state.value.connected

    /** The Last.fm login (app key, secret, session, user) for the passkey, or null when not connected. */
    fun exportCredentials(): JSONObject? {
        if (value("session").isEmpty()) return null
        return JSONObject().put("key", value("key")).put("secret", value("secret"))
            .put("session", value("session")).put("user", value("user"))
            .put("enabled", prefs.getBoolean("enabled", false))
    }

    /** Puts a login saved by the passkey back and switches Last.fm on. */
    fun importCredentials(o: JSONObject) {
        val session = o.optString("session")
        if (session.isEmpty()) return
        prefs.edit().putString("key", o.optString("key")).putString("secret", o.optString("secret"))
            .putString("session", session).putString("user", o.optString("user"))
            .putBoolean("enabled", o.optBoolean("enabled", true)).remove("token").apply()
        mutable.value = snapshot()
    }

    fun setEnabled(enabled: Boolean) {
        generation++
        retryAfter = 0
        operation?.cancel()
        client.dispatcher.cancelAll()
        prefs.edit().putBoolean("enabled", enabled).remove("token").remove("queue").apply()
        mutable.value = snapshot()
    }

    fun disconnect() {
        setEnabled(false)
        prefs.edit().clear().apply()
        mutable.value = snapshot()
    }

    fun setFillMissingAlbum(fill: Boolean) {
        prefs.edit().putBoolean(KEY_FILL_ALBUM, fill).apply()
        mutable.value = state.value.copy(fillMissingAlbum = fill)
    }

    fun reportBrowserFailure() { mutable.value = state.value.copy(error = context.getString(R.string.lastfm_error_browser)) }

    fun beginLogin(key: String, secret: String, openBrowser: (String) -> Unit) {
        if (!allowed()) return
        val apiKey = key.trim()
        val apiSecret = secret.trim()
        if (!apiKey.matches(Regex("[a-fA-F0-9]{32}")) || !apiSecret.matches(Regex("[a-fA-F0-9]{32}"))) {
            mutable.value = state.value.copy(error = context.getString(R.string.lastfm_error_credentials))
            return
        }
        generation++
        operation?.cancel()
        client.dispatcher.cancelAll()
        prefs.edit().remove("session").remove("token")
            .putString("key", apiKey).putString("secret", apiSecret).apply()
        mutable.value = snapshot()
        work {
            val token = request("auth.getToken", signed = true).getString("token")
            prefs.edit().putString("token", token).putLong("token_at", System.currentTimeMillis()).apply()
            mutable.value = state.value.copy(pendingAuth = true)
            openBrowser("https://www.last.fm/api/auth/".toHttpUrl().newBuilder()
                .addQueryParameter("api_key", apiKey).addQueryParameter("token", token).build().toString())
        }
    }

    fun finishLogin() = work {
        check(value("token").isNotBlank()) { context.getString(R.string.lastfm_error_start) }
        check(System.currentTimeMillis() - prefs.getLong("token_at", 0) < 3_600_000) { context.getString(R.string.lastfm_error_expired) }
        val session = request("auth.getSession", mapOf("token" to value("token")), signed = true).getJSONObject("session")
        storeSession(session)
    }

    /** True when the build carries Last.fm application keys, so users only sign in with their account. */
    val hasBuiltInKeys: Boolean
        get() = com.jodx.videomusic.BuildConfig.LASTFM_API_KEY.isNotBlank() &&
            com.jodx.videomusic.BuildConfig.LASTFM_SECRET.isNotBlank()

    /**
     * Signs in with the Last.fm username and password through the build's own
     * application keys (auth.getMobileSession), the way Meld does. The password
     * is sent once to Last.fm over HTTPS and is never stored.
     */
    fun loginWithPassword(username: String, password: String) {
        if (!allowed()) return
        if (!hasBuiltInKeys) return
        if (username.isBlank() || password.isEmpty()) {
            mutable.value = state.value.copy(error = context.getString(R.string.lastfm_error_password_missing))
            return
        }
        generation++
        operation?.cancel()
        client.dispatcher.cancelAll()
        prefs.edit().remove("session").remove("token")
            .putString("key", com.jodx.videomusic.BuildConfig.LASTFM_API_KEY)
            .putString("secret", com.jodx.videomusic.BuildConfig.LASTFM_SECRET).apply()
        mutable.value = snapshot()
        work {
            val session = request(
                "auth.getMobileSession",
                mapOf("username" to username.trim(), "password" to password),
                signed = true, post = true
            ).getJSONObject("session")
            storeSession(session)
        }
    }

    private suspend fun storeSession(session: JSONObject) {
        val name = session.getString("name")
        val key = session.getString("key")
        check(name.isNotBlank() && key.isNotBlank()) { context.getString(R.string.lastfm_error_session) }
        if (!name.equals(value("user"), ignoreCase = true)) {
            prefs.edit().remove("queue").remove("playcount").remove("recent").remove("refreshed").remove("profile").apply()
        }
        prefs.edit().putString("session", key).putString("user", name).remove("token").apply()
        mutable.value = snapshot().copy(busy = true)
        flush()
        refreshData()
    }

    fun restartLogin(openBrowser: (String) -> Unit) = beginLogin(value("key"), value("secret"), openBrowser)

    fun refresh() = work { flush(); refreshData() }

    private suspend fun refreshData() {
        if (!state.value.connected) return
        try {
            val params = mapOf("user" to value("user"))
            val user = request("user.getInfo", params).getJSONObject("user")
            val response = request("user.getRecentTracks", params + ("limit" to "20"))
            val recent = LastFmProtocol.recent(response)
            prefs.edit().putString("playcount", user.getString("playcount")).putString("recent", response.toString())
                .putString("profile", user.toString())
                .putLong("refreshed", System.currentTimeMillis()).remove("pro_required").apply()
            mutable.value = state.value.copy(playCount = user.getString("playcount"), recent = recent, profile = LastFmProtocol.profile(user), proRequired = false,
                refreshedAt = System.currentTimeMillis())
        } catch (e: ProRequiredException) {
            // Since 1 December 2026 Last.fm serves reads only to Pro API keys (error 33).
            // Scrobbling stays free, so keep the list of plays sent from this device.
            val now = System.currentTimeMillis()
            prefs.edit().remove("playcount").putLong("refreshed", now).putBoolean("pro_required", true).apply()
            mutable.value = state.value.copy(playCount = "", refreshedAt = now, proRequired = true)
        }
    }

    /** Adds an accepted scrobble to the cached recent list, in Last.fm's own JSON shape. */
    private fun rememberScrobble(params: Map<String, String>) {
        val old = runCatching {
            LastFmProtocol.objects(JSONObject(value("recent")).getJSONObject("recenttracks").opt("track"))
        }.getOrDefault(emptyList())
        val played = JSONObject()
            .put("name", params["track"].orEmpty())
            .put("artist", JSONObject().put("#text", params["artist"].orEmpty()))
            .put("album", JSONObject().put("#text", params["album"].orEmpty()))
            .put("date", JSONObject().put("uts", params["timestamp"].orEmpty()))
        val tracks = JSONArray()
        (listOf(played) + old.filter { it.has("date") }).take(20).forEach { tracks.put(it) }
        val root = JSONObject().put("recenttracks", JSONObject().put("track", tracks))
        prefs.edit().putString("recent", root.toString()).apply()
        mutable.value = state.value.copy(recent = LastFmProtocol.recent(root))
    }

    fun nowPlaying(artist: String, track: String, album: String, duration: Long) {
        if (!canScrobble() || operation?.isActive == true) return
        work { request("track.updateNowPlaying", trackParams(artist, track, album, duration), authenticated = true) }
    }

    fun enqueue(artist: String, track: String, album: String, duration: Long, started: Long) {
        if (!canScrobble()) return
        val entries = queue()
        if (entries.length() >= 1000) {
            mutable.value = state.value.copy(error = context.getString(R.string.lastfm_error_full))
            return
        }
        entries.put(JSONObject(trackParams(artist, track, album, duration) + ("timestamp" to started.toString())))
        prefs.edit().putString("queue", entries.toString()).apply()
        mutable.value = state.value.copy(queued = entries.length())
        syncPending()
    }

    fun syncPending() {
        if (canScrobble() && state.value.queued > 0 && operation?.isActive != true) work { flush() }
    }

    private suspend fun flush() {
        if (!canScrobble()) return
        // Persist after each acknowledgement; retries retain the original start timestamp.
        while (queue().length() > 0 && canScrobble()) {
            val entry = queue().getJSONObject(0)
            val params = entry.keys().asSequence().associateWith { entry.getString(it) }.withAlbumFilledIn()
            val ignored = LastFmProtocol.scrobbleCode(request("track.scrobble", params, authenticated = true))
            if (ignored == 5) {
                retryAfter = System.currentTimeMillis() + 300_000
                error(context.getString(R.string.lastfm_error_daily))
            }
            check(ignored in 0..4) { context.getString(R.string.lastfm_error_result) }
            if (ignored == 0) rememberScrobble(params)
            val current = queue()
            current.remove(0)
            prefs.edit().putString("queue", current.toString()).apply()
            mutable.value = state.value.copy(queued = current.length(), error =
                if (ignored != 0) context.getString(R.string.lastfm_error_ignored, ignored) else state.value.error)
        }
    }

    // Albums Last.fm named for (artist, track), or "" for a track it had none
    // for. Process lifetime only: a queue retried after a failure asks once.
    private val albumLookups = mutableMapOf<Pair<String, String>, String>()

    /**
     * A YouTube song often carries no album - a music video, an upload, a
     * single served without one - and its scrobble then lands on Last.fm with
     * a blank album (#363). With [LastFmState.fillMissingAlbum] on, the album
     * is asked of Last.fm's own catalogue (`track.getInfo`, autocorrected)
     * just before the scrobble is sent. Best effort: a track Last.fm does not
     * know, or a failed lookup, scrobbles exactly as it would have.
     */
    private suspend fun Map<String, String>.withAlbumFilledIn(): Map<String, String> {
        if (!state.value.fillMissingAlbum || !this["album"].isNullOrBlank()) return this
        val artist = this["artist"].orEmpty()
        val track = this["track"].orEmpty()
        if (artist.isBlank() || track.isBlank()) return this
        val key = artist.lowercase() to track.lowercase()
        val album = albumLookups[key] ?: try {
            LastFmProtocol.albumTitle(
                request("track.getInfo", mapOf("artist" to artist, "track" to track, "autocorrect" to "1"))
            ).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not found (error 6) or a network hiccup: scrobble without it.
            KLog.w(TAG, "Album lookup failed for a scrobble", e)
            ""
        }.also { albumLookups[key] = it }
        return if (album.isBlank()) this else this + ("album" to album)
    }

    private fun trackParams(artist: String, track: String, album: String, duration: Long) = buildMap {
        put("artist", artist); put("track", track)
        if (album.isNotBlank()) put("album", album)
        if (duration > 0) put("duration", (duration / 1000).toString())
    }

    private fun work(block: suspend () -> Unit) {
        if (!allowed() || operation?.isActive == true) return
        if (System.currentTimeMillis() < retryAfter) {
            mutable.value = state.value.copy(error = context.getString(R.string.lastfm_error_wait))
            return
        }
        val expected = generation
        operation = scope.launch {
            mutex.withLock {
                mutable.value = state.value.copy(busy = true, error = null)
                try { block() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) {
                    if (e is IOException) retryAfter = System.currentTimeMillis() + 300_000
                    if (expected == generation) mutable.value = state.value.copy(error =
                        if (e is IOException) context.getString(R.string.lastfm_error_network) else if (e is IllegalStateException) e.message ?: context.getString(R.string.lastfm_error_generic) else context.getString(R.string.lastfm_error_generic))
                } finally {
                    if (expected == generation) mutable.value = state.value.copy(busy = false)
                }
            }
        }
    }

    private suspend fun request(method: String, params: Map<String, String> = emptyMap(), signed: Boolean = false, authenticated: Boolean = false, post: Boolean = false): JSONObject {
        check(allowed()) { context.getString(R.string.lastfm_error_paused) }
        val expected = generation
        val all = (params + mapOf("method" to method, "api_key" to value("key"))).toMutableMap()
        if (authenticated) {
            check(state.value.connected) { context.getString(R.string.lastfm_error_connect) }
            all["sk"] = value("session")
        }
        if (signed || authenticated) all["api_sig"] = LastFmProtocol.signature(all, value("secret"))
        all["format"] = "json"
        val builder = Request.Builder()
        if (authenticated || post) builder.url("https://ws.audioscrobbler.com/2.0/")
            .post(FormBody.Builder().apply { all.forEach { (k, v) -> add(k, v) } }.build())
        else builder.url("https://ws.audioscrobbler.com/2.0/".toHttpUrl().newBuilder()
            .apply { all.forEach { (k, v) -> addQueryParameter(k, v) } }.build())
        val call = client.newCall(builder.build())
        val body = suspendCancellableCoroutine<String> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val text = response.use { it.body?.string() ?: throw IOException("Empty response") }
                        if (continuation.isActive) continuation.resume(text)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) { if (continuation.isActive) continuation.resumeWithException(e) }
                }
            })
        }
        ensureActiveRequest(expected)
        val json = JSONObject(body)
        if (json.has("error")) {
            val code = json.getInt("error")
            if (code in setOf(8, 11, 16, 29)) retryAfter = System.currentTimeMillis() + 300_000
            if (code == 9) {
                prefs.edit().remove("session").apply()
                mutable.value = state.value.copy(connected = false)
            }
            if (code == 33) throw ProRequiredException()
            error(when (code) {
                9 -> context.getString(R.string.lastfm_error_revoked)
                4 -> context.getString(R.string.lastfm_error_login_failed)
                14 -> context.getString(R.string.lastfm_error_approve)
                15 -> context.getString(R.string.lastfm_error_expired)
                10, 13, 26 -> context.getString(R.string.lastfm_error_api, code)
                29 -> context.getString(R.string.lastfm_error_limit)
                else -> context.getString(R.string.lastfm_error_code, code)
            })
        }
        return json
    }

    private class ProRequiredException : IllegalStateException("Last.fm Pro required for this request")

    private fun ensureActiveRequest(expected: Int) {
        if (generation != expected || !allowed()) throw CancellationException("Last.fm disabled or identity changed")
    }

    companion object {
        private const val TAG = "LastFmRepository"
        private const val PRIVATE_PREFS = "lastfm_private"
        private const val KEY_FILL_ALBUM = "fill_missing_album"

        // Plain, non-sensitive mirror of the enabled flag, so the music service
        // can tell whether Last.fm might be on without a keystore round trip.
        // It is only a hint: the encrypted store stays authoritative.
        private const val HINT_PREFS = "lastfm_hint"
        private const val KEY_HINT_ENABLED = "enabled"

        @Volatile private var instance: LastFmRepository? = null
        fun get(context: Context): LastFmRepository = instance ?: synchronized(this) {
            instance ?: LastFmRepository(context.applicationContext).also { instance = it }
        }

        /**
         * Whether Last.fm could be enabled, answered without opening the
         * encrypted store. False means it certainly is not: either the
         * repository recorded it off, or it was never set up on this device.
         * With no hint recorded yet - a build from before the hint existed -
         * an existing store is treated as possibly enabled, so the caller
         * builds the repository once and the hint is written from its state.
         * No store at all is recorded as off straight away, so the service's
         * polling loop does not stat the file on every tick; building the
         * repository later, from Settings, overwrites it with the real state.
         */
        fun mayBeEnabled(context: Context): Boolean {
            val hints = hintPrefs(context)
            if (hints.contains(KEY_HINT_ENABLED)) return hints.getBoolean(KEY_HINT_ENABLED, false)
            // getSharedPreferences keeps its files under dataDir/shared_prefs.
            val storeExists =
                File(context.applicationContext.dataDir, "shared_prefs/$PRIVATE_PREFS.xml").exists()
            if (!storeExists) hints.edit().putBoolean(KEY_HINT_ENABLED, false).apply()
            return storeExists
        }

        private fun hintPrefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(HINT_PREFS, Context.MODE_PRIVATE)

        @Suppress("DEPRECATION")
        private fun buildPrivatePrefs(context: Context): SharedPreferences =
            EncryptedSharedPreferences.create(context, PRIVATE_PREFS,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)

        /**
         * The same recovery ProfileManager has, with one difference: only this
         * file is deleted, never the master key. That key is shared with the
         * YouTube session store, and deleting it here would make that store
         * unreadable in turn. A store that cannot be read - its keyset sealed
         * under a key that is gone, or a keystore that refuses - is
         * unrecoverable anyway, so it is dropped and rebuilt; if the rebuild
         * also fails, Last.fm runs off a volatile store for this process
         * rather than taking the app down with it.
         */
        private fun openPrivatePrefs(context: Context): SharedPreferences = try {
            buildPrivatePrefs(context)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.e(TAG, "Encrypted Last.fm store unreadable, resetting", e)
            try {
                context.deleteSharedPreferences(PRIVATE_PREFS)
                buildPrivatePrefs(context)
            } catch (retry: kotlinx.coroutines.CancellationException) {
                throw retry
            } catch (retry: Exception) {
                KLog.e(TAG, "Encrypted Last.fm store unavailable; using volatile store", retry)
                VolatileSharedPreferences()
            }
        }
    }
}
