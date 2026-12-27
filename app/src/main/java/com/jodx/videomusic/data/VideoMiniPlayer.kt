package com.jodx.videomusic.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A button on the video mini player. The [id]s are stored and frozen. */
enum class VideoMiniButton(val id: String) {
    PREVIOUS("previous"),
    PLAY_PAUSE("play_pause"),
    NEXT("next"),
    CLOSE("close")
}

/** When the bar closes into the small corner video. */
enum class VideoMiniShrink(val id: String) { ON_SCROLL("scroll"), NEVER("never"), ALWAYS("always"), PANEL("panel") }

/** What holding a finger on the video mini player does. */
enum class VideoMiniLongPress(val id: String) { NOTHING("nothing"), PLAY_PAUSE("play_pause"), CLOSE("close"), OPTIONS("options") }

/** Everything about the video mini player a user can change. */
data class VideoMiniSettings(
    val buttons: List<VideoMiniButton> = listOf(
        VideoMiniButton.PLAY_PAUSE, VideoMiniButton.NEXT
    ),
    val shrink: VideoMiniShrink = VideoMiniShrink.ON_SCROLL,
    val largeSmallVideo: Boolean = true,
    val background: MiniPlayerBackground = MiniPlayerBackground.FOLLOW_THEME,
    val longPress: VideoMiniLongPress = VideoMiniLongPress.NOTHING,
    val timeLeft: Boolean = false,
    val progressLine: Boolean = true,
    val swipeToSkip: Boolean = true,
    val swipeToDismiss: Boolean = true,
    val neutralButtons: Boolean = false,
) {
    companion object {
        const val MAX_BUTTONS = 3
    }
}

/**
 * One observable copy of [VideoMiniSettings], shared by the settings page, the
 * bar and the overlay that sizes it. Kept in the theme preferences file so it
 * travels with the other look settings.
 */
object VideoMiniPlayer {
    private const val PREFS = "ivor_music_theme_prefs"
    private var loaded = false

    var settings by mutableStateOf(VideoMiniSettings())
        private set

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val defaults = VideoMiniSettings()
        settings = VideoMiniSettings(
            buttons = prefs.getString("video_mini_buttons", null)?.split(',')
                ?.mapNotNull { id -> VideoMiniButton.entries.firstOrNull { it.id == id } }
                ?.distinct()?.take(VideoMiniSettings.MAX_BUTTONS)
                ?: defaults.buttons,
            shrink = VideoMiniShrink.entries.firstOrNull {
                it.id == prefs.getString("video_mini_shrink_mode", null)
            } ?: defaults.shrink,
            largeSmallVideo = prefs.getBoolean("video_mini_small_large", defaults.largeSmallVideo),
            background = MiniPlayerBackground.fromId(prefs.getString("video_mini_background", null)),
            longPress = VideoMiniLongPress.entries.firstOrNull {
                it.id == prefs.getString("video_mini_long_press", null)
            } ?: defaults.longPress,
            timeLeft = prefs.getBoolean("video_mini_time_left", false),
            progressLine = prefs.getBoolean("video_mini_progress", true),
            swipeToSkip = prefs.getBoolean("video_mini_swipe_skip", true),
            swipeToDismiss = prefs.getBoolean("video_mini_swipe_dismiss", true),
            neutralButtons = prefs.getBoolean("video_mini_neutral", false),
        )
    }

    fun save(context: Context, value: VideoMiniSettings) {
        settings = value
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("video_mini_buttons", value.buttons.joinToString(",") { it.id })
            .putString("video_mini_shrink_mode", value.shrink.id)
            .putBoolean("video_mini_small_large", value.largeSmallVideo)
            .putString("video_mini_background", value.background.id)
            .putString("video_mini_long_press", value.longPress.id)
            .putBoolean("video_mini_time_left", value.timeLeft)
            .putBoolean("video_mini_progress", value.progressLine)
            .putBoolean("video_mini_swipe_skip", value.swipeToSkip)
            .putBoolean("video_mini_swipe_dismiss", value.swipeToDismiss)
            .putBoolean("video_mini_neutral", value.neutralButtons)
            .apply()
    }
}

/** What Home is doing that the video bar, drawn outside it, has to follow. */
object HomePanelState {
    /** The round Home button is showing. */
    var collapsed by mutableStateOf(false)
    /** The page is scrolled down, the latch that closes the music pill into its bubble. */
    var scrolledDown by mutableStateOf(false)
}
