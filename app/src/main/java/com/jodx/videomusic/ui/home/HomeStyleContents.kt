package com.jodx.videomusic.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontFamily
import com.jodx.videomusic.ui.theme.liquidGlass
import com.jodx.videomusic.data.MusicShelfItem
import com.jodx.videomusic.data.ShortsItem
import com.jodx.videomusic.data.ArtistItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.data.HomeSection
import com.jodx.videomusic.data.HomeStyle
import com.jodx.videomusic.data.PlaylistDisplayItem
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.ui.components.ExpressivePullToRefresh
import com.jodx.videomusic.ui.components.FloatingTopBarHost
import com.jodx.videomusic.ui.components.MusicVideoToggleState
import com.jodx.videomusic.ui.components.rememberMusicVideoToggleState
import java.util.Calendar

/**
 * The alternative music Homes that are not Spotlight: Velune UI, Gyawun UI,
 * Cubic UI and SpatialFlow UI (stored as the SPOTIFY, APPLE_MUSIC, MOSAIC and
 * MINIMAL ids, which must not change).
 *
 * **Same data, different composition.** Every list comes from the flows
 * [SpotlightHomeContent] already receives, and every tap goes through the same
 * callbacks, so a style is a way of arranging the page and never a second data
 * source. A new style is a [HomeStyle] entry (appended: its id is stored), one
 * `LazyListScope` function here, and a wireframe in HomeStylePicker.
 *
 * The top bar, pull to refresh, offline shelf and the Spotify shelf are shared
 * by all four, so the things that behave the same on every Home cannot drift
 * apart between styles.
 */
