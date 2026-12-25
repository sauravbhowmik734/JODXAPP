package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
internal fun ScrobbleServicesSection(selectedId: String, onSelect: (String) -> Unit, openUrl: (String) -> Unit) {
    val context = LocalContext.current
    val repo = remember { ExtraScrobbleRepository.get(context.applicationContext) }
    val state by repo.state.collectAsStateWithLifecycle()
    val isLastFm = selectedId == "lastfm"
    val service = ScrobbleService.fromId(selectedId) ?: ScrobbleService.LISTENBRAINZ
    val current = state.services.getValue(service)
    val lastFm = remember { com.jodx.videomusic.data.LastFmRepository.get(context.applicationContext) }
    val lastFmState by lastFm.state.collectAsStateWithLifecycle()
    var dialogOpen by remember { mutableStateOf(false) }
    if (dialogOpen) ConnectDialog(
        lastFm = lastFm.takeIf { isLastFm }, service = service, openUrl = openUrl,
        onConnect = { token, handle -> repo.connect(service, token, handle) },
        onDismiss = { dialogOpen = false }
    )
    var menuOpen by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SettingsSection(title = stringResource(R.string.scr_other_services)) {
            SettingsCard {
                Row(
                    Modifier.fillMaxWidth().clickable { menuOpen = true }.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.scr_service), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Text(if (isLastFm) "Last.fm" else service.label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                    Icon(if (menuOpen) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.primary)
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Last.fm") },
                            leadingIcon = { if (isLastFm) Icon(Icons.Rounded.Check, null) },
                            onClick = { onSelect("lastfm"); menuOpen = false }
                        )
                        ScrobbleService.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.label) },
                                leadingIcon = {
                                    if (!isLastFm && option == service) Icon(Icons.Rounded.Check, null)
                                },
                                onClick = { onSelect(option.id); menuOpen = false }
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            SettingsCard {
                if (isLastFm) {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Sync,
                        title = stringResource(R.string.scr_enable, "Last.fm"),
                        subtitle = stringResource(R.string.scr_enable_sub),
                        enabled = lastFmState.enabled,
                        onToggle = lastFm::setEnabled
                    )
                    Text(if (lastFmState.connected) stringResource(R.string.scr_logged_in_as, lastFmState.user)
                        else stringResource(R.string.scr_lastfm_above), modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                    if (!lastFmState.connected) TextButton(onClick = { dialogOpen = true }, modifier = Modifier.padding(8.dp)) {
                        Text(stringResource(R.string.scr_connect_title, "Last.fm"))
                    }
                } else if (current.connected) {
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
                    TextButton(onClick = { dialogOpen = true }, enabled = !current.busy, modifier = Modifier.padding(8.dp)) {
                        Text(stringResource(R.string.scr_connect_title, service.label))
                    }
                }
            }
            current.error?.takeIf { !isLastFm }?.let {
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
        var minSong by remember { mutableFloatStateOf(ScrobbleOptions.minSongSeconds(context).toFloat()) }
        var maxDelay by remember { mutableFloatStateOf(ScrobbleOptions.maxDelaySeconds(context).toFloat()) }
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
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.scr_min_song), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.scr_min_song_sub, minSong.toInt()), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = minSong, onValueChange = { minSong = Math.round(it / 10f) * 10f },
                        onValueChangeFinished = { ScrobbleOptions.setMinSongSeconds(context, minSong.toInt()) },
                        valueRange = 30f..120f, steps = 8
                    )
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.scr_max_delay), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.scr_max_delay_sub, maxDelay.toInt()), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(
                        value = maxDelay, onValueChange = { maxDelay = Math.round(it / 30f) * 30f },
                        onValueChangeFinished = { ScrobbleOptions.setMaxDelaySeconds(context, maxDelay.toInt()) },
                        valueRange = 30f..360f, steps = 10
                    )
                }
            }
        }
    }
}

/** One swipe page for a service other than Last.fm. */
@Composable
internal fun ScrobbleCardPage(service: ScrobbleService, openUrl: (String) -> Unit) {
    val context = LocalContext.current
    val repo = remember { ExtraScrobbleRepository.get(context.applicationContext) }
    val state by repo.state.collectAsStateWithLifecycle()
    val current = state.services.getValue(service)
    if (current.connected) ProfileCard(repo, service, current.user, state.queued, openUrl)
    else NotConnectedCard(service.label)
}

