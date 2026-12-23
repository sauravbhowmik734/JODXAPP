package com.jodx.videomusic.ui.video

import android.content.Context
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The blue and pink of the aura; fixed, so it looks the same in every theme. */
private val GlowBlue = Color(0xFF2F8CFF)
private val GlowPink = Color(0xFFFF2E93)
private val GlowViolet = Color(0xFF9B5CFF)
private val GlowCyan = Color(0xFF2EE6D6)

/** The "Card animation" switch. Off until the person turns it on. */
object CardAnimation {
    private var loaded = false
    private val state = mutableStateOf(false)

    private fun prefs(context: Context) = context.getSharedPreferences("card_animation", Context.MODE_PRIVATE)

    /** Compose state, so playing cards react as soon as the switch moves. */
    fun isOn(context: Context): Boolean {
        if (!loaded) {
            loaded = true
            state.value = prefs(context).getBoolean("on", false)
        }
        return state.value
    }

    fun set(context: Context, on: Boolean) {
        loaded = true
        state.value = on
        prefs(context).edit().putBoolean("on", on).apply()
    }
}

/**
 * A slowly turning two-colour aura around a card while its preview plays.
 *
 * Put it before any clip: the halo is drawn outside the card's own bounds.
 */
@Composable
fun Modifier.previewGlow(active: Boolean): Modifier {
    val on = CardAnimation.isOn(LocalContext.current)
    val strength by animateFloatAsState(if (active && on) 1f else 0f, tween(500), label = "previewGlow")
    // Nothing animates for the cards that are not playing.
    if (strength == 0f) return this
    val turn by rememberInfiniteTransition(label = "previewGlowTurn").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3_000, easing = LinearEasing), RepeatMode.Restart),
        label = "previewGlowAngle",
    )
    return drawWithContent {
        val reach = Offset(cos(turn) * size.width / 2f, sin(turn) * size.height / 2f)
        // Kept faint: the smoke ball is the main effect.
        val soft = strength * 0.3f
        val brush = Brush.linearGradient(listOf(GlowBlue, GlowPink), start = center - reach, end = center + reach)
        val corner = 16.dp.toPx()

        fun ring(grow: Float, width: Float, alpha: Float) = drawRoundRect(
            brush = brush,
            topLeft = Offset(-grow, -grow),
            size = Size(size.width + grow * 2, size.height + grow * 2),
            cornerRadius = CornerRadius(corner + grow),
            style = Stroke(width),
            alpha = alpha * soft,
        )

        // Soft halo: wider and fainter the further out it goes.
        for (step in 1..7) ring(grow = step * 1.5.dp.toPx(), width = 2.5.dp.toPx(), alpha = 0.32f - step * 0.04f)
        drawContent()
        // A faint light falling inwards over the edges, then the bright rim.
        for (step in 1..5) ring(grow = -step * 2.dp.toPx(), width = 2.5.dp.toPx(), alpha = 0.18f - step * 0.03f)
        ring(grow = 0f, width = 2.dp.toPx(), alpha = 1f)
    }
}

/**
 * A ball of coloured smoke turning around the channel picture while the card's preview plays.
 * Put it before the size and clip: the smoke is drawn outside the picture.
 */
@Composable
fun Modifier.smokeRing(active: Boolean): Modifier {
    val on = CardAnimation.isOn(LocalContext.current)
    val strength by animateFloatAsState(if (active && on) 1f else 0f, tween(500), label = "smokeRing")
    if (strength == 0f) return this
    val time by rememberInfiniteTransition(label = "smokeRingTurn").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3_200, easing = LinearEasing), RepeatMode.Restart),
        label = "smokeRingAngle",
    )
    return drawWithContent {
        val radius = size.minDimension / 2f + 4.dp.toPx()
        val colours = listOf(GlowBlue, GlowPink, GlowViolet, GlowCyan)
        colours.forEachIndexed { c, colour ->
            // Each colour is a wavy tail a quarter turn behind the one before.
            val head = time + c * (PI / 2).toFloat()
            for (strand in 0..2) {
                var last: Offset? = null
                for (i in 0..36) {
                    val along = i / 36f
                    val angle = head - along * 3.4f
                    // Whole multiples of [time], so the loop has no jump.
                    val wave = sin(angle * 3 + time * 2 + strand * 2.1f) * 2.2f + sin(angle * 7 - time * 3 + c) * 1.1f
                    val r = radius + (wave + (strand - 1) * 1.8f).dp.toPx()
                    val point = center + Offset(cos(angle) * r, sin(angle) * r)
                    val fade = (1f - along) * strength
                    last?.let {
                        // A wide faint stroke for the smoke, a thin one for its bright thread.
                        drawLine(colour, it, point, (7f * (1f - along) + 1f).dp.toPx(), StrokeCap.Round, alpha = 0.16f * fade)
                        drawLine(colour, it, point, 1.4f.dp.toPx(), StrokeCap.Round, alpha = 0.8f * fade)
                    }
                    last = point
                }
            }
            val tip = center + Offset(cos(head) * radius, sin(head) * radius)
            drawCircle(colour, 5.dp.toPx(), tip, alpha = 0.35f * strength)
        }
        drawContent()
    }
}

/**
 * Thin wavy lines fanning out across the card's title area, part of the card animation.
 * Drawn behind the text and kept inside the area.
 */
@Composable
fun Modifier.flowLines(active: Boolean): Modifier {
    val on = CardAnimation.isOn(LocalContext.current)
    val strength by animateFloatAsState(if (active && on) 1f else 0f, tween(500), label = "flowLines")
    if (strength == 0f) return this
    val time by rememberInfiniteTransition(label = "flowLinesMove").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(5_000, easing = LinearEasing), RepeatMode.Restart),
        label = "flowLinesPhase",
    )
    return clipToBounds().drawBehind {
        val count = 14
        val steps = 40
        for (i in 0 until count) {
            val row = i / (count - 1f)
            val path = Path()
            for (step in 0..steps) {
                val across = step / steps.toFloat()
                // The lines start bunched on the left and spread towards the right.
                val base = size.height * (0.45f + (row - 0.5f) * (0.15f + 0.95f * across) + 0.12f * across)
                val wave = sin(across * 5f + row * 2.2f + time) * size.height * 0.09f * across
                if (step == 0) path.moveTo(0f, base + wave) else path.lineTo(across * size.width, base + wave)
            }
            val colour = lerp(GlowBlue, GlowPink, row)
            drawPath(
                path,
                Brush.horizontalGradient(listOf(Color.Transparent, colour.copy(alpha = 0.25f), colour.copy(alpha = 0.6f))),
                alpha = strength,
                style = Stroke(1.dp.toPx()),
            )
        }
    }
}
