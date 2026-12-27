package com.jodx.videomusic.ui.downloads

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jodx.videomusic.data.DownloadMediaType
import com.jodx.videomusic.data.DownloadProgress
import com.jodx.videomusic.data.DownloadRepository
import com.jodx.videomusic.data.DownloadStatus
import com.jodx.videomusic.data.DownloadStreamView
import com.jodx.videomusic.data.DownloadRangeStat

private fun fmtSize(bytes: Long): String {
    val b = bytes.coerceAtLeast(0L).toDouble()
    return when {
        b >= 1024.0 * 1024 * 1024 -> "%.1f GB".format(b / (1024.0 * 1024 * 1024))
        b >= 1024.0 * 1024 * 10 -> "%.0f MB".format(b / (1024.0 * 1024))
        b >= 1024.0 * 1024 -> "%.1f MB".format(b / (1024.0 * 1024))
        b >= 1024.0 -> "%.0f KB".format(b / 1024.0)
        else -> "%.0f B".format(b)
    }
}

private fun speed(bps: Long): String = fmtSize(bps) + "/s"

private const val GRID_COLUMNS = 20

/**
 * v1.58: long-press popup in the "Connections" style - a grid of small boxes
 * over the whole file (filled = done, outlined = a thread is on it right now)
 * and one line per thread: "1   2.6 MB · 166 MB left        127 KB/s".
 */
@Composable
fun DownloadThreadsDialog(
    item: DownloadProgress,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val repo = DownloadRepository.getInstance(LocalContext.current)
    val allViews by repo.threadStats.collectAsState()
    val liveItems by repo.downloadProgress.collectAsState()
    val current = liveItems[item.songId] ?: item
    val merged = mergeStreams(allViews[item.songId].orEmpty().values.toList())
    val paused = current.status == DownloadStatus.PAUSED
    val shape = RoundedCornerShape(32.dp)
    val dim = Color.White.copy(alpha = 0.6f)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 760.dp),
            shape = shape,
            color = Color(0xFF151517),
            contentColor = Color.White,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f))
        ) {
            LazyColumn(modifier = Modifier.padding(16.dp)) {
                // Header: poster, title, bar, size and speed.
                item {
                    Row {
                        AsyncImage(
                            model = current.request.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(62.dp).height(84.dp).clip(RoundedCornerShape(14.dp))
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.Top) {
                                Text(
                                    current.request.title, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    when {
                                        paused -> "Paused"
                                        current.finishing -> "Finishing"
                                        else -> "Downloading"
                                    },
                                    fontSize = 12.sp, color = dim
                                )
                            }
                            Text(
                                if (current.request.type == DownloadMediaType.MUSIC) "Song" else "Video",
                                fontSize = 13.sp, color = dim
                            )
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { current.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(6.dp),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.12f),
                                gapSize = 0.dp,
                                drawStopIndicator = {}
                            )
                            Spacer(Modifier.height(6.dp))
                            Row {
                                Text(
                                    "${fmtSize(current.bytesDownloaded)} / ${fmtSize(current.totalBytes)}",
                                    fontSize = 12.sp, color = dim, modifier = Modifier.weight(1f)
                                )
                                Text(speed(current.speedBytesPerSec), fontSize = 12.sp, color = dim)
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }

                if (merged == null) {
                    item {
                        Text(
                            if (current.finishing) "All connections are done. Finishing up the file…"
                            else "Single connection or still starting. Connections show up once a multi-thread transfer begins.",
                            fontSize = 13.sp, color = dim, modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }
                } else {
                    // v1.59: one box for the whole download (video + audio together).
                    item(key = "head") {
                        Row(Modifier.padding(horizontal = 4.dp)) {
                            Text("Connections", fontSize = 13.sp, color = dim, modifier = Modifier.weight(1f))
                            Text(
                                "${merged.ranges.count { it.active }} active · limit ${merged.limit}",
                                fontSize = 13.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        ConnectionGrid(merged)
                        Spacer(Modifier.height(14.dp))
                    }
                    // Finished ranges are gone from the list, so numbers drop off as they end.
                    items(merged.ranges.size) { index ->
                        RangeLine(index + 1, merged.ranges[index], dim)
                    }
                    item(key = "gap") { Spacer(Modifier.height(14.dp)) }
                }

                // Pause and Cancel, like the reference.
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { if (paused) onResume(item.songId) else onPause(item.songId) }) {
                            Icon(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (paused) "Resume" else "Pause", color = Color.White)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { onCancel(item.songId); onDismiss() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3141B), contentColor = Color.White),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.Close, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel")
                        }
                    }
                }
            }
        }
    }
}

