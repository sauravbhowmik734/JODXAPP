package com.jodx.videomusic.ui.downloads
import androidx.compose.material3.TopAppBarDefaults
import com.jodx.videomusic.ui.components.GlassTopScaffold
import com.jodx.videomusic.ui.theme.liquidGlass
import com.jodx.videomusic.R
import androidx.compose.ui.res.stringResource

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItemDefaults
import com.jodx.videomusic.ui.components.segmentedRowShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.jodx.videomusic.data.DownloadMediaType
import com.jodx.videomusic.data.DownloadProgress
import com.jodx.videomusic.data.DownloadRepository
import com.jodx.videomusic.data.DownloadRequest
import com.jodx.videomusic.data.DownloadStatus
import com.jodx.videomusic.data.DownloadedVideo
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.ui.upload.UploadUiState
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.rotate
import com.jodx.videomusic.data.DownloadDeleteScheduler
import com.jodx.videomusic.data.LocalVideoThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DownloadsTab(val label: String) {
    MUSIC("Music"),
    VIDEO("Video"),
    /** Only offered while an upload exists (running, finished or failed). */
    UPLOAD("Upload")
}

/**
 * Outer radius of a connected group. Matches the track list on the album and
 * playlist page (`PlaylistDetailScreen`).
 *
 * Internal rather than private because [DownloadedPlaylistCard] is the head of
 * one of these groups and has to round its top by the same amount; a second
 * literal there is how the header and its tracks drift into two containers.
 */
internal val SEGMENT_CORNER = 28.dp

/** A delete waiting on the confirm dialog. */
private data class DeleteRequest(
    val kind: DownloadDeleteScheduler.Kind,
    val id: String,
    val title: String
)

/**
 * Shape for one row of a flat list (in progress, downloaded songs, videos):
 * Material 3 Expressive segmented rows, [ListItemDefaults.SegmentedGap] apart.
 * A downloaded playlist's own group keeps [SEGMENT_CORNER] and dividers, since
 * its card owns the group's top and animates it.
 */
private fun segmentedShape(index: Int, count: Int): Shape = segmentedRowShape(index, count)

/**
 * Shape for a row inside a group whose top is already drawn by a header - an
 * expanded playlist's tracks. Only the last row rounds, because the header owns
 * the group's top corners and rounding the first row too would put a seam
 * across the middle of one container.
 */
private fun expandedTrackShape(index: Int, count: Int): Shape =
    if (index == count - 1) {
        RoundedCornerShape(bottomStart = SEGMENT_CORNER, bottomEnd = SEGMENT_CORNER)
    } else {
        RectangleShape
    }

/**
 * Hairline between connected rows, inset past the artwork so it aligns with the
 * text column rather than cutting the whole row in half.
 */
@Composable
private fun SegmentDivider(inset: Dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = inset),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    )
}

