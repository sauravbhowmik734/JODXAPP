package com.jodx.videomusic.ui.video

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Ambient light: a soft glow in the colours of the picture, drawn in the empty
 * area around a video that does not fill the screen (the black bars above and
 * below a landscape video held upright).
 *
 * The picture is sampled into a tiny bitmap many times a second, reduced to
 * the colours along its four edges (eight cells on the long sides, five on the
 * short ones, so corners and sides follow the picture's structure), and those
 * colours are drawn outward from the video's edges as overlapping radial
 * gradients. No blur pass, so it stays cheap.
 *
 * The colours are not tweened sample to sample. Each frame they move a fraction
 * of the way towards the newest sample (exponential smoothing on the display's
 * frame clock), so the glow keeps flowing with no start-stop at each sample and
 * settles, and stops redrawing, once the picture holds still.
 */
internal object AmbientLight {
    /** Stored index -> label, in the order the settings page lists them. */
    const val SPEED_VERY_SLOW = 0
    const val SPEED_SLOW = 1
    const val SPEED_MEDIUM = 2
    const val SPEED_FAST = 3
    const val SPEED_MAX = 4

    const val SPREAD_NARROW = 0
    const val SPREAD_MEDIUM = 1
    const val SPREAD_WIDE = 2

    /** How often the picture is sampled while playing, per speed level. */
    private val SAMPLE_MS = longArrayOf(1000L, 400L, 100L, 50L, 33L)

    /** Smoothing time constant: how long the glow takes to cover about two thirds of the way to a new colour. */
    private val GLIDE_MS = intArrayOf(1800, 900, 280, 130, 60)

    /** How far the glow reaches, as a share of the picture's shorter side. */
    private val REACH = floatArrayOf(0.22f, 0.5f, 0.95f)

    /** Sampling rate while paused: the picture is still, so just keep up. */
    const val PAUSED_SAMPLE_MS = 1000L

    fun sampleMs(speed: Int): Long = SAMPLE_MS[speed.coerceIn(0, SAMPLE_MS.lastIndex)]
    fun glideMs(speed: Int): Int = GLIDE_MS[speed.coerceIn(0, GLIDE_MS.lastIndex)]
    fun reach(spread: Int): Float = REACH[spread.coerceIn(0, REACH.lastIndex)]

    // The sampled bitmap and the cells cut from it.
    const val SAMPLE_W = 32
    const val SAMPLE_H = 18
    const val TOP_CELLS = 8
    const val SIDE_CELLS = 5

    /** More, narrower blobs overlap more, so each is drawn fainter to keep the glow's brightness. */
    const val BLOB_DENSITY = 0.7f
    const val CELLS = TOP_CELLS * 2 + SIDE_CELLS * 2

    // Cell layout: [0..3] top, [4..7] bottom, [8..10] left, [11..13] right.
    private const val BOTTOM_AT = TOP_CELLS
    private const val LEFT_AT = TOP_CELLS * 2
    private const val RIGHT_AT = TOP_CELLS * 2 + SIDE_CELLS

    /**
     * The shape the video takes inside a container, centred. Null when there is
     * no known shape or the video already fills the container (so there is no
     * empty area to light).
     */
    fun fittedRect(container: Size, videoAspect: Float?, endInsetPx: Float = 0f): Rect? {
        val aspect = videoAspect?.takeIf { it > 0f } ?: return null
        val availW = (container.width - endInsetPx).coerceAtLeast(1f)
        val availH = container.height
        if (availH <= 0f) return null
        val w: Float
        val h: Float
        if (availW / availH > aspect) {
            h = availH
            w = h * aspect
        } else {
            w = availW
            h = w / aspect
        }
        // Bars thinner than this are not worth the draw calls.
        if (availW - w < 8f && availH - h < 8f) return null
        val left = (availW - w) / 2f
        val top = (availH - h) / 2f
        return Rect(left, top, left + w, top + h)
    }

    /** Edge colours of a sampled bitmap, boosted a little so the glow reads as light. */
    fun cellsOf(bmp: Bitmap): Array<Color> {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        fun avg(x0: Int, x1: Int, y0: Int, y1: Int): Color {
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val p = px[y * w + x]
                r += (p shr 16) and 0xFF
                g += (p shr 8) and 0xFF
                b += p and 0xFF
                n++
            }
            if (n == 0) return Color.Black
            return boost(Color((r / n).toInt(), (g / n).toInt(), (b / n).toInt()))
        }
        val rows = 3
        val out = Array(CELLS) { Color.Black }
        for (i in 0 until TOP_CELLS) {
            val x0 = i * w / TOP_CELLS
            val x1 = (i + 1) * w / TOP_CELLS
            out[i] = avg(x0, x1, 0, rows)
            out[BOTTOM_AT + i] = avg(x0, x1, h - rows, h)
        }
        for (j in 0 until SIDE_CELLS) {
            val y0 = j * h / SIDE_CELLS
            val y1 = (j + 1) * h / SIDE_CELLS
            out[LEFT_AT + j] = avg(0, rows, y0, y1)
            out[RIGHT_AT + j] = avg(w - rows, w, y0, y1)
        }
        return out
    }

    private fun boost(c: Color): Color {
        val max = max(c.red, max(c.green, c.blue))
        val min = min(c.red, min(c.green, c.blue))
        if (max <= 0.02f) return c
        // Push the colour away from grey and lift it slightly.
        val mid = (max + min) / 2f
        fun f(v: Float) = (mid + (v - mid) * 1.35f).coerceIn(0f, 1f)
        val lift = 1.12f
        return Color(
            (f(c.red) * lift).coerceIn(0f, 1f),
            (f(c.green) * lift).coerceIn(0f, 1f),
            (f(c.blue) * lift).coerceIn(0f, 1f)
        )
    }

    /**
     * Copies the video's current frame, scaled to [into]'s size. False when
     * nothing could be read (no surface yet, a protected or HDR frame, a
     * surface that is being torn down); the caller then keeps the last glow.
     */
    suspend fun grabFrame(view: View?, into: Bitmap): Boolean = when (view) {
        is TextureView -> view.isAvailable && runCatching { view.getBitmap(into) }.isSuccess
        is SurfaceView -> view.holder.surface.isValid && suspendCancellableCoroutine { cont ->
            copySurface(view, into, cont)
        }
        else -> false
    }

    private fun copySurface(view: SurfaceView, into: Bitmap, cont: CancellableContinuation<Boolean>) {
        try {
            PixelCopy.request(
                view,
                into,
                { result -> if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS) },
                Handler(Looper.getMainLooper())
            )
        } catch (_: IllegalArgumentException) {
            if (cont.isActive) cont.resume(false)
        }
    }
}

