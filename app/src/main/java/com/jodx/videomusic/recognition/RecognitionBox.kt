package com.jodx.videomusic.recognition

import coil.compose.AsyncImage
import android.Manifest
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.ui.player.PlayerViewModel
import com.jodx.videomusic.ui.player.SongPlaylistPicker
import android.content.pm.PackageManager
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.jodx.videomusic.R
import java.util.Date
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Phase { Ready, Listening, Processing, Found, NoMatch, Error }

/** One box for the whole flow: listening, processing, result and history. */
@Composable
fun RecognitionBox(
    onDismiss: () -> Unit,
    onSearch: (String) -> Unit,
    findSong: suspend (String) -> List<Song>,
    onPlaySong: (Song) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(Phase.Ready) }
    var song by remember { mutableStateOf<RecognizedSong?>(null) }
    var error by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var level by remember { mutableFloatStateOf(0f) }
    var showHistory by remember { mutableStateOf(false) }

    fun listen() {
        job?.cancel()
        song = null
        level = 0f
        phase = Phase.Listening
        job = scope.launch {
            SongRecognizer.listenAndRecognize(
                onLevel = { level = it },
                onProcessing = { phase = Phase.Processing },
            ).onSuccess {
                song = it
                RecognitionHistory.add(context, it)
                phase = Phase.Found
            }.onFailure {
                if (it is CancellationException) return@onFailure
                error = it.message ?: context.getString(R.string.recog_error_generic)
                phase = if (it is NoMatchException) Phase.NoMatch else Phase.Error
            }
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            listen()
        } else {
            error = context.getString(R.string.recog_permission_needed)
            phase = Phase.Error
        }
    }

    fun start() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) listen() else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(Unit) { start() }

    Dialog(onDismissRequest = { if (showHistory) showHistory = false else onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().height(580.dp),
        ) {
            if (showHistory) {
                HistoryPane(onBack = { showHistory = false }, onPick = onSearch)
                return@Surface
            }
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.recog_close))
                    }
                    IconButton(onClick = {
                        job?.cancel()
                        if (phase == Phase.Listening || phase == Phase.Processing) phase = Phase.Ready
                        showHistory = true
                    }) {
                        Icon(Icons.Rounded.History, stringResource(R.string.recog_history_title))
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                ) {
                    val found = song
                    when {
                        phase == Phase.Found && found != null ->
                            Result(
                                found,
                                findSong = findSong,
                                onPlaySong = onPlaySong,
                                onSearch = { onSearch(found.searchQuery) },
                                onAgain = ::start,
                                onClose = onDismiss,
                            )

                        phase == Phase.Listening -> {
                            var seconds by remember { mutableIntStateOf(0) }
                            LaunchedEffect(Unit) {
                                while (seconds < 12) {
                                    delay(1000)
                                    seconds++
                                }
                            }
                            Text(stringResource(R.string.recog_listening_title), style = MaterialTheme.typography.headlineSmall)
                            Text("0:" + seconds.toString().padStart(2, '0'))
                            Blob(Icons.Rounded.Mic, level)
                            Waveform { level }
                            Text(stringResource(R.string.recog_hold_near), style = MaterialTheme.typography.bodyMedium)
                            FilledTonalButton(onClick = { job?.cancel(); onDismiss() }) {
                                Text(stringResource(R.string.recog_cancel))
                            }
                        }

                        phase == Phase.Processing -> {
                            Blob(Icons.Rounded.MusicNote, 0.3f)
                            Text(stringResource(R.string.recog_processing))
                        }

                        else -> {
                            val title = when (phase) {
                                Phase.NoMatch -> R.string.recog_no_match_title
                                Phase.Error -> R.string.recog_error_title
                                else -> R.string.recog_button_desc
                            }
                            Text(stringResource(title), style = MaterialTheme.typography.headlineSmall)
                            Blob(Icons.Rounded.Mic, 0f, onClick = ::start)
                            if (phase == Phase.NoMatch) {
                                Text(stringResource(R.string.recog_no_match_body), textAlign = TextAlign.Center)
                            }
                            if (phase == Phase.Error) Text(error, textAlign = TextAlign.Center)
                            Button(onClick = ::start) { Text(stringResource(R.string.recog_retry)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Blob(icon: ImageVector, level: Float, onClick: (() -> Unit)? = null) {
    val angle by rememberInfiniteTransition(label = "blob").animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3000, easing = LinearEasing)),
        label = "angle",
    )
    val outer = MaterialTheme.colorScheme.primary
    val inner = MaterialTheme.colorScheme.primaryContainer
    val tint = MaterialTheme.colorScheme.onPrimaryContainer
    Box(
        Modifier.size(180.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2f * 0.85f
            val wobble = 0.04f + 0.08f * level
            val path = Path()
            for (i in 0..72) {
                val t = (i / 72.0 * 2 * PI).toFloat()
                val r = base * (1f + wobble * sin(3 * t + angle) + 0.03f * cos(2 * t - angle))
                val x = center.x + r * cos(t)
                val y = center.y + r * sin(t)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, outer)
            drawCircle(inner, base * 0.62f)
        }
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(40.dp))
    }
}

/** Scrolling bars drawn from the real microphone level. */
@Composable
private fun Waveform(level: () -> Float) {
    val bars = remember { mutableStateListOf<Float>().apply { repeat(28) { add(0f) } } }
    LaunchedEffect(Unit) {
        while (true) {
            bars.removeAt(0)
            bars.add(level())
            delay(70)
        }
    }
    val color: Color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(40.dp)) {
        val step = size.width / bars.size
        bars.forEachIndexed { i, v ->
            val h = size.height * (0.15f + 0.85f * v)
            drawRoundRect(
                color,
                topLeft = Offset(i * step + step * 0.2f, (size.height - h) / 2f),
                size = Size(step * 0.6f, h),
                cornerRadius = CornerRadius(step),
            )
        }
    }
}

