package com.jodx.videomusic.ui.channel

import com.jodx.videomusic.ui.components.GlassTopScaffold
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jodx.videomusic.ui.theme.liquidGlass

/** What the owner pages need to know about the signed-in user's own channel. */
data class OwnerChannelInfo(
    val channelId: String,
    val name: String,
    val handle: String?,
    val avatarUrl: String?,
    val bannerUrl: String?,
    val description: String?,
    val subscribersText: String?,
    val videoCountText: String?,
)

private fun studioUrl(channelId: String, path: String) =
    "https://studio.youtube.com/channel/$channelId/$path"

/** Opens a page in the browser. Never throws: a device with no browser just does nothing. */
internal fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/**
 * Replaces Subscribe on the user's own channel: Edit channel and Analytics.
 * Each opens a full-screen page. What cannot be done in the app yet opens the
 * exact YouTube Studio page for it instead of pretending.
 */
@Composable
internal fun OwnerChannelActions(info: OwnerChannelInfo, modifier: Modifier = Modifier) {
    var page by remember { mutableStateOf<Int?>(null) }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(
            onClick = { page = 0 },
            modifier = Modifier.weight(1f).height(44.dp).liquidGlass(RoundedCornerShape(50), 0.8f)
        ) { Text("Edit channel", maxLines = 1) }
        FilledTonalButton(
            onClick = { page = 1 },
            modifier = Modifier.weight(1f).height(44.dp).liquidGlass(RoundedCornerShape(50), 0.8f)
        ) { Text("Analytics", maxLines = 1) }
    }
    if (page != null) {
        Dialog(
            onDismissRequest = { page = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (page == 0) EditChannelPage(info) { page = null } else AnalyticsPage(info) { page = null }
            }
        }
    }
}

@Composable
private fun PageBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.liquidGlass(CircleShape, 0.8f)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onBackground)
        }
        Text(
            title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.padding(start = 12.dp)
        )
    }
}

@Composable
private fun EditChannelPage(info: OwnerChannelInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    val editUrl = studioUrl(info.channelId, "editing/details")
    val channelUrl = info.handle?.takeIf { it.isNotBlank() }
        ?.let { "https://www.youtube.com/$it" } ?: "https://www.youtube.com/channel/${info.channelId}"
    GlassTopScaffold(topBar = { PageBar("Edit channel", onBack) }) { glassPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = glassPadding.calculateTopPadding())) {
            Box(Modifier.fillMaxWidth().height(120.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
                AsyncImage(
                    model = info.bannerUrl, contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                )
                AsyncImage(
                    model = info.avatarUrl, contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.align(Alignment.Center).size(80.dp).clip(CircleShape)
                )
            }
            OwnerRow("Name", info.name, Icons.Rounded.Edit) { openExternalUrl(context, editUrl) }
            OwnerRow("Handle", info.handle.orEmpty(), Icons.Rounded.Edit) { openExternalUrl(context, editUrl) }
            OwnerRow("Channel URL", channelUrl, Icons.Rounded.ContentCopy) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Channel URL", channelUrl))
            }
            OwnerRow("Description", info.description.orEmpty().ifBlank { "Add description" }, Icons.Rounded.Edit) {
                openExternalUrl(context, editUrl)
            }
            Text(
                "Changing your name, handle, description, banner or picture opens YouTube Studio for now.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
private fun AnalyticsPage(info: OwnerChannelInfo, onBack: () -> Unit) {
    val context = LocalContext.current
    GlassTopScaffold(topBar = { PageBar("Analytics", onBack) }) { glassPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = glassPadding.calculateTopPadding()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = info.avatarUrl, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(CircleShape)
                )
                Column(Modifier.padding(start = 14.dp)) {
                    Text(
                        info.subscribersText ?: "Subscribers",
                        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    info.videoCountText?.let {
                        Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Text(
                "Views, likes, comments, shares, recent views, top content and your audience are shown by YouTube Studio.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 16.dp)
            )
            listOf(
                "Overview" to "analytics/tab-overview/period-default",
                "Content" to "analytics/tab-content/period-default",
                "Audience" to "analytics/tab-audience/period-default",
            ).forEach { (label, path) ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .liquidGlass(RoundedCornerShape(16.dp), 0.8f)
                        .clickable { openExternalUrl(context, studioUrl(info.channelId, path)) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun OwnerRow(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onBackground
            )
        }
        Icon(icon, null, tint = MaterialTheme.colorScheme.onBackground)
    }
}
