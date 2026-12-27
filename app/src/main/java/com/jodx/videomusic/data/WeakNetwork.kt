package com.jodx.videomusic.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.jodx.videomusic.util.KLog
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.CacheControl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * What the app knows about how good the connection is right now, so a weak one
 * is treated as slow rather than as broken.
 *
 * Two signals, either of which marks the network weak:
 *  - the system's own estimate of the link (a 2G/EDGE or very congested
 *    cellular link reports a low downstream bandwidth), and
 *  - what the app's own calls just did: a third of the last few failing, or
 *    the typical successful call taking several seconds.
 *
 * The observations expire after two minutes without traffic and are dropped
 * when the network changes, so moving from a bad link to a good one is not
 * held against the good one. Everything here is cheap enough to ask per
 * request.
 */
object NetworkHealth {
    private const val WINDOW = 8
    private const val MIN_SAMPLES = 4
    private const val OBSERVATION_TTL_MS = 120_000L
    private const val WEAK_LINK_KBPS = 1_500
    private const val SLOW_MEDIAN_MS = 4_500L

    private class Outcome(val atMs: Long, val ok: Boolean, val ms: Long)

    private val lock = Any()
    private val outcomes = ArrayDeque<Outcome>()

    @Volatile private var started = false
    @Volatile private var online = true
    @Volatile private var linkKbps = Int.MAX_VALUE

    /** Idempotent. Called from Application.onCreate and again, harmlessly, by the first request. */
    fun start(context: Context) {
        if (started) return
        synchronized(lock) {
            if (started) return
            started = true
        }
        try {
            val cm = context.applicationContext
                .getSystemService(ConnectivityManager::class.java) ?: return
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    online = true
                    synchronized(lock) { outcomes.clear() }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    online = true
                    linkKbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 } ?: Int.MAX_VALUE
                }

                override fun onLost(network: Network) {
                    online = false
                }
            })
        } catch (e: Exception) {
            // Awareness is an optimisation; without it requests behave as before.
            KLog.w(TAG, "Network monitor unavailable: ${e.message}")
        }
    }

    /** True when there is no network at all, as opposed to a bad one. */
    fun isOffline(): Boolean = !online

    /** True when the connection is slow or dropping calls, but there is one. */
    fun isWeak(): Boolean {
        if (!online) return false
        if (linkKbps < WEAK_LINK_KBPS) return true
        synchronized(lock) {
            val cutoff = SystemClock.elapsedRealtime() - OBSERVATION_TTL_MS
            while (outcomes.isNotEmpty() && outcomes.first().atMs < cutoff) outcomes.removeFirst()
            if (outcomes.size < MIN_SAMPLES) return false
            val failed = outcomes.count { !it.ok }
            if (failed * 3 >= outcomes.size) return true
            val okTimes = outcomes.filter { it.ok }.map { it.ms }.sorted()
            return okTimes.isNotEmpty() && okTimes[okTimes.size / 2] > SLOW_MEDIAN_MS
        }
    }

    internal fun record(ok: Boolean, ms: Long) {
        synchronized(lock) {
            outcomes.addLast(Outcome(SystemClock.elapsedRealtime(), ok, ms))
            while (outcomes.size > WINDOW) outcomes.removeFirst()
        }
    }

    private const val TAG = "NetworkHealth"
}

/**
 * Makes a call survive a bad connection instead of failing on the first
 * hiccup. Installed as the OUTERMOST interceptor, so its retries pass through
 * every other interceptor again.
 *
 *  - On a weak network the connect and read timeouts are raised to a minute:
 *    a slow link that is still delivering is better waited for than cut off.
 *  - A call that fails with an I/O error is tried again (once normally, twice
 *    on a weak network) after a short, growing pause. GETs are also retried
 *    on a 502/503/504. A POST is retried only if its body can be sent again,
 *    and only after an I/O error, never after the server answered.
 *  - If a GET still fails, the last copy in the HTTP cache is shown, however
 *    old, rather than nothing.
 *
 * It never retries what is not a connection problem: Local Only mode, a
 * request held for a rate limit or bot check, a cancelled call, or a call
 * that ran out of its own overall time. With no network at all it does not
 * wait and retry either, since nothing would change in a second.
 */
internal class ResilientInterceptor(context: Context) : Interceptor {

    init {
        NetworkHealth.start(context)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val weak = NetworkHealth.isWeak()

        var link = chain
        if (weak) {
            if (link.connectTimeoutMillis() < WEAK_TIMEOUT_MS) {
                link = link.withConnectTimeout(WEAK_TIMEOUT_MS.toInt(), TimeUnit.MILLISECONDS)
            }
            if (link.readTimeoutMillis() < WEAK_TIMEOUT_MS) {
                link = link.withReadTimeout(WEAK_TIMEOUT_MS.toInt(), TimeUnit.MILLISECONDS)
            }
        }

        val maxAttempts = if (weak) 3 else 2
        val isGet = request.method == "GET"
        val repeatable = request.body?.isOneShot() != true
        var lastError: IOException? = null
        var attempt = 0

        while (true) {
            attempt++
            val startedAt = SystemClock.elapsedRealtime()
            try {
                val response = link.proceed(request)
                val took = SystemClock.elapsedRealtime() - startedAt
                val transient = isGet && response.code in RETRYABLE_STATUS
                if (transient && canRetry(chain, attempt, maxAttempts, repeatable)) {
                    NetworkHealth.record(false, took)
                    response.close()
                    if (!pause(attempt)) throw IOException("Interrupted while retrying")
                    continue
                }
                NetworkHealth.record(response.code < 500, took)
                return response
            } catch (e: IOException) {
                if (e is YouTubeRequestHeldException || e.message?.startsWith(LOCAL_ONLY) == true) {
                    throw e
                }
                NetworkHealth.record(false, SystemClock.elapsedRealtime() - startedAt)
                lastError = e
                if (chain.call().isCanceled() || !canRetry(chain, attempt, maxAttempts, repeatable)) {
                    break
                }
                if (!pause(attempt)) break
            }
        }

        if (isGet && !chain.call().isCanceled()) {
            staleCopy(link, request)?.let { return it }
        }
        throw lastError ?: IOException("Network request failed")
    }

    private fun canRetry(
        chain: Interceptor.Chain,
        attempt: Int,
        maxAttempts: Int,
        repeatable: Boolean,
    ): Boolean = repeatable &&
        attempt < maxAttempts &&
        !chain.call().isCanceled() &&
        !NetworkHealth.isOffline()

    /** Waits before the next try. False when the thread was interrupted. */
    private fun pause(attempt: Int): Boolean = try {
        Thread.sleep(BACKOFF_MS * attempt * attempt)
        true
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    /**
     * The newest cached copy of this request, however stale; null when there
     * is none (OkHttp answers 504 to an only-if-cached request it cannot meet).
     */
    private fun staleCopy(chain: Interceptor.Chain, request: okhttp3.Request): Response? = try {
        val cached = chain.proceed(
            request.newBuilder()
                .cacheControl(
                    CacheControl.Builder()
                        .onlyIfCached()
                        .maxStale(Int.MAX_VALUE, TimeUnit.SECONDS)
                        .build()
                )
                .build()
        )
        if (cached.code == 504) {
            cached.close()
            null
        } else {
            cached
        }
    } catch (e: IOException) {
        null
    }

    private companion object {
        const val WEAK_TIMEOUT_MS = 60_000L
        const val BACKOFF_MS = 500L
        const val LOCAL_ONLY = "Local only mode"
        val RETRYABLE_STATUS = setOf(502, 503, 504)
    }
}
