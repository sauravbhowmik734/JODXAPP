package com.jodx.videomusic.listentogether

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.jodx.videomusic.data.ProfileManager

private val QuickReactions = listOf("👍", "👎", "❤️", "😂", "‼️", "❓")

@Composable
internal fun ChatPage(ui: RoomUi, username: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val chat by ListenTogetherChat.state.collectAsState()
    val profileManager = remember(context) { ProfileManager(context) }
    val activeId by profileManager.activeProfileId.collectAsState()
    val profiles by profileManager.profiles.collectAsState()
    // A Google account sends its photo; a guest (device-only profile) gets the initial.
    val myAvatar = profiles.firstOrNull { it.id == activeId }?.takeIf { !it.isLocal }?.avatarUrl
    var draft by rememberSaveable { mutableStateOf("") }
    var reactingTo by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    val owner = if (ui.hostId == ui.userId) username
    else ui.users.firstOrNull { it.userId == ui.hostId }?.username ?: "Host"

    LaunchedEffect(chat.messages.size) {
        if (chat.messages.isNotEmpty()) list.animateScrollToItem(chat.messages.lastIndex)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(
                "$owner's room", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(chat.messages, key = { it.id }) { m ->
                Bubble(
                    message = m,
                    mine = m.userId == ui.userId,
                    reactions = chat.reactions[m.id].orEmpty(),
                    myId = ui.userId,
                    picking = reactingTo == m.id,
                    onPick = { reactingTo = if (reactingTo == m.id) null else m.id },
                    onReact = { emoji ->
                        ListenTogetherChat.toggleReaction(m.id, emoji, ui.userId)
                        reactingTo = null
                    },
                )
            }
        }

        if (chat.error.isNotEmpty()) {
            Text(chat.error, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
        }

        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                draft, { draft = it.take(2000) }, Modifier.weight(1f),
                placeholder = { Text("Message") }, shape = RoundedCornerShape(28.dp), maxLines = 4,
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                onClick = {
                    ListenTogetherChat.send(ui.userId, username, myAvatar, draft)
                    draft = ""
                },
                enabled = draft.isNotBlank(),
                modifier = Modifier.size(52.dp),
            ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Bubble(
    message: ChatMessage,
    mine: Boolean,
    reactions: Map<String, Set<String>>,
    myId: String,
    picking: Boolean,
    onPick: () -> Unit,
    onReact: (String) -> Unit,
) {
    var custom by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (!mine) {
            Box(
                Modifier.align(Alignment.Bottom).size(32.dp).clip(CircleShape).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(message.name.take(1).uppercase(), color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
                // Only Google-hosted pictures are loaded, whatever a sender claims.
                if (message.avatar != null && isGooglePhoto(message.avatar)) {
                    AsyncImage(message.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Spacer(Modifier.width(8.dp))
        }
        Column(Modifier.widthIn(max = 280.dp), horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
            if (!mine) Text(message.name, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            if (picking) {
                Surface(shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerHighest) {
                    FlowRow(Modifier.padding(horizontal = 6.dp)) {
                        QuickReactions.forEach { e ->
                            Text(e, Modifier.clickable { onReact(e) }.padding(8.dp), fontSize = 22.sp)
                        }
                        IconButton(onClick = { custom = true }) { Icon(Icons.Rounded.Add, "Any emoji") }
                    }
                }
            }
            Text(
                message.text,
                Modifier.clip(RoundedCornerShape(20.dp))
                    .background(if (mine) colors.primary else colors.surfaceContainerHigh)
                    .combinedClickable(onClick = onPick, onLongClick = onPick)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (mine) colors.onPrimary else colors.onSurface,
            )
            if (message.failed) Text("Not sent", style = MaterialTheme.typography.labelSmall, color = colors.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                reactions.forEach { (emoji, users) ->
                    Text(
                        if (users.size > 1) "$emoji ${users.size}" else emoji,
                        Modifier.padding(top = 4.dp).clip(CircleShape)
                            .background(if (myId in users) colors.secondaryContainer else colors.surfaceContainer)
                            .clickable { onReact(emoji) }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }

    if (custom) {
        var emoji by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { custom = false },
            title = { Text("React with any emoji") },
            text = { OutlinedTextField(emoji, { emoji = it.take(16) }, singleLine = true) },
            confirmButton = {
                TextButton(
                    onClick = { custom = false; onReact(emoji.trim()) },
                    enabled = emoji.isNotBlank() && emoji.none { it.isLetter() },
                ) { Text("React") }
            },
            dismissButton = { TextButton({ custom = false }) { Text("Cancel") } },
        )
    }
}

private fun isGooglePhoto(url: String): Boolean {
    val uri = android.net.Uri.parse(url)
    val host = uri.host.orEmpty()
    return uri.scheme == "https" && (host.endsWith(".googleusercontent.com") || host.endsWith(".ggpht.com"))
}
