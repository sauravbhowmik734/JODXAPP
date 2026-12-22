package com.jodx.videomusic.service

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.view.WindowManager
import com.jodx.videomusic.util.KLog

/**
 * High performance: the app asks the phone for everything it will give, the
 * way a game does. Everything here is a request the system may refuse (a
 * phone without the feature simply ignores it), and every step is undone when
 * the mode goes off, so off leaves the app exactly as it was.
 *
 *  - **Screen at its fastest refresh rate** (90/120/144 Hz where it exists)
 *    instead of the system's power-saving pick, so scrolling and video UI draw
 *    as often as the panel can.
 *  - **Sustained performance mode**, where the SoC supports it: the system
 *    holds the app at a clock it can keep up without thermal throttling,
 *    rather than sprinting and then dropping.
 *  - **A performance hint session** (Android 12+): tells the scheduler the UI
 *    thread has an 8 ms frame budget so it picks a faster core and clock.
 *  - **Display priority for the UI thread**, so background work cannot make a
 *    frame late.
 *
 * The video side reads [isOn] too: Smooth motion's battery, heat and
 * keep-up gates are relaxed in this mode.
 */
object HighPerformanceMode {

    private const val TAG = "HighPerformance"
    private const val FRAME_BUDGET_NS = 8_333_333L

    @Volatile
    var isOn: Boolean = false
        private set

    private var hintSession: PerformanceHintManager.Session? = null
    private var savedPriority: Int? = null

    fun apply(activity: Activity, on: Boolean) {
        isOn = on
        runCatching { refreshRate(activity, on) }.onFailure { KLog.w(TAG, "Refresh rate: ${it.message}") }
        runCatching { sustained(activity, on) }.onFailure { KLog.w(TAG, "Sustained mode: ${it.message}") }
        runCatching { hint(activity, on) }.onFailure { KLog.w(TAG, "Hint session: ${it.message}") }
        runCatching { priority(on) }.onFailure { KLog.w(TAG, "Thread priority: ${it.message}") }
        KLog.i(TAG, if (on) "High performance on" else "High performance off")
    }

    private fun refreshRate(activity: Activity, on: Boolean) {
        val window = activity.window
        val params = window.attributes
        if (on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val display = activity.display ?: @Suppress("DEPRECATION") activity.windowManager.defaultDisplay
            val current = display.mode
            // The fastest mode at the screen's current size: switching size
            // would resize the whole UI.
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate }
            if (best != null) {
                params.preferredDisplayModeId = best.modeId
                params.preferredRefreshRate = best.refreshRate
            }
        } else {
            params.preferredDisplayModeId = 0
            params.preferredRefreshRate = 0f
        }
        window.attributes = params
    }

    private fun sustained(activity: Activity, on: Boolean) {
        val power = activity.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (power.isSustainedPerformanceModeSupported) {
            activity.window.setSustainedPerformanceMode(on)
        }
    }

    private fun hint(activity: Activity, on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        hintSession?.close()
        hintSession = null
        if (!on) return
        val manager = activity.getSystemService(Context.PERFORMANCE_HINT_SERVICE) as? PerformanceHintManager ?: return
        hintSession = manager.createHintSession(intArrayOf(Process.myTid()), FRAME_BUDGET_NS)
    }

    private fun priority(on: Boolean) {
        val tid = Process.myTid()
        if (on) {
            if (savedPriority == null) savedPriority = Process.getThreadPriority(tid)
            Process.setThreadPriority(tid, Process.THREAD_PRIORITY_DISPLAY)
        } else {
            savedPriority?.let { Process.setThreadPriority(tid, it) }
            savedPriority = null
        }
    }
}
