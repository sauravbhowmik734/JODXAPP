package com.jodx.videomusic.ui.video

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Optional thin strip at the very bottom of the video: "elapsed / -remaining"
 * on the left, battery % and the clock on the right. Switched on from the
 * playback settings (next to quality), remembered, and applies to every video.
 */
object VideoStatusStrip {
    var enabled by mutableStateOf(false)
        private set
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        enabled = context.applicationContext
            .getSharedPreferences("jodx_video_strip", Context.MODE_PRIVATE)
            .getBoolean("enabled", false)
    }

    fun set(context: Context, value: Boolean) {
        enabled = value
        context.applicationContext
            .getSharedPreferences("jodx_video_strip", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", value).apply()
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%02d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}

@Composable
internal fun VideoStatusStripBar(
    positionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    VideoStatusStrip.load(context)
    if (!VideoStatusStrip.enabled) return
    var battery by remember { mutableStateOf(-1) }
    var time by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        while (true) {
            val i: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
            time = fmt.format(Date())
            delay(15_000L)
        }
    }
    val style = TextStyle(
        color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp,
        shadow = Shadow(Color.Black, blurRadius = 4f)
    )
    val left = if (durationMs > 0) "${clock(positionMs)} / -${clock(durationMs - positionMs)}" else clock(positionMs)
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(left, style = style, maxLines = 1)
        Text((if (battery >= 0) "$battery%   " else "") + time, style = style, maxLines = 1)
    }
}
