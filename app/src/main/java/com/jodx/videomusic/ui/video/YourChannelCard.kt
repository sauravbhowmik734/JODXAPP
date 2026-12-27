package com.jodx.videomusic.ui.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jodx.videomusic.ui.theme.liquidGlass

/**
 * The signed-in channel at the top of the video Library, kept short: a small
 * avatar with name and handle, a switch-account button, then View channel and
 * Upload. Both buttons are the same tonal glass style as the rest of the app.
 */
@Composable
internal fun YourChannelCard(
    name: String,
    handle: String?,
    avatarUrl: String?,
    onViewChannel: (() -> Unit)?,
    onUpload: () -> Unit,
    onSwitchAccount: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(CircleShape)
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (!handle.isNullOrBlank()) {
                    Text(
                        text = handle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (onSwitchAccount != null) {
                IconButton(
                    onClick = onSwitchAccount,
                    modifier = Modifier.liquidGlass(CircleShape, 0.8f)
                ) {
                    Icon(
                        Icons.Rounded.SwapHoriz,
                        contentDescription = "Change account",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (onViewChannel != null) {
                FilledTonalButton(
                    onClick = onViewChannel,
                    modifier = Modifier.weight(1f).height(40.dp).liquidGlass(RoundedCornerShape(50), 0.8f)
                ) { Text("View channel", style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            }
            FilledTonalButton(
                onClick = onUpload,
                modifier = Modifier.weight(1f).height(40.dp).liquidGlass(RoundedCornerShape(50), 0.8f)
            ) { Text("Upload", style = MaterialTheme.typography.labelLarge, maxLines = 1) }
        }
    }
}
