package com.jodx.videomusic.ui.theme

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Gyro 3D: tilting the phone a little moves every glass surface in 3D.
 *
 * Two stages, so it is both light and smooth:
 *  1. The motion sensor (gravity direction) gives a target tilt. The angle the
 *     phone is held at is learned slowly as its resting position, so only a
 *     small movement away from it counts.
 *  2. The tilt the screen shows eases toward that target once per display
 *     frame. The sensor ticks about fifty times a second and the screen can
 *     run at sixty or a hundred and twenty, so showing the sensor directly
 *     steps; easing glides.
 *
 * The easing only runs while the tilt is still arriving. At rest nothing
 * asks for a frame and nothing repaints.
 */
object GyroTilt {
    private const val PREFS = "jodx_gyro_3d"
    private const val KEY_ENABLED = "enabled"

    /** Whether the effect is switched on. Read by [gyroTilt], so a change shows at once. */
    var enabled by mutableStateOf(false)
        private set

    /** Sideways tilt and forward tilt, each from -1 to 1. Read only while drawing. */
    val tiltX = mutableFloatStateOf(0f)
    val tiltY = mutableFloatStateOf(0f)

    // Where the sensor says the tilt should be. Written on the sensor thread.
    @Volatile private var targetX = 0f
    @Volatile private var targetY = 0f
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        enabled = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
    }

    fun setEnabled(context: Context, value: Boolean) {
        loaded = true
        enabled = value
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
        if (!value) {
            targetX = 0f; targetY = 0f
            tiltX.floatValue = 0f
            tiltY.floatValue = 0f
        }
    }

    /** Degrees of phone tilt that count as a full 1.0: a gentle tilt is already a full effect. */
    private const val FULL_TILT_DEGREES = 9f
    private const val DEAD_ZONE = 0.03f
    private const val WAKE_STEP = 0.003f
    private const val EASE = 0.2f
    private const val SETTLED = 0.0008f

    private class Tracker : SensorEventListener {
        private var started = false
        private var smoothRoll = 0f
        private var smoothPitch = 0f
        private var baseRoll = 0f
        private var basePitch = 0f

        override fun onSensorChanged(event: SensorEvent) {
            val gx = event.values[0]
            val gy = event.values[1]
            val gz = event.values[2]
            val roll = Math.toDegrees(atan2(gx.toDouble(), sqrt((gy * gy + gz * gz).toDouble()))).toFloat()
            val pitch = Math.toDegrees(atan2(gy.toDouble(), sqrt((gx * gx + gz * gz).toDouble()))).toFloat()
            if (!started) {
                started = true
                smoothRoll = roll; smoothPitch = pitch
                baseRoll = roll; basePitch = pitch
            }
            smoothRoll += (roll - smoothRoll) * 0.3f
            smoothPitch += (pitch - smoothPitch) * 0.3f
            // The resting angle follows the phone over a few seconds.
            baseRoll += (smoothRoll - baseRoll) * 0.006f
            basePitch += (smoothPitch - basePitch) * 0.006f
            val x = settle(((smoothRoll - baseRoll) / FULL_TILT_DEGREES).coerceIn(-1f, 1f))
            val y = settle(((smoothPitch - basePitch) / FULL_TILT_DEGREES).coerceIn(-1f, 1f))
            // A phone lying still jitters a little: only a real change wakes the screen.
            if (abs(x - targetX) > WAKE_STEP || abs(y - targetY) > WAKE_STEP) {
                targetX = x
                targetY = y
                wake.trySend(Unit)
            }
        }

        /** Inside the dead zone the surface rests flat, so a still phone stays exactly still. */
        private fun settle(v: Float): Float = if (abs(v) < DEAD_ZONE) 0f else v

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    /**
     * Glides the shown tilt toward the sensor's, one step per display frame,
     * and sleeps as soon as it has arrived.
     */
    internal suspend fun runEaser() {
        while (true) {
            wake.receive()
            while (true) {
                val dx = targetX - tiltX.floatValue
                val dy = targetY - tiltY.floatValue
                if (abs(dx) < SETTLED && abs(dy) < SETTLED) {
                    tiltX.floatValue = targetX
                    tiltY.floatValue = targetY
                    break
                }
                androidx.compose.runtime.withFrameNanos { }
                tiltX.floatValue += (targetX - tiltX.floatValue) * EASE
                tiltY.floatValue += (targetY - tiltY.floatValue) * EASE
            }
        }
    }

    internal fun register(context: Context): (() -> Unit)? {
        val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return null
        val sensor = manager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: return null
        val tracker = Tracker()
        manager.registerListener(tracker, sensor, SensorManager.SENSOR_DELAY_GAME)
        return {
            manager.unregisterListener(tracker)
            targetX = 0f
            targetY = 0f
            wake.trySend(Unit)
        }
    }
}

/**
 * Keeps the motion sensor and the easing running while the app is on screen and
 * Gyro 3D is on, and both off otherwise. Emits nothing.
 */
@Composable
fun GyroTiltHost() {
    val context = LocalContext.current
    remember(context) { GyroTilt.load(context); true }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val on = LiquidUi.gyroActive
    LaunchedEffect(on) {
        if (on) GyroTilt.runEaser()
    }
    DisposableEffect(on, lifecycle) {
        var stop: (() -> Unit)? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> if (on && stop == null) stop = GyroTilt.register(context)
                Lifecycle.Event.ON_PAUSE -> { stop?.invoke(); stop = null }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (on && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) stop = GyroTilt.register(context)
        onDispose {
            lifecycle.removeObserver(observer)
            stop?.invoke()
        }
    }
}

/**
 * Tilts the surface in 3D with the phone. Reads the tilt inside the layer, so a
 * moving phone only moves the layer: nothing recomposes and nothing is redrawn.
 */
fun Modifier.gyroTilt(): Modifier = this.graphicsLayer {
    val x = GyroTilt.tiltX.floatValue
    val y = GyroTilt.tiltY.floatValue
    cameraDistance = 10f * density
    rotationY = x * 9f
    rotationX = -y * 9f
    translationX = x * 5f * density
    translationY = y * 5f * density
}
