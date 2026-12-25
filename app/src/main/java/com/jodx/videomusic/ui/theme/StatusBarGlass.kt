package com.jodx.videomusic.ui.theme

import com.kyant.backdrop.effects.colorControls
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur

/**
 * A soft blur behind the system status bar, so whatever scrolls under the
 * clock and the battery icons stays readable (the Instagram-style top edge).
 *
 * Drawn over the app's root [backdrop] and under the video player overlay, so
 * it shows on every page and is simply covered by the watch page. [hidden]
 * also fades it out while the video page is open.
 */
@Composable
fun StatusBarGlass(
    backdrop: Backdrop,
    hidden: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val alpha by animateFloatAsState(
        targetValue = if (hidden) 0f else 1f,
        animationSpec = tween(durationMillis = 160),
        label = "StatusBarGlass"
    )
    val barHeight = with(density) { WindowInsets.statusBars.getTop(density).toDp() }
    if (alpha <= 0.01f || barHeight <= 0.dp) return

    val page = MaterialTheme.colorScheme.background
    // The blur reaches a little below the bar and fades out, so there is no
    // hard line where the glass stops.
    val total = barHeight + 14.dp
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(total)
            .graphicsLayer {
                this.alpha = alpha
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black,
                        0.62f to Color.Black,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
            .then(
                if (canBlur) {
                    Modifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = { RectangleShape },
                        effects = {
                            colorControls(brightness = -0.03f, saturation = 1.6f)
                            blur(14f.dp.toPx())
                        },
                        onDrawSurface = { drawRect(page.copy(alpha = 0.42f)) },
                    )
                } else {
                    // Below Android 13 there is no live blur: a firmer wash.
                    Modifier.drawWithContent {
                        drawRect(page.copy(alpha = 0.80f))
                        drawContent()
                    }
                }
            )
    )
}
