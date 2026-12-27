package com.jodx.videomusic.cast

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.VideoQuality
import com.jodx.videomusic.ui.video.VideoPlayerViewModel

private data class CastSource(val url: String, val contentType: String)

/**
 * Picks a stream a TV can play: a muxed file, or an HLS / DASH manifest.
 * Google Cast takes the current quality first; DLNA TVs mostly want a plain
 * muxed MP4, so those prefer it over a manifest.
 */
private fun pickCastSource(current: VideoQuality?, all: List<VideoQuality>, forDlna: Boolean): CastSource? {
    fun VideoQuality.asSource(): CastSource? = when {
        isDASH -> CastSource(
            url,
            if (format.equals("HLS", ignoreCase = true)) "application/x-mpegURL" else "application/dash+xml"
        )
        audioUrl == null -> CastSource(
            url,
            if (format?.contains("webm", ignoreCase = true) == true) "video/webm" else "video/mp4"
        )
        else -> null
    }
    val muxed = all.filter { !it.isDASH && it.audioUrl == null }
        .maxByOrNull { it.resolution.filter(Char::isDigit).toIntOrNull() ?: 0 }
    if (forDlna) {
        muxed?.asSource()?.let { return it }
        current?.asSource()?.let { return it }
    } else {
        current?.asSource()?.let { return it }
        muxed?.asSource()?.let { return it }
    }
    return all.firstOrNull { it.isDASH }?.asSource()
}

private fun openSystem(context: Context, vararg actions: String) {
    for (action in actions) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: Exception) {
        }
    }
}

