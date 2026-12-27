package com.jodx.videomusic.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import com.jodx.videomusic.ui.theme.liquidGlass
import com.kyant.backdrop.Backdrop
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.ui.theme.GyroTilt
import com.jodx.videomusic.ui.theme.LiquidUi
import com.jodx.videomusic.ui.theme.liquidUi
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/** Which surface a block of glass sliders belongs to. */
internal enum class GlassTarget { APP, SONG, VIDEO }

/**
 * The glass sliders (Blur, Smoothness, Opacity, Colour, Brightness, Shine,
 * Shadow) with a live preview above them and a "Hide controls" / "Show
 * controls" button above that. Each [GlassTarget] has its own values and
 * previews its own surface.
 */
@Composable
internal fun LiquidGlassControlsBlock(
    target: GlassTarget = GlassTarget.APP,
    showGyroToggle: Boolean = false,
) {
    val liquidContext = LocalContext.current
    val liquid = LiquidUi
    val look = when (target) {
        GlassTarget.APP -> LiquidUi.app
        GlassTarget.SONG -> LiquidUi.song
        GlassTarget.VIDEO -> LiquidUi.video
    }
    Column(Modifier.fillMaxWidth()) {
        TextButton(
            onClick = { liquid.showControls = !liquid.showControls },
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Text(if (liquid.showControls) "Hide controls" else "Show controls")
        }
        // A mini player's Glass style works without the Liquid UI switch.
        val previews = if (target == GlassTarget.APP) liquid.active
        else Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (previews) LiquidGlassPreview(target)
        AnimatedVisibility(visible = liquid.showControls) {
            Column(Modifier.fillMaxWidth()) {
                LiquidGlassSlider("Blur", look.blur) { look.updateBlur(liquidContext, it) }
                LiquidGlassSlider("Smoothness", look.smoothness) { look.updateSmoothness(liquidContext, it) }
                LiquidGlassSlider("Opacity", look.opacity) { look.updateOpacity(liquidContext, it) }
                LiquidGlassSlider("Colour", look.saturation) { look.updateSaturation(liquidContext, it) }
                LiquidGlassSlider("Brightness", look.brightness) { look.updateBrightness(liquidContext, it) }
                LiquidGlassSlider("Shine", look.shine) { look.updateShine(liquidContext, it) }
                LiquidGlassSlider("Shadow", look.shadow) { look.updateShadow(liquidContext, it) }
                if (showGyroToggle) {
                    SettingsToggleRow(
                        icon = Icons.Rounded.ViewInAr,
                        title = "Gyro 3D",
                        subtitle = "Only the music and video mini players move as you tilt",
                        enabled = GyroTilt.enabled,
                        onToggle = { GyroTilt.setEnabled(liquidContext, it) },
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
        }
    }
}

@Composable
internal fun LiquidGlassSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Slider(value = value, onValueChange = onChange)
    }
}

/** A small liquid button over colourful text, so every slider shows its effect at once. */
@Composable
internal fun LiquidGlassPreview(target: GlassTarget) {
    val backdrop = rememberLayerBackdrop()
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .height(140.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .matchParentSize()
                .layerBackdrop(backdrop)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF4D8DFF), Color(0xFFFF5FA8), Color(0xFFFFC14D))
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "JODX LIVE PREVIEW ".repeat(12),
                color = Color.White,
                style = MaterialTheme.typography.titleLarge
            )
        }
        when (target) {
            GlassTarget.APP -> Column(
                Modifier
                    .liquidUi(RoundedCornerShape(28.dp), backdrop)
                    .padding(horizontal = 28.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.BlurOn, contentDescription = null)
                Text("Home", style = MaterialTheme.typography.labelLarge)
            }
            GlassTarget.SONG, GlassTarget.VIDEO ->
                MiniGlassPreview(video = target == GlassTarget.VIDEO, backdrop = backdrop)
        }
    }
}

/** A still picture of the mini player wearing its own glass. */
@Composable
private fun MiniGlassPreview(video: Boolean, backdrop: Backdrop) {
    val shape = RoundedCornerShape(if (video) 24.dp else 50.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .liquidGlass(
                shape, 0.8f, backdrop = backdrop, force = true,
                look = if (video) LiquidUi.video else LiquidUi.song
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(width = if (video) 80.dp else 48.dp, height = 48.dp)
                .background(
                    MaterialTheme.colorScheme.primaryContainer,
                    if (video) RoundedCornerShape(12.dp) else CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                if (video) Icons.Rounded.Videocam else Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                if (video) "Video title" else "Song title",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                if (video) "-16:25" else "-2:14",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        listOf(Icons.Rounded.SkipPrevious, Icons.Rounded.PlayArrow, Icons.Rounded.SkipNext).forEach {
            Icon(
                it,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 6.dp).size(28.dp)
            )
        }
    }
}
