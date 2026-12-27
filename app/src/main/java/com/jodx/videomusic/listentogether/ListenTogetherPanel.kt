package com.jodx.videomusic.listentogether

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.LyricsRepository
import com.jodx.videomusic.data.LyricsResult
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.SongSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Host: what to do with a song someone suggested. */
@Composable
internal fun SongActionDialog(track: TrackInfo, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Play this song") },
        text = { SongRow(track) },
        confirmButton = { TextButton({ ListenTogether.playRequest.value = track; onDismiss() }) { Text("Play now") } },
        dismissButton = { TextButton({ ListenTogether.nextRequest.value = track; onDismiss() }) { Text("Play next") } },
    )
}

private fun clock(ms: Long) = "%d:%02d".format(ms / 60000, ms / 1000 % 60)

/** Where the room's song is right now, refreshed twice a second. */
@Composable
private fun roomPosition(isHost: Boolean): Long {
    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isHost) {
        while (true) {
            position = if (isHost) ListenTogether.positionProvider?.invoke() ?: 0L
            else ListenTogether.remote.value?.positionNow() ?: 0L
            delay(500)
        }
    }
    return position
}

/** The panel above the chat: one category at a time, picked from a row that scrolls sideways. */
@Composable
internal fun RoomPanel(chat: ChatState, ui: RoomUi, username: String) {
    var tab by rememberSaveable { mutableStateOf("Now playing") }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf("Now playing", "Skip", "Lyrics", "Suggestions", "Queue", "Poll").forEach {
            FilterChip(selected = tab == it, onClick = { tab = it }, label = { Text(it) })
        }
    }
    if (tab == "Lyrics") {
        LyricsPanel(chat, ui)
        return
    }
    // Capped and scrollable, so the messages always keep most of the screen.
    Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
        when (tab) {
            "Now playing" -> NowBanner(chat, ui)
            "Skip" -> if (chat.now == null) Hint("Nothing is playing yet") else NowPlayingCard(chat, ui)
            "Suggestions" -> Suggestions(chat, ui)
            "Queue" -> Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QueueSection(chat, ui, username)
            }
            else -> {
                PollSection(chat, ui, canCreate = true)
                if (chat.poll == null && !chat.canControl(ui.userId)) Hint("No poll yet")
            }
        }
    }
}

@Composable
private fun Hint(text: String) = Text(text, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Show only: the song, who suggested it and how far it has played. */
@Composable
private fun NowBanner(chat: ChatState, ui: RoomUi) {
    val now = chat.now ?: return Hint("Nothing is playing yet")
    val position = roomPosition(ui.isHost).coerceIn(0L, now.song.duration.coerceAtLeast(0L))
    val next by ListenTogether.upNext.collectAsState()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp)) {
            SongRow(now.song)
            Text(now.song.title, Modifier.padding(top = 6.dp), fontWeight = FontWeight.Bold)
            if (now.by.isNotEmpty()) Text("Suggested by ${now.by}", style = MaterialTheme.typography.labelSmall)
            LinearProgressIndicator(
                progress = if (now.song.duration > 0) position / now.song.duration.toFloat() else 0f,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Text("${clock(position)} / ${clock(now.song.duration)}", style = MaterialTheme.typography.labelSmall)
            next?.let { Text("Up next: ${it.title}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** Every song anyone has suggested in this room. Only the host can tap one to play it. */
@Composable
private fun Suggestions(chat: ChatState, ui: RoomUi) {
    var picked by remember { mutableStateOf<TrackInfo?>(null) }
    val fromChat = chat.messages.filter { it.song != null && it.momentMs < 0 && it.lyric.isEmpty() }
        .map { it.song!! to it.name }
    val all = (ui.suggestions.map { it.trackInfo to it.fromUsername } + fromChat +
        chat.queue.values.map { it.song to it.name }).distinctBy { it.first.id }
    if (all.isEmpty()) Hint("No suggestions yet")
    all.forEach { (song, name) ->
        Column(
            Modifier.fillMaxWidth().clickable(enabled = ui.isHost) {
                ListenTogetherChat.suggestedBy[song.id] = name
                ui.suggestions.firstOrNull { it.trackInfo.id == song.id }
                    ?.let { ListenTogether.answerSuggestion(it.suggestionId, true) }
                picked = song
            }.padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            SongRow(song)
            Text(
                "Suggested by $name" + if (ui.isHost) " · tap to play" else "",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    picked?.let { SongActionDialog(it) { picked = null } }
}

/** Lyrics of the room's song, with the current line lit. Show only. */
@Composable
private fun LyricsPanel(chat: ChatState, ui: RoomUi) {
    val context = LocalContext.current
    val track = chat.now?.song ?: return Hint("Nothing is playing yet")
    // null while loading; each line is its start time and words.
    var lines by remember(track.id) { mutableStateOf<List<Pair<Long, String>>?>(null) }
    LaunchedEffect(track.id) {
        lines = try {
            val song = Song(
                id = track.id, title = track.title, artist = track.artist, album = "", duration = track.duration,
                thumbnailUrl = track.thumbnail, source = SongSource.YOUTUBE,
            )
            (LyricsRepository(context.applicationContext).fetchLyrics(song) as? LyricsResult.Success)
                ?.lines?.map { it.timeMs to it.text.trim() }?.filter { it.second.isNotEmpty() }.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    val found = lines ?: return Hint("Finding lyrics…")
    if (found.isEmpty()) return Hint("No lyrics found for this song")
    val position = roomPosition(ui.isHost)
    // Unsynced lyrics have no times, so no line is lit.
    val current = if (found.any { it.first > 0 }) found.indexOfLast { it.first <= position } else -1
    val list = rememberLazyListState()
    LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem((current - 2).coerceAtLeast(0)) }
    LazyColumn(Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 16.dp), state = list) {
        itemsIndexed(found) { i, line ->
            Text(
                line.second, Modifier.padding(vertical = 4.dp),
                fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal,
                color = if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
