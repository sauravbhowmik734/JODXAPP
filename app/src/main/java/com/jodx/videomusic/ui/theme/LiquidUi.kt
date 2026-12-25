package com.jodx.videomusic.ui.theme

import android.content.Context
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

/**
 * Liquid UI: the top bar, the bottom navigation bar and the floating Home
 * button turn liquid. Nothing else in the app does. Gyro 3D, when on, moves
 * only the music and video mini players.
 */
object LiquidUi {
    const val PREFS = "jodx_liquid_ui"

    var enabled by mutableStateOf(false)
        private set
    var blur by mutableFloatStateOf(0f)
        private set
    var smoothness by mutableFloatStateOf(0.5f)
        private set
    var opacity by mutableFloatStateOf(0.15f)
        private set

    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        enabled = p.getBoolean("enabled", false)
        blur = p.getFloat("blur", 0f)
        smoothness = p.getFloat("smoothness", 0.5f)
        opacity = p.getFloat("opacity", 0.15f)
        GyroTilt.load(context)
    }

    fun updateEnabled(context: Context, value: Boolean) {
        enabled = value
        prefs(context).edit().putBoolean("enabled", value).apply()
    }

    fun updateBlur(context: Context, value: Float) {
        blur = value
        prefs(context).edit().putFloat("blur", value).apply()
    }

    fun updateSmoothness(context: Context, value: Float) {
        smoothness = value
        prefs(context).edit().putFloat("smoothness", value).apply()
    }

    fun updateOpacity(context: Context, value: Float) {
        opacity = value
        prefs(context).edit().putFloat("opacity", value).apply()
    }

    /** Real refraction needs Android 13+. */
    val active: Boolean get() = enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    val gyroActive: Boolean get() = enabled && GyroTilt.enabled
}

/** The liquid surface. Call only while [LiquidUi.active]; does nothing otherwise. */
@Composable
fun Modifier.liquidUi(shape: Shape, backdrop: Backdrop): Modifier {
    if (!LiquidUi.active) return this
    val dark = MaterialTheme.colorScheme.onBackground.luminance() > 0.5f
    val tint = if (dark) Color(0xFF1C1C22) else Color(0xFFFAFAFA)
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            colorControls(saturation = 1.5f)
            if (LiquidUi.blur > 0f) blur((LiquidUi.blur * 20f).dp.toPx())
            // Low smoothness: a narrow, hard bend. High: a wide, gentle one.
            val s = LiquidUi.smoothness
            val height = (10f + 18f * s).dp.toPx().coerceAtMost(size.minDimension / 2f)
            lens(
                refractionHeight = height,
                refractionAmount = height * (2f - s),
                depthEffect = true,
                chromaticAberration = false,
            )
        },
        highlight = { Highlight(width = 0.75f.dp, alpha = 0.9f) },
        shadow = { Shadow(radius = 8.dp, color = Color.Black.copy(alpha = 0.22f)) },
        onDrawSurface = { drawRect(tint.copy(alpha = LiquidUi.opacity * 0.85f)) },
    )
}
