package com.jodx.videomusic.ui.settings

import com.jodx.videomusic.ui.theme.liquidGlass
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.discord.DiscordActivity
import com.jodx.videomusic.discord.DiscordDefaults
import com.jodx.videomusic.discord.DiscordRpcManager
import com.jodx.videomusic.discord.DiscordSettings
import com.jodx.videomusic.discord.DiscordUiSettings

private tailrec fun Context.activityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activityOrNull()
    else -> null
}

private const val SAMPLE_SONG = "Khudaya Khair"
private const val SAMPLE_ARTIST = "Akriti Kakkar, Soham"
private const val SAMPLE_ALBUM = "Billu"

private val statusOptions = listOf("online" to "Online", "idle" to "Idle", "dnd" to "Do not disturb", "invisible" to "Invisible")
private val typeOptions = listOf(
    DiscordActivity.TYPE_LISTENING to "Listening",
    DiscordActivity.TYPE_PLAYING to "Playing",
    DiscordActivity.TYPE_WATCHING to "Watching",
    DiscordActivity.TYPE_COMPETING to "Competing",
)

/** Discord Integration: sign-in, Rich Presence switches, Auto/Manual mode, and a live preview. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscordIntegrationPage(
    discordPresence: Boolean,
    onDiscordPresenceToggle: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        DiscordSettings.init(context.applicationContext)
        DiscordRpcManager.init(context.applicationContext)
    }
    val s by DiscordSettings.state.collectAsState()
    val user by DiscordRpcManager.currentUser.collectAsState()
    val token by DiscordRpcManager.accessTokenFlow.collectAsState()
    val signedIn = token != null
    var dialog by remember { mutableStateOf<String?>(null) }
    val manual = !s.auto

    SettingsDetailScaffold(title = "Discord Integration", onBack = onBack) {
        // Account
        item {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = (Modifier.fillMaxWidth()).liquidGlass(RoundedCornerShape(28.dp), 0.8f)
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Box(
                        Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        val initial = (user?.name ?: user?.username)?.firstOrNull()?.uppercase()
                        if (initial != null) Text(initial, style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer)
                        else Icon(Icons.Rounded.AccountCircle, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (signedIn) (user?.name ?: user?.username ?: "Discord") else "Not signed in",
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            if (signedIn) "@${user?.username ?: ""}" else "Sign in to show videos and artwork",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(onClick = {
                        if (signedIn) DiscordRpcManager.logout()
                        else context.activityOrNull()?.let {
                            DiscordRpcManager.authorize(it) { ok -> if (ok && !discordPresence) onDiscordPresenceToggle(true) }
                        }
                    }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text(if (signedIn) "Log out" else "Sign in") }
                }
            }
        }

        // Options
        item {
            SettingsSection(title = "Options") {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.Public,
                        title = "Enable Rich Presence",
                        subtitle = if (discordPresence) "Your track shows on your Discord profile" else "JODX stays off your Discord profile",
                        enabled = discordPresence,
                        onToggle = onDiscordPresenceToggle
                    )
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text("Mode", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (s.auto) "Automatic: JODX fills in everything. Fields below are locked."
                            else "Manual: change what you want. Anything you leave empty stays automatic.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            listOf(true to "Automatic", false to "Manual").forEachIndexed { i, (isAuto, label) ->
                                SegmentedButton(
                                    selected = s.auto == isAuto,
                                    onClick = { DiscordSettings.update { it.copy(auto = isAuto) } },
                                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                                    icon = {}
                                ) { Text(label) }
                            }
                        }
                    }
                }
            }
        }

        // Everything below is blurred and locked in Automatic mode.
        item { LockedUnlessManual(manual) {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                SettingsCard {
                    SettingsToggleRow(
                        icon = Icons.Rounded.MusicNote,
                        title = "Use details instead of state",
                        subtitle = "Show song title prominently instead of artist names",
                        enabled = s.useDetails,
                        onToggle = { v -> DiscordSettings.update { it.copy(useDetails = v) } }
                    )
                    SettingsToggleRow(
                        icon = Icons.Rounded.Tune,
                        title = "Advanced mode",
                        subtitle = "Show additional customization options for Rich Presence",
                        enabled = s.advanced,
                        onToggle = { v -> DiscordSettings.update { it.copy(advanced = v) } }
                    )
                }
                if (s.advanced) {
                    SettingsSection(title = "Presence") {
                        SettingsCard {
                            SettingsRow(Icons.Rounded.Public, "Status",
                                statusOptions.firstOrNull { it.first == s.status }?.second ?: "Online",
                                onClick = { dialog = "status" }, showChevron = true)
                            SettingsRow(Icons.Rounded.AutoAwesome, "Activity type",
                                typeOptions.firstOrNull { it.first == s.activityType }?.second ?: "Listening",
                                onClick = { dialog = "type" }, showChevron = true)
                            SettingsRow(Icons.Rounded.Edit, "Activity name",
                                s.activityName.ifBlank { "Custom name for the activity (leave empty for default)" },
                                onClick = { dialog = "name" }, showChevron = true)
                        }
                    }
                    SettingsSection(title = "Buttons") {
                        SettingsCard {
                            SettingsToggleRow(Icons.Rounded.Edit, "Button 1",
                                s.button1Label.ifBlank { DiscordDefaults.BUTTON1_LABEL },
                                enabled = s.button1On, onToggle = { v -> DiscordSettings.update { it.copy(button1On = v) } })
                            SettingsRow(Icons.Rounded.Edit, "Edit button 1", "Label and link", onClick = { dialog = "b1" }, showChevron = true)
                            SettingsToggleRow(Icons.Rounded.Edit, "Button 2",
                                s.button2Label.ifBlank { "Get JODX" },
                                enabled = s.button2On, onToggle = { v -> DiscordSettings.update { it.copy(button2On = v) } })
                            SettingsRow(Icons.Rounded.Edit, "Edit button 2", "Label and link", onClick = { dialog = "b2" }, showChevron = true)
                        }
                    }
                }
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = Modifier.liquidGlass(RoundedCornerShape(20.dp), 0.8f)
) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Variables: {song_name}, {artist_name}, {album_name}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } }

        // Preview
        item {
            SettingsSection(title = "Rich Presence Preview") { PresencePreview(s) }
        }
    }

    when (dialog) {
        "status" -> ChoiceDialog("Status", statusOptions.map { it.second }, statusOptions.indexOfFirst { it.first == s.status },
            { i -> DiscordSettings.update { it.copy(status = statusOptions[i].first) }; dialog = null }) { dialog = null }
        "type" -> ChoiceDialog("Activity type", typeOptions.map { it.second }, typeOptions.indexOfFirst { it.first == s.activityType },
            { i -> DiscordSettings.update { it.copy(activityType = typeOptions[i].first) }; dialog = null }) { dialog = null }
        "name" -> TextFieldsDialog("Activity name", listOf("Name" to s.activityName), { v -> DiscordSettings.update { it.copy(activityName = v[0]) }; dialog = null }) { dialog = null }
        "b1" -> TextFieldsDialog("Button 1", listOf("Label" to s.button1Label, "Link" to s.button1Url), { v -> DiscordSettings.update { it.copy(button1Label = v[0], button1Url = v[1]) }; dialog = null }) { dialog = null }
        "b2" -> TextFieldsDialog("Button 2", listOf("Label" to s.button2Label, "Link" to s.button2Url), { v -> DiscordSettings.update { it.copy(button2Label = v[0], button2Url = v[1]) }; dialog = null }) { dialog = null }
    }
}

/** Blurs and locks [content] while Automatic mode is on. */
@Composable
private fun LockedUnlessManual(manual: Boolean, content: @Composable () -> Unit) {
    Box {
        Box(if (manual) Modifier else Modifier.blur(6.dp).alpha(0.55f)) { content() }
        if (!manual) {
            // Swallows every touch so locked rows cannot be edited.
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            })
        }
    }
}

