package com.jodx.videomusic.ui.home

import com.jodx.videomusic.ui.theme.liquidGlass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jodx.videomusic.R
import com.jodx.videomusic.data.ArtistItem
import com.jodx.videomusic.data.MusicShelfItem
import com.jodx.videomusic.data.PlaylistDisplayItem
import com.jodx.videomusic.data.Song
import com.jodx.videomusic.data.googleImageAtSize

/** The browse categories stacked under a Home, for one long scroll. */
internal val FEED_CATEGORIES = listOf(
    SpotlightFilter.Explore,
    SpotlightFilter.Charts,
    SpotlightFilter.NewReleases,
    SpotlightFilter.MusicHome,
)

/**
 * One titled block per category. A category with nothing loaded is left out.
 * Only the last one pages further, so the earlier ones stay reachable.
 */
internal fun LazyListScope.categoryFeed(
    categories: List<SpotlightFilter>,
    states: Map<String, HomeViewModel.MusicBrowseState>,
    viewModel: HomeViewModel,
    onPlaylistClick: (PlaylistDisplayItem) -> Unit,
    onPlayTracks: (List<Song>, Song?) -> Unit,
    onMoodClick: (MusicShelfItem.Mood) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
) {
    categories.forEach { category ->
        val key = category.browseKey() ?: return@forEach
        val state = states[key]?.takeIf { it.shelves.isNotEmpty() } ?: return@forEach
        item(key = "feed-$key-title") { SpotlightSectionHeader(title = category.label) }
        musicBrowseItems(
            state = if (category == categories.last()) state else state.copy(continuation = null),
            moodTitle = null,
            onCloseMood = {},
            onRetry = { viewModel.loadMusicBrowse(key, force = true) },
            onLoadMore = { viewModel.loadMoreMusicBrowse(key) },
            onPlaylistClick = onPlaylistClick,
            onArtistClick = { viewModel.requestArtistPage(it.name) },
            onPlayTracks = onPlayTracks,
            onMoodClick = onMoodClick,
            onSongLongPress = onSongLongPress,
            keyPrefix = "feed-$key-",
        )
    }
}

