package com.jodx.videomusic.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jodx.videomusic.data.DeviceSave
import com.jodx.videomusic.data.SaveCategory

/** One row in Storage that opens the page of save folders, one per kind of file. */
@Composable
internal fun SaveFolderRows() {
    var open by remember { mutableStateOf(false) }
    SettingsRow(
        icon = Icons.Rounded.SaveAlt,
        title = "Set folder",
        subtitle = "Choose where video, music, thumbnails and photos are saved",
        onClick = { open = true },
        showChevron = true
    )
    if (open) {
        Dialog(
            onDismissRequest = { open = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                SettingsDetailScaffold(title = "Set folder", onBack = { open = false }) {
                    SaveCategory.entries.forEach { category ->
                        item(key = category.name) { CategoryFolder(category) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryFolder(category: SaveCategory) {
    val context = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    val chosen = remember(changes) { DeviceSave.folder(context, category) != null }
    val name = remember(changes) { DeviceSave.folderName(context, category) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            DeviceSave.setFolder(context, category, uri)
            changes++
        }
    }
    SettingsSection(title = category.title) {
        SettingsCard {
            SettingsRow(
                icon = Icons.Rounded.SaveAlt,
                title = "Folder",
                subtitle = if (chosen) name ?: "Your chosen folder" else category.defaultPlace,
                onClick = { picker.launch(null) },
                showChevron = true
            )
            if (chosen) {
                SettingsRow(
                    icon = Icons.Rounded.SaveAlt,
                    title = "Use default",
                    subtitle = category.defaultPlace,
                    onClick = {
                        DeviceSave.setFolder(context, category, null)
                        changes++
                    }
                )
            }
        }
    }
}
