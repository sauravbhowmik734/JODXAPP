package com.jodx.videomusic.ui.instagram

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.instagram.InstagramLoginActivity
import com.jodx.videomusic.instagram.InstagramSession
import com.jodx.videomusic.ui.settings.SettingsCard
import com.jodx.videomusic.ui.settings.SettingsDetailScaffold
import com.jodx.videomusic.ui.settings.SettingsSection
import com.jodx.videomusic.ui.settings.SettingsToggleRow

@Composable
fun InstagramScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    InstagramSession.init(context)
    val connected by InstagramSession.connected.collectAsState()
    val showUpload by InstagramSession.showUpload.collectAsState()
    val username by InstagramSession.username.collectAsState()

    SettingsDetailScaffold(title = "Instagram", onBack = onBack) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (connected) "Connected as @$username" else "Not connected",
                    style = MaterialTheme.typography.titleMedium
                )
                // Sign out sits at the top once connected.
                if (connected) {
                    OutlinedButton(onClick = { InstagramSession.signOut() }) { Text("Sign out") }
                } else {
                    Button(onClick = { context.startActivity(Intent(context, InstagramLoginActivity::class.java)) }) {
                        Text("Sign in")
                    }
                }
            }
        }
        if (connected) {
            item {
                SettingsSection(title = "Upload") {
                    SettingsCard {
                        SettingsToggleRow(
                            icon = Icons.Rounded.CloudUpload,
                            title = "Show real upload button",
                            subtitle = "Adds an Instagram button under Comments in Reels",
                            enabled = showUpload,
                            onToggle = { InstagramSession.setShowUpload(it) }
                        )
                    }
                }
            }
        }
    }
}