@Composable
internal fun NotConnectedCard(label: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.scr_not_connected), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Profile header for a connected service, in the same style as the Last.fm one. */
@Composable
private fun ProfileCard(
    repo: ExtraScrobbleRepository, service: ScrobbleService, user: String, queued: Int, openUrl: (String) -> Unit
) {
    // queued changes after each submission, which refreshes the total.
    val profile by produceState<com.jodx.videomusic.data.ScrobbleProfile?>(null, service, user, queued) {
        value = repo.profile(service)
    }
    val shown = profile?.takeIf { it.url.contains(android.net.Uri.encode(user)) }
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                com.jodx.videomusic.ui.components.AvatarImage(url = shown?.avatar, contentDescription = null,
                    modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.large), showProgress = false)
                Column(Modifier.weight(1f)) {
                    Text(shown?.name ?: user, style = MaterialTheme.typography.headlineSmall)
                    Text(user, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (service != ScrobbleService.TEAL) Column {
                Text(shown?.count?.let { java.text.NumberFormat.getIntegerInstance().format(it) } ?: "\u2014",
                    style = MaterialTheme.typography.displaySmall)
                Text(stringResource(R.string.scr_total_listens, service.label), style = MaterialTheme.typography.labelLarge)
            }
            shown?.let { p ->
                FilledTonalButton(onClick = { openUrl(p.url) }) {
                    Text(stringResource(R.string.scr_view_profile, service.label))
                    Spacer(Modifier.width(8.dp))
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp))
                }
            }
        }
    }
}

/** The Meld-style "Connect service" popup. Secrets stay in memory only. */
@Composable
private fun ConnectDialog(
    lastFm: com.jodx.videomusic.data.LastFmRepository?,
    service: ScrobbleService,
    openUrl: (String) -> Unit,
    onConnect: (secret: String, name: String) -> Unit,
    onDismiss: () -> Unit
) {
    val builtIn = lastFm?.hasBuiltInKeys == true
    val label = if (lastFm != null) "Last.fm" else service.label
    var name by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    // First field: Last.fm username or API key, or the teal.fm handle. Token services have none.
    val nameLabel = when {
        lastFm != null -> if (builtIn) R.string.lastfm_username else R.string.lastfm_key
        service == ScrobbleService.TEAL -> R.string.scr_teal_handle
        else -> null
    }
    val secretLabel = when {
        lastFm != null -> if (builtIn) R.string.lastfm_password else R.string.lastfm_secret
        service == ScrobbleService.TEAL -> R.string.scr_teal_password
        else -> R.string.scr_token
    }
    val tokenUrl = when {
        lastFm == null -> service.tokenUrl
        builtIn -> null
        else -> "https://www.last.fm/api/account/create"
    }
    val signUpUrl = when {
        lastFm != null -> "https://www.last.fm/join"
        service == ScrobbleService.LISTENBRAINZ -> "https://listenbrainz.org/login/musicbrainz/?login_hint=register"
        service == ScrobbleService.SONOSPHERE -> "https://sonosphere.fm/join"
        else -> "https://bsky.app/"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scr_connect_title, label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (nameLabel != null) OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(stringResource(nameLabel)) }, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secret, onValueChange = { secret = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    label = { Text(stringResource(secretLabel)) }, modifier = Modifier.fillMaxWidth()
                )
                if (tokenUrl != null) DialogLink(
                    stringResource(when {
                        lastFm != null -> R.string.scr_get_api_key
                        service == ScrobbleService.TEAL -> R.string.scr_teal_get_password
                        else -> R.string.scr_get_token
                    })
                ) { openUrl(tokenUrl) }
                DialogLink(stringResource(R.string.scr_create_account)) { openUrl(signUpUrl) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.scr_cancel)) } },
        confirmButton = {
            TextButton(
                enabled = secret.isNotBlank() && (nameLabel == null || name.isNotBlank()),
                onClick = {
                    if (lastFm == null) onConnect(secret, name) else {
                        lastFm.setEnabled(true)
                        // With own keys, "Finish" at the top of the page completes the browser approval.
                        if (builtIn) lastFm.loginWithPassword(name, secret)
                        else lastFm.beginLogin(name, secret, openUrl)
                    }
                    onDismiss()
                }
            ) { Text(stringResource(R.string.scr_connect)) }
        }
    )
}

@Composable
private fun DialogLink(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(text)
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp))
    }
}
