package com.jodx.videomusic.listentogether

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import android.app.NotificationChannel
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.sp
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.jodx.videomusic.MainActivity
import com.jodx.videomusic.data.PlaylistRepository
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.SongSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A chat notification for when the app is in the background. */
internal object ChatNotifier {
    private const val CHANNEL = "listen_together_chat"
    private const val ID = 7421

    fun show(context: Context, message: ChatMessage, mentioned: Boolean = false) {
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Listen Together chat", NotificationManager.IMPORTANCE_HIGH),
            )
            val open = Intent(context, MainActivity::class.java)
                .putExtra("navigate_to", "lt_chat")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(
                context, ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            manager.notify(
                ID,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle(if (mentioned) "${message.name} mentioned you" else message.name)
                    .setContentText(message.preview())
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID) }
    }
}

/** Hold to record, release to send, slide left and release to cancel. */
@Composable
internal fun HoldMic(recording: Boolean, onStart: () -> Unit, onFinish: (Boolean) -> Unit) {
    val start by rememberUpdatedState(onStart)
    val finish by rememberUpdatedState(onFinish)
    Box(
        Modifier.size(if (recording) 64.dp else 52.dp).clip(CircleShape)
            .background(if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    start()
                    var send = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) {
                            send = change.position.x - down.position.x > -100.dp.toPx()
                            break
                        }
                    }
                    finish(send)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Mic, "Hold to record",
            tint = if (recording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
        )
    }
}

@Composable
internal fun UnreadBadge(me: String, content: @Composable () -> Unit) {
    val chat by ListenTogetherChat.state.collectAsState()
    val count = chat.unread(me)
    BadgedBox(badge = { if (count > 0) Badge { Text(if (count > 99) "99+" else "$count") } }) { content() }
}

@Composable
internal fun TypingLine(chat: ChatState) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(chat.typing) {
        do {
            now = android.os.SystemClock.elapsedRealtime()
            delay(1_000)
        } while (chat.typing.values.any { now - it.second < 5_000 })
    }
    val names = chat.typing.values.filter { now - it.second < 5_000 }.map { it.first }
    if (names.isNotEmpty()) Text(
        names.joinToString(", ") + " typing…", Modifier.padding(horizontal = 16.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun PinnedBar(message: ChatMessage, canUnpin: Boolean, onClick: () -> Unit, onUnpin: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pinned · ${message.name}", style = MaterialTheme.typography.labelSmall)
                Text(message.preview(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (canUnpin) IconButton(onUnpin) { Icon(Icons.Rounded.Close, "Unpin") }
        }
    }
}

@Composable
internal fun NowPlayingCard(chat: ChatState, ui: RoomUi) {
    val now = chat.now ?: return
    val members = ui.users.count { it.isConnected }.coerceAtLeast(1)
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                if (now.by.isEmpty()) "Now playing" else "Now playing · suggested by ${now.by}",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SongRow(now.song) }
                if (chat.canControl(ui.userId) && !ui.isHost) {
                    TextButton({ ListenTogetherChat.command(ui.userId, "toggle") }) { Text("Play/Pause") }
                    TextButton({ ListenTogetherChat.command(ui.userId, "skip") }) { Text("Next") }
                }
                val mine = chat.skips[ui.userId] == now.at
                TextButton({ ListenTogetherChat.voteSkip(ui.userId) }) {
                    Text((if (mine) "Voted " else "Skip ") + "${chat.skipVotes()}/${members / 2 + 1}")
                }
            }
            LiveReactions(chat, ui.userId)
        }
    }
}

@Composable
internal fun QueueSection(chat: ChatState, ui: RoomUi, username: String) {
    val context = LocalContext.current
    Text("Shared queue", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    chat.orderedQueue().forEach { item ->
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(12.dp)) {
                SongRow(item.song)
                Text(
                    "Added by ${item.name}" + if (item.approved) " · approved" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val votes = chat.votes[item.id].orEmpty()
                    TextButton({ ListenTogetherChat.vote(item.id, ui.userId) }) {
                        Text((if (ui.userId in votes) "Voted " else "Vote ") + votes.size)
                    }
                    if (chat.canControl(ui.userId)) {
                        if (!item.approved) TextButton({ ListenTogetherChat.updateQueue(item, approved = true) }) { Text("Approve") }
                        TextButton({
                            if (ui.isHost) {
                                ListenTogetherChat.suggestedBy[item.song.id] = item.name
                                ListenTogetherChat.updateQueue(item, done = true)
                                ListenTogether.playRequest.value = item.song
                            } else ListenTogetherChat.command(ui.userId, "play", item.id)
                        }) { Text("Play") }
                        if (ui.isHost) TextButton({
                            ListenTogetherChat.suggestedBy[item.song.id] = item.name
                            ListenTogetherChat.updateQueue(item, done = true)
                            ListenTogether.nextRequest.value = item.song
                        }) { Text("Play next") }
                        TextButton({ ListenTogetherChat.updateQueue(item, done = true) }) { Text("Remove") }
                    }
                }
            }
        }
    }
    OutlinedButton(
        {
            val track = ListenTogether.trackProvider?.invoke()
            if (track == null) Toast.makeText(context, "Play a YouTube song first", Toast.LENGTH_SHORT).show()
            else {
                ListenTogetherChat.addToQueue(ui.userId, username, track)
                Toast.makeText(context, "Added to queue", Toast.LENGTH_SHORT).show()
            }
        },
        Modifier.fillMaxWidth(),
    ) { Text("Add current song to queue") }
}

