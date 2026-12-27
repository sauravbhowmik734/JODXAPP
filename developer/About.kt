package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Code
import androidx.core.graphics.drawable.toBitmap
import com.jodx.videomusic.ui.theme.LocalAppColorScheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jodx.videomusic.BuildConfig

// =====================================================================
//  EDIT HERE - name, links, update repo and About text.
//  Logo: replace developer/logo/dev_photo.jpg (keep the same file name).
// =====================================================================

private const val APP_NAME = "JODX"
private const val DEVELOPER_NAME = "MR. Saurav"

/** GitHub "user/repo" whose latest release the app checks for updates. */
internal const val UPDATE_REPO = "sauravbhowmik734/JODXAPP"

private val developerLinks = listOf(
    "Instagram" to "https://www.instagram.com/its_saurav99",
    "YouTube" to "https://youtube.com/@saurav_creator0?si=PIyBb2nLPZl4KDxe",
    "Discord" to "https://discord.gg/aHUEsHPRw6",
    "Buy Me a Coffee" to "https://buymeacoffee.com/sauravbhowp",
    "GitHub" to "https://github.com/$UPDATE_REPO",
    "Official Website" to "https://jodx.wisp.uno/",
)

private const val ABOUT_TEXT =
    "JODX is a music and video app. Listen to songs, watch videos and Shorts, " +
        "save downloads and make the player look the way you like."

/** The last row of Settings; opens the About page. */
@Composable
internal fun AboutSettingsEntry(onCheckUpdate: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        SettingsHubRow(
            icon = Icons.Rounded.Info,
            title = "About",
            value = "$APP_NAME ${BuildConfig.VERSION_NAME}",
            onClick = { open = true },
        )
    }
    if (open) {
        AboutDialog(
            onClose = { open = false },
            onCheckUpdate = {
                open = false
                onCheckUpdate()
            },
        )
    }
}

@Composable
private fun AboutDialog(onClose: () -> Unit, onCheckUpdate: () -> Unit) {
    val context = LocalContext.current
    val appLogo = remember {
        context.packageManager.getApplicationIcon(context.packageName).toBitmap(432, 432).asImageBitmap()
    }
    val photo = remember {
        context.assets.open("dev_photo.jpg").use { BitmapFactory.decodeStream(it).asImageBitmap() }
    }
    val page = LocalAppColorScheme.current?.background ?: MaterialTheme.colorScheme.background
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = page, contentColor = MaterialTheme.colorScheme.onBackground) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                    Text("About", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Image(
                            bitmap = appLogo,
                            contentDescription = APP_NAME,
                            modifier = Modifier.size(112.dp).clip(RoundedCornerShape(32.dp)),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(APP_NAME, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Version ${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SettingsSection(title = "Update") {
                        SettingsCard {
                            SettingsHubRow(
                                icon = Icons.Rounded.SystemUpdate,
                                title = "Check for update",
                                value = "Installed ${BuildConfig.VERSION_NAME}",
                                onClick = onCheckUpdate,
                            )
                        }
                    }
                    SettingsSection(title = "Lead developer") {
                        SettingsCard {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Image(
                                    bitmap = photo,
                                    contentDescription = DEVELOPER_NAME,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(64.dp).clip(CircleShape),
                                )
                                Text(DEVELOPER_NAME, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    SettingsSection(title = "Developer social media") {
                        SettingsCard {
                            developerLinks.forEach { (name, url) ->
                                SettingsHubRow(
                                    icon = linkIcon(name),
                                    title = name,
                                    value = url.removePrefix("https://").removePrefix("www.").substringBefore('?'),
                                    onClick = { context.openExternal(url) },
                                )
                                SettingsDivider()
                            }
                        }
                    }
                    SettingsSection(title = "About the app") {
                        SettingsCard {
                            Text(
                                ABOUT_TEXT,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun linkIcon(name: String) = when (name) {
    "Instagram" -> Icons.Rounded.PhotoCamera
    "YouTube" -> Icons.Rounded.PlayCircle
    "Discord" -> Icons.Rounded.Forum
    "Buy Me a Coffee" -> Icons.Rounded.LocalCafe
    "Official Website" -> Icons.Rounded.Language
    else -> Icons.Rounded.Code
}