@Composable
private fun CastRow(icon: ImageVector, title: String, subtitle: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null)
        Spacer(Modifier.size(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Hosts the Cast dialog and keeps the connected device in step with the video:
 * when a device connects, or the video changes while casting, the current
 * video is sent to it and local playback pauses. When casting ends, local
 * playback continues from where the device was.
 *
 * It reaches Chromecasts / Google TV / Cast TVs (Google Cast), almost every
 * other smart TV, Roku, Xbox, Windows and speaker (DLNA), and hands off to the
 * system for Miracast screen mirroring (laptops, Fire TV, wireless displays)
 * and for Bluetooth audio (cars, speakers, headphones).
 */
@Composable
fun CastHost(viewModel: VideoPlayerViewModel) {
    val context = LocalContext.current
    val video by viewModel.currentVideo.collectAsState()
    val current by viewModel.currentQuality.collectAsState()
    val qualities by viewModel.availableQualities.collectAsState()
    val castSource = remember(current, qualities) { pickCastSource(current, qualities, false) }
    val dlnaSource = remember(current, qualities) { pickCastSource(current, qualities, true) }
    val session = CastManager.session
    val dlna = DlnaManager.connected
    val external = ExternalDisplay.activeName
    var externalPlaying by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        CastManager.init(context)
        CastPrefs.load(context)
    }
    var started by remember { mutableStateOf(false) }
    var outputs by remember { mutableStateOf<LocalOutputs?>(null) }
    LaunchedEffect(CastManager.showPicker) {
        if (!CastManager.showPicker) {
            started = false
            outputs = null
        }
    }

    DisposableEffect(viewModel) {
        val resume: (Long) -> Unit = { position -> viewModel.seekTo(position) }
        CastManager.onEnded = resume
        DlnaManager.onEnded = resume
        onDispose {
            CastManager.onEnded = null
            DlnaManager.onEnded = null
        }
    }

    // Google Cast: send the video when connected, and again for each new video.
    var castLoadedKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(session, video?.videoId, castSource?.url) {
        val v = video
        if (session == null || v == null) {
            castLoadedKey = null
            return@LaunchedEffect
        }
        if (castSource == null) {
            CastManager.message = "No castable stream found for this video yet."
            return@LaunchedEffect
        }
        if (castLoadedKey == v.videoId) return@LaunchedEffect
        val start = if (castLoadedKey == null) viewModel.positionMs.value else 0L
        if (CastManager.load(castSource.url, castSource.contentType, v.title, v.thumbnailUrl, start, current?.isLive == true)) {
            castLoadedKey = v.videoId
            viewModel.pause()
        }
    }

    // DLNA: same, for a TV / laptop / speaker connected over UPnP.
    var dlnaLoadedKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(dlna?.id, video?.videoId, dlnaSource?.url) {
        val v = video
        if (dlna == null || v == null) {
            dlnaLoadedKey = null
            return@LaunchedEffect
        }
        if (dlnaSource == null) {
            DlnaManager.message = "No castable stream found for this video yet."
            return@LaunchedEffect
        }
        if (dlnaLoadedKey == v.videoId) return@LaunchedEffect
        val start = if (dlnaLoadedKey == null) viewModel.positionMs.value else 0L
        DlnaManager.load(dlnaSource.url, dlnaSource.contentType, v.title, start)
        dlnaLoadedKey = v.videoId
        viewModel.pause()
    }

    if (!CastManager.showPicker) return
    val mode = CastPrefs.mode
    val enabled = CastPrefs.enabled
    val wifiScan = started && enabled && (mode == CastMode.AUTO || mode == CastMode.WIFI)
    DisposableEffect(wifiScan) {
        if (wifiScan) {
            CastManager.startDiscovery()
            DlnaManager.startScan(context)
        }
        onDispose {
            CastManager.stopDiscovery()
            DlnaManager.stopScan()
        }
    }

    val connected = session != null || dlna != null || external != null
    val deviceName = if (session != null) CastManager.deviceName else dlna?.name ?: external
    val playing = when {
        session != null -> CastManager.remotePlaying
        dlna != null -> DlnaManager.playing
        else -> externalPlaying
    }
    val message = CastManager.message ?: DlnaManager.message

    fun start() {
        started = true
        outputs = detectOutputs(context)
    }

    AlertDialog(
        onDismissRequest = { CastManager.showPicker = false },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (connected) Icons.Rounded.CastConnected else Icons.Rounded.Cast, null)
                Spacer(Modifier.size(12.dp))
                Text(if (connected) "Casting" else "Cast", modifier = Modifier.weight(1f))
                Switch(
                    checked = enabled,
                    onCheckedChange = { on ->
                        CastPrefs.setEnabled(context, on)
                        if (!on) {
                            if (session != null) CastManager.disconnect()
                            if (dlna != null) DlnaManager.disconnect()
                            if (external != null) ExternalDisplay.stop()
                            started = false
                        }
                    }
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!enabled) {
                    Text("Cast is off. Switch it on to send videos to a TV, speaker or screen.")
                } else if (connected) {
                    Text(
                        "Playing on ${deviceName ?: "your device"}",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            when {
                                session != null -> CastManager.seekBy(-10_000L)
                                dlna != null -> DlnaManager.seekBy(-10_000L)
                                else -> viewModel.exoPlayer?.let { it.seekTo((it.currentPosition - 10_000L).coerceAtLeast(0L)) }
                            }
                        }) { Icon(Icons.Rounded.Replay10, "Back 10 seconds", modifier = Modifier.size(32.dp)) }
                        IconButton(onClick = {
                            when {
                                session != null -> CastManager.togglePlay()
                                dlna != null -> DlnaManager.togglePlay()
                                else -> viewModel.exoPlayer?.let {
                                    it.playWhenReady = !it.playWhenReady
                                    externalPlaying = it.playWhenReady
                                }
                            }
                        }) {
                            Icon(
                                if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                "Play or pause", modifier = Modifier.size(40.dp)
                            )
                        }
                        IconButton(onClick = {
                            when {
                                session != null -> CastManager.seekBy(10_000L)
                                dlna != null -> DlnaManager.seekBy(10_000L)
                                else -> viewModel.exoPlayer?.let { it.seekTo(it.currentPosition + 10_000L) }
                            }
                        }) { Icon(Icons.Rounded.Forward10, "Forward 10 seconds", modifier = Modifier.size(32.dp)) }
                    }
                } else {
                    Text("Connection type", style = MaterialTheme.typography.labelLarge)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CastMode.values().forEach { m ->
                            FilterChip(
                                selected = m == mode,
                                onClick = {
                                    CastPrefs.setMode(context, m)
                                    started = false
                                    outputs = null
                                },
                                label = { Text(m.label) }
                            )
                        }
                    }
                    Text(mode.hint, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)

                    if (!started) {
                        Button(
                            onClick = { start() },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                        ) { Text("Start casting") }
                    } else {
                        val found = outputs
                        val showWifi = mode == CastMode.AUTO || mode == CastMode.WIFI
                        val showBt = mode == CastMode.AUTO || mode == CastMode.BLUETOOTH
                        val showHdmi = mode == CastMode.AUTO || mode == CastMode.HDMI || mode == CastMode.USB
                        val showUsb = mode == CastMode.AUTO || mode == CastMode.USB

                        if (showWifi) {
                            CastManager.devices.forEach { route ->
                                CastRow(Icons.Rounded.Cast, route.name, "Chromecast / Google TV / Cast TV") {
                                    CastManager.connect(route)
                                }
                            }
                            DlnaManager.devices.forEach { device ->
                                CastRow(Icons.Rounded.Tv, device.name, "TV / laptop / speaker (DLNA)") {
                                    DlnaManager.connect(device)
                                }
                            }
                            if (CastManager.devices.isEmpty() && DlnaManager.devices.isEmpty()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                                    if (DlnaManager.scanning) {
                                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.size(12.dp))
                                        Text("Looking for devices on your Wi-Fi...")
                                    } else {
                                        Text("No devices found on this Wi-Fi.")
                                    }
                                }
                                Text(
                                    "Keep the phone and the TV / laptop on the same Wi-Fi, and switch on the device's media or cast receiver.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            if (!CastManager.available) {
                                Text(
                                    "Google Cast needs Google Play services, which this phone does not have. DLNA devices still work.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            CastRow(
                                Icons.Rounded.ScreenShare, "Mirror the screen",
                                "Miracast / Smart View: laptops, Fire TV, wireless displays"
                            ) {
                                CastManager.showPicker = false
                                openSystem(context, Settings.ACTION_CAST_SETTINGS, "android.settings.WIFI_DISPLAY_SETTINGS")
                            }
                        }

                        if (showBt) {
                            val list = found?.bluetooth.orEmpty()
                            if (list.isEmpty()) {
                                CastRow(
                                    Icons.Rounded.Bluetooth, "Pair a Bluetooth device",
                                    "No Bluetooth audio connected. Tap to open Bluetooth settings."
                                ) {
                                    CastManager.showPicker = false
                                    openSystem(context, Settings.ACTION_BLUETOOTH_SETTINGS)
                                }
                            } else {
                                list.forEach { name ->
                                    CastRow(Icons.Rounded.Bluetooth, name, "Connected. The sound is playing on it.") {}
                                }
                            }
                        }

                        if (showHdmi) {
                            val displays = found?.displays.orEmpty()
                            val hdmiAudio = found?.hdmiAudio.orEmpty()
                            if (displays.isEmpty() && hdmiAudio.isEmpty()) {
                                CastRow(
                                    Icons.Rounded.Tv, "Wired screen (HDMI)",
                                    "None detected. Plug in a USB-C to HDMI cable, then tap to check again."
                                ) { outputs = detectOutputs(context) }
                            } else {
                                displays.forEach { name ->
                                    CastRow(
                                        Icons.Rounded.Tv, name,
                                        "Wired screen found. Tap to play the video and sound on it."
                                    ) {
                                        val player = viewModel.exoPlayer
                                        if (player != null && ExternalDisplay.start(context, player)) {
                                            externalPlaying = player.playWhenReady
                                            CastManager.message = null
                                        } else {
                                            CastManager.message = "Could not start the wired screen."
                                        }
                                    }
                                }
                                if (displays.isEmpty()) {
                                    hdmiAudio.forEach { name ->
                                        CastRow(Icons.Rounded.Tv, name, "HDMI audio connected. The sound is playing on it.") {}
                                    }
                                }
                            }
                        }

                        if (showUsb) {
                            val usb = found?.usbAudio.orEmpty()
                            if (usb.isEmpty()) {
                                CastRow(
                                    Icons.Rounded.Usb, "USB cable",
                                    "No USB audio or display found. For a car, plug in the cable and start Android Auto. Tap to check again."
                                ) { outputs = detectOutputs(context) }
                            } else {
                                usb.forEach { name ->
                                    CastRow(Icons.Rounded.Usb, name, "USB audio connected. The sound is playing on it.") {}
                                }
                            }
                        }

                        if (showWifi && !DlnaManager.scanning) {
                            TextButton(onClick = {
                                DlnaManager.startScan(context)
                                CastManager.stopDiscovery()
                                CastManager.startDiscovery()
                                outputs = detectOutputs(context)
                            }) { Text("Search again") }
                        } else {
                            TextButton(onClick = { outputs = detectOutputs(context) }) { Text("Check again") }
                        }
                    }
                }
                message?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (connected) {
                TextButton(onClick = {
                    if (session != null) CastManager.disconnect()
                    if (dlna != null) DlnaManager.disconnect()
                    if (external != null) ExternalDisplay.stop()
                    CastManager.showPicker = false
                }) { Text("Disconnect") }
            } else {
                TextButton(onClick = { CastManager.showPicker = false }) { Text("Close") }
            }
        },
        dismissButton = {
            if (connected) {
                TextButton(onClick = { CastManager.showPicker = false }) { Text("Close") }
            }
        }
    )
}