/**
 * The glow's current colours. [setTarget] is called with each fresh sample;
 * [run] moves the shown colours towards it every display frame.
 */
@Stable
internal class AmbientLightState {
    private val shown = FloatArray(AmbientLight.CELLS * 3)
    private val target = FloatArray(AmbientLight.CELLS * 3)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val frame = mutableLongStateOf(0L)

    /** 0 until the first real sample lands, then fades to 1. */
    val visible = Animatable(0f)

    fun colorAt(i: Int): Color = Color(shown[i * 3], shown[i * 3 + 1], shown[i * 3 + 2])

    /** Read in draw so only the draw phase is invalidated as the colours move. */
    fun frameValue(): Long = frame.longValue

    fun setTarget(next: Array<Color>, first: Boolean) {
        var changed = first
        for (i in next.indices) {
            val c = next[i]
            val k = i * 3
            if (kotlin.math.abs(c.red - target[k]) > CHANGE ||
                kotlin.math.abs(c.green - target[k + 1]) > CHANGE ||
                kotlin.math.abs(c.blue - target[k + 2]) > CHANGE
            ) changed = true
            target[k] = c.red
            target[k + 1] = c.green
            target[k + 2] = c.blue
        }
        if (first) {
            target.copyInto(shown)
            frame.longValue++
        }
        if (changed) wake.trySend(Unit)
    }