/**
 * Downloads library, split by media type.
 *
 * Music and video are genuinely different things - one feeds the queue, the
 * other opens the video player - so they get separate tabs rather than one
 * mixed list. In-flight transfers appear under the tab they belong to, so a
 * video downloading while the Music tab is open is not silently invisible.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DownloadsScreen(
    downloadedSongs: List<Song>,
    downloadedVideos: List<DownloadedVideo>,
    activeDownloads: Map<String, DownloadProgress>,
    onBack: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onPlayQueue: (List<Song>, Song) -> Unit = { _, song -> onPlaySong(song) },
    onPlayVideo: (List<DownloadedVideo>, DownloadedVideo) -> Unit,
    onDeleteDownload: (String) -> Unit,
    onDeleteVideo: (String) -> Unit,
    onCancelDownload: (String) -> Unit,
    onRetryDownload: (DownloadRequest) -> Unit,
    onPauseDownload: (String) -> Unit,
    onResumeDownload: (String) -> Unit,
    initiallyShowVideos: Boolean = false,
    onCancelAll: () -> Unit,
    uploadState: UploadUiState = UploadUiState.Idle,
    onDismissUpload: () -> Unit = {},
    /** Rescans downloads from files. Runs off the main thread. */
    onRefresh: () -> Unit = {},
    /** Plays a video download that is still finishing, from its completed video and audio files. */
    onPlayPreview: (DownloadProgress) -> Unit = {},
    modifier: Modifier = Modifier
) {
    // v1.78: the one thing that keeps phones from killing a background download
    // is being exempt from battery optimisation. Ask once, while one is running.
    val batteryContext = LocalContext.current
    LaunchedEffect(activeDownloads.isNotEmpty()) {
        if (activeDownloads.isEmpty()) return@LaunchedEffect
        runCatching {
            val power = batteryContext.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
            val prefs = batteryContext.getSharedPreferences("jodx_download_prefs", android.content.Context.MODE_PRIVATE)
            if (!power.isIgnoringBatteryOptimizations(batteryContext.packageName) &&
                !prefs.getBoolean("asked_battery_exemption", false)
            ) {
                prefs.edit().putBoolean("asked_battery_exemption", true).apply()
                batteryContext.startActivity(
                    android.content.Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + batteryContext.packageName)
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    // The Upload tab appears by itself when an upload starts and goes when it is dismissed.
    val hasUpload = uploadState !is UploadUiState.Idle
    val tabs = remember(hasUpload) {
        if (hasUpload) DownloadsTab.entries.toList() else DownloadsTab.entries.filter { it != DownloadsTab.UPLOAD }
    }
    var selectedTab by rememberSaveable { mutableStateOf(if (initiallyShowVideos) DownloadsTab.VIDEO else DownloadsTab.MUSIC) }

    // Split by the media type of the request itself rather than by which list
    // the finished item lands in, so queued and failed entries route correctly
    // before anything has completed.
    val musicProgress = activeDownloads.values
        .filter { it.request.type == DownloadMediaType.MUSIC }
        .sortedBy { it.status.ordinal }
    val videoProgress = activeDownloads.values
        .filter { it.request.type == DownloadMediaType.VIDEO }
        .sortedBy { it.status.ordinal }

    LaunchedEffect(hasUpload) {
        if (!hasUpload && selectedTab == DownloadsTab.UPLOAD) selectedTab = DownloadsTab.VIDEO
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val spin = rememberInfiniteTransition(label = "refreshSpin")
    val spinAngle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "refreshAngle"
    )

    // Cancel, pause and Stop all always ask first.
    var confirmAction by remember { mutableStateOf<DownloadConfirm?>(null) }
    val askCancel: (String) -> Unit = { confirmAction = DownloadConfirm.Cancel(it) }
    val askPause: (String) -> Unit = { confirmAction = DownloadConfirm.Pause(it) }
    confirmAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text("Are you sure?") },
            text = {
                Text(
                    when (action) {
                        is DownloadConfirm.Cancel -> "Cancel this download? What has been downloaded so far will be lost."
                        is DownloadConfirm.Pause -> "Pause this download?"
                        DownloadConfirm.StopAll -> "Stop all downloads? Everything in progress will be cancelled."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAction = null
                    when (action) {
                        is DownloadConfirm.Cancel -> onCancelDownload(action.id)
                        is DownloadConfirm.Pause -> onPauseDownload(action.id)
                        DownloadConfirm.StopAll -> onCancelAll()
                    }
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { confirmAction = null }) { Text("No") } }
        )
    }

    // Deletes wait behind a confirm dialog and then a countdown with Undo.
    val pendingDeletes by DownloadDeleteScheduler.pending.collectAsState()
    var confirmDelete by remember { mutableStateOf<DeleteRequest?>(null) }
    val askDeleteSong: (String) -> Unit = { id ->
        confirmDelete = DeleteRequest(
            DownloadDeleteScheduler.Kind.SONG, id,
            downloadedSongs.firstOrNull { it.id == id }?.title.orEmpty()
        )
    }
    val askDeleteVideo: (String) -> Unit = { id ->
        confirmDelete = DeleteRequest(
            DownloadDeleteScheduler.Kind.VIDEO, id,
            downloadedVideos.firstOrNull { it.id == id }?.title.orEmpty()
        )
    }
    val undoSong: (String) -> Unit = { DownloadDeleteScheduler.cancel(DownloadDeleteScheduler.Kind.SONG, it) }
    val undoVideo: (String) -> Unit = { DownloadDeleteScheduler.cancel(DownloadDeleteScheduler.Kind.VIDEO, it) }

    confirmDelete?.let { request ->
        val seconds = remember(request) { DownloadDeleteScheduler.undoSeconds(context) }
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this download?") },
            text = {
                Text(
                    buildString {
                        if (request.title.isNotBlank()) append("\"${request.title}\" will be deleted from your phone.")
                        else append("This file will be deleted from your phone.")
                        if (seconds > 0) append(" After you press Delete you get $seconds seconds to undo.")
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    DownloadDeleteScheduler.schedule(context, request.kind, request.id, seconds)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    val activeCount = activeDownloads.values.count {
        it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
    }

    val tabHaptics = com.jodx.videomusic.util.rememberJODXHaptics()

    GlassTopScaffold(
        topBar = {
            Column {
TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = androidx.compose.ui.graphics.Color.Transparent), 
                title = {
                    Column {
                        Text(stringResource(R.string.fab_downloads))
                        Text(
                            text = buildString {
                                append("${downloadedSongs.size} songs")
                                append(" • ${downloadedVideos.size} videos")
                                if (activeCount > 0) append(" • $activeCount active")
                                if (uploadState is UploadUiState.Uploading) append(" • uploading")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            if (!refreshing) {
                                refreshing = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { onRefresh() }
                                    } finally {
                                        refreshing = false
                                    }
                                }
                            }
                        },
                        enabled = !refreshing,
                        modifier = Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "Refresh",
                            modifier = Modifier.rotate(if (refreshing) spinAngle else 0f)
                        )
                    }
                    if (activeCount > 0) {
                        TextButton(onClick = { confirmAction = DownloadConfirm.StopAll }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text(stringResource(R.string.stop_all)) }
                    }
                },
    modifier = Modifier.liquidGlass(androidx.compose.ui.graphics.RectangleShape, 0.8f)
)
            if (!com.jodx.videomusic.ui.theme.currentWindowLayout().supportsTwoPanes) {
Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = selectedTab == tab
                    val pending = when (tab) {
                        DownloadsTab.MUSIC -> musicProgress.size
                        DownloadsTab.VIDEO -> videoProgress.size
                        DownloadsTab.UPLOAD -> if (uploadState is UploadUiState.Uploading) 1 else 0
                    }
                    ToggleButton(
                        checked = selected,
                        onCheckedChange = {
                            if (!selected) {
                                tabHaptics.subtle()
                                selectedTab = tab
                            }
                        },
                        modifier = (Modifier
                            .weight(1f)
                            .height(48.dp)).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f),
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            tabs.lastIndex ->
                                ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(
                            imageVector = when (tab) {
                                DownloadsTab.MUSIC -> Icons.Rounded.MusicNote
                                DownloadsTab.VIDEO -> Icons.Rounded.Videocam
                                DownloadsTab.UPLOAD -> Icons.Rounded.Upload
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (pending > 0) "${tab.label} ($pending)" else tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
            }
            }
        }
    ) { paddingValues ->
        val downloadsWindow = com.jodx.videomusic.ui.theme.currentWindowLayout()
        if (downloadsWindow.supportsTwoPanes) {
            // Wide window: both download kinds at once, a column each, rather
            // than a pager that shows half the library at a time on a screen
            // with room for all of it. The tab strip above becomes redundant,
            // so it is not drawn.
            Row(
                modifier = modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                DownloadsPane(
                    title = DownloadsTab.MUSIC.label,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    MusicTab(
                        songs = downloadedSongs,
                        progress = musicProgress,
                        onPlayQueue = onPlayQueue,
                        onDelete = askDeleteSong,
                        pendingDeletes = pendingDeletes,
                        onUndoDelete = undoSong,
                        onCancel = askCancel,
                        onRetry = onRetryDownload,
                        onPause = askPause,
                        onResume = onResumeDownload,
                        onPlayPreview = onPlayPreview
                    )
                }
                VerticalDivider(
                    modifier = Modifier.fillMaxHeight(),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                DownloadsPane(
                    title = DownloadsTab.VIDEO.label,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                ) {
                    VideoTab(
                        videos = downloadedVideos,
                        progress = videoProgress,
                        onPlay = { video -> onPlayVideo(downloadedVideos, video) },
                        onDelete = askDeleteVideo,
                        pendingDeletes = pendingDeletes,
                        onUndoDelete = undoVideo,
                        onCancel = askCancel,
                        onRetry = onRetryDownload,
                        onPause = askPause,
                        onResume = onResumeDownload,
                        onPlayPreview = onPlayPreview
                    )
                }
                if (hasUpload) {
                    VerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )
                    DownloadsPane(
                        title = DownloadsTab.UPLOAD.label,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        UploadTab(state = uploadState, onDismiss = onDismissUpload)
                    }
                }
            }
            return@GlassTopScaffold
        }
        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(bottom = paddingValues.calculateBottomPadding())
        ) {
            val listTop = paddingValues.calculateTopPadding()
            // M3 Expressive connected button group, matching LibraryScreen's
            // view switcher.
            

            // Swipeable, the same as the Library tabs and for the same reason:
            // two tabs, each its own scroller, and nothing shared above them
            // that a pager would displace. See docs/channels.md for why the
            // channel page is the one tab strip that deliberately does not get
            // this.
            val pagerState = rememberPagerState(
                initialPage = tabs.indexOf(selectedTab).coerceAtLeast(0),
                pageCount = { tabs.size }
            )
            LaunchedEffect(selectedTab, tabs) {
                val target = tabs.indexOf(selectedTab).coerceAtLeast(0)
                if (pagerState.currentPage != target) {
                    pagerState.animateScrollToPage(target)
                }
            }
            val openTab by rememberUpdatedState(selectedTab)
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.settledPage }.collect { page ->
                    val settled = tabs.getOrNull(page)
                    if (settled != null && settled != openTab) {
                        tabHaptics.subtle()
                        selectedTab = settled
                    }
                }
            }
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 0,
                key = { tabs[it].name }
            ) { page ->
                when (tabs[page]) {
                    DownloadsTab.MUSIC -> MusicTab(
                        topRoom = listTop,
                        songs = downloadedSongs,
                        progress = musicProgress,
                        onPlayQueue = onPlayQueue,
                        onDelete = askDeleteSong,
                        pendingDeletes = pendingDeletes,
                        onUndoDelete = undoSong,
                        onCancel = askCancel,
                        onRetry = onRetryDownload,
                        onPause = askPause,
                        onResume = onResumeDownload,
                        onPlayPreview = onPlayPreview
                    )

                    DownloadsTab.VIDEO -> VideoTab(
                        topRoom = listTop,
                        videos = downloadedVideos,
                        progress = videoProgress,
                        onPlay = { video -> onPlayVideo(downloadedVideos, video) },
                        onDelete = askDeleteVideo,
                        pendingDeletes = pendingDeletes,
                        onUndoDelete = undoVideo,
                        onCancel = askCancel,
                        onRetry = onRetryDownload,
                        onPause = askPause,
                        onResume = onResumeDownload,
                        onPlayPreview = onPlayPreview
                    )

                    DownloadsTab.UPLOAD -> Box(Modifier.padding(top = listTop)) {
                        UploadTab(state = uploadState, onDismiss = onDismissUpload)
                    }
                }
            }
        }
    }
}

