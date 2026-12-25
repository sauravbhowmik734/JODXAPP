package com.jodx.videomusic.ui.video

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jodx.videomusic.data.LikeStatus
import com.jodx.videomusic.data.VideoItem

/** YouTube-style action row for the fullscreen player: like, dislike, comments, save, share, more + "More videos". */
@Composable
internal fun FullscreenYtActionRow(
    likeStatus: LikeStatus?,
    likeCount: String?,
    videoId: String,
    videoTitle: String,
    nextVideo: VideoItem?,
    onLike: () -> Unit,
    onDislike: () -> Unit,
    onComments: () -> Unit,
    onSave: () -> Unit,
    onMore: () -> Unit,
    onOpenMoreVideos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(50))
                .background(Color.Black.copy(alpha = 0.45f))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val liked = likeStatus == LikeStatus.LIKE
            val disliked = likeStatus == LikeStatus.DISLIKE
            YtAction(if (liked) Icons.Rounded.ThumbUp else Icons.Outlined.ThumbUp, likeCount, onLike)
            YtAction(if (disliked) Icons.Rounded.ThumbDown else Icons.Outlined.ThumbDown, null, onDislike)
            YtAction(Icons.AutoMirrored.Rounded.Comment, null, onComments)
            YtAction(Icons.AutoMirrored.Rounded.PlaylistAdd, null, onSave)
            YtAction(Icons.AutoMirrored.Rounded.Send, null) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, videoTitle)
                    putExtra(Intent.EXTRA_TEXT, "$videoTitle\nhttps://youtu.be/$videoId")
                }
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            YtAction(Icons.Rounded.MoreHoriz, null, onMore)
        }
        if (nextVideo != null) {
            Spacer(Modifier.width(12.dp))
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(onClick = onOpenMoreVideos)
                    .padding(start = 14.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("More videos", color = Color.White, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.width(10.dp))
                AsyncImage(
                    model = nextVideo.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 52.dp, height = 30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.5.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(8.dp))
                )
            }
        }
    }
}

@Composable
private fun YtAction(icon: ImageVector, label: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        if (!label.isNullOrBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** "More videos" overlay: chips (Related / From channel / For you) + horizontal video cards. */
@Composable
internal fun FullscreenMoreVideosPanel(
    visible: Boolean,
    channelName: String,
    related: List<VideoItem>,
    onClose: () -> Unit,
    onSelect: (VideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by remember { mutableStateOf(0) }
    val fromChannel = remember(related, channelName) { related.filter { it.channelName == channelName } }
    val chips = listOf("Related", "From $channelName", "For you")
    val list = when (tab) {
        1 -> fromChannel.ifEmpty { related }
        2 -> related.reversed()
        else -> related
    }
    // Upright fullscreen keeps the panel at the bottom, near the thumb.
    val config = LocalConfiguration.current
    val portrait = config.screenHeightDp > config.screenWidthDp
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 4 },
        exit = fadeOut() + slideOutVertically { it / 4 },
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.82f))
                .clickable(onClick = onClose)
        ) {
            Column(
                Modifier
                    .align(if (portrait) Alignment.BottomCenter else Alignment.TopCenter)
                    .fillMaxWidth()
                    // Taps between the cards must not fall through and close the panel.
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .padding(horizontal = 24.dp)
                    .padding(top = 16.dp, bottom = if (portrait) 40.dp else 16.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("More videos", color = Color.White, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Icon(Icons.Rounded.Close, null, tint = Color.White,
                        modifier = Modifier.size(32.dp).clip(RoundedCornerShape(50)).clickable(onClick = onClose))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    chips.forEachIndexed { i, label ->
                        Text(
                            label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (i == tab) Color.Black else Color.White,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (i == tab) Color.White else Color.White.copy(alpha = 0.16f))
                                .clickable { tab = i }
                                .padding(horizontal = 16.dp, vertical = 9.dp)
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(list, key = { it.videoId }) { v ->
                        Column(Modifier.width(250.dp).clickable { onSelect(v); onClose() }) {
                            Box {
                                AsyncImage(
                                    model = v.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(14.dp))
                                )
                                if (v.duration > 0) {
                                    Text(
                                        ytClock(v.duration), color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                            .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(v.title, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text("${v.channelName}  ${v.viewCount}", color = Color.White.copy(alpha = 0.7f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

private fun ytClock(seconds: Long): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val sec = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
