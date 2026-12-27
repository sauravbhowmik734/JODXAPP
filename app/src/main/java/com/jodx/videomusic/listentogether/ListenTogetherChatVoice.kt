package com.jodx.videomusic.listentogether

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

const val MAX_VOICE_MS = 60_000L

class PreparedVoice(val bytes: ByteArray, val durationMs: Long)

/** Records a small AAC voice note (about 4 KB per second). */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var begin = 0L

    fun start(): Boolean {
        stop(false)
        return runCatching {
            val f = File(context.cacheDir, "voice_rec.m4a").also { it.delete() }
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setMaxDuration(MAX_VOICE_MS.toInt())
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            recorder = r; file = f; begin = android.os.SystemClock.elapsedRealtime()
        }.onFailure { recorder?.release(); recorder = null }.isSuccess
    }

    /** Stops recording; returns the note when [keep] is true and it is not too short. */
    fun stop(keep: Boolean): PreparedVoice? {
        val r = recorder ?: return null
        recorder = null
        val ms = android.os.SystemClock.elapsedRealtime() - begin
        val stopped = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        val f = file
        file = null
        val note = if (keep && stopped && ms >= 700 && f != null) {
            runCatching { PreparedVoice(f.readBytes(), minOf(ms, MAX_VOICE_MS)) }.getOrNull()
        } else null
        f?.delete()
        return note
    }
}

/** One voice note plays at a time; starting another stops the first. */
object VoicePlayer {
    val playingId = MutableStateFlow<String?>(null)
    private var player: MediaPlayer? = null
    private var file: File? = null
    val speed = MutableStateFlow(1f)

    fun nextSpeed() {
        speed.value = when (speed.value) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        player?.let { applySpeed(it) }
    }

    private fun applySpeed(p: MediaPlayer) {
        runCatching { p.playbackParams = p.playbackParams.setSpeed(speed.value) }
    }

    fun position(): Int = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)

    fun toggle(context: Context, id: String, bytes: ByteArray) {
        val wasPlaying = playingId.value == id
        stop()
        if (wasPlaying) return
        runCatching {
            val f = File(context.cacheDir, "voice_play.m4a").also { it.writeBytes(bytes) }
            val p = MediaPlayer()
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
            applySpeed(p)
            player = p; file = f; playingId.value = id
        }.onFailure { stop() }
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        file?.delete()
        file = null
        playingId.value = null
    }
}

@Composable
internal fun VoiceBubble(voice: ChatVoice, data: ByteArray?) {
    val context = LocalContext.current
    val playing by VoicePlayer.playingId.collectAsState()
    val active = playing == voice.id
    var position by remember { mutableIntStateOf(0) }
    LaunchedEffect(active) {
        position = 0
        while (active) { position = VoicePlayer.position(); delay(150) }
    }
    Surface(Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(20.dp)), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.width(260.dp).padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (data == null) CircularProgressIndicator(Modifier.padding(10.dp).size(24.dp), strokeWidth = 2.dp)
            else IconButton({ VoicePlayer.toggle(context, voice.id, data) }) {
                Icon(if (active) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (active) "Pause" else "Play")
            }
            Column(Modifier.weight(1f)) {
                LinearProgressIndicator(
                    progress = if (active && voice.durationMs > 0) (position / voice.durationMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    modifier = Modifier.fillMaxWidth(),
                )
                val shown = if (active) position.toLong() else voice.durationMs
                Text("%d:%02d".format(shown / 60000, shown / 1000 % 60), style = MaterialTheme.typography.labelSmall)
            }
            val speed by VoicePlayer.speed.collectAsState()
            androidx.compose.material3.TextButton({ VoicePlayer.nextSpeed() }) {
                Text(if (speed == 1.5f) "1.5x" else "${speed.toInt()}x")
            }
        }
    }
}
