package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.data.ThemePreferences
import com.jodx.videomusic.data.stream.StreamSource
import com.jodx.videomusic.data.stream.enabledStreamSources

/**
 * Which paths a song's audio may be resolved through: visionOS, NewPipe,
 * Android VR and iOS, tried in that order. Applies to music streams and music
 * downloads; video has its own resolution.
 *
 * Like the other newer pages it reads and writes `ThemePreferences`
 * directly, because the resolver reads the switches fresh for each song
 * ([enabledStreamSources]) and so needs no flow threaded through
 * `SettingsScreen`. The last source on cannot be switched off.
 */
@Composable
internal fun StreamSourcesSettingsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(enabledStreamSources(context)) }

    // Not one of the YouTube paths: asked only after all of them have failed.
    val saavnPrefs = remember(context) { com.jodx.videomusic.data.JioSaavn.prefs(context) }
    var saavn by remember { mutableStateOf(saavnPrefs.getBoolean("enabled", false)) }

    fun setSource(source: StreamSource, on: Boolean) {
        val next = if (on) enabled + source else enabled - source
        // With none left a song has no way to play, so the last one stays.
        if (next.isEmpty()) return
        ThemePreferences.setStreamSourceEnabled(context, source.id, on)
        enabled = next
    }

    SettingsDetailScaffold(
        title = stringResource(R.string.stream_sources_title),
        onBack = onBack
    ) {
        item {
            SettingsSection(title = stringResource(R.string.stream_sources_order)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                ) {
                    val names = StreamSource.entries.filter { it in enabled }.map { streamSourceName(it) } +
                        listOfNotNull("JioSaavn".takeIf { saavn })
                    names.forEachIndexed { index, name ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "${index + 1}. $name",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        item {
            SettingsSection(title = stringResource(R.string.stream_sources_title)) {
                SettingsCard {
                    StreamSource.entries.forEach { source ->
                        val on = source in enabled
                        SettingsToggleRow(
                            icon = streamSourceIcon(source),
                            title = streamSourceName(source),
                            subtitle = stringResource(streamSourceDescription(source)),
                            enabled = on,
                            onToggle = { setSource(source, it) },
                            // The only one left on is not a switch any more.
                            available = !(on && enabled.size == 1)
                        )
                    }
                    SettingsToggleRow(
                        icon = Icons.Rounded.LibraryMusic,
                        title = "JioSaavn",
                        subtitle = "Last in line: used only when no YouTube source finds the song. " +
                            "Up to 320 kbps. Works for streaming and downloads.",
                        enabled = saavn,
                        onToggle = { saavn = it; saavnPrefs.edit().putBoolean("enabled", it).apply() }
                    )
                }
            }
        }

        item {
            SettingsNotice(
                icon = Icons.Rounded.Info,
                text = stringResource(R.string.stream_sources_how)
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** How many sources are on, for the row that opens this page. */
@Composable
internal fun streamSourcesSummary(): String {
    val context = LocalContext.current
    val on = remember(context) { enabledStreamSources(context).size }
    return stringResource(R.string.stream_sources_summary, on, StreamSource.entries.size)
}

@Composable
private fun streamSourceName(source: StreamSource): String = stringResource(
    when (source) {
        StreamSource.VISION_OS -> R.string.stream_source_visionos
        StreamSource.NEWPIPE -> R.string.stream_source_newpipe
        StreamSource.ANDROID_VR -> R.string.stream_source_android_vr
        StreamSource.IOS -> R.string.stream_source_ios
    }
)

private fun streamSourceDescription(source: StreamSource): Int = when (source) {
    StreamSource.VISION_OS -> R.string.stream_source_visionos_sub
    StreamSource.NEWPIPE -> R.string.stream_source_newpipe_sub
    StreamSource.ANDROID_VR -> R.string.stream_source_android_vr_sub
    StreamSource.IOS -> R.string.stream_source_ios_sub
}

private fun streamSourceIcon(source: StreamSource): ImageVector = when (source) {
    StreamSource.VISION_OS -> Icons.Rounded.GraphicEq
    StreamSource.NEWPIPE -> Icons.Rounded.MusicNote
    StreamSource.ANDROID_VR -> Icons.Rounded.SmartDisplay
    StreamSource.IOS -> Icons.Rounded.AutoAwesome
}