    /**
     * Moves the shown colours towards the target on every display frame, and
     * sleeps until the next change once they have arrived, so a still picture
     * costs no redraws.
     */
    suspend fun run(timeConstantMs: Int) {
        val tau = timeConstantMs.coerceAtLeast(1).toFloat()
        while (true) {
            wake.receive()
            var last = 0L
            while (true) {
                val now = withFrameNanos { it }
                val dtMs = if (last == 0L) 16f else ((now - last) / 1_000_000f).coerceIn(1f, 100f)
                last = now
                val k = 1f - exp(-dtMs / tau)
                var gap = 0f
                for (i in shown.indices) {
                    val d = target[i] - shown[i]
                    shown[i] += d * k
                    gap = max(gap, kotlin.math.abs(d) * (1f - k))
                }
                frame.longValue++
                if (gap < CHANGE) break
            }
        }
    }

    private companion object {
        /** About half a colour step out of 255: below this, nobody can see the difference. */
        const val CHANGE = 0.002f
    }
}

/**
 * Runs the sampling loop for [playerView]'s video surface and returns the state
 * to draw from. Does nothing (and holds no bitmap) while [enabled] is false.
 */
@Composable
internal fun rememberAmbientLight(
    playerView: PlayerView?,
    enabled: Boolean,
    isPlaying: Boolean,
    speed: Int,
): AmbientLightState {
    val state = remember { AmbientLightState() }
    LaunchedEffect(enabled, speed) {
        if (enabled) state.run(AmbientLight.glideMs(speed))
    }
    LaunchedEffect(playerView, enabled, speed, isPlaying) {
        if (!enabled || playerView == null) {
            state.visible.animateTo(0f, tween(300))
            return@LaunchedEffect
        }
        val bmp = Bitmap.createBitmap(
            AmbientLight.SAMPLE_W, AmbientLight.SAMPLE_H, Bitmap.Config.ARGB_8888
        )
        var first = state.visible.value < 0.01f
        try {
            while (isActive) {
                val started = SystemClock.uptimeMillis()
                if (AmbientLight.grabFrame(playerView.videoSurfaceView, bmp)) {
                    val wasFirst = first
                    first = false
                    state.setTarget(AmbientLight.cellsOf(bmp), wasFirst)
                    if (wasFirst) launch { state.visible.animateTo(1f, tween(500)) }
                }
                // Keep the cadence: the grab itself takes part of the interval.
                val interval = if (isPlaying) AmbientLight.sampleMs(speed) else AmbientLight.PAUSED_SAMPLE_MS
                delay((interval - (SystemClock.uptimeMillis() - started)).coerceAtLeast(1L))
            }
        } finally {
            bmp.recycle()
        }
    }
    return state
}

/**
 * Draws the glow around [video] (in this scope's coordinates). Overlapping
 * radial gradients centred on the video's edges; the part under the picture is
 * covered by the picture itself.
 */
internal fun DrawScope.drawAmbientGlow(
    video: Rect,
    state: AmbientLightState,
    reach: Float,
    strength: Float = 0.95f,
) {
    val level = state.visible.value * strength
    if (level <= 0.01f) return
    // Tie the draw to the colours' movement so it redraws as they flow.
    state.frameValue()
    val extent = reach * min(video.width, video.height)
    val topW = video.width / AmbientLight.TOP_CELLS
    val sideH = video.height / AmbientLight.SIDE_CELLS

    fun blob(color: Color, center: Offset, radius: Float) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to color.copy(alpha = level * AmbientLight.BLOB_DENSITY),
                0.45f to color.copy(alpha = level * AmbientLight.BLOB_DENSITY * 0.6f),
                1f to color.copy(alpha = 0f),
                center = center,
                radius = radius
            ),
            radius = radius,
            center = center
        )
    }

    for (i in 0 until AmbientLight.TOP_CELLS) {
        val x = video.left + topW * (i + 0.5f)
        val r = extent + topW * 0.6f
        blob(state.colorAt(i), Offset(x, video.top), r)
        blob(state.colorAt(AmbientLight.TOP_CELLS + i), Offset(x, video.bottom), r)
    }
    for (j in 0 until AmbientLight.SIDE_CELLS) {
        val y = video.top + sideH * (j + 0.5f)
        val r = extent + sideH * 0.6f
        blob(state.colorAt(AmbientLight.TOP_CELLS * 2 + j), Offset(video.left, y), r)
        blob(
            state.colorAt(AmbientLight.TOP_CELLS * 2 + AmbientLight.SIDE_CELLS + j),
            Offset(video.right, y),
            r
        )
    }
}
