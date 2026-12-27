package com.jodx.videomusic.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Swipe
import androidx.compose.material.icons.rounded.SwipeDown
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.MiniPlayerBackground
import com.jodx.videomusic.data.VideoMiniButton
import com.jodx.videomusic.data.VideoMiniLongPress
import com.jodx.videomusic.data.VideoMiniShrink
import com.jodx.videomusic.data.VideoMiniPlayer
import com.jodx.videomusic.data.VideoMiniSettings

/** The video mini player's own settings page. */
@Composable
internal fun VideoMiniPlayerSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    VideoMiniPlayer.load(context)
    com.jodx.videomusic.ui.theme.LiquidUi.load(context)
    val s = VideoMiniPlayer.settings
    val update: (VideoMiniSettings) -> Unit = { VideoMiniPlayer.save(context, it) }

    SettingsDetailScaffold(title = "Video mini player", onBack = onBack) {
        item {
            SettingsSection(title = "Buttons (up to ${VideoMiniSettings.MAX_BUTTONS})") {
                SettingsCard {
                    val full = s.buttons.size >= VideoMiniSettings.MAX_BUTTONS
                    VideoMiniButton.entries.forEach { button ->
                        val chosen = button in s.buttons
                        val (icon, title, subtitle) = when (button) {
                            VideoMiniButton.PREVIOUS -> Triple(Icons.Rounded.SkipPrevious, "Previous", "Go back a video")
                            VideoMiniButton.PLAY_PAUSE -> Triple(Icons.Rounded.PlayArrow, "Play and pause", "The main button")
                            VideoMiniButton.NEXT -> Triple(Icons.Rounded.SkipNext, "Next", "Skip to the next video")
                            VideoMiniButton.CLOSE -> Triple(Icons.Rounded.Close, "Close", "Stop the video and put the mini player away")
                        }
                        SettingsToggleRow(
                            icon = icon,
                            title = title,
                            subtitle = subtitle,
                            enabled = chosen,
                            onToggle = { on ->
                                // Kept in the enum's order, so the bar reads the same way every time.
                                val next = if (on) s.buttons + button else s.buttons - button
                                update(s.copy(buttons = next.sortedBy { it.ordinal }))
                            },
                            available = chosen || !full
                        )
                    }
                }
            }
        }
        item {
            SettingsSection(title = "Look") {
                SettingsCard {
                    val shrinks = VideoMiniShrink.entries
                    SettingsChoiceRow(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        title = "Shrink to a small video",
                        subtitle = "Sit at the side as just the video while you scroll, never, or all the time",
                        labels = listOf("On scroll", "Never", "Always", "Panel"),
                        selectedIndex = shrinks.indexOf(s.shrink),
                        onSelect = { update(s.copy(shrink = shrinks[it])) }
                    )
                    SettingsChoiceRow(
                        icon = Icons.Rounded.OpenInFull,
                        title = "Small video size",
                        subtitle = "How big the video at the side is",
                        labels = listOf("Small", "Medium"),
                        selectedIndex = if (s.largeSmallVideo) 1 else 0,
                        onSelect = { update(s.copy(largeSmallVideo = it == 1)) }
                    )
                    val backgrounds = MiniPlayerBackground.entries
                    backgrounds.chunked(3).forEachIndexed { row, group ->
                        SettingsChoiceRow(
                            icon = Icons.Rounded.BlurOn,
                            title = if (row == 0) "Background style" else "More styles",
                            subtitle = "What sits behind the mini player",
                            labels = group.map {
                                when (it) {
                                    MiniPlayerBackground.FOLLOW_THEME -> "Theme"
                                    MiniPlayerBackground.TRANSPARENT -> "Clear"
                                    MiniPlayerBackground.GLASS -> "Glass"
                                    MiniPlayerBackground.BLUR -> "Blur"
                                    MiniPlayerBackground.GRADIENT -> "Gradient"
                                    MiniPlayerBackground.PURE_BLACK -> "Black"
                                }
                            },
                            selectedIndex = group.indexOf(s.background),
                            onSelect = { update(s.copy(background = group[it])) }
                        )
                    }
                    // Glass is the one style with its own look to dial in - the
                    // same Blur/Smoothness/Opacity/Colour/Brightness/Shine/Shadow
                    // sliders (and live preview) as the app-wide Liquid UI, kept
                    // hidden the rest of the time so this page doesn't grow for
                    // everyone who leaves the style on Theme or Blur.
                    AnimatedVisibility(
                        visible = s.background == MiniPlayerBackground.GLASS,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        LiquidGlassControlsBlock(GlassTarget.VIDEO)
                    }
                    SettingsChoiceRow(
                        icon = Icons.Rounded.TextFields,
                        title = "Second line",
                        subtitle = "What is written under the title",
                        labels = listOf("Channel", "Time left"),
                        selectedIndex = if (s.timeLeft) 1 else 0,
                        onSelect = { update(s.copy(timeLeft = it == 1)) }
                    )
                    SettingsChoiceRow(
                        icon = Icons.Rounded.Palette,
                        title = "Button color",
                        subtitle = "Accent or a neutral tone",
                        labels = listOf("Accent", "Neutral"),
                        selectedIndex = if (s.neutralButtons) 1 else 0,
                        onSelect = { update(s.copy(neutralButtons = it == 1)) }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.PlayCircle,
                        title = "Progress line",
                        subtitle = "Show how far the video has played",
                        enabled = s.progressLine,
                        onToggle = { update(s.copy(progressLine = it)) }
                    )
                }
            }
        }
        item {
            SettingsSection(title = "Gestures") {
                SettingsCard {
                    val presses = VideoMiniLongPress.entries
                    SettingsChoiceRow(
                        icon = Icons.Rounded.TouchApp,
                        title = "Long press",
                        subtitle = "What holding the mini player does",
                        labels = listOf("Nothing", "Play/pause", "Close", "Options"),
                        selectedIndex = presses.indexOf(s.longPress),
                        onSelect = { update(s.copy(longPress = presses[it])) }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Swipe,
                        title = "Swipe to skip",
                        subtitle = "Swipe sideways for the next or previous video",
                        enabled = s.swipeToSkip,
                        onToggle = { update(s.copy(swipeToSkip = it)) }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.SwipeDown,
                        title = "Swipe down to close",
                        subtitle = "Pull the mini player down to stop the video",
                        enabled = s.swipeToDismiss,
                        onToggle = { update(s.copy(swipeToDismiss = it)) }
                    )
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