/**
 * One column of the wide-window downloads layout: a small label over the tab's
 * own scrolling content, so the two side-by-side panes read as two lists rather
 * than an unlabelled split.
 */
@Composable
private fun DownloadsPane(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp)
        )
        Box(modifier = Modifier.fillMaxSize()) { content() }
    }
}

@Composable
private fun MusicTab(
    songs: List<Song>,
    progress: List<DownloadProgress>,
    onPlayQueue: (List<Song>, Song) -> Unit,
    onDelete: (String) -> Unit,
    pendingDeletes: Map<String, Int>,
    onUndoDelete: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (DownloadRequest) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onPlayPreview: (DownloadProgress) -> Unit,
    topRoom: androidx.compose.ui.unit.Dp = 0.dp
) {
    val context = LocalContext.current
    val repository = remember(context) { DownloadRepository.getInstance(context) }
    val playlists by repository.playlistStore.playlists.collectAsState()
    var expandedPlaylist by rememberSaveable { mutableStateOf<String?>(null) }

    // Resolved once per change rather than inside the lazy scope: offlineSongs
    // indexes the whole downloads list, and doing that per playlist on every
    // recomposition of the list body is a pass over every download for every
    // card on screen.
    val offline = remember(playlists, songs) {
        playlists.map { playlist -> playlist to playlist.offlineSongs(songs) }
    }

    // No spacedBy: rows in a connected group sit flush and are separated by
    // dividers, not gaps. Section spacing is added explicitly instead.
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp + topRoom, bottom = 16.dp)
    ) {
        if (offline.isNotEmpty()) {
            item(key = "playlists_header") {
                SectionHeader(stringResource(R.string.section_playlists))
            }
            offline.forEach { (playlist, available) ->
                val isExpanded = expandedPlaylist == playlist.id
                item(key = "pl_${playlist.id}") {
                    DownloadedPlaylistCard(
                        playlist = playlist,
                        available = available,
                        expanded = isExpanded,
                        onClick = {
                            // An accordion: opening one closes the other, so a
                            // long playlist can never bury the rest of the tab.
                            expandedPlaylist = if (isExpanded) null else playlist.id
                        },
                        onPlay = {
                            available.firstOrNull()?.let { onPlayQueue(available, it) }
                        },
                        modifier = Modifier.animateItem()
                    )
                }
                if (isExpanded) {
                    if (available.isEmpty()) {
                        item(key = "pl_${playlist.id}_empty") {
                            DownloadedPlaylistEmptyRow(modifier = Modifier.animateItem())
                        }
                    } else {
                        // The tracks stay separate lazy items rather than living
                        // inside the card behind an AnimatedVisibility: a
                        // downloaded playlist runs to hundreds of rows, and an
                        // expand animation that composes all of them at once is
                        // paid on every open. animateItem gives the same fade
                        // and the same settle of everything below, one row at a
                        // time, off the list itself.
                        itemsIndexed(
                            items = available,
                            // Occurrence-qualified: a playlist may legitimately
                            // list the same track twice, so the id alone would
                            // collide and crash the list.
                            key = { index, song -> "pl_${playlist.id}_${song.id}_$index" }
                        ) { index, song ->
                            Column(modifier = Modifier.animateItem()) {
                                SegmentDivider(inset = 74.dp)
                                DownloadedRow(
                                    title = song.title,
                                    subtitle = song.artist,
                                    artworkUrl = song.albumArtUri?.toString()
                                        ?: song.thumbnailUrl,
                                    fallbackIcon = Icons.Rounded.MusicNote,
                                    shape = expandedTrackShape(index, available.size),
                                    mediaId = song.id,
                                    pendingSeconds = pendingDeletes[DownloadDeleteScheduler.key(DownloadDeleteScheduler.Kind.SONG, song.id)],
                                    onUndo = { onUndoDelete(song.id) },
                                    onPlay = { onPlayQueue(available, song) },
                                    onDelete = { onDelete(song.id) }
                                )
                            }
                        }
                    }
                }
                item(key = "pl_${playlist.id}_gap") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
            item(key = "playlists_gap") { Spacer(modifier = Modifier.height(12.dp)) }
        }

        if (progress.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.in_progress)) }
            itemsIndexed(progress, key = { _, it -> "p_${it.songId}" }) { index, item ->
                ProgressCard(
                    item = item,
                    shape = segmentedShape(index, progress.size),
                    onCancel = onCancel,
                    onRetry = onRetry,
                    onPause = onPause,
                    onResume = onResume,
                    onPlayPreview = onPlayPreview
                )
                if (index < progress.lastIndex) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
            }
            item { Spacer(modifier = Modifier.height(24.dp)) }
        }

        if (songs.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.song_options_downloaded)) }
            itemsIndexed(songs, key = { _, it -> "s_${it.id}" }) { index, song ->
                DownloadedRow(
                    title = song.title,
                    subtitle = song.artist,
                    artworkUrl = song.thumbnailUrl ?: song.albumArtUri?.toString(),
                    fallbackIcon = Icons.Rounded.MusicNote,
                    shape = segmentedShape(index, songs.size),
                    mediaId = song.id,
                    pendingSeconds = pendingDeletes[DownloadDeleteScheduler.key(DownloadDeleteScheduler.Kind.SONG, song.id)],
                    onUndo = { onUndoDelete(song.id) },
                    onPlay = { onPlayQueue(songs, song) },
                    onDelete = { onDelete(song.id) }
                )
                if (index < songs.lastIndex) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
            }
        }

        if (songs.isEmpty() && progress.isEmpty() && offline.isEmpty()) {
            item { EmptyState("No downloaded music", Icons.Rounded.MusicNote) }
        }
    }
}

