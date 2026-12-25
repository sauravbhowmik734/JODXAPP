package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.data.AiLyricsTranslator
import com.jodx.videomusic.service.RemoteControlServer

@Composable
internal fun AiTranslationCard() {
    val context = LocalContext.current
    val prefs = remember { AiLyricsTranslator.prefs(context) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    SettingsSection(title = "AI lyrics translation") {
        SettingsCard {
            SettingsToggleRow(icon = Icons.Rounded.Translate, title = "Translate lyrics",
                subtitle = "Sends lyrics to OpenRouter with your key. It may cost credits.",
                enabled = enabled, onToggle = { enabled = it; prefs.edit().putBoolean("enabled", it).apply() })
            if (enabled) Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                var language by remember { mutableStateOf(prefs.getString("language", "").orEmpty().ifBlank { "English" }) }
                var languagesOpen by remember { mutableStateOf(false) }
                androidx.compose.foundation.layout.Box {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { languagesOpen = true }, modifier = Modifier.fillMaxWidth()
                    ) { Text("Language: $language  ▾") }
                    androidx.compose.material3.DropdownMenu(
                        expanded = languagesOpen, onDismissRequest = { languagesOpen = false }
                    ) {
                        AiLyricsTranslator.LANGUAGES.forEach { option ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    language = option
                                    languagesOpen = false
                                    prefs.edit().putString("language", option).apply()
                                }
                            )
                        }
                    }
                }
                listOf("key" to "OpenRouter API key", "model" to "Model (blank = fast)").forEach { (name, label) ->
                    var value by remember { mutableStateOf(prefs.getString(name, "").orEmpty()) }
                    OutlinedTextField(value = value, singleLine = true, label = { Text(label) },
                        onValueChange = { value = it; prefs.edit().putString(name, it).apply() },
                        visualTransformation = if (name == "key") PasswordVisualTransformation()
                            else androidx.compose.ui.text.input.VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun RemoteApiCard() {
    val context = LocalContext.current
    val prefs = remember { RemoteControlServer.prefs(context) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    SettingsSection(title = "Remote API") {
        SettingsCard {
            SettingsToggleRow(icon = Icons.Rounded.SettingsRemote, title = "Control from this Wi-Fi",
                subtitle = "Not encrypted. Turn on only on a network you trust.",
                enabled = enabled, onToggle = {
                    enabled = it
                    val edit = prefs.edit().putBoolean("enabled", it)
                    if (it) edit.putString("pin", RemoteControlServer.newPin())
                    edit.apply()
                })
            if (enabled) RemoteAccessInfo()
        }
    }
}

@Composable
private fun RemoteAccessInfo() {
    val context = LocalContext.current
    var addresses by remember { mutableStateOf(RemoteControlServer.addresses()) }
    var qrUrl by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) { kotlinx.coroutines.delay(2000); addresses = RemoteControlServer.addresses() }
    }
    Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        var expanded by remember { mutableStateOf(false) }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("Connection details", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Hide" else "Show") }
        }
        if (expanded) {
        if (addresses.isEmpty()) {
            Text("Link: http://<IP>:${RemoteControlServer.PORT}")
            Text("No IP found. Connect to Wi-Fi or turn on your hotspot.",
                style = MaterialTheme.typography.bodySmall)
        }
        addresses.forEach { ip ->
            val url = "http://$ip:${RemoteControlServer.PORT}"
            SelectionContainer { Text(url, style = MaterialTheme.typography.titleMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { qrUrl = url }) { Text("QR code") }
                OutlinedButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                    android.widget.Toast.makeText(context, "Link copied", android.widget.Toast.LENGTH_SHORT).show()
                }) { Text("Copy link") }
            }
        }
        Text("Password: ${RemoteControlServer.pin(context)}", style = MaterialTheme.typography.headlineSmall)
        Text("The other device must be on the same Wi-Fi or on this phone's hotspot. Keep music loaded.",
            style = MaterialTheme.typography.bodySmall)
        }
    }
    qrUrl?.let { url ->
        val bitmap = remember(url) { qrBitmap(url) }
        AlertDialog(
            onDismissRequest = { qrUrl = null },
            confirmButton = { TextButton(onClick = { qrUrl = null }) { Text("Close") } },
            title = { Text("Scan to open") },
            text = {
                Column {
                    androidx.compose.foundation.Image(bitmap.asImageBitmap(), "QR code for $url",
                        Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(url)
                }
            }
        )
    }
}

private fun qrBitmap(text: String): android.graphics.Bitmap {
    val size = 512
    val matrix = com.google.zxing.qrcode.QRCodeWriter()
        .encode(text, com.google.zxing.BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) -0x1000000 else -1 }
    return android.graphics.Bitmap.createBitmap(pixels, size, size, android.graphics.Bitmap.Config.ARGB_8888)
}
