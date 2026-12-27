package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.DownloadSettings

/**
 * Download Control: turbo (multi-connection) downloads, how many downloads run
 * together, and how many parallel connections each one opens. Applies to every
 * song and video download.
 */
@Composable
internal fun DownloadControlRows() {
    val context = LocalContext.current
    var turbo by remember { mutableStateOf(DownloadSettings.turboEnabled(context)) }
    var concurrent by remember { mutableStateOf(DownloadSettings.concurrentSetting(context)) }
    var connections by remember { mutableStateOf(DownloadSettings.connectionsSetting(context)) }

    SettingsToggleRow(
        icon = Icons.Rounded.Download,
        title = "Turbo downloads",
        subtitle = if (turbo) {
            "Each download opens several connections at once for much higher speed"
        } else {
            "Off. Each download uses a single connection"
        },
        enabled = turbo,
        onToggle = {
            turbo = it
            DownloadSettings.setTurbo(context, it)
        },
        explanation = "Splits every song and video into parts and downloads them in parallel, like aria2c."
    )

    DownloadSliderBlock(
        title = "Concurrent Downloads",
        subtitle = if (concurrent == 0) "Unlimited downloads at once" else "Maximum: $concurrent downloads at once",
        valueLabel = if (concurrent == 0) "∞" else concurrent.toString(),
        value = concurrent,
        range = 0..DownloadSettings.MAX_CONCURRENT,
        minLabel = "0 (Unlimited)",
        maxLabel = DownloadSettings.MAX_CONCURRENT.toString(),
        onChange = {
            concurrent = it
            DownloadSettings.setConcurrent(context, it)
        }
    )

    DownloadSliderBlock(
        title = "Connections per download",
        subtitle = "$connections connections per download",
        valueLabel = connections.toString(),
        value = connections,
        range = DownloadSettings.MIN_CONNECTIONS..DownloadSettings.MAX_CONNECTIONS,
        minLabel = DownloadSettings.MIN_CONNECTIONS.toString(),
        maxLabel = DownloadSettings.MAX_CONNECTIONS.toString(),
        enabled = turbo,
        onChange = {
            connections = it
            DownloadSettings.setConnections(context, it)
        }
    )
}

@Composable
private fun DownloadSliderBlock(
    title: String,
    subtitle: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    minLabel: String,
    maxLabel: String,
    enabled: Boolean = true,
    onChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(valueLabel, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = (range.last - range.first - 1).coerceAtLeast(0),
            enabled = enabled
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(minLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(maxLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