@Composable
private fun VideoTab(
    videos: List<DownloadedVideo>,
    progress: List<DownloadProgress>,
    onPlay: (DownloadedVideo) -> Unit,
    onDelete: (String) -> Unit,
    pendingDeletes: Map<String, Int>,
    onUndoDelete: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRetry: (DownloadRequest) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onPlayPreview: (DownloadProgress) -> Unit,
    topRoom: androidx.compose.ui.unit.Dp = 0.dp
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp + topRoom, bottom = 16.dp)
    ) {
        if (progress.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.in_progress)) }
            itemsIndexed(progress, key = { _, it -> "p_${it.songId}" }) { index, item ->
                ProgressCard(
                    item = item,
                    shape = segmentedShape(index, progress.size),
                    onCancel = onCancel,
                    onRetry = onRetry,
                    onPause = onPause,
                    onResume = onResume,
                    onPlayPreview = onPlayPreview
                )
                if (index < progress.lastIndex) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
            }
            item { Spacer(modifier = Modifier.height(24.dp)) }
        }

        if (videos.isNotEmpty()) {
            item { SectionHeader(stringResource(R.string.song_options_downloaded)) }
            itemsIndexed(videos, key = { _, it -> "v_${it.id}" }) { index, video ->
                DownloadedRow(
                    title = video.title,
                    subtitle = listOfNotNull(video.channelName, video.quality)
                        .filter { it.isNotBlank() }
                        .joinToString(" • "),
                    artworkUrl = video.thumbnailUrl,
                    fallbackIcon = Icons.Rounded.Videocam,
                    shape = segmentedShape(index, videos.size),
                    wideArtwork = true,
                    mediaId = video.id,
                    video = true,
                    // Videos picked up from a file have no thumbnail URL, and a
                    // remote one can fail offline: draw a frame of the file itself.
                    fallbackModel = LocalVideoThumbnail(video.uri),
                    pendingSeconds = pendingDeletes[DownloadDeleteScheduler.key(DownloadDeleteScheduler.Kind.VIDEO, video.id)],
                    onUndo = { onUndoDelete(video.id) },
                    onPlay = { onPlay(video) },
                    onDelete = { onDelete(video.id) }
                )
                if (index < videos.lastIndex) Spacer(Modifier.height(ListItemDefaults.SegmentedGap))
            }
        }

        if (videos.isEmpty() && progress.isEmpty()) {
            item { EmptyState("No downloaded videos", Icons.Rounded.Videocam) }
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, bottom = 10.dp)
    )
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024L * 1024 -> "%.1f MB/s".format(bytesPerSec / (1024f * 1024f))
    else -> "%d KB/s".format(bytesPerSec / 1024)
}

