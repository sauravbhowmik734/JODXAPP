package com.jodx.videomusic.data

import android.content.Context

/**
 * Where a download goes: into the app, onto the phone's files, or both.
 * The two switches in the download sheets read and write this.
 */
object DownloadDestination {
    private const val PREFS = "jodx_download_destination"
    private const val KEY_APP = "to_app"
    private const val KEY_FILE = "to_file"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun toApp(context: Context): Boolean = prefs(context).getBoolean(KEY_APP, true)

    fun toFile(context: Context): Boolean = prefs(context).getBoolean(KEY_FILE, false)

    fun set(context: Context, toApp: Boolean, toFile: Boolean) {
        prefs(context).edit().putBoolean(KEY_APP, toApp).putBoolean(KEY_FILE, toFile).apply()
    }
}

/** Read by the repository when a request is built. */
internal object DownloadSettingsBridge {
    fun keepInApp(context: Context): Boolean = DownloadDestination.toApp(context)
}
