package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.data.AutoSleepDays
import com.jodx.videomusic.data.MusicLoudnessLevel
import com.jodx.videomusic.data.MusicPlayerCustomization
import com.jodx.videomusic.data.ThemePreferences

/**
 * Player and audio: the music player's behaviour switches.
 *
 * Music only. Video keeps its own page. Crossfade, Normalise volume, the
 * automatic queue top-up, pitch and the sleep timer already have a home under
 * Playback and quality and the player's menu, so they are not repeated here;
 * Loudness level sits here because it only tunes Normalise volume.
 *
 * Reads and writes a [MusicPlayerCustomization] through its own
 * `ThemePreferences`; the service and view models read the stored value fresh
 * when they decide, so a switch applies to music that is already playing.
 */
@Composable
internal fun MusicPlayerSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { ThemePreferences(context) }
    val settings by prefs.musicPlayer.collectAsState()
    val crossfadeOn by prefs.crossfadeEnabled.collectAsState()
    val crossfadeMs by prefs.crossfadeDurationMs.collectAsState()

    fun update(change: (MusicPlayerCustomization) -> MusicPlayerCustomization) =
        prefs.setMusicPlayer(change(prefs.readMusicPlayer()))

    SettingsDetailScaffold(
        title = stringResource(R.string.pa_title),
        onBack = onBack
    ) {
        item {
            SettingsSection(title = stringResource(R.string.pa_section_player)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = stringResource(R.string.pa_crossfade),
                        subtitle = stringResource(R.string.pa_crossfade_sub),
                        enabled = crossfadeOn,
                        onToggle = { on -> prefs.setCrossfadeEnabled(on) }
                    )
                    CrossfadeDurationRow(
                        enabled = crossfadeOn,
                        durationMs = crossfadeMs,
                        // Picking a length is picking Manual: AutoMix ignores
                        // the duration, so the slider would otherwise do nothing.
                        onChange = { ms ->
                            prefs.setCrossfadeDuration(ms)
                            prefs.setCrossfadeAuto(false)
                        }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.MusicNote,
                        title = stringResource(R.string.pa_play_over_other_audio),
                        subtitle = stringResource(R.string.pa_play_over_other_audio_sub),
                        enabled = settings.playOverOtherAudio,
                        onToggle = { on -> update { it.copy(playOverOtherAudio = on) } }
                    )
                    val levels = MusicLoudnessLevel.entries
                    SettingsChoiceRow(
                        icon = Icons.Rounded.VolumeUp,
                        title = stringResource(R.string.pa_loudness_level),
                        subtitle = stringResource(R.string.pa_loudness_level_sub),
                        labels = levels.map { level ->
                            stringResource(
                                when (level) {
                                    MusicLoudnessLevel.LOUD -> R.string.pa_loudness_loud
                                    MusicLoudnessLevel.BALANCED -> R.string.pa_loudness_balanced
                                    MusicLoudnessLevel.QUIET -> R.string.pa_loudness_quiet
                                }
                            )
                        },
                        selectedIndex = levels.indexOf(settings.loudnessLevel),
                        onSelect = { index -> update { it.copy(loudnessLevel = levels[index]) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.LightMode,
                        title = stringResource(R.string.pa_keep_screen_on),
                        subtitle = stringResource(R.string.pa_keep_screen_on_sub),
                        enabled = settings.keepScreenOn,
                        onToggle = { on -> update { it.copy(keepScreenOn = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Speed,
                        title = stringResource(R.string.pa_varispeed),
                        subtitle = stringResource(R.string.pa_varispeed_sub),
                        enabled = settings.varispeed,
                        onToggle = { on -> update { it.copy(varispeed = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Movie,
                        title = stringResource(R.string.pa_video_canvas),
                        subtitle = stringResource(R.string.pa_video_canvas_sub),
                        enabled = settings.videoCanvas,
                        onToggle = { on -> update { it.copy(videoCanvas = on) } }
                    )
                    if (settings.videoCanvas) {
                        SettingsToggleRow(
                            icon = Icons.Rounded.Wifi,
                            title = stringResource(R.string.pa_video_canvas_wifi),
                            subtitle = stringResource(R.string.pa_video_canvas_wifi_sub),
                            enabled = settings.videoCanvasWifiOnly,
                            onToggle = { on -> update { it.copy(videoCanvasWifiOnly = on) } }
                        )
                        VideoCanvasResolutionRow(
                            selected = settings.videoCanvasResolution,
                            onSelect = { height -> update { it.copy(videoCanvasResolution = height) } }
                        )
                    }
                }
            }
        }
        item {
            SettingsSection(title = stringResource(R.string.pa_section_queue)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Save,
                        title = stringResource(R.string.pa_persistent_queue),
                        subtitle = stringResource(R.string.pa_persistent_queue_sub),
                        enabled = settings.persistentQueue,
                        onToggle = { on -> update { it.copy(persistentQueue = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.PlayCircle,
                        title = stringResource(R.string.pa_autoplay),
                        subtitle = stringResource(R.string.pa_autoplay_sub),
                        enabled = settings.autoplay,
                        onToggle = { on -> update { it.copy(autoplay = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Radio,
                        title = stringResource(R.string.pa_auto_radio),
                        subtitle = stringResource(R.string.pa_auto_radio_sub),
                        enabled = settings.autoRadioQueue,
                        onToggle = { on -> update { it.copy(autoRadioQueue = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Shuffle,
                        title = stringResource(R.string.pa_persistent_shuffle),
                        subtitle = stringResource(R.string.pa_persistent_shuffle_sub),
                        enabled = settings.persistentShuffle,
                        onToggle = { on -> update { it.copy(persistentShuffle = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Shuffle,
                        title = stringResource(R.string.pa_remember_shuffle_repeat),
                        subtitle = stringResource(R.string.pa_remember_shuffle_repeat_sub),
                        enabled = settings.rememberShuffleAndRepeat,
                        onToggle = { on -> update { it.copy(rememberShuffleAndRepeat = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Repeat,
                        title = stringResource(R.string.pa_no_load_more_repeat_all),
                        subtitle = stringResource(R.string.pa_no_load_more_repeat_all_sub),
                        enabled = settings.disableLoadMoreWhenRepeatAll,
                        onToggle = { on -> update { it.copy(disableLoadMoreWhenRepeatAll = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.ContentCopy,
                        title = stringResource(R.string.pa_prevent_duplicates),
                        subtitle = stringResource(R.string.pa_prevent_duplicates_sub),
                        enabled = settings.preventDuplicatesInQueue,
                        onToggle = { on -> update { it.copy(preventDuplicatesInQueue = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.SkipNext,
                        title = stringResource(R.string.pa_auto_skip_on_error),
                        subtitle = stringResource(R.string.pa_auto_skip_on_error_sub),
                        enabled = settings.autoSkipOnError,
                        onToggle = { on -> update { it.copy(autoSkipOnError = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Download,
                        title = stringResource(R.string.pa_auto_download_on_like),
                        subtitle = stringResource(R.string.pa_auto_download_on_like_sub),
                        enabled = settings.autoDownloadOnLike,
                        onToggle = { on -> update { it.copy(autoDownloadOnLike = on) } }
                    )
                }
            }
        }
        item {
            SettingsSection(title = stringResource(R.string.pa_section_misc)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.ClearAll,
                        title = stringResource(R.string.pa_stop_on_task_clear),
                        subtitle = stringResource(R.string.pa_stop_on_task_clear_sub),
                        enabled = settings.stopOnTaskClear,
                        onToggle = { on -> update { it.copy(stopOnTaskClear = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.VolumeOff,
                        title = stringResource(R.string.pa_pause_on_mute),
                        subtitle = stringResource(R.string.pa_pause_on_mute_sub),
                        enabled = settings.pauseOnMute,
                        onToggle = { on -> update { it.copy(pauseOnMute = on) } }
                    )
                    var progressiveSeek by remember { mutableStateOf(com.jodx.videomusic.data.PlaybackOptions.progressiveSeek(context)) }
                    var hardwareAudio by remember { mutableStateOf(com.jodx.videomusic.data.PlaybackOptions.hardwareAudioProcessing(context)) }
                    SettingsToggleRow(
                        icon = Icons.Rounded.FastForward,
                        title = stringResource(R.string.pa_progressive_seek),
                        subtitle = stringResource(R.string.pa_progressive_seek_sub),
                        enabled = progressiveSeek,
                        onToggle = { on -> progressiveSeek = on; com.jodx.videomusic.data.PlaybackOptions.setProgressiveSeek(context, on) }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Memory,
                        title = stringResource(R.string.pa_hardware_audio),
                        subtitle = stringResource(R.string.pa_hardware_audio_sub),
                        enabled = hardwareAudio,
                        onToggle = { on -> hardwareAudio = on; com.jodx.videomusic.data.PlaybackOptions.setHardwareAudioProcessing(context, on) }
                    )
                    var blockAi by remember { mutableStateOf(com.jodx.videomusic.data.AiArtistBlocklist.isEnabled(context)) }
                    SettingsToggleRow(
                        icon = Icons.Rounded.Block,
                        title = stringResource(R.string.pa_block_ai_artists),
                        subtitle = stringResource(R.string.pa_block_ai_artists_sub),
                        enabled = blockAi,
                        onToggle = { on -> blockAi = on; com.jodx.videomusic.data.AiArtistBlocklist.setEnabled(context, on) }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Pause,
                        title = stringResource(R.string.pa_keep_paused_on_song_change),
                        subtitle = stringResource(R.string.pa_keep_paused_on_song_change_sub),
                        enabled = settings.keepPausedOnSongChange,
                        onToggle = { on -> update { it.copy(keepPausedOnSongChange = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Bluetooth,
                        title = stringResource(R.string.pa_resume_on_bluetooth),
                        subtitle = stringResource(R.string.pa_resume_on_bluetooth_sub),
                        enabled = settings.resumeOnBluetoothConnect,
                        onToggle = { on -> update { it.copy(resumeOnBluetoothConnect = on) } }
                    )
                }
            }
        }
        item {
            SettingsSection(title = stringResource(R.string.pa_section_sleep)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Bedtime,
                        title = stringResource(R.string.pa_auto_sleep),
                        subtitle = stringResource(R.string.pa_auto_sleep_sub),
                        enabled = settings.autoSleepTimer,
                        onToggle = { on -> update { it.copy(autoSleepTimer = on) } }
                    )
                    if (settings.autoSleepTimer) {
                        val starts = listOf(20, 21, 22, 23, 0)
                        SettingsChoiceRow(
                            icon = Icons.Rounded.Schedule,
                            title = stringResource(R.string.pa_auto_sleep_from),
                            subtitle = stringResource(R.string.pa_auto_sleep_from_sub),
                            labels = starts.map { "%02d:00".format(it) },
                            selectedIndex = starts.indexOf(settings.autoSleepStartHour),
                            onSelect = { index -> update { it.copy(autoSleepStartHour = starts[index]) } }
                        )
                        val ends = listOf(4, 5, 6, 7, 8)
                        SettingsChoiceRow(
                            icon = Icons.Rounded.Schedule,
                            title = stringResource(R.string.pa_auto_sleep_until),
                            subtitle = stringResource(R.string.pa_auto_sleep_until_sub),
                            labels = ends.map { "%02d:00".format(it) },
                            selectedIndex = ends.indexOf(settings.autoSleepEndHour),
                            onSelect = { index -> update { it.copy(autoSleepEndHour = ends[index]) } }
                        )
                        val days = AutoSleepDays.entries
                        SettingsChoiceRow(
                            icon = Icons.Rounded.DateRange,
                            title = stringResource(R.string.pa_auto_sleep_days),
                            subtitle = stringResource(R.string.pa_auto_sleep_days_sub),
                            labels = days.map { day ->
                                stringResource(
                                    when (day) {
                                        AutoSleepDays.DAILY -> R.string.pa_auto_sleep_days_daily
                                        AutoSleepDays.WEEKDAYS -> R.string.pa_auto_sleep_days_weekdays
                                        AutoSleepDays.WEEKENDS -> R.string.pa_auto_sleep_days_weekends
                                    }
                                )
                            },
                            selectedIndex = days.indexOf(settings.autoSleepDays),
                            onSelect = { index -> update { it.copy(autoSleepDays = days[index]) } }
                        )
                        val lengths = listOf(15, 30, 45, 60, 90)
                        SettingsChoiceRow(
                            icon = Icons.Rounded.Timer,
                            title = stringResource(R.string.pa_auto_sleep_minutes),
                            subtitle = stringResource(R.string.pa_auto_sleep_minutes_sub),
                            labels = lengths.map { stringResource(R.string.pa_auto_sleep_minutes_value, it) },
                            selectedIndex = lengths.indexOf(settings.autoSleepMinutes),
                            onSelect = { index -> update { it.copy(autoSleepMinutes = lengths[index]) } }
                        )
                    }
                }
            }
        }
        item {
            SettingsSection(title = stringResource(R.string.pa_section_more)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        title = stringResource(R.string.pa_playlist_at_top),
                        subtitle = stringResource(R.string.pa_playlist_at_top_sub),
                        enabled = settings.addToPlaylistAtTop,
                        onToggle = { on -> update { it.copy(addToPlaylistAtTop = on) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Lock,
                        title = stringResource(R.string.pa_block_screenshots),
                        subtitle = stringResource(R.string.pa_block_screenshots_sub),
                        enabled = settings.blockScreenshots,
                        onToggle = { on -> update { it.copy(blockScreenshots = on) } }
                    )
                    SettingsRow(
                        icon = Icons.Rounded.BatteryAlert,
                        title = stringResource(R.string.pa_battery),
                        subtitle = stringResource(R.string.pa_battery_sub),
                        onClick = {
                            // The system list of apps; no permission needed to open it.
                            runCatching {
                                context.startActivity(
                                    android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        },
                        showChevron = true
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}


/**
 * Crossfade length: a one-to-fifteen second slider with a tick for every second.
 * Greyed out while crossfade is off.
 */
@Composable
private fun CrossfadeDurationRow(enabled: Boolean, durationMs: Int, onChange: (Int) -> Unit) {
    val seconds = (durationMs / 1000).coerceIn(1, 15)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Timer,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.4f),
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.pa_crossfade_duration),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.5f)
            )
            Text(
                text = pluralStringResource(R.plurals.pa_crossfade_seconds, seconds, seconds),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = seconds.toFloat(),
                onValueChange = { onChange(it.toInt() * 1000) },
                enabled = enabled,
                valueRange = 1f..15f,
                steps = 13,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    }
}

/** Video Canvas picture quality: tap the row, pick one. 0 is Automatic, which follows the network. */
@androidx.compose.runtime.Composable
private fun VideoCanvasResolutionRow(selected: Int, onSelect: (Int) -> Unit) {
    var open by remember { androidx.compose.runtime.mutableStateOf(false) }
    val options = listOf(0, 144, 240, 360, 480, 720)
    val autoLabel = stringResource(R.string.pa_video_canvas_res_auto)
    fun label(height: Int) = if (height == 0) autoLabel else "${height}p"
    SettingsRow(
        icon = Icons.Rounded.PlayCircle,
        title = stringResource(R.string.pa_video_canvas_res),
        subtitle = if (selected == 0) {
            stringResource(R.string.pa_video_canvas_res_sub_auto)
        } else {
            stringResource(R.string.pa_video_canvas_res_sub_fixed, selected)
        },
        onClick = { open = true },
        showChevron = true,
    )
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { androidx.compose.material3.Text(stringResource(R.string.pa_video_canvas_res)) },
            text = {
                androidx.compose.foundation.layout.Column {
                    options.forEach { height ->
                        androidx.compose.foundation.layout.Row(
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(height); open = false },
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = selected == height,
                                onClick = { onSelect(height); open = false }
                            )
                            androidx.compose.material3.Text(label(height))
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { open = false }) {
                    androidx.compose.material3.Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
}
