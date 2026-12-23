package com.jodx.videomusic.data

import android.content.Context

/** Small player options ported from Meld. Plain prefs: nothing secret, read at the moment they matter. */
object PlaybackOptions {
    private const val PREFS = "playback_options"
    private const val KEY_PROGRESSIVE_SEEK = "progressive_seek"
    private const val KEY_HARDWARE_AUDIO = "hardware_audio_processing"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Each rapid double-tap seek skips further than the one before. */
    fun progressiveSeek(context: Context) = prefs(context).getBoolean(KEY_PROGRESSIVE_SEEK, false)
    fun setProgressiveSeek(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_PROGRESSIVE_SEEK, on).apply()

    /** Let Android's AudioTrack change playback speed. Read when the player is built, so it needs a restart. */
    fun hardwareAudioProcessing(context: Context) = prefs(context).getBoolean(KEY_HARDWARE_AUDIO, false)
    fun setHardwareAudioProcessing(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_HARDWARE_AUDIO, on).apply()
}
