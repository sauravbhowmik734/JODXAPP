package com.jodx.videomusic.spotify

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The signed-in Spotify account: the web-player session cookies from the
 * login page, and the short-lived access token fetched from them (the same
 * scheme Meld uses). Everything is device-local.
 */
object SpotifySession {
    private const val PREFS = "spotify_session"
    private lateinit var prefs: SharedPreferences
    private val mutex = Mutex()

    private val _userName = MutableStateFlow<String?>(null)
    /** Display name of the signed-in account; null when signed out. */
    val userName: StateFlow<String?> = _userName

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        SpotifyHashSync.init(context)
        _userName.value = prefs.getString("name", null)?.takeIf { prefs.getString("sp_dc", "").orEmpty().isNotEmpty() }
    }

    fun isSignedIn(): Boolean = ::prefs.isInitialized && prefs.getString("sp_dc", "").orEmpty().isNotEmpty()

    /** Stores the cookies from the login page and fetches the first token. */
    suspend fun signIn(spDc: String, spKey: String): Result<Unit> = runCatching {
        val token = SpotifyAuth.fetchAccessToken(spDc, spKey).getOrThrow()
        Spotify.accessToken = token.accessToken
        prefs.edit().putString("sp_dc", spDc).putString("sp_key", spKey)
            .putLong("expires_at", token.accessTokenExpirationTimestampMs).apply()
        val me = Spotify.me().getOrNull()
        val name = me?.displayName ?: me?.id ?: "Spotify"
        prefs.edit().putString("name", name).apply()
        _userName.value = name
    }

    /** The stored web-player cookies (sp_dc, sp_key), or null when signed out. Used by the passkey. */
    fun exportCredentials(): Pair<String, String>? {
        if (!isSignedIn()) return null
        return prefs.getString("sp_dc", "").orEmpty() to prefs.getString("sp_key", "").orEmpty()
    }

    fun signOut() {
        prefs.edit().clear().apply()
        Spotify.accessToken = null
        _userName.value = null
    }

    /** A usable token, refreshed from the stored cookies when the old one is about to lapse. */
    suspend fun ensureToken(): Boolean = mutex.withLock {
        if (!isSignedIn()) return false
        SpotifyHashSync.syncIfStale()
        val expiresAt = prefs.getLong("expires_at", 0L)
        if (Spotify.accessToken != null && System.currentTimeMillis() < expiresAt - 60_000L) return true
        val token = SpotifyAuth.fetchAccessToken(
            prefs.getString("sp_dc", "").orEmpty(), prefs.getString("sp_key", "").orEmpty()
        ).getOrNull() ?: return false
        Spotify.accessToken = token.accessToken
        prefs.edit().putLong("expires_at", token.accessTokenExpirationTimestampMs).apply()
        true
    }
}