/** Small square boxes over the file: solid = done, outline = active thread, partial fill from the bottom. */
@Composable
private fun ConnectionGrid(view: DownloadStreamView) {
    val n = view.cells.size
    if (n == 0) return
    val rows = (n + GRID_COLUMNS - 1) / GRID_COLUMNS
    Box(Modifier.fillMaxWidth().aspectRatio(GRID_COLUMNS.toFloat() / rows)) {
        Canvas(Modifier.fillMaxWidth().aspectRatio(GRID_COLUMNS.toFloat() / rows)) {
            val cell = this.size.width / GRID_COLUMNS
            val gap = cell * 0.16f
            val box = cell - gap
            val r = CornerRadius(box * 0.16f)
            val empty = Color.White.copy(alpha = 0.13f)
            for (i in 0 until n) {
                val x = (i % GRID_COLUMNS) * cell + gap / 2
                val y = (i / GRID_COLUMNS) * cell + gap / 2
                val f = view.cells[i]
                val active = view.activeCells.getOrElse(i) { false }
                if (f >= 0.999f) {
                    drawRoundRect(Color.White, Offset(x, y), Size(box, box), r)
                    continue
                }
                drawRoundRect(empty, Offset(x, y), Size(box, box), r)
                if (f > 0f) {
                    val h = box * f
                    drawRoundRect(
                        if (active) Color.White else Color.White.copy(alpha = 0.55f),
                        Offset(x, y + box - h), Size(box, h), r
                    )
                }
                if (active) {
                    drawRoundRect(Color.White, Offset(x, y), Size(box, box), r, style = Stroke(width = box * 0.1f))
                }
            }
        }
    }
}

@Composable
private fun RangeLine(number: Int, r: DownloadRangeStat, dim: Color) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("$number", fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.width(30.dp))
        Text(
            "${fmtSize(r.pos)} · ${fmtSize(r.left)} left",
            fontSize = 13.sp, color = dim, modifier = Modifier.weight(1f), maxLines = 1
        )
        Text(speed(r.speedBps), fontSize = 13.sp)
    }
}

/**
 * Joins the streams of one download (video and audio run side by side) into a
 * single file map: audio is laid after video, so there is one grid and one list.
 */
private fun mergeStreams(views: List<DownloadStreamView>): DownloadStreamView? {
    if (views.isEmpty()) return null
    if (views.size == 1) return views[0]
    val order = listOf("video", "muxed", "music", "audio")
    val sorted = views.sortedBy { order.indexOf(it.role).let { i -> if (i < 0) 99 else i } }
    val total = sorted.sumOf { it.totalBytes }.coerceAtLeast(1L)
    val ranges = ArrayList<DownloadRangeStat>()
    var offset = 0L
    for (v in sorted) {
        v.ranges.forEach { ranges += it.copy(pos = it.pos + offset) }
        offset += v.totalBytes
    }
    val cellCount = 120
    val cellBytes = total.toDouble() / cellCount
    val cells = ArrayList<Float>(cellCount)
    val active = ArrayList<Boolean>(cellCount)
    for (c in 0 until cellCount) {
        val cs = c * cellBytes
        val ce = (c + 1) * cellBytes
        var got = 0.0
        var start = 0.0
        for (v in sorted) {
            val vEnd = start + v.totalBytes
            val n = v.cells.size
            if (n > 0 && ce > start && cs < vEnd) {
                val vc = v.totalBytes.toDouble() / n
                for (k in 0 until n) {
                    val ks = start + k * vc
                    val ke = ks + vc
                    val ov = minOf(ce, ke) - maxOf(cs, ks)
                    if (ov > 0) got += ov * v.cells[k]
                }
            }
            start = vEnd
        }
        cells += (got / (ce - cs)).toFloat().coerceIn(0f, 1f)
        active += ranges.any { it.active && it.pos >= cs && it.pos < ce }
    }
    return DownloadStreamView("all", ranges.sortedBy { it.pos }, cells, active, sorted.sumOf { it.limit }, total)
}
