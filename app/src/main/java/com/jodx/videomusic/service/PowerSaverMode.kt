package com.jodx.videomusic.service

import android.app.Activity
import com.jodx.videomusic.util.KLog

/**
 * Full power saving: the opposite of [HighPerformanceMode], but never at the
 * cost of smoothness. The screen keeps whatever refresh rate it has (90/120 Hz
 * included) and the CPU is not held back, so scrolling and video stay fluid.
 *
 * The saving is in the work the app chooses not to do, which is read from
 * [com.jodx.videomusic.data.ThemePreferences.isPowerSaverOn]: motion artwork,
 * the visualizer, feed previews and Smooth motion read as off. Ambient light,
 * video quality, HDR and notifications stay as the person set them. These are
 * overridden, not rewritten, so turning this off restores the person's own
 * choices.
 */
object PowerSaverMode {

    private const val TAG = "PowerSaver"

    @Volatile
    var isOn: Boolean = false
        private set

    @Suppress("UNUSED_PARAMETER")
    fun apply(activity: Activity, on: Boolean) {
        isOn = on
        KLog.i(TAG, if (on) "Power saver on" else "Power saver off")
    }
}