private fun formatEta(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ProgressCard(
    item: DownloadProgress,
    shape: Shape,
    onCancel: (String) -> Unit,
    onRetry: (DownloadRequest) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onPlayPreview: (DownloadProgress) -> Unit
) {
    val failed = item.status == DownloadStatus.FAILED
    val queued = item.status == DownloadStatus.QUEUED
    val paused = item.status == DownloadStatus.PAUSED
    val running = !failed && !queued && !paused
    // While the file is being put together, the bar and the numbers follow that work.
    val finishFraction = if (item.finishing && item.totalBytes > 0) {
        (item.bytesDownloaded.toFloat() / item.totalBytes).coerceIn(0f, 1f)
    } else null
    val shownProgress = finishFraction ?: item.progress.coerceIn(0f, 1f)
    val percent = shownProgress * 100f
    // v1.56: tap to watch/listen while it is still downloading or finishing.
    val canPreview = !failed

    var showThreads by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (showThreads) DownloadThreadsDialog(
        item = item,
        onPause = onPause,
        onResume = onResume,
        onCancel = onCancel,
        onDismiss = { showThreads = false }
    )

    Surface(
        modifier = (Modifier.fillMaxWidth())
            .clip(shape)
            .combinedClickable(
                enabled = canPreview || running || paused,
                onClick = { if (canPreview) onPlayPreview(item) },
                // v1.57: long press shows the live thread list.
                onLongClick = { showThreads = true }
            )
            .liquidGlass(shape, 0.8f),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Banner with the download animation on top of it.
                val bannerShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .then(if (item.request.isVideo) Modifier.width(112.dp).height(63.dp) else Modifier.size(64.dp))
                        .clip(bannerShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = item.request.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            failed -> Icon(Icons.Rounded.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(26.dp))
                            paused -> Icon(Icons.Rounded.Pause, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            queued -> Icon(Icons.Rounded.Schedule, null, tint = Color.White, modifier = Modifier.size(26.dp))
                            else -> {
                                val transition = rememberInfiniteTransition(label = "dlArrow")
                                val bob by transition.animateFloat(
                                    initialValue = -3f,
                                    targetValue = 3f,
                                    animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
                                    label = "dlArrowBob"
                                )
                                CircularProgressIndicator(
                                    progress = { shownProgress },
                                    modifier = Modifier.size(36.dp),
                                    color = Color.White,
                                    trackColor = Color.White.copy(alpha = 0.25f),
                                    strokeWidth = 3.dp
                                )
                                Icon(
                                    Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp).graphicsLayer { translationY = bob.dp.toPx() }
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.request.title,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            failed -> stringResource(R.string.dl_failed)
                            paused -> stringResource(R.string.dl_paused) + if (item.totalBytes > 0) "  •  %.0f%%".format(percent) else ""
                            queued -> stringResource(R.string.dl_waiting)
                            item.finishing && item.totalBytes > 0 -> "%s  %.1f%%  •  %.1f / %.1f MB".format(
                                stringResource(R.string.dl_finishing),
                                percent,
                                item.bytesDownloaded / (1024 * 1024f),
                                item.totalBytes / (1024 * 1024f)
                            )
                            item.finishing -> stringResource(R.string.dl_finishing)
                            item.totalBytes > 0 -> "%.1f%%  •  %.1f / %.1f MB".format(
                                percent,
                                item.bytesDownloaded / (1024 * 1024f),
                                item.totalBytes / (1024 * 1024f)
                            )
                            else -> stringResource(R.string.dl_preparing)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    if (running && item.totalBytes > 0) {
                        val eta = if (item.speedBytesPerSec > 0) {
                            "  •  ETA " + formatEta((item.totalBytes - item.bytesDownloaded) / item.speedBytesPerSec)
                        } else ""
                        Text(
                            text = if (item.speedBytesPerSec > 0) formatSpeed(item.speedBytesPerSec) + eta else if (item.finishing) "Working…" else "Starting…",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (canPreview) {
                        Text(
                            text = "Tap to watch • Hold for threads",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (paused || queued || item.status == DownloadStatus.DOWNLOADING) {
                    IconButton(onClick = {
                        if (paused) onResume(item.songId) else onPause(item.songId)
                    }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                        Icon(
                            if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = stringResource(if (paused) R.string.dl_resume else R.string.cd_pause)
                        )
                    }
                }
                if (failed) {
                    IconButton(onClick = { onRetry(item.request) }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Retry")
                    }
                }
                IconButton(onClick = { onCancel(item.songId) }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel")
                }
            }

            if (!failed) {
                Spacer(modifier = Modifier.height(10.dp))
                if (queued) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { shownProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadedRow(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
    shape: Shape,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    wideArtwork: Boolean = false,
    mediaId: String? = null,
    video: Boolean = false,
    /** Drawn when [artworkUrl] is blank or fails to load. */
    fallbackModel: Any? = null,
    /** Seconds left before this row's delete goes through, or null when none is pending. */
    pendingSeconds: Int? = null,
    onUndo: () -> Unit = {},
) {
    Surface(
        modifier = (Modifier
            .fillMaxWidth()
            // Clip before clickable so the ripple follows the segment shape
            // instead of bleeding past the rounded corners.
            .clip(shape)
            .clickable(onClick = onPlay)).liquidGlass(shape, 0.8f),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = if (wideArtwork) 88.dp else 52.dp, height = 52.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center
            ) {
                var remoteFailed by remember(artworkUrl) { mutableStateOf(false) }
                val artworkModel: Any? = when {
                    !artworkUrl.isNullOrBlank() && !remoteFailed -> artworkUrl
                    else -> fallbackModel
                }
                if (artworkModel != null) {
                    AsyncImage(
                        model = artworkModel,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onError = { if (artworkModel == artworkUrl) remoteFailed = true }
                    )
                } else {
                    Icon(
                        imageVector = fallbackIcon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(24.dp)
                )
                com.jodx.videomusic.ui.components.NowPlayingMark(
                    mediaId,
                    Modifier.matchParentSize(),
                    video = video,
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = com.jodx.videomusic.ui.components.nowPlayingTitleColor(
                        mediaId,
                        androidx.compose.material3.LocalContentColor.current,
                        video = video,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (pendingSeconds != null) {
                    Text(
                        text = "Deleting in ${pendingSeconds}s",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1
                    )
                } else if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (pendingSeconds != null) {
                TextButton(
                    onClick = onUndo,
                    modifier = Modifier.liquidGlass(RoundedCornerShape(50), 0.8f)
                ) { Text("Undo · ${pendingSeconds}s") }
            } else {
                IconButton(onClick = onDelete, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** The one upload (running, finished or failed), shown the way a download is. */
@Composable
private fun UploadTab(state: UploadUiState, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        val shape = androidx.compose.foundation.shape.RoundedCornerShape(SEGMENT_CORNER)
        Surface(
            modifier = Modifier.fillMaxWidth().liquidGlass(shape, 0.8f),
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer
        ) {
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val failed = state is UploadUiState.Failed
                    Icon(
                        imageVector = when (state) {
                            is UploadUiState.Failed -> Icons.Rounded.ErrorOutline
                            is UploadUiState.Done -> Icons.Rounded.CheckCircle
                            else -> Icons.Rounded.Upload
                        },
                        contentDescription = null,
                        tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = when (state) {
                                is UploadUiState.Uploading -> state.title
                                is UploadUiState.Done -> "Uploaded"
                                is UploadUiState.Failed -> "Upload failed"
                                UploadUiState.Idle -> ""
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when (state) {
                                is UploadUiState.Uploading -> "Uploading ${(state.progress * 100).toInt()}% - keep JODX open"
                                is UploadUiState.Done -> "On YouTube. It may take a few minutes to finish processing."
                                is UploadUiState.Failed -> state.reason
                                UploadUiState.Idle -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state !is UploadUiState.Uploading) {
                        IconButton(onClick = onDismiss, modifier = Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss")
                        }
                    }
                }
                if (state is UploadUiState.Uploading) {
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(
    message: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 96.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private sealed interface DownloadConfirm {
    data class Cancel(val id: String) : DownloadConfirm
    data class Pause(val id: String) : DownloadConfirm
    object StopAll : DownloadConfirm
}
