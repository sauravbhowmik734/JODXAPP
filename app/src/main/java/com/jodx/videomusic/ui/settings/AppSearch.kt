package com.jodx.videomusic.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.jodx.videomusic.R

/**
 * Where an app-wide search result takes you. A [Route] is a NavHost screen; a
 * [Tab] is a tab of the Home screen, which has no route of its own, so it is
 * opened through the Home view model and the nav controller pops back to Home.
 */
sealed interface AppTarget {
    data class Route(val route: String) : AppTarget
    data class Tab(val tab: Int, val videoMode: Boolean) : AppTarget
}

/**
 * The rest of the app, searchable from the Settings search bar: the places that
 * are not a setting. Settings results come first; these sit under them with the
 * place's name and where it lives, and tapping one goes straight there.
 * Anything that already has a Settings result (Backup, Subscriptions manager,
 * Report a bug...) is left out so it never appears twice.
 */
@Composable
internal fun buildAppSearchIndex(onOpen: (AppTarget) -> Unit): List<SettingsSearchEntry> = buildList {
    val music = "Music"
    val video = "Video"
    fun entry(
        id: String,
        title: String,
        category: String,
        icon: ImageVector,
        keywords: List<String>,
        target: AppTarget
    ) = add(SettingsSearchEntry(id, title, category, icon, keywords) { onOpen(target) })

    val home = stringResource(R.string.tab_home)
    val search = stringResource(R.string.tab_search)
    val library = stringResource(R.string.tab_library)

    entry(
        "app_music_home", "$home ($music)", "$music tab", Icons.Rounded.Home,
        listOf("home", "music home", "mixes", "quick picks", "recently played", "for you", "speed dial", "start"),
        AppTarget.Tab(0, false)
    )
    entry(
        "app_music_search", "$search ($music)", "$music tab", Icons.Rounded.Search,
        listOf("search", "find songs", "find music", "artists", "albums", "look up", "song search"),
        AppTarget.Tab(1, false)
    )
    entry(
        "app_music_library", "$library ($music)", "$music tab", Icons.Rounded.LibraryMusic,
        listOf(
            "library", "playlists", "liked songs", "favourites", "favorites", "albums", "artists",
            "local songs", "device songs", "history", "my music", "saved"
        ),
        AppTarget.Tab(2, false)
    )
    entry(
        "app_video_home", "$home ($video)", "$video tab", Icons.Rounded.Home,
        listOf("home", "video home", "feed", "recommended", "videos", "youtube", "trending"),
        AppTarget.Tab(0, true)
    )
    entry(
        "app_video_search", "$search ($video)", "$video tab", Icons.Rounded.Search,
        listOf("search", "find videos", "channels", "look up", "video search", "youtube search"),
        AppTarget.Tab(1, true)
    )
    entry(
        "app_video_subs", stringResource(R.string.tab_subs) + " ($video)", "$video tab", Icons.Rounded.Subscriptions,
        listOf("subscriptions", "subscription feed", "subs", "channels", "following", "new videos"),
        AppTarget.Tab(2, true)
    )
    entry(
        "app_video_library", "$library ($video)", "$video tab", Icons.Rounded.VideoLibrary,
        listOf(
            "library", "history", "watch history", "playlists", "watch later", "liked videos",
            "my videos", "upload", "your channel", "saved", "downloads"
        ),
        AppTarget.Tab(3, true)
    )
    entry(
        "app_downloads", "Downloads", "App", Icons.Rounded.Download,
        listOf(
            "downloads", "downloaded", "offline", "saved songs", "saved videos", "uploads",
            "upload tab", "refresh", "delete", "storage", "files"
        ),
        AppTarget.Route("downloads")
    )
    entry(
        "app_stats", "Listening stats", "App", Icons.Rounded.BarChart,
        listOf("stats", "statistics", "top songs", "top artists", "minutes", "listening time", "most played", "charts"),
        AppTarget.Route("stats")
    )
    entry(
        "app_recap", stringResource(R.string.recap_title), "App", Icons.Rounded.AutoAwesome,
        listOf("recap", "wrapped", "year in review", "summary", "yearly", "story", "share"),
        AppTarget.Route("recap")
    )
    entry(
        "app_spotify_import", stringResource(R.string.spotify_import_title), "App", Icons.Rounded.LibraryMusic,
        listOf("spotify", "import", "playlists", "liked songs", "transfer", "move playlists"),
        AppTarget.Route("spotify")
    )
    entry(
        "app_update", "Software update", "App", Icons.Rounded.Info,
        listOf("update", "new version", "latest", "release notes", "what's new", "apk", "upgrade", "check for updates", "about", "version"),
        AppTarget.Route("update")
    )
    entry(
        "app_licenses", stringResource(R.string.about_licenses), "App", Icons.Rounded.Code,
        listOf("licenses", "licences", "open source", "libraries", "credits", "third party", "about"),
        AppTarget.Route("licenses")
    )
}

