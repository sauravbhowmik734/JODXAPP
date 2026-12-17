package com.jodx.videomusic.spotify

import android.content.Context
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Spotify's web player asks for its data with query hashes that change when
 * Spotify ships a new build. The built-in ones can go stale, so a current list
 * (the one Meld publishes) is fetched at most twice a day, and again at once
 * when Spotify rejects a hash. A failed fetch leaves the built-in hashes alone.
 */
object SpotifyHashSync {
    private const val URL_REMOTE = "https://francescograzioso.github.io/Meld/spotify-gql-hashes.json"
    private const val PREFS = "spotify_hashes"
    private const val INTERVAL_MS = 12L * 60 * 60 * 1000
    private const val TAG = "SpotifyHashSync"

    @Volatile private var appContext: Context? = null
    @Volatile private var loadedCache = false

    fun init(context: Context) {
        appContext = context.applicationContext
        Spotify.onHashExpired = { _ -> appContext?.let { Thread { runBlockingForce() }.start() } }
        applyCache()
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun applyCache() {
        if (loadedCache) return
        loadedCache = true
        prefs()?.getString("json", null)?.let { parse(it)?.let { m ->
            SpotifyHashProvider.updateHashes(m, SpotifyHashProvider.HashSource.CACHED)
        } }
    }

    /** Refreshes when the last fetch is old. Safe to call often. */
    suspend fun syncIfStale() {
        val last = prefs()?.getLong("fetched_at", 0L) ?: return
        if (System.currentTimeMillis() - last < INTERVAL_MS) return
        fetch()
    }

    private fun runBlockingForce() {
        kotlinx.coroutines.runBlocking { fetch() }
    }

    private suspend fun fetch() = withContext(Dispatchers.IO) {
        try {
            val c = URL(URL_REMOTE).openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode != HttpURLConnection.HTTP_OK) return@withContext
            val text = c.inputStream.bufferedReader().use { it.readText() }
            val map = parse(text) ?: return@withContext
            SpotifyHashProvider.updateHashes(map, SpotifyHashProvider.HashSource.REMOTE)
            prefs()?.edit()?.putString("json", text)?.putLong("fetched_at", System.currentTimeMillis())?.apply()
        } catch (e: Exception) {
            KLog.w(TAG, "Could not refresh Spotify hashes", e)
        }
    }

    private fun parse(raw: String): Map<String, SpotifyHashProvider.RemoteHashEntry>? = try {
        val ops = JSONObject(raw).getJSONObject("operations")
        buildMap {
            ops.keys().forEach { name ->
                val o = ops.getJSONObject(name)
                val hash = o.optString("hash").takeIf { it.isNotBlank() } ?: return@forEach
                put(name, SpotifyHashProvider.RemoteHashEntry(hash, o.optString("previous_hash").takeIf { it.isNotBlank() }))
            }
        }
    } catch (e: Exception) { null }
}