@Composable
private fun Result(
    song: RecognizedSong,
    findSong: suspend (String) -> List<Song>,
    onPlaySong: (Song) -> Unit,
    onSearch: () -> Unit,
    onAgain: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    // The activity's player view model: the same one the rest of the app uses.
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ComponentActivity>()
            .first()
    }
    val player: PlayerViewModel = viewModel(viewModelStoreOwner = activity) {
        PlayerViewModel(context.applicationContext)
    }
    val liked by player.likedSongIds.collectAsState()
    var match by remember(song) { mutableStateOf<Song?>(null) }
    var searching by remember(song) { mutableStateOf(true) }
    var picking by remember(song) { mutableStateOf(false) }
    LaunchedEffect(song) {
        match = findSong(song.searchQuery).firstOrNull()
        searching = false
    }

    AssistChip(onClick = {}, label = { Text(stringResource(R.string.recog_match_found)) })
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onSearch),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Cover(song.coverUrl, 150)
        Text(song.title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Text(song.artist, textAlign = TextAlign.Center)
        if (song.album.isNotBlank()) Text(song.album, style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(R.string.recog_tap_to_search),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val found = match
        Button(
            onClick = {
                found?.let {
                    onPlaySong(it)
                    onClose()
                }
            },
            enabled = found != null,
            modifier = Modifier.weight(1f),
        ) {
            if (searching) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Text(stringResource(R.string.recog_search_in_app))
            }
        }
        val isLiked = found != null && found.id in liked
        FilledTonalIconButton(onClick = { found?.let { player.toggleLike(it) } }, enabled = found != null) {
            Icon(
                if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                stringResource(R.string.recog_like),
            )
        }
        FilledTonalIconButton(onClick = { picking = true }, enabled = found != null) {
            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, stringResource(R.string.recog_add_playlist))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onAgain, modifier = Modifier.weight(1f)) {
            Icon(Icons.Rounded.Mic, contentDescription = null)
            Text(stringResource(R.string.recog_retry))
        }
        FilledTonalIconButton(onClick = onClose) {
            Icon(Icons.Rounded.Close, stringResource(R.string.recog_close))
        }
    }
    val target = match
    if (picking && target != null) {
        SongPlaylistPicker(song = target, viewModel = player, onDismiss = { picking = false })
    }
}

@Composable
private fun Cover(url: String?, sizeDp: Int) {
    val modifier = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(16.dp))
    if (url != null) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        Icon(Icons.Rounded.MusicNote, contentDescription = null, modifier = modifier)
    }
}

@Composable
private fun HistoryPane(onBack: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    var history by remember { mutableStateOf(RecognitionHistory.load(context)) }
    var filter by remember { mutableStateOf("") }
    var confirmAll by remember { mutableStateOf(false) }

    fun update(list: List<RecognitionEntry>) {
        history = list
        RecognitionHistory.save(context, list)
    }

    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.recog_back))
            }
            Text(
                stringResource(R.string.recog_history_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (history.isNotEmpty()) {
                IconButton(onClick = {
                    if (confirmAll) update(emptyList())
                    confirmAll = !confirmAll
                }) {
                    Icon(
                        Icons.Rounded.Delete,
                        stringResource(R.string.recog_delete_all),
                        tint = if (confirmAll) MaterialTheme.colorScheme.error else LocalContentColor.current,
                    )
                }
            }
        }
        if (confirmAll) {
            Text(stringResource(R.string.recog_tap_again), color = MaterialTheme.colorScheme.error)
        }
        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            placeholder = { Text(stringResource(R.string.recog_search_songs)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        val shown = history.filter {
            it.song.title.contains(filter, true) || it.song.artist.contains(filter, true)
        }
        if (shown.isEmpty()) {
            Text(stringResource(R.string.recog_history_empty), modifier = Modifier.padding(16.dp))
        }
        val groups = shown.groupBy {
            when {
                DateUtils.isToday(it.time) -> R.string.recog_today
                System.currentTimeMillis() - it.time < 7 * DateUtils.DAY_IN_MILLIS -> R.string.recog_last_week
                else -> R.string.recog_older
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            groups.forEach { (label, entries) ->
                item {
                    Text(
                        stringResource(label),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(entries) { entry ->
                    Surface(
                        onClick = { onPick(entry.song.searchQuery) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Cover(entry.song.coverUrl, 52)
                            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                Text(entry.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    entry.song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    DateFormat.getTimeFormat(context).format(Date(entry.time)),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            IconButton(onClick = { update(history - entry) }) {
                                Icon(Icons.Rounded.Delete, stringResource(R.string.recog_delete))
                            }
                        }
                    }
                }
            }
        }
    }
}
