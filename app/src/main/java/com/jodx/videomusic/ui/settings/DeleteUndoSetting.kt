package com.jodx.videomusic.ui.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import com.jodx.videomusic.data.DownloadDeleteScheduler

/**
 * How many seconds a download delete waits, after the "Are you sure" dialog,
 * before it goes through. Typed in by hand; 0 deletes straight after confirming.
 */
@Composable
internal fun DeleteUndoTimeRow() {
    val context = LocalContext.current
    var seconds by remember { mutableStateOf(DownloadDeleteScheduler.undoSeconds(context)) }
    var editing by remember { mutableStateOf(false) }

    SettingsRow(
        icon = Icons.Rounded.Timer,
        title = "Delete undo time",
        subtitle = if (seconds == 0) {
            "Off. A download is deleted right after you confirm"
        } else {
            "After you confirm, delete waits $seconds seconds. Press Undo in that time to cancel"
        },
        onClick = { editing = true },
        showChevron = true
    )

    if (editing) {
        var text by remember { mutableStateOf(seconds.toString()) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Delete undo time") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(3) },
                    singleLine = true,
                    label = { Text("Seconds (0 to ${DownloadDeleteScheduler.MAX_UNDO_SECONDS})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = (text.toIntOrNull() ?: DownloadDeleteScheduler.DEFAULT_UNDO_SECONDS)
                        .coerceIn(0, DownloadDeleteScheduler.MAX_UNDO_SECONDS)
                    DownloadDeleteScheduler.setUndoSeconds(context, value)
                    seconds = value
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text("Cancel") }
            }
        )
    }
}
