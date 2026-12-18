package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jodx.videomusic.R
import com.jodx.videomusic.data.ExtraScrobbleRepository
import com.jodx.videomusic.data.ScrobbleOptions
import com.jodx.videomusic.data.ScrobbleService

/**
 * ListenBrainz and Sonosphere beside Last.fm, plus the options every scrobbler
 * shares (Now Playing updates, scrobble delay). Ported from Meld's Scrobbling page.
 */
@Composable
internal fun ScrobbleServicesSection(openUrl: (String) -> Unit) {
    val context = LocalContext.current
    val repo = remember { ExtraScrobbleRepository.get(context.applicationContext) }
    val state by repo.state.collectAsStateWithLifecycle()
    var selectedId by rememberSaveable { mutableStateOf(ScrobbleService.LISTENBRAINZ.id) }
    val service = ScrobbleService.fromId(selectedId) ?: ScrobbleService.LISTENBRAINZ
    val current = state.services.getValue(service)
    var menuOpen by remember { mutableStateOf(false) }
    // The token never enters saved-instance state.
    var token by remember(service) { mutableStateOf("") }
    LaunchedEffect(current.connected) { if (current.connected) token = "" }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsSection(title = stringResource(R.string.scr_other_services)) {
            SettingsCard {
                Row(
                    Modifier.fillMaxWidth().clickable { menuOpen = true }.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.scr_service), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(service.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                    Icon(if (menuOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.primary)
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        ScrobbleService.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                leadingIcon = {
                                    if (option == service) Icon(Icons.Rounded.Check, null)
                                },
                                onClick = { selectedId = option.id; menuOpen = false }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            SettingsCard {
                if (current.connected) {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Sync,
                        title = stringResource(R.string.scr_enable, service.label),
                        subtitle = stringResource(R.string.scr_enable_sub),
                        enabled = current.enabled,
                        onToggle = { repo.setEnabled(service, it) }
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.scr_logged_in_as, current.user), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        TextButton(onClick = { repo.disconnect(service) }) { Text(stringResource(R.string.scr_log_out)) }
                    }
                } else {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedTextField(
                            value = token, onValueChange = { token = it },
                            label = { Text(stringResource(R.string.scr_token)) },
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { openUrl(service.tokenUrl) }) { Text(stringResource(R.string.scr_get_token)) }
                            Button(onClick = { repo.connect(service, token) }, enabled = token.isNotBlank() && !current.busy) {
                                Text(stringResource(R.string.scr_connect))
                            }
                        }
                    }
                }
            }
            current.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
            }
            if (state.queued > 0) {
                Text(stringResource(R.string.scr_queued, state.queued), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }

        var nowPlaying by remember { mutableStateOf(ScrobbleOptions.nowPlaying(context)) }
        var percent by remember { mutableFloatStateOf(ScrobbleOptions.delayPercent(context).toFloat()) }
        SettingsSection(title = stringResource(R.string.scr_options)) {
            SettingsCard {
                SettingsToggleRow(
                    icon = Icons.Rounded.MusicNote,
                    title = stringResource(R.string.scr_now_playing),
                    subtitle = stringResource(R.string.scr_now_playing_sub),
                    enabled = nowPlaying,
                    onToggle = { nowPlaying = it; ScrobbleOptions.setNowPlaying(context, it) }
                )
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.scr_delay), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.scr_delay_sub, percent.toInt()), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = percent, onValueChange = { percent = Math.round(it / 5f) * 5f },
                        onValueChangeFinished = { ScrobbleOptions.setDelayPercent(context, percent.toInt()) },
                        valueRange = ScrobbleOptions.MIN_PERCENT.toFloat()..ScrobbleOptions.MAX_PERCENT.toFloat(),
                        steps = (ScrobbleOptions.MAX_PERCENT - ScrobbleOptions.MIN_PERCENT) / 5 - 1
                    )
                }
            }
        }
    }
}
