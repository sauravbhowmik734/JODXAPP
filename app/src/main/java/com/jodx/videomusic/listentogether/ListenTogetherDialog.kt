package com.jodx.videomusic.listentogether

import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Chat
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private enum class LtPage { MAIN, SETTINGS, BLOCKED, HOW, SERVERS, LOGS, CHAT }

private val Danger = Color(0xFF9B000D)

/** Full-screen Listen Together: Host / Join, room, and all settings. */
@Composable
fun ListenTogetherDialog(openChat: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { ListenTogetherPrefs.init(context) }
    val ui by ListenTogether.ui.collectAsState()
    val cfg by ListenTogetherPrefs.state.collectAsState()
    var page by rememberSaveable { mutableStateOf(if (openChat) LtPage.CHAT else LtPage.MAIN) }
    var tab by rememberSaveable { mutableStateOf(0) }

    val back: () -> Unit = { if (page != LtPage.MAIN) page = if (page == LtPage.BLOCKED || page == LtPage.HOW || page == LtPage.SERVERS || page == LtPage.LOGS) LtPage.SETTINGS else LtPage.MAIN else onDismiss() }
    BackHandler(onBack = back)

    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (page == LtPage.CHAT && ui.roomCode != null) Box(Modifier.safeDrawingPadding()) {
                ChatPage(ui, cfg.username, back)
            }
            else Column(Modifier.safeDrawingPadding()) {
                IconButton(onClick = back, Modifier.padding(start = 8.dp, top = 4.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (page) {
                        LtPage.SETTINGS -> SettingsPage(cfg) { page = it }
                        LtPage.BLOCKED -> BlockedPage(cfg)
                        LtPage.HOW -> HowPage()
                        LtPage.SERVERS -> ServersPage(cfg)
                        LtPage.LOGS -> LogsPage()
                        LtPage.MAIN, LtPage.CHAT -> if (ui.roomCode != null) RoomPage(ui, cfg, { page = LtPage.CHAT }) { page = LtPage.SETTINGS }
                        else HomePage(ui, cfg, tab, { tab = it }) { page = LtPage.SETTINGS }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Home (Host / Join) ─────────────────────────

@Composable
private fun HomePage(ui: RoomUi, cfg: LtSettings, tab: Int, setTab: (Int) -> Unit, openSettings: () -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var editName by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Listen Together", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Listen to music with friends in real time.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box(Modifier.padding(start = 12.dp).size(76.dp).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Group, null, Modifier.size(38.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }

    // Host / Join segmented control
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).padding(6.dp)) {
        listOf("Host", "Join").forEachIndexed { i, label ->
            val sel = tab == i
            Box(
                Modifier.weight(1f).height(52.dp).clip(CircleShape)
                    .background(if (sel) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { setTab(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontWeight = FontWeight.SemiBold,
                    color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }

    if (ui.status.isNotEmpty()) Text(ui.status, color = MaterialTheme.colorScheme.primary)

    if (tab == 0) {
        Text("Host a room", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Start a session and share the code. Friends hear what you play, live.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text("Enter the room code", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Ask your friend for the 8-character code.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    UserCard(cfg.username) { editName = true }

    if (tab == 0) {
        Button(
            onClick = { ListenTogether.create(cfg.server, cfg.username) },
            enabled = cfg.enabled,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Create a room", fontWeight = FontWeight.SemiBold) }
    } else {
        CodeBoxes(code) { code = it }
        Button(
            onClick = { ListenTogether.join(cfg.server, code, cfg.username) },
            enabled = cfg.enabled && code.length == 8,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text("Join room", fontWeight = FontWeight.SemiBold) }
        QrScanButton(null, cfg, wide = true)
    }

    if (!cfg.enabled) Text("Listen Together is turned off in settings.", color = MaterialTheme.colorScheme.error)

    SavePlaylistButton()

    SettingsLink(openSettings)

    if (editName) NameDialog(cfg.username, { editName = false }) { n -> ListenTogetherPrefs.update { it.copy(username = n) }; editName = false }
}

@Composable
private fun UserCard(name: String, onEdit: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val chosen by MyAvatar.state.collectAsState()
        val context = LocalContext.current
        var picking by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { MyAvatar.load(context) }
        Box(Modifier.clickable { picking = true }) { Avatar(name, 52, picture = chosen) }
        if (picking) AvatarPicker { picking = false }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Username", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton(onClick = onEdit) {
            Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Edit")
        }
    }
}

@Composable
private fun Avatar(name: String, size: Int, crown: Boolean = false, picture: String? = null) {
    Box(Modifier.size(size.dp)) {
        Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.Bold, fontSize = (size / 2.4).sp)
        }
        if (!picture.isNullOrEmpty()) ChosenAvatar(picture, size)
        if (crown) Box(
            Modifier.align(Alignment.BottomEnd).size((size / 3).dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)
                , contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Star, null, Modifier.size((size / 4.6).dp), tint = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun CodeBoxes(code: String, onChange: (String) -> Unit) {
    BasicTextField(
        value = code,
        onValueChange = { onChange(it.uppercase().filter { c -> c.isLetterOrDigit() }.take(8)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
        singleLine = true,
        decorationBox = { inner ->
          Box {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(8) { i ->
                    Box(
                        Modifier.weight(1f).height(66.dp).clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .then(Modifier.padding(0.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(code.getOrNull(i)?.toString().orEmpty(), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Box(Modifier.matchParentSize().alpha(0f)) { inner() }
          }
        },
    )
}

@Composable
private fun SettingsLink(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Settings, null, Modifier.size(30.dp))
        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
            Text("Settings", fontWeight = FontWeight.SemiBold)
            Text("Set up your server and username", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
    }
}

@Composable
private fun NameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Username") },
        text = { OutlinedTextField(v, { v = it.take(30) }, singleLine = true, label = { Text("Your name") }) },
        confirmButton = { TextButton(onClick = { if (v.isNotBlank()) onSave(v.trim()) }, enabled = v.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ───────────────────────── Room ─────────────────────────

@Composable
private fun RoomPage(ui: RoomUi, cfg: LtSettings, openChat: () -> Unit, openSettings: () -> Unit) {
    LaunchedEffect(Unit) { ListenTogetherChat.start() }
    val context = LocalContext.current
    val code = ui.roomCode.orEmpty()
    var menuUser by remember { mutableStateOf<UserInfo?>(null) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Room", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (!ui.isHost) {
            val inSync by ListenTogether.inSync.collectAsState()
            if (inSync) UnreadBadge(ui.userId) { IconButton(openChat) { Icon(Icons.Rounded.Chat, "Chat") } }
            else FilledTonalButton({ ListenTogether.resync() }) {
                Icon(Icons.Rounded.Sync, null)
                Spacer(Modifier.width(6.dp))
                Text("Reconnect")
            }
        }
        QrShowButton(code)
        QrScanButton(ui.roomCode, cfg)
        IconButton(onClick = {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Join my JODX Listen Together room: jodx://lt/$code\nRoom code: $code")
            }
            context.startActivity(Intent.createChooser(send, "Share room code"))
        }) { Icon(Icons.Rounded.Share, "Share") }
    }

    val extras by ListenTogetherChat.state.collectAsState()

    val myPicture by MyAvatar.state.collectAsState()
    var picked by remember { mutableStateOf<TrackInfo?>(null) }
    picked?.let { SongActionDialog(it) { picked = null } }

    // One category at a time; the chips scroll sideways.
    var category by rememberSaveable { mutableStateOf("Room") }
    val categories = listOfNotNull("Room", "Music", "Fun", "People", "Controls".takeIf { ui.isHost }, "More")
    if (category !in categories) category = "Room"
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        categories.forEach { name ->
            val waiting = when (name) {
                "People" -> ui.requests.size
                "Music" -> ui.suggestions.size
                else -> 0
            }
            FilterChip(
                selected = category == name,
                onClick = { category = name },
                label = { Text(if (waiting > 0) "$name ($waiting)" else name) },
            )
        }
    }

    when (category) {
        "Room" -> {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Room code", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(code.chunked(4).joinToString(" "), color = MaterialTheme.colorScheme.primary, fontSize = 38.sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Room code", code))
                Toast.makeText(context, "Code copied", Toast.LENGTH_SHORT).show()
            }) { Text("Copy code") }
        }
        }
        "Music" -> {
            NowPlayingCard(extras, ui)
            QueueSection(extras, ui, cfg.username)
            if (ui.isHost) {
            if (ui.suggestions.isNotEmpty()) {
                Text("Song suggestions", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                ui.suggestions.forEach { s ->
                    ApprovalRow(
                        "${s.trackInfo.title}\n${s.fromUsername} · ${s.trackInfo.artist}",
                        { ListenTogether.answerSuggestion(s.suggestionId, true); picked = s.trackInfo },
                        { ListenTogether.answerSuggestion(s.suggestionId, false) },
                    )
                }
            }
            } else {
                Button(
                    onClick = {
                        val t = ListenTogether.trackProvider?.invoke()
                        if (t == null) Toast.makeText(context, "Play a YouTube song or video first", Toast.LENGTH_SHORT).show()
                        else { ListenTogether.suggest(t); Toast.makeText(context, "Suggested: ${t.title}", Toast.LENGTH_SHORT).show() }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Suggest current song") }
                Text("Following the host.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
        "Fun" -> {
            PollSection(extras, ui, canCreate = true)
            if (extras.poll == null && !extras.canControl(ui.userId)) Text("No poll yet")
            RoomStats()
        }
        "People" -> {
            var picking by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { MyAvatar.load(context) }
            OutlinedButton({ picking = true }, Modifier.fillMaxWidth()) { Text("Change my profile photo") }
            if (picking) AvatarPicker { picking = false }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Participants", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (ui.connected) "Connected" else "Reconnecting…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.status.isNotEmpty() && ui.status != "Reconnecting…") Text(ui.status, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)
                .horizontalScroll(rememberScrollState()).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ui.users.forEach { u ->
                val isHostUser = u.userId == ui.hostId
                Column(
                    Modifier.width(92.dp).clickable(enabled = ui.isHost && !isHostUser && u.userId != ui.userId) { menuUser = u },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Avatar(
                        u.username, 72, crown = isHostUser,
                        picture = if (u.userId == ui.userId) myPicture else extras.avatars[u.userId],
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(if (u.userId == ui.userId && !isHostUser) "You" else u.username, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                    Text(
                        if (isHostUser) "Host" else if (u.userId in extras.cohosts) "Co-host" else if (u.userId in extras.muted) "Muted" else if (!u.isConnected) "Offline" else "Guest",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
            if (ui.isHost) {
            if (ui.requests.isNotEmpty()) {
                Text("Pending users", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                ui.requests.forEach { r ->
                    ApprovalRow(r.username, { ListenTogether.answer(r.userId, true) }, { ListenTogether.answer(r.userId, false) })
                }
            }
            }
        }
        "Controls" -> {
            val r = extras.rules
            val locked by ListenTogether.locked.collectAsState()
            SwitchCard("Lock room", "Nobody new can join", locked) { ListenTogether.locked.value = it }
            Text("Guests can send", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            SwitchCard("Photos", null, r.photos) { ListenTogetherChat.setRules(r.copy(photos = it)) }
            SwitchCard("Messages", null, r.text) { ListenTogetherChat.setRules(r.copy(text = it)) }
            SwitchCard("Voice messages", null, r.voice) { ListenTogetherChat.setRules(r.copy(voice = it)) }
            SleepTimerRow()
        }
        else -> {
            SavePlaylistButton()
            SettingsLink(openSettings)
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = ListenTogether::leave,
            colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.White),
            modifier = Modifier.height(56.dp).weight(1f),
        ) {
            Icon(Icons.AutoMirrored.Rounded.Logout, null); Spacer(Modifier.width(8.dp))
            Text(if (ui.isHost) "End session" else "Leave room", fontWeight = FontWeight.SemiBold)
        }
        UnreadBadge(ui.userId) {
            FilledTonalButton(onClick = openChat, modifier = Modifier.height(56.dp)) {
                Text("💬  Chat", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    menuUser?.let { u ->
        AlertDialog(
            onDismissRequest = { menuUser = null },
            title = { Text(u.username) },
            text = { Text("Manage this participant") },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    val isCohost = u.userId in ListenTogetherChat.state.value.cohosts
                    TextButton({ ListenTogetherChat.setCohost(u.userId, !isCohost); menuUser = null }) {
                        Text(if (isCohost) "Remove co-host" else "Make co-host")
                    }
                    val isMuted = u.userId in ListenTogetherChat.state.value.muted
                    TextButton({ ListenTogetherChat.setMuted(u.userId, !isMuted); menuUser = null }) {
                        Text(if (isMuted) "Unmute in chat" else "Mute in chat")
                    }
                    TextButton({ ListenTogether.transferHost(u.userId); menuUser = null }) { Text("Make host") }
                    TextButton({ ListenTogether.kick(u.userId); menuUser = null }) { Text("Remove") }
                    TextButton({ ListenTogether.kickAndBlock(u); menuUser = null }) { Text("Remove & block", color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton({ menuUser = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ApprovalRow(label: String, onYes: () -> Unit, onNo: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicHeight2).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest), verticalAlignment = Alignment.CenterVertically) {
        Avatar(label, 48)
        Text(label, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        IconButton(onClick = onYes, Modifier.size(width = 64.dp, height = 68.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))) { Icon(Icons.Rounded.Check, "Approve") }
        Spacer(Modifier.width(4.dp))
        IconButton(onClick = onNo, Modifier.size(width = 64.dp, height = 68.dp).background(Danger, RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp, topStart = 8.dp, bottomStart = 8.dp))) { Icon(Icons.Rounded.Close, "Reject", tint = Color.White) }
    }
}

private val IntrinsicHeight2 = 68.dp

// ───────────────────────── Settings ─────────────────────────

@Composable
private fun SettingsPage(cfg: LtSettings, go: (LtPage) -> Unit) {
    var editName by remember { mutableStateOf(false) }
    var serverMenu by remember { mutableStateOf(false) }

    Text("Listen Together", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)

    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 28.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Listen Together", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onPrimaryContainer)
        Switch(cfg.enabled, { v -> ListenTogetherPrefs.update { it.copy(enabled = v) }; if (!v) ListenTogether.leave() })
    }

    SectionLabel("Account")
    Card2(onClick = { editName = true }) {
        Column(Modifier.weight(1f)) { Text("Username", fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text(cfg.username, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
    }
    Card2 {
        Column(Modifier.weight(1f)) {
            Text("Server", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text("Choose the server that connects room members", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            Row(Modifier.clickable { serverMenu = true }.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(cfg.servers.firstOrNull { it.url == cfg.server }?.name ?: "Custom", color = MaterialTheme.colorScheme.primary)
                Icon(Icons.Rounded.KeyboardArrowDown, null)
            }
            DropdownMenu(serverMenu, { serverMenu = false }) {
                cfg.servers.forEach { s ->
                    DropdownMenuItem(text = { Text(s.name) }, onClick = { ListenTogetherPrefs.update { it.copy(server = s.url) }; serverMenu = false })
                }
            }
        }
    }

    SectionLabel("Settings")
    SwitchCard("Auto-approve join requests", null, cfg.autoApproveJoin) { v -> ListenTogetherPrefs.update { it.copy(autoApproveJoin = v) } }
    SwitchCard("Chat popup", "Show new chat messages at the top of the screen", cfg.chatPopup) { v -> ListenTogetherPrefs.update { it.copy(chatPopup = v) } }
    SwitchCard("Auto-approve song suggestions", "Automatically approve and queue song suggestions from guests", cfg.autoApproveSuggestions) { v -> ListenTogetherPrefs.update { it.copy(autoApproveSuggestions = v) } }
    SwitchCard("Sync host volume", "Guests follow the host volume level", cfg.syncHostVolume) { v -> ListenTogetherPrefs.update { it.copy(syncHostVolume = v) } }
    Card2(onClick = { go(LtPage.BLOCKED) }) {
        Column(Modifier.weight(1f)) { Text("Blocked users", fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text("People you block from joining your rooms", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Card2(onClick = { go(LtPage.HOW) }) {
        Column(Modifier.weight(1f)) { Text("How it works", fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text("Room codes, host controls and song suggestions", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

    SectionLabel("Advanced")
    Card2(onClick = { go(LtPage.SERVERS) }) {
        Column(Modifier.weight(1f)) { Text("Server URL", fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text("Add and manage custom room servers · ${cfg.server}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Card2(onClick = { go(LtPage.LOGS) }) {
        Column(Modifier.weight(1f)) { Text("Server logs", fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text("Debug and connection logs", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    Spacer(Modifier.height(24.dp))

    if (editName) NameDialog(cfg.username, { editName = false }) { n -> ListenTogetherPrefs.update { it.copy(username = n) }; editName = false }
}

@Composable
private fun SectionLabel(t: String) = Text(t, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Card2(onClick: (() -> Unit)? = null, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

@Composable
private fun SwitchCard(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Card2(onClick = { onChange(!value) }) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

// ───────────────────────── Sub pages ─────────────────────────

@Composable
private fun BlockedPage(cfg: LtSettings) {
    Text("Blocked users", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text("People you block from joining your rooms", color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (cfg.blocked.isEmpty()) Text("No blocked users.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    cfg.blocked.forEach { b ->
        Card2 {
            Avatar(b.username, 44)
            Text(b.username, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton({ ListenTogetherPrefs.unblock(b.userId) }) { Text("Unblock") }
        }
    }
}

@Composable
private fun HowPage() {
    Text("How it works", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    listOf(
        "Room codes" to "The host creates a room and gets an 8-character code. Share it with friends; they enter it on the Join tab.",
        "Join requests" to "Guests wait until the host approves them. Turn on auto-approve to let friends in instantly.",
        "Host controls" to "Whatever the host plays (YouTube songs and videos) plays on every guest's phone, in sync. The host can remove, block, or hand over the host role to a guest.",
        "Song suggestions" to "Guests can suggest the song they are playing. The host approves or rejects each one, or auto-approves them.",
        "Volume" to "With Sync host volume on, guests' media volume follows the host's.",
    ).forEach { (t, d) ->
        Card2 { Column { Text(t, fontWeight = FontWeight.SemiBold, fontSize = 18.sp); Text(d, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
    }
}

@Composable
private fun ServersPage(cfg: LtSettings) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    Text("Server URL", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Text("Add and manage custom room servers", color = MaterialTheme.colorScheme.onSurfaceVariant)
    cfg.servers.forEach { s ->
        Card2(onClick = { ListenTogetherPrefs.update { it.copy(server = s.url) } }) {
            Column(Modifier.weight(1f)) {
                Text(s.name + if (s.url == cfg.server) "  ✓" else "", fontWeight = FontWeight.SemiBold)
                Text(s.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.url != ListenTogether.DEFAULT_SERVER) IconButton({ ListenTogetherPrefs.removeServer(s.url) }) { Icon(Icons.Rounded.Close, "Remove") }
        }
    }
    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("wss://host/ws") }, singleLine = true)
    Button(
        onClick = { ListenTogetherPrefs.addServer(name, url); name = ""; url = "" },
        enabled = url.startsWith("ws://") || url.startsWith("wss://"),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Add server") }
    TextButton({ ListenTogetherPrefs.update { it.copy(server = ListenTogether.DEFAULT_SERVER) } }) { Text("Reset to default") }
}

@Composable
private fun LogsPage() {
    val lines by ListenTogetherLog.lines.collectAsState()
    val context = LocalContext.current
    Text("Server logs", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Logs", lines.joinToString("\n")))
            Toast.makeText(context, "Logs copied", Toast.LENGTH_SHORT).show()
        }) { Text("Copy") }
        OutlinedButton({ ListenTogetherLog.clear() }) { Text("Clear") }
    }
    if (lines.isEmpty()) Text("No logs yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(12.dp)) {
        lines.asReversed().forEach { Text(it, fontFamily = FontFamily.Monospace, fontSize = 12.sp) }
    }
}
