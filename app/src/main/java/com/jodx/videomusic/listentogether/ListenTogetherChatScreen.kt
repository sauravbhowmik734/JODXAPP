package com.jodx.videomusic.listentogether

import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.delay
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatPage(ui: RoomUi, username: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val chat by ListenTogetherChat.state.collectAsState()
    val profileManager = remember(context) { ProfileManager(context) }
    val activeId by profileManager.activeProfileId.collectAsState()
    val profiles by profileManager.profiles.collectAsState()
    // A Google account sends its photo; a guest (device-only profile) gets the initial.
    val chosen by MyAvatar.state.collectAsState()
    LaunchedEffect(Unit) { MyAvatar.load(context) }
    val myAvatar = chosen.ifEmpty { null } ?: profiles.firstOrNull { it.id == activeId }?.takeIf { !it.isLocal }?.avatarUrl
    var draft by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var photos by remember { mutableStateOf(listOf<Uri>()) }
    var song by remember { mutableStateOf<TrackInfo?>(null) }
    var revealed by remember { mutableStateOf(setOf<String>()) }
    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    val recorder = remember { VoiceRecorder(context) }
    val rules = chat.rules
    val canPhoto = ui.isHost || rules.photos
    val canText = ui.isHost || rules.text
    val canVoice = ui.isHost || rules.voice
    var replyTo by remember { mutableStateOf<ChatMessage?>(null) }
    var query by remember { mutableStateOf<String?>(null) }
    var wallpaper by remember { mutableStateOf(loadWallpaper(context)) }
    var showCards by rememberSaveable { mutableStateOf(false) }
    var extra by remember { mutableStateOf<ChatExtra?>(null) }
    // The state-based field is what lets the keyboard hand over GIFs and stickers; [draft] mirrors it.
    val field = rememberTextFieldState(draft)
    LaunchedEffect(draft) { if (field.text.toString() != draft) field.setTextAndPlaceCursorAtEnd(draft) }
    var queueSearch by remember { mutableStateOf(false) }
    val muted = !ui.isHost && ui.userId in chat.muted
    fun finishRecording(send: Boolean) {
        if (!recording) return
        recording = false
        val note = recorder.stop(send)
        if (send && note != null) {
            ListenTogetherChat.send(ui.userId, username, myAvatar, "", voice = note, reply = replyTo)
            replyTo = null
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Toast.makeText(context, if (ok) "Hold the mic to record" else "Microphone permission needed", Toast.LENGTH_SHORT).show()
    }
    LaunchedEffect(recording) {
        val begin = android.os.SystemClock.elapsedRealtime()
        while (recording) {
            elapsed = android.os.SystemClock.elapsedRealtime() - begin
            if (elapsed >= MAX_VOICE_MS) { finishRecording(true); break }
            delay(200)
        }
    }
    DisposableEffect(Unit) {
        ListenTogether.chatOpen.value = true
        onDispose { ListenTogether.chatOpen.value = false; recorder.stop(false); VoicePlayer.stop() }
    }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var toPlay by remember { mutableStateOf<TrackInfo?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) {
        if (it.isNotEmpty()) photos = (photos + it).distinct().take(10)
    }
    var reactingTo by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()

    val owner = if (ui.hostId == ui.userId) username
    else ui.users.firstOrNull { it.userId == ui.hostId }?.username ?: "Host"

    LaunchedEffect(chat.messages.size) {
        ListenTogetherChat.markSeen()
        if (chat.messages.isNotEmpty()) list.animateScrollToItem(chat.messages.lastIndex)
    }

    val draftSong by ListenTogether.draftSong.collectAsState()
    LaunchedEffect(draftSong) {
        draftSong?.let { song = it; editing = null; ListenTogether.draftSong.value = null }
    }
    val solo by ListenTogether.solo.collectAsState()

    if (searching) {
        SongSearch(onBack = { searching = false; queueSearch = false }) {
            if (queueSearch) {
                ListenTogetherChat.addToQueue(ui.userId, username, it)
                Toast.makeText(context, "Added to queue", Toast.LENGTH_SHORT).show()
            } else song = it
            searching = false
            queueSearch = false
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(
                "$owner's room", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            IconButton({ showCards = !showCards }) {
                Icon(
                    if (showCards) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    if (showCards) "Hide now playing and poll" else "Show now playing and poll",
                )
            }
            IconButton({ query = if (query == null) "" else null }) { Icon(Icons.Rounded.Search, "Search chat") }
            WallpaperButton { wallpaper = it; saveWallpaper(context, it) }
        }
        query?.let { q ->
            OutlinedTextField(
                q, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), singleLine = true,
                placeholder = { Text("Search messages") }, shape = RoundedCornerShape(28.dp),
            )
        }

        if (solo) TextButton({ ListenTogether.solo.value = false }, Modifier.align(Alignment.CenterHorizontally)) {
            Text("Playing on your phone. Tap to rejoin live")
        }

        if (showCards) RoomPanel(chat, ui, username)
        chat.messages.firstOrNull { it.id == chat.pinned }?.let { p ->
            PinnedBar(
                p, canUnpin = ui.isHost,
                onClick = { scope.launch { list.animateScrollToItem(chat.messages.indexOfFirst { it.id == p.id }.coerceAtLeast(0)) }; query = null },
                onUnpin = { ListenTogetherChat.pin("") },
            )
        }

        val shown = query?.trim().orEmpty().let { q ->
            if (q.isEmpty()) chat.messages else chat.messages.filter {
                listOf(it.text, it.name, it.lyric, it.song?.title.orEmpty()).any { part -> part.contains(q, ignoreCase = true) }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().background(wallpaperBrush(wallpaper)).padding(horizontal = 12.dp),
            state = list,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(shown, key = { it.id }) { m ->
                Column {
                Bubble(
                    message = m.copy(avatar = chat.avatars[m.userId]?.ifEmpty { null } ?: m.avatar),
                    mine = m.userId == ui.userId,
                    reactions = chat.reactions[m.id].orEmpty(),
                    myId = ui.userId,
                    picking = reactingTo == m.id,
                    onPick = { reactingTo = if (reactingTo == m.id) null else m.id },
                    files = chat.files,
                    revealed = revealed,
                    onOpenImage = {
                        if (m.userId != ui.userId && it !in revealed) revealed = revealed + it
                        else if (it in chat.files) viewing = it
                    },
                    onSong = {
                        if (ui.isHost) {
                            ListenTogetherChat.suggestedBy[it.id] = m.name
                            if (m.momentMs >= 0) ListenTogether.momentRequest.value = it to m.momentMs else toPlay = it
                        }
                    },
                    canPlay = ui.isHost,
                    onEdit = {
                        editing = m.id; draft = m.text; photos = emptyList(); song = null; reactingTo = null
                    },
                    onUnsend = {
                        ListenTogetherChat.unsend(m.id, ui.userId)
                        if (editing == m.id) { editing = null; draft = "" }
                        reactingTo = null
                    },
                    onReply = { replyTo = m; editing = null; reactingTo = null },
                    canPin = ui.isHost,
                    pinned = chat.pinned == m.id,
                    onPin = {
                        ListenTogetherChat.pin(if (chat.pinned == m.id) "" else m.id)
                        reactingTo = null
                    },
                    onReact = { emoji ->
                        ListenTogetherChat.toggleReaction(m.id, emoji, ui.userId)
                        reactingTo = null
                    },
                )
                if (reactingTo == m.id) MessageActions(m, canResend = !muted && canText && m.images.isEmpty() && m.voice == null) {
                    ListenTogetherChat.send(ui.userId, username, myAvatar, m.text, song = m.song) {
                        it.copy(sticker = m.sticker, momentMs = m.momentMs, dedicatedTo = m.dedicatedTo, lyric = m.lyric)
                    }
                    reactingTo = null
                }
                if (m.userId == ui.userId) SeenTicks(m, chat, ui, last = m.id == chat.messages.lastOrNull { it.userId == ui.userId }?.id)
                }
            }
        }

        TypingLine(chat)
        val word = draft.substringAfterLast(' ')
        if (word.startsWith("@")) LazyRow(Modifier.padding(horizontal = 12.dp)) {
            items(ui.users.filter { it.userId != ui.userId && it.username.startsWith(word.drop(1), ignoreCase = true) }, key = { it.userId }) { u ->
                TextButton({ draft = draft.dropLast(word.length) + "@${u.username} " }) { Text("@${u.username}") }
            }
        }
        replyTo?.let { r ->
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Replying to ${r.name}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(r.preview(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ replyTo = null }) { Icon(Icons.Rounded.Close, "Cancel reply") }
            }
        }

        if (chat.error.isNotEmpty()) {
            Text(chat.error, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
        }

        if (editing != null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Editing message", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
            TextButton({ editing = null; draft = "" }) { Text("Cancel") }
        }
        if (photos.isNotEmpty()) LazyRow(
            Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(photos, key = { it.toString() }) { uri ->
                Box {
                    AsyncImage(uri, null, Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                    Icon(
                        Icons.Rounded.Close, "Remove",
                        Modifier.align(Alignment.TopEnd).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface).clickable { photos = photos - uri },
                    )
                }
            }
        }
        song?.let {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SongRow(it) }
                IconButton({ song = null }) { Icon(Icons.Rounded.Close, "Remove song") }
            }
        }

        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (recording) Text(
                "Recording %d:%02d  (release to send, slide left to cancel)".format(elapsed / 60000, elapsed / 1000 % 60),
                Modifier.weight(1f), color = MaterialTheme.colorScheme.error,
            ) else {
            Box {
                IconButton({ menu = true }, enabled = editing == null && !recording) { Icon(Icons.Rounded.Add, "Attach") }
                DropdownMenu(menu, { menu = false }) {
                    if (canPhoto) DropdownMenuItem({ Text("Photos (max 10)") }, {
                        menu = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                    if (!muted) DropdownMenuItem({ Text("Suggest music") }, { menu = false; searching = true })
                    if (!muted && canText) ChatExtra.entries.forEach { e ->
                        DropdownMenuItem({ Text(e.label) }, { menu = false; extra = e })
                    }
                    DropdownMenuItem({ Text("Add to shared queue") }, { menu = false; queueSearch = true; searching = true })
                }
            }
            LaunchedEffect(field) {
                snapshotFlow { field.text.toString() }.collect {
                    if (it != draft) {
                        draft = it.take(2000)
                        if (it.isNotBlank()) ListenTogetherChat.typing(ui.userId, username)
                    }
                }
            }
            OutlinedTextField(
                state = field,
                modifier = Modifier.weight(1f).contentReceiver { content ->
                    content.consume { item ->
                        val uri = item.uri ?: return@consume false
                        if (context.contentResolver.getType(uri)?.startsWith("image/") != true) {
                            Toast.makeText(context, "Only pictures, GIFs and stickers can be sent", Toast.LENGTH_SHORT).show()
                        } else if (!canPhoto || muted) {
                            Toast.makeText(context, "Host turned off photos for you", Toast.LENGTH_SHORT).show()
                        } else {
                            val room = ui.roomCode
                            scope.launch {
                                val ready = preparePhoto(context, uri, keep = true)
                                if (ready == null) Toast.makeText(context, "Could not send this", Toast.LENGTH_SHORT).show()
                                else if (ListenTogether.ui.value.roomCode == room) {
                                    ListenTogetherChat.send(ui.userId, username, myAvatar, "", listOf(ready), reply = replyTo)
                                    replyTo = null
                                }
                            }
                        }
                        true
                    }
                },
                enabled = canText && !muted,
                placeholder = { Text(if (muted) "Host muted you" else if (canText) "Message" else "Host turned off messages") },
                shape = RoundedCornerShape(28.dp),
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
            )
            }
            Spacer(Modifier.width(8.dp))
            val hasContent = draft.isNotBlank() || (editing == null && (photos.isNotEmpty() || song != null))
            if (!hasContent && editing == null && canVoice && !muted) {
                HoldMic(
                    recording,
                    onStart = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                        ) { if (recorder.start()) { recording = true; elapsed = 0L } }
                        else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onFinish = { finishRecording(it) },
                )
            } else {
                FilledIconButton(
                    onClick = {
                        val id = editing
                        if (id != null) {
                            ListenTogetherChat.edit(id, ui.userId, draft)
                            editing = null
                            draft = ""
                        } else {
                            sending = true
                            val room = ui.roomCode
                            scope.launch {
                                val ready = photos.mapNotNull { preparePhoto(context, it) }
                                if (ListenTogether.ui.value.roomCode == room) {
                                    ListenTogetherChat.send(ui.userId, username, myAvatar, draft, ready, song, reply = replyTo)
                                    replyTo = null
                                    draft = ""; photos = emptyList(); song = null
                                }
                                sending = false
                            }
                        }
                    },
                    enabled = !muted && !sending && (draft.isNotBlank() || (editing == null && (photos.isNotEmpty() || song != null))),
                    modifier = Modifier.size(52.dp),
                ) { Icon(Icons.AutoMirrored.Rounded.Send, "Send") }
            }
        }
    }
    extra?.let { e ->
        ChatExtraDialog(e, ui, onDismiss = { extra = null }) { text, song, decorate ->
            ListenTogetherChat.send(ui.userId, username, myAvatar, text, song = song, reply = replyTo, decorate = decorate)
            replyTo = null
            extra = null
        }
    }
    viewing?.let { id -> chat.files[id]?.let { PhotoViewer(it) { viewing = null } } }
    toPlay?.let { SongActionDialog(it) { toPlay = null } }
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
    files: Map<String, ByteArray>,
    revealed: Set<String>,
    onOpenImage: (String) -> Unit,
    onSong: (TrackInfo) -> Unit,
    canPlay: Boolean,
    onEdit: () -> Unit,
    onUnsend: () -> Unit,
    onReply: () -> Unit,
    canPin: Boolean,
    pinned: Boolean,
    onPin: () -> Unit,
) {
    var swipe by remember { mutableFloatStateOf(0f) }
    val reply by androidx.compose.runtime.rememberUpdatedState(onReply)
    var custom by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme

    Row(
        Modifier.fillMaxWidth()
            .pointerInput(message.id) {
                detectHorizontalDragGestures(
                    onDragEnd = { if (swipe > 90f) reply(); swipe = 0f },
                    onDragCancel = { swipe = 0f },
                ) { change, drag -> change.consume(); swipe = (swipe + drag).coerceIn(0f, 160f) }
            }
            .offset { IntOffset(swipe.toInt(), 0) },
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        if (!mine) {
            Box(
                Modifier.align(Alignment.Bottom).size(32.dp).clip(CircleShape).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(message.name.take(1).uppercase(), color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold)
                // Only Google-hosted pictures are loaded, whatever a sender claims.
                message.avatar?.let { ChosenAvatar(it, 32) }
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
            if (picking) Row {
                TextButton(onReply) { Text("Reply") }
                if (canPin) TextButton(onPin) { Text(if (pinned) "Unpin" else "Pin") }
            }
            if (message.replyId != null) Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerLow) {
                Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(message.replyName, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    Text(message.replyText, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (picking && mine && System.currentTimeMillis() - message.time < EDIT_WINDOW_MS) Row {
                TextButton(onEdit) { Text("Edit") }
                TextButton(onUnsend) { Text("Unsend") }
            }
            if (message.images.isNotEmpty()) FlowRow(
                maxItemsInEachRow = 2,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                message.images.forEach { img ->
                    ChatPhoto(img, files[img.id], mine || img.id in revealed, { onOpenImage(img.id) }, onPick)
                }
            }
            message.voice?.let { VoiceBubble(it, files[it.id]) }
            message.song?.let {
                Surface(
                    Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
                        .combinedClickable(onClick = { if (canPlay) onSong(it) else onPick() }, onLongClick = onPick),
                    color = colors.surfaceContainerHigh,
                ) {
                    Column(Modifier.padding(10.dp)) {
                        val at = message.momentMs
                        Text(
                            when {
                                at >= 0 -> "Listen at %d:%02d".format(at / 60000, at / 1000 % 60)
                                message.dedicatedTo.isNotEmpty() -> "For ${message.dedicatedTo} ❤️"
                                message.lyric.isNotEmpty() -> "Lyrics"
                                else -> "Song suggestion"
                            },
                            style = MaterialTheme.typography.labelSmall, color = colors.primary,
                        )
                        if (message.lyric.isNotEmpty()) Text("“${message.lyric}”", style = MaterialTheme.typography.titleMedium)
                        SongRow(it)
                        if (canPlay) Text(if (at >= 0) "Tap to jump there" else "Tap to play", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (message.sticker) Text(
                message.text.take(16), fontSize = 64.sp,
                modifier = Modifier.combinedClickable(onClick = onPick, onLongClick = onPick),
            )
            else if (message.text.isNotEmpty()) Text(
                message.text,
                Modifier.clip(RoundedCornerShape(20.dp))
                    .background(if (mine) colors.primary else colors.surfaceContainerHigh)
                    .combinedClickable(onClick = onPick, onLongClick = onPick)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                color = if (mine) colors.onPrimary else colors.onSurface,
            )
            if (message.edited) Text("Edited", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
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
