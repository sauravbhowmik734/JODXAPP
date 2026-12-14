package com.jodx.videomusic.ui.upload

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

/**
 * The Post tab: the same composer YouTube's Create screen opens (channel, Public,
 * "Post an update to your fans", image attach).
 *
 * Publishing is deliberately not wired. Community posts have no endpoint JODX can
 * call: the public Data API's posts.insert needs OAuth, which this app does not
 * hold (it works from the signed-in web session), and the web session's own
 * create-post request has not been probed on a live account. Per CLAUDE.md an
 * InnerTube shape is not written from recall, so Post says so instead of failing
 * silently. When the request has been probed, [onPost] is the only place to wire.
 */
@Composable
internal fun PostScreen(
    channelName: String,
    avatarUrl: String?,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<Uri?>(null) }
    var showUnavailable by remember { mutableStateOf(false) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) image = uri
    }
    val canPost = text.isNotBlank() || image != null

    if (showUnavailable) AlertDialog(
        onDismissRequest = { showUnavailable = false },
        title = { Text("Posting isn't available yet") },
        text = {
            Text(
                "JODX can't publish community posts to your channel yet. " +
                    "Your text and image stay here until you close this screen."
            )
        },
        confirmButton = { TextButton(onClick = { showUnavailable = false }) { Text("OK") } },
    )

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Rounded.Close, "Close", tint = MaterialTheme.colorScheme.onBackground)
            }
            Text(
                "Create post",
                color = MaterialTheme.colorScheme.onBackground,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            Text(
                "Post",
                color = if (canPost) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (canPost) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(enabled = canPost) { showUnavailable = true }
                    .padding(horizontal = 22.dp, vertical = 12.dp),
            )
        }

        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = avatarUrl, contentDescription = null,
                modifier = Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            )
            Column(Modifier.padding(start = 14.dp)) {
                Text(
                    channelName.ifBlank { "Your channel" },
                    color = MaterialTheme.colorScheme.onBackground,
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(
                    Modifier
                        .padding(top = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Language, null, tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(20.dp))
                    Text(
                        "Public",
                        color = MaterialTheme.colorScheme.onBackground,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        TextField(
            value = text,
            onValueChange = { text = it.take(1500) },
            placeholder = { Text("Post an update to your fans", style = MaterialTheme.typography.titleLarge) },
            textStyle = MaterialTheme.typography.titleMedium,
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.fillMaxWidth().weight(1f),
        )

        val attached = image
        if (attached != null) Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            AsyncImage(
                model = attached, contentDescription = "Attached image",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(width = 120.dp, height = 120.dp).clip(RoundedCornerShape(14.dp)),
            )
            IconButton(
                onClick = { image = null },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0xAA000000)),
            ) { Icon(Icons.Rounded.Close, "Remove image", tint = Color.White, modifier = Modifier.size(18.dp)) }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = {
                pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Icon(Icons.Rounded.Image, "Add image", tint = MaterialTheme.colorScheme.onBackground, modifier = Modifier.size(30.dp)) }
        }
    }
}
