package com.jodx.videomusic.data

import android.content.Context
import com.jodx.videomusic.util.KLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * "Block known AI-generated artists", ported from Meld. Hides channels and
 * artists on the community list Override92/AiSList (CC BY-NC 4.0). The list is
 * downloaded at most once a day and kept on disk, so it works offline.
 *
 * The list holds YouTube channel ids (`UC...`) and `@handle` entries. Songs
 * carry no artist id, so they are matched by `@name`, as Meld does.
 */
object AiArtistBlocklist {
    private const val TAG = "AiArtistBlocklist"
    const val CONTRIBUTION_URL = "https://github.com/Override92/AiSList"
    private const val SOURCE_URL =
        "https://raw.githubusercontent.com/Override92/AiSList/main/AiSList/aislist_blocklist.txt"
    private const val PREFS = "ai_artist_blocklist"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_UPDATED_AT = "updated_at"
    private const val FILE_NAME = "ai_artist_blocklist.txt"
    private const val MAX_CHARS = 8 * 1024 * 1024
    private const val REFRESH_MS = 24L * 60 * 60 * 1000

    private val channelId = Regex("UC[A-Za-z0-9_-]{20,24}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client by lazy { OkHttpClient.Builder().callTimeout(60, TimeUnit.SECONDS).build() }

    @Volatile private var entries: Set<String> = emptySet()
    @Volatile private var enabled = true
    @Volatile private var started = false

    /** Cheap and idempotent: loads the cached list off the main thread and refreshes it when a day old. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        enabled = isEnabled(app)
        scope.launch {
            runCatching {
                val file = File(app.filesDir, FILE_NAME)
                if (file.exists()) entries = parse(file.readText())
            }.onFailure { KLog.w(TAG, "Cached AI blocklist unreadable", it) }
            refresh(app, force = false)
        }
    }

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        enabled = on
        if (on) { start(app); scope.launch { refresh(app, force = true) } }
    }

    /** Whether the filter can hide anything right now. */
    fun active() = enabled && entries.isNotEmpty()

    fun matches(channelId: String?, name: String?): Boolean {
        if (!active()) return false
        val set = entries
        if (channelId != null && channelId.lowercase() in set) return true
        return name?.trim()?.takeIf { it.isNotEmpty() }?.let { "@" + it.lowercase() in set } == true
    }

    /** A song's artist line may name several artists ("A, B" or "A & B"); any one on the list blocks it. */
    fun matchesArtists(artistLine: String?): Boolean {
        if (!active() || artistLine.isNullOrBlank()) return false
        if (matches(null, artistLine)) return true
        return artistLine.split(", ", " & ", " x ", " feat. ", " ft. ").any { matches(null, it) }
    }

    private fun refresh(app: Context, force: Boolean) {
        if (!enabled) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && entries.isNotEmpty() && now - prefs.getLong(KEY_UPDATED_AT, 0) < REFRESH_MS) return
        try {
            client.newCall(Request.Builder().url(SOURCE_URL).build()).execute().use { response ->
                check(response.isSuccessful) { "AI blocklist request failed (${response.code})" }
                val declared = response.body?.contentLength() ?: -1L
                check(declared <= MAX_CHARS) { "AI blocklist too large" }
                val body = response.body?.string().orEmpty()
                check(body.length <= MAX_CHARS) { "AI blocklist too large" }
                val parsed = parse(body)
                check(parsed.isNotEmpty()) { "AI blocklist contains no entries" }
                File(app.filesDir, FILE_NAME).writeText(body)
                prefs.edit().putLong(KEY_UPDATED_AT, now).apply()
                entries = parsed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KLog.w(TAG, "AI blocklist refresh failed; keeping ${entries.size} cached entries", e)
        }
    }

    internal fun parse(text: String): Set<String> = text.lineSequence()
        .map(String::trim)
        .filter { it.startsWith("@") || it.matches(channelId) }
        .map(String::lowercase)
        .toSet()
}