/** Same matcher and weights as the Settings results, so both lists rank alike. */
internal fun searchApp(
    query: String,
    entries: List<SettingsSearchEntry>,
    limit: Int = 8
): List<SettingsSearchEntry> = searchSettings(query, entries, limit)

/**
 * What the three-dot menus of the media that is playing right now can do, so a
 * search for "sleep", "speed" or "radio" finds it while something is loaded and
 * opens that menu. Only built when a song or a video is actually loaded: with
 * nothing playing there is no menu to open, and no results.
 *
 * Both lists open the menu itself (the song's sheet, or the video's playback
 * settings on the matching tab) rather than performing the action, so the
 * person still sees and confirms what they are about to change.
 */
@Composable
internal fun buildPlayingSearchIndex(
    songTitle: String?,
    videoTitle: String?,
    onOpenSongMenu: () -> Unit,
    onOpenVideoDeck: (String) -> Unit
): List<SettingsSearchEntry> = buildList {
    if (songTitle != null) {
        val cat = "Playing song, three-dot menu"
        fun song(id: String, title: String, icon: ImageVector, keywords: List<String>) =
            add(SettingsSearchEntry(id, title, cat, icon, keywords + listOf("song", "music", "player", "menu", songTitle)) { onOpenSongMenu() })
        song("np_like", "Like this song", Icons.Rounded.Favorite, listOf("like", "liked", "heart", "favourite", "favorite", "love"))
        song("np_playlist", "Add to playlist", Icons.Rounded.LibraryMusic, listOf("playlist", "add", "save to playlist", "queue"))
        song("np_download", "Download this song", Icons.Rounded.Download, listOf("download", "save", "offline"))
        song("np_radio", "Start radio", Icons.Rounded.GraphicEq, listOf("radio", "similar", "mix", "autoplay", "start radio"))
        song("np_artist", "Go to artist", Icons.Rounded.LibraryMusic, listOf("artist", "singer", "go to artist", "channel"))
        song("np_album", "Go to album", Icons.Rounded.LibraryMusic, listOf("album", "go to album"))
        song("np_share", "Share song", Icons.Rounded.Share, listOf("share", "send", "link"))
        song("np_watch_video", "Watch video", Icons.Rounded.PlayCircle, listOf("watch", "video", "music video", "watch as video"))
        song("np_refresh", "Refresh stream", Icons.Rounded.Download, listOf("refresh", "reload", "not playing", "stuck", "fix stream"))
        song("np_block", "Don't recommend this song", Icons.Rounded.Info, listOf("dont recommend", "not interested", "block", "hide song"))
        song("np_speed", "Playback speed (song)", Icons.Rounded.GraphicEq, listOf("speed", "faster", "slower", "tempo", "1.5x"))
        song("np_pitch", "Pitch", Icons.Rounded.GraphicEq, listOf("pitch", "key", "semitone", "higher", "lower"))
        song("np_volume", "Volume", Icons.Rounded.GraphicEq, listOf("volume", "loud", "quiet", "mute", "sound"))
        song("np_lyrics_share", "Share lyrics", Icons.Rounded.Share, listOf("lyrics", "lines", "card", "share lyrics"))
        song("np_standby", "Standby", Icons.Rounded.Bedtime, listOf("standby", "bedside", "clock", "full screen"))
        song("np_sleep", "Sleep timer (song)", Icons.Rounded.Bedtime, listOf("sleep", "timer", "stop after", "bedtime", "auto stop"))
        song("np_canvas_temp", "Video Canvas on or off for now", Icons.Rounded.PlayCircle, listOf("video canvas", "canvas", "temporarily off", "animated cover"))
    }
    if (videoTitle != null) {
        val cat = "Playing video, playback settings"
        fun video(id: String, title: String, icon: ImageVector, deck: String, keywords: List<String>) =
            add(SettingsSearchEntry(id, title, cat, icon, keywords + listOf("video", "player", "menu", videoTitle)) { onOpenVideoDeck(deck) })
        video("vp_quality", "Video quality", Icons.Rounded.HighQuality, "QUALITY", listOf("quality", "resolution", "1080p", "720p", "4k", "hdr", "auto", "data"))
        video("vp_speed", "Playback speed (video)", Icons.Rounded.GraphicEq, "SPEED", listOf("speed", "faster", "slower", "1.5x", "2x", "0.5x"))
        video("vp_audio", "Audio track", Icons.Rounded.GraphicEq, "AUDIO", listOf("audio", "language", "dub", "track", "sound"))
        video("vp_captions", "Captions", Icons.Rounded.Subtitles, "CAPTIONS", listOf("captions", "subtitles", "cc", "language", "translate"))
        video("vp_shaders", "Shaders and picture", Icons.Rounded.AutoAwesome, "SHADERS", listOf("shaders", "filter", "effects", "sharpen", "brightness", "contrast", "colour", "color"))
    }
}
