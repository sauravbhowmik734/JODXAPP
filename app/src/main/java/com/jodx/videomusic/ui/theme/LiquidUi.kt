package com.jodx.videomusic.ui.theme

import android.content.Context
import android.content.SharedPreferences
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
 * One set of glass sliders. Each surface family keeps its own, so moving one
 * never changes another. A mini player starts from the app's saved values.
 */
class GlassLook(private val prefix: String) {
    var blur by mutableFloatStateOf(0f)
        private set
    var smoothness by mutableFloatStateOf(0.5f)
        private set
    var opacity by mutableFloatStateOf(0.15f)
        private set
    var saturation by mutableFloatStateOf(0.5f)
        private set
    var brightness by mutableFloatStateOf(0.5f)
        private set
    var shine by mutableFloatStateOf(0.9f)
        private set
    var shadow by mutableFloatStateOf(0.44f)
        private set

    internal fun load(p: SharedPreferences) {
        fun read(key: String, default: Float): Float {
            if (p.contains(prefix + key)) return p.getFloat(prefix + key, default)
            val start = p.getFloat(key, default)
            // Written at once, so a later change to the app's slider stays there.
            if (prefix.isNotEmpty()) p.edit().putFloat(prefix + key, start).apply()
            return start
        }
        blur = read("blur", 0f)
        smoothness = read("smoothness", 0.5f)
        opacity = read("opacity", 0.15f)
        saturation = read("saturation", 0.5f)
        brightness = read("brightness", 0.5f)
        shine = read("shine", 0.9f)
        shadow = read("shadow", 0.44f)
    }

    private fun save(context: Context, key: String, value: Float) {
        context.applicationContext.getSharedPreferences(LiquidUi.PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(prefix + key, value).apply()
    }

    fun updateBlur(context: Context, value: Float) {
        blur = value
        save(context, "blur", value)
    }

    fun updateSmoothness(context: Context, value: Float) {
        smoothness = value
        save(context, "smoothness", value)
    }

    fun updateOpacity(context: Context, value: Float) {
        opacity = value
        save(context, "opacity", value)
    }

    fun updateSaturation(context: Context, value: Float) {
        saturation = value
        save(context, "saturation", value)
    }

    fun updateBrightness(context: Context, value: Float) {
        brightness = value
        save(context, "brightness", value)
    }

    fun updateShine(context: Context, value: Float) {
        shine = value
        save(context, "shine", value)
    }

    fun updateShadow(context: Context, value: Float) {
        shadow = value
        save(context, "shadow", value)
    }
}

/**
 * Liquid UI: the top bar, the bottom navigation bar and the floating Home
 * button turn liquid. Nothing else in the app does. Gyro 3D, when on, moves
 * only the music and video mini players.
 */
object LiquidUi {
    const val PREFS = "jodx_liquid_ui"

    var enabled by mutableStateOf(false)
        private set
    /** The app's own bars and Home button. */
    val app = GlassLook("")
    /** The song mini player's "Glass" style. */
    val song = GlassLook("song_")
    /** The video mini player's "Glass" style. */
    val video = GlassLook("video_")

    var showControls by mutableStateOf(true)

    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(context)
        enabled = p.getBoolean("enabled", false)
        listOf(app, song, video).forEach { it.load(p) }
        GyroTilt.load(context)
    }

    fun updateEnabled(context: Context, value: Boolean) {
        enabled = value
        prefs(context).edit().putBoolean("enabled", value).apply()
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
            colorControls(brightness = (LiquidUi.app.brightness - 0.5f) * 0.4f, saturation = 1f + LiquidUi.app.saturation)
            if (LiquidUi.app.blur > 0f) blur((LiquidUi.app.blur * 20f).dp.toPx())
            // Low smoothness: a narrow, hard bend. High: a wide, gentle one.
            val s = LiquidUi.app.smoothness
            val height = (10f + 18f * s).dp.toPx().coerceAtMost(size.minDimension / 2f)
            lens(
                refractionHeight = height,
                refractionAmount = height * (2f - s),
                depthEffect = true,
                chromaticAberration = false,
            )
        },
        highlight = { Highlight(width = 0.75f.dp, alpha = LiquidUi.app.shine) },
        shadow = { Shadow(radius = 8.dp, color = Color.Black.copy(alpha = LiquidUi.app.shadow * 0.5f)) },
        onDrawSurface = { drawRect(tint.copy(alpha = LiquidUi.app.opacity * 0.85f)) },
    )
}
