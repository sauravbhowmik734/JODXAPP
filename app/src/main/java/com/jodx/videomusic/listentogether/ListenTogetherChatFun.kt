package com.jodx.videomusic.listentogether

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jodx.videomusic.data.LyricsRepository
import com.jodx.videomusic.data.LyricsResult
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.SongSource
import kotlinx.coroutines.CancellationException

internal enum class ChatExtra(val label: String) {
    STICKER("Sticker"), MOMENT("Share this moment"), DEDICATE("Dedicate this song"), LYRIC("Send a lyrics line")
}

private val Stickers = listOf("🥳", "😂", "😍", "🥺", "😎", "🤯", "😴", "🙏", "👏", "🔥", "❤️", "💔", "🎶", "🎧", "💃", "🕺")

/** The picker for one of the extra things to send. */
@Composable
internal fun ChatExtraDialog(
    extra: ChatExtra,
    ui: RoomUi,
    onDismiss: () -> Unit,
    onSend: (String, TrackInfo?, (ChatMessage) -> ChatMessage) -> Unit,
) {
    val context = LocalContext.current
    // Taken once, when the dialog opens: the moment the person meant.
    val track = remember { ListenTogether.trackProvider?.invoke() }
    val position = remember { ListenTogether.positionProvider?.invoke() ?: 0L }
    if (extra != ChatExtra.STICKER && track == null) {
        LaunchedEffect(Unit) {
            Toast.makeText(context, "Play a YouTube song first", Toast.LENGTH_SHORT).show()
            onDismiss()
        }
        return
    }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    if (extra == ChatExtra.LYRIC) LaunchedEffect(Unit) {
        val t = track ?: return@LaunchedEffect
        lines = try {
            val song = Song(
                id = t.id, title = t.title, artist = t.artist, album = "", duration = t.duration,
                thumbnailUrl = t.thumbnail, source = SongSource.YOUTUBE,
            )
            (LyricsRepository(context.applicationContext).fetchLyrics(song) as? LyricsResult.Success)
                ?.lines?.map { it.text.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(extra.label) },
        text = {
            when (extra) {
                ChatExtra.STICKER -> Column {
                    Stickers.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { s ->
                                Text(s, Modifier.clickable { onSend(s, null) { it.copy(sticker = true) } }.padding(8.dp), fontSize = 34.sp)
                            }
                        }
                    }
                }
                ChatExtra.MOMENT -> Column {
                    SongRow(track!!)
                    Text("From %d:%02d".format(position / 60000, position / 1000 % 60))
                    TextButton({ onSend("", track) { it.copy(momentMs = position) } }) { Text("Send") }
                }
                ChatExtra.DEDICATE -> Column {
                    SongRow(track!!)
                    val others = ui.users.filter { it.userId != ui.userId }
                    if (others.isEmpty()) Text("Nobody else is in the room yet")
                    others.forEach { u ->
                        TextButton({ onSend("", track) { it.copy(dedicatedTo = u.username) } }) { Text("For ${u.username}") }
                    }
                }
                ChatExtra.LYRIC -> {
                    val found = lines
                    if (found == null) Text("Finding lyrics…")
                    else if (found.isEmpty()) Text("No lyrics found for this song")
                    else LazyColumn(Modifier.height(320.dp)) {
                        items(found) { line ->
                            Text(line, Modifier.fillMaxWidth().clickable { onSend("", track) { it.copy(lyric = line) } }.padding(10.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

/** Copy, forward to another app, or send again. */
@Composable
internal fun MessageActions(message: ChatMessage, canResend: Boolean, onResend: () -> Unit) {
    val context = LocalContext.current
    val words = message.text.ifEmpty { message.lyric }
    val link = message.song?.let { "${it.title} - https://youtu.be/${it.id}" }.orEmpty()
    val all = listOf(words, link).filter { it.isNotEmpty() }.joinToString("\n")
    Row {
        if (all.isNotEmpty()) {
            TextButton({
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Message", all))
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy") }
            TextButton({
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, all)
                context.startActivity(Intent.createChooser(send, "Forward"))
            }) { Text("Forward") }
        }
        if (canResend) TextButton(onResend) { Text("Send again") }
    }
}

/** One tick: sent. Two: someone has read it. */
@Composable
internal fun SeenTicks(message: ChatMessage, chat: ChatState, ui: RoomUi, last: Boolean) {
    if (message.failed) return
    val readers = chat.seenBy.filter { it.key != ui.userId && it.value >= message.time }.keys
    val names = ui.users.filter { it.userId in readers }.joinToString(", ") { it.username }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (readers.isEmpty()) "✓" else if (last && names.isNotEmpty()) "✓✓ Seen by $names" else "✓✓",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary,
        )
    }
}

private const val LOOK = "lt_chat_look"
private val Wallpapers = listOf("Default", "Primary", "Secondary", "Tertiary", "Sunset")

internal fun loadWallpaper(context: Context) = context.getSharedPreferences(LOOK, Context.MODE_PRIVATE).getInt("wallpaper", 0)

internal fun saveWallpaper(context: Context, value: Int) =
    context.getSharedPreferences(LOOK, Context.MODE_PRIVATE).edit().putInt("wallpaper", value).apply()

@Composable
internal fun wallpaperBrush(index: Int): Brush {
    val c = MaterialTheme.colorScheme
    val top = c.background
    val bottom = when (index) {
        1 -> c.primaryContainer
        2 -> c.secondaryContainer
        3, 4 -> c.tertiaryContainer
        else -> c.background
    }
    return Brush.verticalGradient(listOf(if (index == 4) c.primaryContainer else top, bottom))
}

@Composable
internal fun WallpaperButton(onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Rounded.Palette, "Wallpaper") }
    DropdownMenu(open, { open = false }) {
        Wallpapers.forEachIndexed { i, name -> DropdownMenuItem({ Text(name) }, { open = false; onPick(i) }) }
    }
}
