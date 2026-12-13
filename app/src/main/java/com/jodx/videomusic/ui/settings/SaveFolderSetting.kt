package com.jodx.videomusic.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.jodx.videomusic.data.DeviceSave

/**
 * Where the Save button puts files. Pick a folder once; until then Save goes to
 * Downloads/JODX. Tapping while one is set lets the user change it, and the
 * second row clears it.
 */
@Composable
internal fun SaveFolderRows() {
    val context = LocalContext.current
    var name by remember { mutableStateOf(DeviceSave.folderName(context)) }
    var hasFolder by remember { mutableStateOf(DeviceSave.folder(context) != null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            DeviceSave.setFolder(context, uri)
            hasFolder = true
            name = DeviceSave.folderName(context)
        }
    }
    SettingsRow(
        icon = Icons.Rounded.SaveAlt,
        title = "Save folder",
        subtitle = if (hasFolder) "Save puts files in: ${name ?: "your chosen folder"}"
        else "Not chosen. Save uses Downloads/JODX. Tap to pick a folder",
        onClick = { picker.launch(null) },
        showChevron = true
    )
    if (hasFolder) {
        SettingsRow(
            icon = Icons.Rounded.SaveAlt,
            title = "Use Downloads/JODX again",
            subtitle = "Forget the chosen save folder",
            onClick = {
                DeviceSave.setFolder(context, null)
                hasFolder = false
                name = null
            }
        )
    }
}
