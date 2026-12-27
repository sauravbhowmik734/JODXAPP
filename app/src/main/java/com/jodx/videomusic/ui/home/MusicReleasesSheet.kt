package com.jodx.videomusic.ui.home

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jodx.videomusic.R
import com.jodx.videomusic.data.MusicReleaseNotification
import com.jodx.videomusic.data.MusicReleaseReason
import com.jodx.videomusic.ui.components.AdaptiveModalSheet
import com.jodx.videomusic.ui.theme.liquidGlass

/**
 * The music release bell's inbox: new releases from artists the user listens
 * to, the way the video bell lists new uploads.
 *
 * Two parts, New and Earlier, split by what the user had already seen when the
 * sheet opened ([MusicReleaseNotification.isRead] is only written when it
 * closes, so the split does not collapse under the reader's eyes). A tap opens
 * the release's album page; the caller decides what that means.
 *
 * [pushToggle] is the slot for the button that sends the same alerts to the
 * phone's notification shade, drawn beside Refresh.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MusicReleasesSheet(
    releases: List<MusicReleaseNotification>,
    isChecking: Boolean,
    onRefresh: () -> Unit,
    onReleaseClick: (MusicReleaseNotification) -> Unit,
    onDismiss: () -> Unit,
    pushToggle: @Composable () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    val unread = releases.count { !it.isRead }

    AdaptiveModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.mrs_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                if (unread > 0) {
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.liquidGlass(CircleShape, 0.8f)
                    ) {
                        Text(
                            text = stringResource(R.string.ns_new_count, unread),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                pushToggle()
                if (isChecking) {
                    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        LoadingIndicator(modifier = Modifier.size(28.dp))
                    }
                } else {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.liquidGlass(CircleShape, 0.8f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.mrs_refresh)
                        )
                    }
                }
            }

            if (releases.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isChecking) {
                        LoadingIndicator(color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsNone,
                            contentDescription = null,
                            modifier = Modifier.size(56.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.mrs_empty_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.mrs_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    releaseSection(
                        title = R.string.ns_section_new,
                        items = releases.filterNot { it.isRead },
                        onClick = onReleaseClick
                    )
                    releaseSection(
                        title = R.string.ns_section_earlier,
                        items = releases.filter { it.isRead },
                        onClick = onReleaseClick
                    )
                }
            }
        }
    }
}

/** One headed run of releases; draws nothing at all when it has none. */
private fun LazyListScope.releaseSection(
    title: Int,
    items: List<MusicReleaseNotification>,
    onClick: (MusicReleaseNotification) -> Unit,
) {
    if (items.isEmpty()) return
    item(key = "header_$title", contentType = "header") {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 2.dp)
        )
    }
    items(
        items = items,
        key = { it.id },
        contentType = { "release" }
    ) { release ->
        Box(modifier = Modifier.animateItem()) {
            ReleaseRow(release, onClick = { onClick(release) })
        }
    }
}

@Composable
private fun ReleaseRow(release: MusicReleaseNotification, onClick: () -> Unit) {
    val unread = !release.isRead
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Unread dot, as in the video inbox.
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (unread) MaterialTheme.colorScheme.primary
                    else androidx.compose.ui.graphics.Color.Transparent
                )
        )
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center
        ) {
            if (release.thumbnailUrl != null) {
                AsyncImage(
                    model = release.thumbnailUrl,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = release.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            // "Artist · Single · 2026": the type and year are only there when
            // the artist page served them.
            val detail = listOfNotNull(
                release.releaseType?.let { stringResource(it.labelRes) },
                release.releaseYear?.toString(),
                when (release.reason) {
                    MusicReleaseReason.LISTENED -> null
                    MusicReleaseReason.FOLLOWED -> stringResource(R.string.mrs_reason_followed)
                    MusicReleaseReason.RELATED -> stringResource(R.string.mrs_reason_related)
                }
            ).joinToString(" · ")
            Text(
                text = if (detail.isBlank()) release.artistName
                else stringResource(R.string.mrs_byline, release.artistName, detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            // Timed from when this device first saw it: the artist page says
            // a year, not a moment.
            val time = remember(release.firstSeenMs) {
                DateUtils.getRelativeTimeSpanString(
                    release.firstSeenMs,
                    System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE
                ).toString()
            }
            Text(
                text = time,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
