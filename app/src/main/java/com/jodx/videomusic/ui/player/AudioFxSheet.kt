package com.jodx.videomusic.ui.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.service.AudioFx
import com.jodx.videomusic.service.FxParam
import com.jodx.videomusic.service.SpatialAudio
import com.jodx.videomusic.service.SpatialMode

private val categories = listOf("Spatial", "Room", "Creative", "Equalizer", "Tone")

/** A 3-dot menu row; shown only while external audio effects are on. */
@Composable
internal fun AudioFxEntry(trackId: String?, video: Boolean = false) {
    val context = LocalContext.current
    remember(context) { AudioFx.init(context) }
    val enabled by AudioFx.enabled.collectAsState()
    var open by remember { mutableStateOf(false) }
    if (enabled) {
        OptionRow(
            icon = Icons.Rounded.GraphicEq,
            title = "Audio effects & Equalizer",
            subtitle = "Spatial, reverb, bass, EQ and more",
            onClick = { open = true },
        )
    }
    if (open) AudioFxSheet(trackId, video) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AudioFxSheet(trackId: String?, video: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    remember(context) { AudioFx.init(context); SpatialAudio.init(context) }
    val enabled by AudioFx.enabled.collectAsState()
    val allLoud by AudioFx.allLoud.collectAsState()
    val useAll by AudioFx.useForAll.collectAsState()
    val values by AudioFx.values.collectAsState()
    val bands by AudioFx.bands.collectAsState()
    var category by remember { mutableIntStateOf(0) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            FxSwitch("External audio effects", enabled) { AudioFx.setEnabled(it) }
            if (enabled) {
                FxSwitch("All loud", allLoud) { AudioFx.setAllLoud(it) }
                if (!video) FxSwitch("Use on all music", useAll) { AudioFx.setUseForAll(it) }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEachIndexed { i, name ->
                        FilterChip(selected = category == i, onClick = { category = i }, label = { Text(name) })
                    }
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())
                ) {
                    @Composable
                    fun fx(vararg params: FxParam) = params.forEach { p ->
                        val v = values[p] ?: p.default
                        when {
                            p.toggle -> FxSwitch(p.label, v > 0.5f) { AudioFx.set(p, if (it) 1f else 0f) }
                            p == FxParam.SPEED -> FxSlider(
                                p.label, "%.2fx".format(v), v, AudioFx.MIN_SPEED..AudioFx.MAX_SPEED
                            ) { AudioFx.set(p, it) }
                            else -> FxSlider(p.label, "${(v * 100).toInt()}%", v, 0f..1f) { AudioFx.set(p, it) }
                        }
                    }
                    when (category) {
                        0 -> {
                            if (!video) SpatialChips(trackId)
                            fx(FxParam.WIDE, FxParam.SURROUND)
                        }
                        1 -> fx(FxParam.REVERB, FxParam.HALL, FxParam.ECHO)
                        2 -> {
                            if (!video) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AssistChip(onClick = { AudioFx.slowedReverb() }, label = { Text("Slowed + Reverb") })
                                    AssistChip(onClick = { AudioFx.set(FxParam.SPEED, 1.25f) }, label = { Text("Nightcore") })
                                }
                                fx(FxParam.SPEED)
                            }
                            fx(FxParam.KARAOKE, FxParam.LOFI, FxParam.UNDERWATER, FxParam.RADIO, FxParam.MONO)
                        }
                        3 -> {
                            Row(
                                Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AudioFx.presets.forEach { (name, db) ->
                                    FilterChip(
                                        selected = bands == db.toList(),
                                        onClick = { AudioFx.setPreset(db) },
                                        label = { Text(name) },
                                    )
                                }
                            }
                            AudioFx.BAND_HZ.forEachIndexed { i, hz ->
                                FxSlider(
                                    if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz",
                                    "%+.0f dB".format(bands[i]), bands[i], -12f..12f,
                                ) { AudioFx.setBand(i, it) }
                            }
                        }
                        else -> fx(FxParam.BASS, FxParam.TREBLE, FxParam.LOUDNESS)
                    }
                }
                TextButton(onClick = {
                    AudioFx.reset()
                    if (!video) SpatialAudio.selectMode(SpatialMode.NORMAL, trackId)
                }) { Text("Reset all") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SpatialChips(trackId: String?) {
    val mode by SpatialAudio.mode.collectAsState()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(SpatialMode.NORMAL to "Normal", SpatialMode.EIGHT_D to "8D", SpatialMode.THREE_SIXTY to "360°")
            .forEach { (m, name) ->
                FilterChip(selected = mode == m, onClick = { SpatialAudio.selectMode(m, trackId) }, label = { Text(name) })
            }
    }
}

@Composable
private fun FxSwitch(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun FxSlider(
    label: String,
    shown: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(shown, style = MaterialTheme.typography.labelMedium)
    }
    Slider(value = value, onValueChange = onChange, valueRange = range)
}