/** Saves every song the room played into a new local playlist. */
@Composable
internal fun SavePlaylistButton() {
    val context = LocalContext.current
    val played by ListenTogetherChat.played.collectAsState()
    val scope = rememberCoroutineScope()
    if (played.isEmpty()) return
    Button(
        {
            val songs = played.map {
                Song(
                    id = it.id, title = it.title, artist = it.artist, album = "",
                    duration = it.duration, thumbnailUrl = it.thumbnail, source = SongSource.YOUTUBE,
                )
            }
            val app = context.applicationContext
            scope.launch {
                val saved = runCatching {
                    val repo = PlaylistRepository(app)
                    val date = java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                    repo.addSongsToPlaylist(repo.createPlaylist("Room $date", null), songs)
                }.getOrDefault(0)
                Toast.makeText(app, if (saved > 0) "Saved $saved songs" else "Could not save the playlist", Toast.LENGTH_SHORT).show()
            }
        },
        Modifier.fillMaxWidth(),
    ) { Text("Save room songs as playlist (${played.size})") }
}

/** Emoji buttons; every tap floats up on all phones. */
@Composable
private fun LiveReactions(chat: ChatState, me: String) {
    Box(Modifier.fillMaxWidth().height(72.dp)) {
        chat.live.forEach { (id, emoji) ->
            key(id) {
                val rise = remember { Animatable(0f) }
                LaunchedEffect(Unit) { rise.animateTo(1f, tween(1_600)) }
                if (rise.value < 1f) Text(
                    emoji, fontSize = 28.sp,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .offset(x = (((id ushr 10) % 240).toInt()).dp, y = -(rise.value * 50).dp)
                        .alpha(1f - rise.value),
                )
            }
        }
        Row(Modifier.align(Alignment.BottomCenter)) {
            listOf("❤️", "🔥", "😂", "👏", "😍").forEach { e ->
                Text(e, Modifier.clickable { ListenTogetherChat.react(me, e) }.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 22.sp)
            }
        }
    }
}

@Composable
internal fun PollSection(chat: ChatState, ui: RoomUi, canCreate: Boolean) {
    var creating by remember { mutableStateOf(false) }
    chat.poll?.let { p ->
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(Modifier.padding(12.dp)) {
                Text((if (p.open) "Poll: " else "Poll closed: ") + p.question, fontWeight = FontWeight.Bold)
                val votes = chat.pollVotes.filterValues { it.first == p.id }
                p.options.forEachIndexed { i, option ->
                    val count = votes.values.count { it.second == i }
                    TextButton({ ListenTogetherChat.votePoll(ui.userId, i) }, enabled = p.open) {
                        Text((if (votes[ui.userId]?.second == i) "✓ " else "") + "$option  ($count)")
                    }
                }
                if (chat.canControl(ui.userId)) Row {
                    if (p.open) TextButton({ ListenTogetherChat.closePoll() }) { Text("Close poll") }
                    TextButton({ ListenTogetherChat.deletePoll() }) {
                        Text("Delete poll", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (canCreate && chat.canControl(ui.userId)) OutlinedButton({ creating = true }, Modifier.fillMaxWidth()) { Text("Create a poll") }
    if (creating) {
        var question by remember { mutableStateOf("") }
        var options by remember { mutableStateOf("") }
        val list = options.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(4)
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("New poll") },
            text = {
                Column {
                    OutlinedTextField(question, { question = it }, label = { Text("Question") })
                    OutlinedTextField(options, { options = it }, label = { Text("Options, one per line (2 to 4)") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(
                    { ListenTogetherChat.createPoll(question.trim(), list); creating = false },
                    enabled = question.isNotBlank() && list.size >= 2,
                ) { Text("Start") }
            },
            dismissButton = { TextButton({ creating = false }) { Text("Cancel") } },
        )
    }
}

/** Host's sleep timer: when it runs out the room closes for everyone. */
@Composable
internal fun SleepTimerRow() {
    val until by ListenTogether.sleepAt.collectAsState()
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(until) {
        while (until > 0) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val left = ((until - now) / 60_000 + 1).coerceAtLeast(0)
    Text(
        if (until > 0) "Sleep timer: room closes in $left min" else "Sleep timer",
        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
    )
    Row {
        listOf(15, 30, 60).forEach { m ->
            TextButton({ ListenTogether.sleepAt.value = android.os.SystemClock.elapsedRealtime() + m * 60_000L }) { Text("$m min") }
        }
        if (until > 0) TextButton({ ListenTogether.sleepAt.value = 0L }) { Text("Off") }
    }
}

@Composable
internal fun RoomStats() {
    val stats by ListenTogetherChat.stats.collectAsState()
    if (stats.isEmpty()) return
    Text("Top suggesters", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    stats.entries.sortedByDescending { it.value }.take(5).forEachIndexed { i, e ->
        Text("${i + 1}. ${e.key}: ${e.value}")
    }
}