/** The other chips' content (For you, Liked, Recent, Playlists). Empty lists draw nothing. */
internal fun LazyListScope.personalFeed(
    viewModel: HomeViewModel,
    onPlayTracks: (List<Song>, Song?) -> Unit,
    onPlaylistClick: (PlaylistDisplayItem) -> Unit,
    forYou: List<Song> = emptyList(),
    collections: com.jodx.videomusic.data.RecommendationEngine.DiscoveryCollections? = null,
    showArtists: Boolean = true,
    liked: List<Song> = emptyList(),
    recent: List<Song> = emptyList(),
    playlists: List<PlaylistDisplayItem> = emptyList(),
) {
    fun songShelf(key: String, title: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        item(key = "mine-$key-title") {
            SpotlightSectionHeader(
                title = title,
                actionLabel = stringResource(R.string.action_play_all),
                onAction = { onPlayTracks(songs, songs.first()) },
            )
        }
        item(key = "mine-$key") {
            SpotlightShelf(
                items = songs.take(SHELF_ITEMS).map {
                    ShelfItem(
                        it.id, it.title, it.artist,
                        it.albumArtUri?.toString() ?: it.thumbnailUrl,
                        it.albumArtUri?.toString() ?: it.highResThumbnailUrl,
                        mediaId = it.id,
                    )
                },
                onClick = { id -> songs.find { it.id == id }?.let { onPlayTracks(songs, it) } },
            )
        }
    }
    fun listShelf(key: String, title: String, lists: List<PlaylistDisplayItem>) {
        if (lists.isEmpty()) return
        item(key = "mine-$key-title") { SpotlightSectionHeader(title = title) }
        item(key = "mine-$key") {
            SpotlightShelf(
                items = lists.take(SHELF_ITEMS).map { it.toShelfItem() },
                onClick = { id -> lists.find { it.id == id }?.let(onPlaylistClick) },
            )
        }
    }
    songShelf("foryou", SpotlightFilter.Recommended.label, forYou)
    if (collections != null) {
        listShelf("albums", "Albums for you", collections.albums)
        if (showArtists && collections.artists.isNotEmpty()) {
            item(key = "mine-artists-title") { SpotlightSectionHeader(title = "Artists for you") }
            item(key = "mine-artists") {
                SpotlightArtistRail(
                    artists = collections.artists,
                    onClick = { viewModel.requestArtistPage(it.name) },
                )
            }
        }
        listShelf("foryou-lists", "Playlists for you", collections.playlists)
    }
    songShelf("liked", SpotlightFilter.Liked.label, liked)
    songShelf("recent", SpotlightFilter.Recent.label, recent)
    listShelf("playlists", SpotlightFilter.Playlists.label, playlists)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun LazyListScope.musicBrowseItems(
    state: HomeViewModel.MusicBrowseState?,
    moodTitle: String?,
    onCloseMood: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onPlaylistClick: (PlaylistDisplayItem) -> Unit,
    onArtistClick: (ArtistItem) -> Unit,
    onPlayTracks: (List<Song>, Song?) -> Unit,
    onMoodClick: (MusicShelfItem.Mood) -> Unit,
    onSongLongPress: ((Song) -> Unit)?,
    /** Keeps item keys unique when several categories share one list. */
    keyPrefix: String = "",
) {
    if (moodTitle != null) {
        item(key = "${keyPrefix}mood-header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCloseMood, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    Text(stringResource(R.string.filter_explore), modifier = Modifier.padding(start = 8.dp))
                }
                Text(
                    text = moodTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
    val shelves = state?.shelves.orEmpty()
    if (shelves.isEmpty()) {
        item(key = "${keyPrefix}browse-status") {
            Box(Modifier.fillMaxWidth().padding(vertical = 56.dp), contentAlignment = Alignment.Center) {
                if (state?.failed == true) {
                    FilledTonalButton(onClick = onRetry,
    modifier = Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
) { Text(stringResource(R.string.action_try_again)) }
                } else {
                    LoadingIndicator()
                }
            }
        }
        return
    }
    shelves.forEachIndexed { index, shelf ->
        val tracks = shelf.items.filterIsInstance<MusicShelfItem.Track>().map { it.song }
        val artists = shelf.items.filterIsInstance<MusicShelfItem.Artist>().map { it.artist }
        val moods = shelf.items.filterIsInstance<MusicShelfItem.Mood>()
        val collections = shelf.items.filterIsInstance<MusicShelfItem.Collection>()
        if (shelf.title.isNotBlank()) {
            item(key = "${keyPrefix}bh-$index") {
                SpotlightSectionHeader(
                    title = shelf.title,
                    actionLabel = if (tracks.size > 1) stringResource(R.string.action_play_all) else null,
                    onAction = if (tracks.size > 1) ({ onPlayTracks(tracks, tracks.first()) }) else null,
                )
            }
        }
        item(key = "${keyPrefix}bs-$index") {
            when {
                moods.isNotEmpty() -> MoodRail(moods, onMoodClick)
                artists.size >= shelf.items.size / 2 && artists.isNotEmpty() ->
                    SpotlightArtistRail(artists = artists, onClick = onArtistClick)
                else -> SpotlightShelf(
                    items = shelf.items.mapNotNull { item ->
                        when (item) {
                            is MusicShelfItem.Collection -> ShelfItem(
                                item.key, item.playlist.name, item.playlist.uploaderName,
                                item.playlist.thumbnailUrl, googleImageAtSize(item.playlist.thumbnailUrl, 512)
                            )
                            is MusicShelfItem.Track -> ShelfItem(
                                item.key, item.song.title, item.song.artist,
                                item.song.thumbnailUrl, item.song.highResThumbnailUrl,
                                mediaId = item.song.id,
                            )
                            else -> null
                        }
                    },
                    onClick = { key ->
                        collections.find { it.key == key }?.let { onPlaylistClick(it.playlist) }
                            ?: tracks.find { "t_${it.id}" == key }?.let { onPlayTracks(tracks, it) }
                    },
                )
            }
        }
    }
    if (state?.continuation != null) {
        item(key = "${keyPrefix}browse-more") {
            LaunchedEffect(shelves.size) { onLoadMore() }
            Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
    }
}

/** Moods and genres as a two-row rail of tonal tiles. */
@androidx.compose.runtime.Composable
private fun MoodRail(moods: List<MusicShelfItem.Mood>, onClick: (MusicShelfItem.Mood) -> Unit) {
    val rows = moods.chunked((moods.size + 1) / 2)
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(row, key = { it.key }) { mood ->
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = (Modifier.width(148.dp).height(56.dp).clickable { onClick(mood) }).liquidGlass(RoundedCornerShape(20.dp), 0.8f)
                    ) {
                        Box(contentAlignment = Alignment.CenterStart, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(
                                text = mood.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
