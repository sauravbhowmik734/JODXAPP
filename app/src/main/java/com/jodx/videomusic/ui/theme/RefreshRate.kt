package com.jodx.videomusic.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the person picked. Ids are persisted, so they are frozen. */
enum class RefreshChoice(val id: String, val targetHz: Int) {
    AUTO("auto", 0),
    STANDARD("standard", 60),
    SMOOTH("smooth", 90),
    FAST("fast", 120),
    MAX("max", 144);

    companion object {
        fun fromId(id: String?): RefreshChoice = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** How a pick turned out on this particular screen. */
enum class RefreshOutcome {
    /** Automatic: the system decides. */
    SYSTEM,
    /** The screen has exactly this rate and it is applied. */
    EXACT,
    /** The screen cannot do the rate; the closest lower one is applied. */
    LOWER_USED,
    /** The screen has nothing as low; its lowest rate is applied. */
    HIGHER_USED,
    /** Force is on and the screen cannot do the rate; the nearest one it can do is held. */
    FORCED_NEAR,
    /** Force is on with Auto: the screen's fastest rate is held. */
    FORCED_TOP
}

/** The rate that will actually be asked of the screen, and why. */
data class RefreshResolution(val outcome: RefreshOutcome, val appliedHz: Float?)

/**
 * The screen's refresh rate, chosen by the person and checked against what the
 * screen really supports. Nothing here is assumed: the rates come from the
 * display's own supported modes at the resolution it is running now, and a pick
 * the screen cannot do is answered with the rate that is applied instead.
 */
object RefreshRate {
    private const val PREFS = "jodx_refresh_rate"
    private const val KEY_CHOICE = "choice"
    private const val KEY_FORCE = "force"

    /** Current pick. Compose reads it, so a change shows at once. */
    var choice by mutableStateOf(RefreshChoice.AUTO)
        private set

    /** Force: hold the rate instead of letting the system drop it. Compose reads it. */
    var force by mutableStateOf(false)
        private set

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        choice = RefreshChoice.fromId(
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CHOICE, null)
        )
        force = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCE, false)
    }

    fun setForce(context: Context, value: Boolean) {
        loaded = true
        force = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_FORCE, value).apply()
        findActivity(context)?.let { apply(it) }
    }

    /**
     * Force only: the system can switch the screen back to a lower mode (battery,
     * idle, thermal). When that happens the picked rate is asked for again.
     */
    fun reassertIfDrifted(activity: Activity) {
        if (!force) return
        val display = displayOf(activity) ?: return
        val hz = resolve(choice, supportedRates(display), true).appliedHz ?: return
        if (abs(display.refreshRate - hz) > 0.5f) apply(activity)
    }

    fun setChoice(context: Context, value: RefreshChoice) {
        loaded = true
        choice = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CHOICE, value.id).apply()
        findActivity(context)?.let { apply(it) }
    }

    /** Asks this window's screen for the picked rate. Safe to call any time. */
    fun apply(activity: Activity) {
        load(activity)
        runCatching {
            val window = activity.window
            val display = displayOf(activity) ?: return
            val attrs = window.attributes
            val resolution = resolve(choice, supportedRates(display), force)
            val hz = resolution.appliedHz
            if (hz == null) {
                attrs.preferredDisplayModeId = 0
                attrs.preferredRefreshRate = 0f
            } else {
                val current = display.mode
                val mode = display.supportedModes
                    .filter {
                        it.physicalWidth == current.physicalWidth &&
                            it.physicalHeight == current.physicalHeight
                    }
                    .minByOrNull { abs(it.refreshRate - hz) }
                attrs.preferredDisplayModeId = mode?.modeId ?: 0
                attrs.preferredRefreshRate = mode?.refreshRate ?: hz
            }
            window.attributes = attrs
        }
    }

    /** Distinct refresh rates of the screen at its current resolution, high to low. */
    fun supportedRates(display: Display): List<Float> {
        val current = display.mode
        val rates = display.supportedModes
            .filter {
                it.physicalWidth == current.physicalWidth &&
                    it.physicalHeight == current.physicalHeight
            }
            .map { it.refreshRate }
        val all = rates.ifEmpty { listOf(display.refreshRate) }
        return distinctRates(all)
    }

    /** Rates that differ by less than half a hertz (59.94 and 60.0) are one rate. */
    internal fun distinctRates(rates: List<Float>): List<Float> {
        val out = mutableListOf<Float>()
        for (r in rates.sortedDescending()) {
            if (out.none { abs(it - r) < 0.5f }) out.add(r)
        }
        return out
    }

    /**
     * Pure rule, no Android: what is applied for [choice] on a screen that has
     * [rates]. Standard and Fast ask for exactly 60 and 120; Max takes the
     * screen's own fastest rate when that is at least 144.
     */
    internal fun resolve(
        choice: RefreshChoice,
        rates: List<Float>,
        force: Boolean = false
    ): RefreshResolution {
        if (rates.isEmpty()) return RefreshResolution(RefreshOutcome.SYSTEM, null)
        if (force) {
            if (choice == RefreshChoice.AUTO) {
                return RefreshResolution(RefreshOutcome.FORCED_TOP, rates.max())
            }
            val t = choice.targetHz.toFloat()
            val top = rates.max()
            if (choice == RefreshChoice.MAX && top >= t - 1f) {
                return RefreshResolution(RefreshOutcome.EXACT, top)
            }
            rates.firstOrNull { abs(it - t) < 1f }?.let {
                return RefreshResolution(RefreshOutcome.EXACT, it)
            }
            // Nearest rate the screen has, a little higher or lower; a tie goes up.
            val near = rates.sortedDescending().minByOrNull { abs(it - t) }!!
            return RefreshResolution(RefreshOutcome.FORCED_NEAR, near)
        }
        if (choice == RefreshChoice.AUTO) {
            return RefreshResolution(RefreshOutcome.SYSTEM, null)
        }
        val target = choice.targetHz.toFloat()
        val top = rates.max()
        if (choice == RefreshChoice.MAX && top >= target - 1f) {
            return RefreshResolution(RefreshOutcome.EXACT, top)
        }
        rates.firstOrNull { abs(it - target) < 1f }?.let {
            return RefreshResolution(RefreshOutcome.EXACT, it)
        }
        val lower = rates.filter { it < target }.maxOrNull()
        if (lower != null) return RefreshResolution(RefreshOutcome.LOWER_USED, lower)
        return RefreshResolution(RefreshOutcome.HIGHER_USED, rates.min())
    }

    /** Whole-hertz label for a rate, 59.94 reading 60. */
    fun label(hz: Float): Int = hz.roundToInt()

    internal fun displayOf(context: Context): Display? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            findActivity(context)?.display ?: context.display
        } else {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.getDisplay(Display.DEFAULT_DISPLAY)
        }
    }.getOrNull()

    internal fun findActivity(context: Context): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