@Composable
internal fun AltHomeContent(
    style: HomeStyle,
    songs: List<Song>,
    recentlyPlayed: List<Song>,
    likedSongs: List<Song>,
    playlists: List<PlaylistDisplayItem>,
    isInitialLoading: Boolean,
    onSongClick: (Song) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    onPlaySongs: (List<Song>, Song?) -> Unit,
    onRecentClick: (Song) -> Unit,
    onPlaylistClick: (PlaylistDisplayItem) -> Unit,
    onOpenLiked: () -> Unit,
    onShowAllInLibrary: () -> Unit,
    onProfileClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onDownloadsClick: () -> Unit,
    isDarkMode: Boolean,
    contentPadding: PaddingValues,
    viewModel: HomeViewModel,
    excludedFolders: Set<String>,
    manualScan: Boolean,
    videoMode: Boolean,
    onVideoModeToggle: (Boolean) -> Unit,
    showModeToggle: Boolean,
    modeToggleState: MusicVideoToggleState,
    listState: LazyListState,
    hiddenSections: Set<HomeSection>,
    isOffline: Boolean,
    offlineSongs: List<Song>,
    onEnqueue: (Song) -> Unit,
    shorts: List<ShortsItem> = emptyList(),
    onOpenShorts: (List<ShortsItem>, Int) -> Unit = { _, _ -> },
    onSearchClick: () -> Unit = {},
    onFilterChange: (SpotlightFilter) -> Unit = {},
) {
    val isRefreshing by viewModel.isLoading.collectAsState()

    // Auto-generated mixes are not something the user made; Spotlight drops
    // them everywhere for the same reason.
    val ownPlaylists = remember(playlists) { playlists.filterNot { isAutoMix(it.name) } }
    val shortcuts = remember(recentlyPlayed, ownPlaylists, likedSongs) {
        buildShortcuts(likedSongs, recentlyPlayed, ownPlaylists)
    }
    // The same YouTube Music home the Spotlight "Music" chip draws; fetched once
    // and cached by the view model, so the four styles share one request.
    LaunchedEffect(Unit) {
        viewModel.loadMusicBrowse(BROWSE_HOME)
        viewModel.loadShortsFeed()
        viewModel.loadDiscovery()
        FEED_CATEGORIES.forEach { category ->
            category.browseKey()?.let { viewModel.loadMusicBrowse(it) }
        }
    }
    val browseState by viewModel.musicBrowse.collectAsState()
    val forYou by viewModel.discoverySongs.collectAsState()
    val forYouCollections by viewModel.discoveryCollections.collectAsState()
    val browseShelves = browseState[BROWSE_HOME]?.shelves.orEmpty()
    val data = AltHomeData(
        songs = songs,
        recent = recentlyPlayed,
        liked = likedSongs,
        playlists = ownPlaylists,
        shortcuts = shortcuts,
        isOffline = isOffline,
        offlineSongs = offlineSongs,
        showShortcuts = HomeSection.SPEED_DIAL !in hiddenSections,
        showJumpBackIn = HomeSection.JUMP_BACK_IN !in hiddenSections,
        onSong = onSongClick,
        onLongPress = onSongLongPress,
        onPlay = onPlaySongs,
        onRecent = onRecentClick,
        onPlaylist = onPlaylistClick,
        onLiked = onOpenLiked,
        onShowAll = onShowAllInLibrary,
        onEnqueue = onEnqueue,
        viewModel = viewModel,
        browse = browseShelves,
        shorts = shorts,
        onShort = { index -> onOpenShorts(shorts, index) },
        onSearch = onSearchClick,
        onSettings = onSettingsClick,
        onProfile = onProfileClick,
        onArtist = { viewModel.requestArtistPage(it.name) },
        onMood = { viewModel.openMood(it) },
    )
    val empty = !isInitialLoading && songs.isEmpty() && recentlyPlayed.isEmpty() &&
        likedSongs.isEmpty() && ownPlaylists.isEmpty() && !(isOffline && offlineSongs.isNotEmpty())

    ExpressivePullToRefresh(
        isRefreshing = isRefreshing && !isInitialLoading,
        onRefresh = { viewModel.refresh(excludedFolders, manualScan) },
        modifier = Modifier.fillMaxSize(),
    ) {
        val scrolledPastTop by remember(listState) {
            derivedStateOf { listState.canScrollBackward }
        }
        FloatingTopBarHost(
            scrolledPastTop = scrolledPastTop,
            contentPadding = contentPadding,
            modifier = Modifier.fillMaxSize(),
            bar = {
                TopBarSection(
                    onProfileClick = onProfileClick,
                    onSettingsClick = onSettingsClick,
                    onDownloadsClick = onDownloadsClick,
                    isDarkMode = isDarkMode,
                    viewModel = viewModel,
                    videoMode = videoMode,
                    onVideoModeToggle = onVideoModeToggle,
                    showModeToggle = showModeToggle,
                    modeToggleState = modeToggleState,
                )
            }
        ) { barHeight ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = contentPadding,
            ) {
                item(key = "topbar") { Spacer(Modifier.height(barHeight)) }

                item(key = "chips") {
                    SpotlightFilterChips(selected = SpotlightFilter.All, onSelect = onFilterChange)
                }

                when (style) {
                    HomeStyle.SPOTIFY -> veluneHome(data)
                    HomeStyle.APPLE_MUSIC -> gyawunHome(data)
                    HomeStyle.MOSAIC -> cubicHome(data)
                    HomeStyle.MINIMAL -> spatialFlowHome(data)
                    // Classic and Spotlight are drawn elsewhere.
                    else -> Unit
                }

                if (empty) {
                    item(key = "empty") { SpotlightEmptyState(SpotlightFilter.All) }
                }
                personalFeed(
                    viewModel = viewModel,
                    onPlayTracks = onPlaySongs,
                    onPlaylistClick = onPlaylistClick,
                    forYou = forYou,
                    collections = forYouCollections,
                    showArtists = HomeSection.ARTISTS !in hiddenSections,
                    recent = if (HomeSection.JUMP_BACK_IN !in hiddenSections) recentlyPlayed else emptyList(),
                )
                // Home's shelves are already part of every style above.
                categoryFeed(
                    categories = FEED_CATEGORIES - SpotlightFilter.MusicHome,
                    states = browseState,
                    viewModel = viewModel,
                    onPlaylistClick = onPlaylistClick,
                    onPlayTracks = onPlaySongs,
                    onMoodClick = {
                        viewModel.openMood(it)
                        onFilterChange(SpotlightFilter.Explore)
                    },
                    onSongLongPress = onSongLongPress,
                )
                item(key = "tail") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

/** What every alt Home draws from, so each style function takes one argument. */
private class AltHomeData(
    val songs: List<Song>,
    val recent: List<Song>,
    val liked: List<Song>,
    val playlists: List<PlaylistDisplayItem>,
    val shortcuts: List<Shortcut>,
    val isOffline: Boolean,
    val offlineSongs: List<Song>,
    val showShortcuts: Boolean,
    val showJumpBackIn: Boolean,
    val onSong: (Song) -> Unit,
    val onLongPress: ((Song) -> Unit)?,
    val onPlay: (List<Song>, Song?) -> Unit,
    val onRecent: (Song) -> Unit,
    val onPlaylist: (PlaylistDisplayItem) -> Unit,
    val onLiked: () -> Unit,
    val onShowAll: () -> Unit,
    val onEnqueue: (Song) -> Unit,
    val viewModel: HomeViewModel,
    val browse: List<com.jodx.videomusic.data.MusicShelf>,
    val shorts: List<ShortsItem>,
    val onShort: (Int) -> Unit,
    val onSearch: () -> Unit,
    val onSettings: () -> Unit,
    val onProfile: () -> Unit,
    val onArtist: (ArtistItem) -> Unit,
    val onMood: (MusicShelfItem.Mood) -> Unit,
)

private fun Song.toAltShelfItem(): ShelfItem = ShelfItem(
    id = id,
    title = title,
    subtitle = artist,
    artwork = albumArtUri?.toString() ?: thumbnailUrl,
    artworkHighRes = albumArtUri?.toString() ?: highResThumbnailUrl,
    mediaId = id,
)

private fun PlaylistDisplayItem.subtitleText(): String = when {
    itemCount >= 0 -> "$itemCount songs"
    else -> uploaderName
}

/** Everything the person has played or kept, newest first, each song once. */
private fun AltHomeData.mixOfSongs(): List<Song> =
    (recent + liked + songs).distinctBy { it.id }

/** The page's own cue for the time of day; the strings are plain words. */
@Composable
private fun greetingForNow(): String {
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    return when (hour) {
        in 5..11 -> stringResource(R.string.alt_good_morning)
        in 12..16 -> stringResource(R.string.alt_good_afternoon)
        else -> stringResource(R.string.alt_good_evening)
    }
}

/* ------------------------------------------------------------------ */
/* Shared pieces                                                       */
/* ------------------------------------------------------------------ */

/** Offline, what will play without a connection leads every style. */
private fun LazyListScope.offlineShelf(d: AltHomeData) {
    if (!d.isOffline || d.offlineSongs.isEmpty()) return
    item(key = "alt-offline-header") {
        SpotlightSectionHeader(
            title = stringResource(R.string.ready_offline),
            subtitle = stringResource(R.string.home_offline_subtitle),
            actionLabel = stringResource(R.string.action_play_all),
            onAction = { d.onPlay(d.offlineSongs, d.offlineSongs.firstOrNull()) },
        )
    }
    item(key = "alt-offline-shelf") {
        AltShelf(
            items = d.offlineSongs.take(SHELF_ITEMS).map { it.toAltShelfItem() },
            onClick = { id -> d.offlineSongs.find { it.id == id }?.let { d.onPlay(d.offlineSongs, it) } },
        )
    }
}

@Composable
private fun SpotifyAccountShelf(d: AltHomeData) {
    SpotifyHomeShelf(viewModel = d.viewModel, onPlaySongs = d.onPlay, onEnqueue = d.onEnqueue)
}

/**
 * An artwork row with the size and corner chosen by the style, which is the
 * whole difference between a Spotify shelf, an Apple Music one and a plain one.
 */
@Composable
private fun AltShelf(
    items: List<ShelfItem>,
    onClick: (String) -> Unit,
    cardSize: Dp = 140.dp,
    corner: Dp = 20.dp,
    circle: Boolean = false,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(items, key = { it.id }) { item ->
            val shape = if (circle) CircleShape else RoundedCornerShape(corner)
            Column(
                modifier = Modifier
                    .width(cardSize)
                    .clickable { onClick(item.id) },
            ) {
                Box(
                    modifier = Modifier
                        .size(cardSize)
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    ShortcutImage(item.artwork, item.artworkHighRes)
                    com.jodx.videomusic.ui.components.NowPlayingMark(
                        item.mediaId,
                        Modifier.fillMaxSize(),
                        barSize = 36.dp,
                    )
                }
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = com.jodx.videomusic.ui.components.nowPlayingTitleColor(
                        item.mediaId,
                        MaterialTheme.colorScheme.onSurface,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** A cover with its title on a scrim along the bottom, as Mosaic draws everything. */
@Composable
private fun CoverTile(
    artwork: String?,
    artworkHighRes: String?,
    title: String,
    subtitle: String,
    mediaId: String?,
    corner: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClick = onClick),
    ) {
        ShortcutImage(artwork, artworkHighRes)
        com.jodx.videomusic.ui.components.NowPlayingMark(
            mediaId,
            Modifier.fillMaxSize(),
            barSize = 36.dp,
        )
        // A scrim, not a theme colour: the text sits on a photograph.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))
                )
                .padding(start = 8.dp, end = 8.dp, top = 28.dp, bottom = 8.dp),
        ) {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/* The four looks                                                      */
/* ------------------------------------------------------------------ */

/**
 * Velune UI, Gyawun UI, Cubic UI and SpatialFlow UI share the same sections
 * (Liked songs, Your Likes, Sounds from Shorts, From your library, Quick picks,
 * Your playlists and the YouTube Music shelves); a [Look] only decides how they
 * are drawn - sizes, corners, headers - so a section can never go missing from
 * one of them.
 */
private enum class Look { VELUNE, GYAWUN, CUBIC, SPATIAL }

private fun Look.shelfSize(): Dp = when (this) {
    Look.VELUNE -> 132.dp
    Look.GYAWUN -> 164.dp
    Look.CUBIC -> 128.dp
    Look.SPATIAL -> 176.dp
}

private fun Look.corner(): Dp = when (this) {
    Look.VELUNE -> 10.dp
    Look.GYAWUN -> 18.dp
    Look.CUBIC -> 14.dp
    Look.SPATIAL -> 24.dp
}

private fun Look.quickRows(): Int = when (this) {
    Look.VELUNE -> 3
    Look.GYAWUN -> 4
    Look.CUBIC -> 4
    Look.SPATIAL -> 4
}

@Composable
private fun LookHeader(
    look: Look,
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 22.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = when (look) {
                Look.SPATIAL -> MaterialTheme.typography.headlineSmall
                Look.GYAWUN -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleLarge
            },
            fontWeight = if (look == Look.SPATIAL) FontWeight.ExtraBold else FontWeight.Bold,
            color = if (look == Look.GYAWUN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (onAction != null) {
            if (look == Look.GYAWUN) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = actionLabel ?: stringResource(R.string.action_play_all),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp).size(18.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onAction),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = actionLabel,
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
    }
}

@Composable
private fun LookShelf(look: Look, items: List<ShelfItem>, onClick: (String) -> Unit) {
    AltShelf(
        items = items,
        onClick = onClick,
        cardSize = look.shelfSize(),
        corner = look.corner(),
    )
}

/** A pill or card with the glass effect, which every style puts behind its controls. */
@Composable
private fun GlassSurface(
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable () -> Unit,
) {
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = color,
            modifier = modifier.liquidGlass(shape, 0.8f),
            content = content,
        )
    } else {
        Surface(
            shape = shape,
            color = color,
            modifier = modifier.liquidGlass(shape, 0.8f),
            content = content,
        )
    }
}

@Composable
private fun LookSearchBar(placeholder: String, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassSurface(
            shape = CircleShape,
            onClick = onClick,
            modifier = Modifier
                .weight(1f)
                .height(52.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

/* ---- sections shared by all four ---------------------------------- */

private fun LazyListScope.likedEntry(look: Look, d: AltHomeData) {
    if (d.liked.isEmpty()) return
    item(key = "lk-liked-songs") {
        val shape = RoundedCornerShape(if (look == Look.VELUNE) 8.dp else look.corner())
        GlassSurface(
            shape = shape,
            onClick = d.onLiked,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Row(
                modifier = Modifier.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(if (look == Look.VELUNE) 6.dp else 14.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(
                        text = stringResource(R.string.shortcut_liked_songs),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "${d.liked.size} songs",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LazyListScope.yourLikes(look: Look, d: AltHomeData) {
    if (d.liked.isEmpty()) return
    item(key = "lk-likes-header") {
        LookHeader(
            look, stringResource(R.string.alt_your_likes),
            stringResource(R.string.action_play_all),
            { d.onPlay(d.liked, d.liked.firstOrNull()) },
        )
    }
    item(key = "lk-likes") {
        LookShelf(
            look,
            d.liked.take(SHELF_ITEMS).map { it.toAltShelfItem() },
        ) { id -> d.liked.find { it.id == id }?.let { d.onPlay(d.liked, it) } }
    }
}

private fun LazyListScope.soundsFromShorts(look: Look, d: AltHomeData) {
    if (d.shorts.isEmpty()) return
    item(key = "lk-shorts-header") {
        LookHeader(look, stringResource(R.string.alt_sounds_from_shorts))
    }
    item(key = "lk-shorts") {
        val width = (look.shelfSize().value * 0.62f).dp
        val shape = RoundedCornerShape(look.corner())
        LazyRow(
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val list = d.shorts.distinctBy { it.videoId }.take(SHELF_ITEMS)
            items(list.size, key = { "lk-short-" + list[it].videoId }) { index ->
                val short = list[index]
                Column(Modifier.width(width).clickable { d.onShort(d.shorts.indexOf(short).coerceAtLeast(0)) }) {
                    Box(
                        modifier = Modifier
                            .width(width)
                            .aspectRatio(9f / 16f)
                            .clip(shape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    ) {
                        ShortcutImage(short.portraitThumbnailUrl)
                    }
                    Text(
                        text = short.title.ifBlank { short.channelName },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

private fun LazyListScope.fromYourLibrary(look: Look, d: AltHomeData) {
    if (d.songs.isEmpty()) return
    item(key = "lk-library-header") {
        LookHeader(
            look, stringResource(R.string.spotlight_from_your_library),
            stringResource(R.string.action_see_all), d.onShowAll,
        )
    }
    item(key = "lk-library") {
        LookShelf(
            look,
            d.songs.take(SHELF_ITEMS).map { it.toAltShelfItem() },
        ) { id -> d.songs.find { it.id == id }?.let(d.onSong) }
    }
}

private fun LazyListScope.quickPicks(look: Look, d: AltHomeData) {
    val picks = d.mixOfSongs().take(QUICK_PICK_COUNT)
    if (picks.isEmpty()) return
    item(key = "lk-quick-header") {
        LookHeader(
            look, stringResource(R.string.spotlight_quick_picks),
            stringResource(R.string.action_play_all),
            { d.onPlay(picks, picks.firstOrNull()) },
        )
    }
    item(key = "lk-quick") {
        val pages = picks.chunked(look.quickRows())
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pages, key = { "lk-qp-" + it.first().id }) { page ->
                val rows: @Composable () -> Unit = {
                    Column(Modifier.width(310.dp).padding(vertical = if (look == Look.VELUNE) 0.dp else 6.dp)) {
                        page.forEach { song ->
                            SpotlightQuickPickRow(
                                song = song,
                                onClick = { d.onPlay(picks, song) },
                                onLongClick = d.onLongPress?.let { press -> { press(song) } },
                            )
                        }
                    }
                }
                if (look == Look.VELUNE) {
                    rows()
                } else {
                    GlassSurface(shape = RoundedCornerShape(look.corner() + 4.dp)) { rows() }
                }
            }
        }
    }
}

private fun LazyListScope.yourPlaylists(look: Look, d: AltHomeData) {
    if (d.playlists.isEmpty()) return
    item(key = "lk-playlists-header") {
        LookHeader(look, stringResource(R.string.spotlight_your_playlists))
    }
    item(key = "lk-playlists") {
        LookShelf(
            look,
            d.playlists.take(SHELF_ITEMS).map { it.toShelfItem() },
        ) { id -> d.playlists.find { it.id == id }?.let(d.onPlaylist) }
    }
}

/** The YouTube Music home: new releases, moods, charts, artists and community playlists. */
private fun LazyListScope.browseShelves(look: Look, d: AltHomeData) {
    d.browse.forEachIndexed { index, shelf ->
        val tracks = shelf.items.filterIsInstance<MusicShelfItem.Track>().map { it.song }
        val artists = shelf.items.filterIsInstance<MusicShelfItem.Artist>().map { it.artist }
        val moods = shelf.items.filterIsInstance<MusicShelfItem.Mood>()
        val collections = shelf.items.filterIsInstance<MusicShelfItem.Collection>()
        if (shelf.items.isEmpty()) return@forEachIndexed
        if (shelf.title.isNotBlank()) {
            item(key = "lk-bh-$index") {
                LookHeader(
                    look, shelf.title,
                    if (tracks.size > 1) stringResource(R.string.action_play_all) else null,
                    if (tracks.size > 1) ({ d.onPlay(tracks, tracks.first()) }) else null,
                )
            }
        }
        item(key = "lk-bs-$index") {
            when {
                moods.isNotEmpty() -> MoodTiles(look, moods, d.onMood)
                artists.isNotEmpty() && artists.size >= shelf.items.size / 2 -> {
                    if (look == Look.VELUNE || look == Look.CUBIC) {
                        NumberedArtists(artists, d.onArtist)
                    } else {
                        SpotlightArtistRail(artists = artists, onClick = d.onArtist)
                    }
                }
                else -> LookShelf(
                    look,
                    shelf.items.mapNotNull { item ->
                        when (item) {
                            is MusicShelfItem.Collection -> ShelfItem(
                                item.key, item.playlist.name, item.playlist.uploaderName,
                                item.playlist.thumbnailUrl,
                                com.jodx.videomusic.data.googleImageAtSize(item.playlist.thumbnailUrl, 512),
                            )
                            is MusicShelfItem.Track -> ShelfItem(
                                item.key, item.song.title, item.song.artist,
                                item.song.thumbnailUrl, item.song.highResThumbnailUrl,
                                mediaId = item.song.id,
                            )
                            else -> null
                        }
                    },
                ) { key ->
                    collections.find { it.key == key }?.let { d.onPlaylist(it.playlist) }
                        ?: tracks.find { "t_${it.id}" == key }?.let { d.onPlay(tracks, it) }
                }
            }
        }
    }
}

/** Moods and genres: glass tiles with a coloured edge, two rows that scroll together. */
@Composable
private fun MoodTiles(look: Look, moods: List<MusicShelfItem.Mood>, onClick: (MusicShelfItem.Mood) -> Unit) {
    val shape = RoundedCornerShape(if (look == Look.GYAWUN) 24.dp else 14.dp)
    val rows = moods.chunked((moods.size + 1) / 2)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(row, key = { "lk-mood-" + it.key }) { mood ->
                    val edge = Color.hsv((mood.title.hashCode().and(0x7fffffff) % 360).toFloat(), 0.55f, 0.9f)
                    GlassSurface(
                        shape = shape,
                        onClick = { onClick(mood) },
                        modifier = Modifier.width(150.dp).height(52.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (look != Look.GYAWUN) {
                                Box(
                                    Modifier
                                        .width(5.dp)
                                        .fillMaxSize()
                                        .background(edge)
                                )
                            }
                            Text(
                                text = mood.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Top artists as a numbered list, three to a page, as Velune and Cubic draw them. */
@Composable
private fun NumberedArtists(artists: List<ArtistItem>, onClick: (ArtistItem) -> Unit) {
    val pages = artists.withIndex().toList().chunked(3)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(pages, key = { "lk-art-" + it.first().value.id }) { page ->
            Column(Modifier.width(290.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                page.forEach { (index, artist) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onClick(artist) }
                            .padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.width(30.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        ) { ShortcutImage(artist.thumbnailUrl) }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            artist.subscriberCount?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private const val QUICK_PICK_COUNT = 16

/* ---- Velune UI ------------------------------------------------------ */

/**
 * A small greeting over a big "For You", Quick picks first as three-row pages,
 * then the shelves: square-ish covers with the title underneath.
 */
private fun LazyListScope.veluneHome(d: AltHomeData) {
    item(key = "ve-header") {
        val mix = d.mixOfSongs()
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp)) {
            Text(
                text = greetingForNow(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.alt_for_you),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                if (mix.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { d.onPlay(mix, mix.first()) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.action_play_all))
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(onClick = d.onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Settings, contentDescription = null)
                }
            }
        }
    }
    offlineShelf(d)
    quickPicks(Look.VELUNE, d)
    likedEntry(Look.VELUNE, d)
    yourLikes(Look.VELUNE, d)
    soundsFromShorts(Look.VELUNE, d)
    fromYourLibrary(Look.VELUNE, d)
    yourPlaylists(Look.VELUNE, d)
    browseShelves(Look.VELUNE, d)
    item(key = "ve-account") { SpotifyAccountShelf(d) }
}

/* ---- Gyawun UI ------------------------------------------------------ */

/**
 * A search bar and mood chips on top, then glass cards: Song mixes as a card of
 * rows, large rounded covers under warm-tinted headings.
 */
private fun LazyListScope.gyawunHome(d: AltHomeData) {
    item(key = "gy-search") {
        LookSearchBar(stringResource(R.string.alt_search_gyawun), d.onSearch)
    }
    val chips = d.browse.flatMap { it.items }.filterIsInstance<MusicShelfItem.Mood>().take(10)
    if (chips.isNotEmpty()) {
        item(key = "gy-chips") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chips, key = { "gy-chip-" + it.key }) { mood ->
                    GlassSurface(
                        shape = CircleShape,
                        onClick = { d.onMood(mood) },
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = mood.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
    offlineShelf(d)
    quickPicks(Look.GYAWUN, d)
    likedEntry(Look.GYAWUN, d)
    yourLikes(Look.GYAWUN, d)
    soundsFromShorts(Look.GYAWUN, d)
    browseShelves(Look.GYAWUN, d)
    fromYourLibrary(Look.GYAWUN, d)
    yourPlaylists(Look.GYAWUN, d)
    item(key = "gy-account") { SpotifyAccountShelf(d) }
}

/* ---- Cubic UI ------------------------------------------------------- */

/** A title bar with search and menu, then arrow headers, mood tiles and numbered artists. */
private fun LazyListScope.cubicHome(d: AltHomeData) {
    item(key = "cu-bar") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(
                text = stringResource(R.string.alt_cubic_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp),
            )
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = d.onSearch),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Search, contentDescription = null) }
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = d.onSettings),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Menu, contentDescription = null) }
        }
    }
    offlineShelf(d)
    likedEntry(Look.CUBIC, d)
    yourLikes(Look.CUBIC, d)
    soundsFromShorts(Look.CUBIC, d)
    browseShelves(Look.CUBIC, d)
    quickPicks(Look.CUBIC, d)
    fromYourLibrary(Look.CUBIC, d)
    yourPlaylists(Look.CUBIC, d)
    item(key = "cu-account") { SpotifyAccountShelf(d) }
}

/* ---- SpatialFlow UI ------------------------------------------------- */

/**
 * A search pill with the profile beside it, a small greeting over a huge
 * headline, a featured card with a Play button, then big two-up shelves.
 */
private fun LazyListScope.spatialFlowHome(d: AltHomeData) {
    item(key = "sf-search") {
        LookSearchBar(
            placeholder = stringResource(R.string.alt_search_music),
            onClick = d.onSearch,
            trailing = {
                GlassSurface(
                    shape = CircleShape,
                    onClick = d.onProfile,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = stringResource(R.string.cd_profile),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            },
        )
    }
    item(key = "sf-greeting") {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
            Text(
                text = greetingForNow(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.alt_listener),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
    val hero = d.browse.flatMap { it.items }.filterIsInstance<MusicShelfItem.Collection>().firstOrNull()?.playlist
        ?: d.playlists.firstOrNull()
    if (hero != null) {
        item(key = "sf-hero") {
            GlassSurface(
                shape = RoundedCornerShape(28.dp),
                onClick = { d.onPlaylist(hero) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        ) {
                            ShortcutImage(
                                hero.thumbnailUrl,
                                com.jodx.videomusic.data.googleImageAtSize(hero.thumbnailUrl, 512),
                            )
                        }
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(
                                text = hero.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = hero.subtitleText(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Surface(
                        onClick = { d.onPlaylist(hero) },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp)
                            .height(48.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                            Text(
                                text = stringResource(R.string.widget_action_play),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(start = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    offlineShelf(d)
    likedEntry(Look.SPATIAL, d)
    yourLikes(Look.SPATIAL, d)
    soundsFromShorts(Look.SPATIAL, d)
    quickPicks(Look.SPATIAL, d)
    fromYourLibrary(Look.SPATIAL, d)
    yourPlaylists(Look.SPATIAL, d)
    browseShelves(Look.SPATIAL, d)
    item(key = "sf-account") { SpotifyAccountShelf(d) }
}
