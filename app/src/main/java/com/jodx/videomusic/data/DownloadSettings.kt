package com.jodx.videomusic.data

import android.content.Context

/**
 * Download Control: how many downloads run together and how many parallel
 * connections each one opens (the same two knobs as Seal's aria2c settings).
 */
object DownloadSettings {
    private const val PREFS = "jodx_download_control"
    private const val KEY_CONCURRENT = "max_concurrent_downloads"
    private const val KEY_CONNECTIONS = "connections_per_download"
    private const val KEY_TURBO = "turbo_downloads"

    const val MAX_CONCURRENT = 5
    const val MIN_CONNECTIONS = 2
    const val MAX_CONNECTIONS = 32
    const val DEFAULT_CONCURRENT = 3
    const val DEFAULT_CONNECTIONS = 16

    /** 0 means unlimited. */
    private const val UNLIMITED_CAP = 16

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Raw slider value, 0 (unlimited) to [MAX_CONCURRENT]. */
    fun concurrentSetting(context: Context): Int =
        prefs(context).getInt(KEY_CONCURRENT, DEFAULT_CONCURRENT).coerceIn(0, MAX_CONCURRENT)

    fun setConcurrent(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_CONCURRENT, value.coerceIn(0, MAX_CONCURRENT)).apply()
    }

    /** How many downloads may run at once, with "unlimited" resolved to a sane cap. */
    fun maxConcurrent(context: Context): Int =
        concurrentSetting(context).let { if (it == 0) UNLIMITED_CAP else it }

    fun connectionsSetting(context: Context): Int =
        prefs(context).getInt(KEY_CONNECTIONS, DEFAULT_CONNECTIONS).coerceIn(MIN_CONNECTIONS, MAX_CONNECTIONS)

    fun setConnections(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_CONNECTIONS, value.coerceIn(MIN_CONNECTIONS, MAX_CONNECTIONS)).apply()
    }

    fun turboEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_TURBO, true)

    fun setTurbo(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TURBO, enabled).apply()
    }

    /** Parallel connections one download opens; 1 when turbo is off. */
    fun connections(context: Context): Int =
        if (turboEnabled(context)) connectionsSetting(context) else 1
}