@Composable
private fun PresencePreview(s: DiscordUiSettings) {
    val manual = !s.auto
    val typeLabel = if (manual) typeOptions.firstOrNull { it.first == s.activityType }?.second ?: "Listening" else "Listening"
    val name = if (manual && s.activityName.isNotBlank())
        DiscordSettings.fill(s.activityName, SAMPLE_SONG, SAMPLE_ARTIST, SAMPLE_ALBUM) else "JODX"
    val titleFirst = s.auto || s.useDetails
    val l1 = if (titleFirst) SAMPLE_SONG else SAMPLE_ARTIST
    val l2 = if (titleFirst) SAMPLE_ARTIST else SAMPLE_SONG
    fun label(custom: String, def: String) =
        if (manual && custom.isNotBlank()) DiscordSettings.fill(custom, SAMPLE_SONG, SAMPLE_ARTIST, SAMPLE_ALBUM) else def
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = (Modifier.fillMaxWidth()).liquidGlass(RoundedCornerShape(28.dp), 0.8f)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("$typeLabel to $name", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                Column(Modifier.weight(1f)) {
                    Text(l1, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(l2, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(progress = { 0.74f }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("3:42", style = MaterialTheme.typography.labelMedium)
                        Text("5:00", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (s.auto || s.button1On) OutlinedButton(onClick = {}, modifier = (Modifier.fillMaxWidth()).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) {
                Text(label(s.button1Label, DiscordDefaults.BUTTON1_LABEL))
            }
            if (s.auto || s.button2On) OutlinedButton(onClick = {}, modifier = (Modifier.fillMaxWidth()).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) {
                Text(label(s.button2Label, "Get JODX"))
            }
        }
    }
}

@Composable
private fun ChoiceDialog(title: String, options: List<String>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEachIndexed { i, label ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = i == selected, onClick = { onPick(i) }).padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = i == selected, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Cancel") } }
    )
}

@Composable
private fun TextFieldsDialog(title: String, fields: List<Pair<String, String>>, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    val values = remember { fields.map { it.second }.toMutableList().let { l -> androidx.compose.runtime.mutableStateListOf(*l.toTypedArray()) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fields.forEachIndexed { i, (label, _) ->
                    OutlinedTextField(
                        value = values[i], onValueChange = { values[i] = it },
                        label = { Text(label) }, singleLine = true,
                        supportingText = { if (i == 0) Text("Leave empty for default. Variables: {song_name}, {artist_name}, {album_name}") }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.material3.OutlinedTextFieldDefaults.shape, 0.8f)
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(values.toList()) }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Cancel") } }
    )
}
