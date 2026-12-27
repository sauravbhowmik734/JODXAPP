package com.jodx.videomusic.ui.artist

import com.jodx.videomusic.ui.components.GlassTopScaffold
import androidx.compose.foundation.layout.statusBarsPadding
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.Download
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import com.jodx.videomusic.BuildConfig
import com.jodx.videomusic.spotify.Spotify
import com.jodx.videomusic.spotify.SpotifySession
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

private data class LastFmAbout(
    val listeners: String? = null,
    val scrobbles: String? = null,
    val genres: List<String> = emptyList(),
    val bio: String? = null,
    val similar: List<String> = emptyList(),
    val photos: List<String> = emptyList(),
    val extraStats: List<Pair<String, String>> = emptyList(),
    val sources: List<String> = emptyList(),
)

private val aboutHttp by lazy { OkHttpClient() }
private val aboutCache = java.util.concurrent.ConcurrentHashMap<String, LastFmAbout>()

private fun fetch(url: String): String? = runCatching {
    aboutHttp.newCall(Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android)").build())
        .execute().use { if (it.isSuccessful) it.body?.string() else null }
}.getOrNull()

private fun artistPageUrl(name: String) = "https://www.last.fm/music/" + Uri.encode(name.trim())

/** Gallery pictures from the artist's Last.fm images page, full resolution. */
private fun photos(name: String): List<String> {
    val html = fetch(artistPageUrl(name) + "/+images") ?: return emptyList()
    return Regex(
        """<li[^>]*class="[^"]*image-list-item[^"]*"[^>]*>.*?<img[^>]*src="([^"]+)"""",
        RegexOption.DOT_MATCHES_ALL,
    ).findAll(html)
        .map { it.groupValues[1].replace(Regex("i/u/[a-zA-Z0-9]+/"), "i/u/ar0/") }
        // Last.fm's grey star placeholder.
        .filter { !it.contains("2a96cbd8b46e442fc41c2b86b821562f") }
        .distinct()
        .take(20)
        .toList()
}

private fun info(name: String): LastFmAbout {
    if (BuildConfig.LASTFM_API_KEY.isBlank()) return LastFmAbout()
    val url = "https://ws.audioscrobbler.com/2.0/".toHttpUrl().newBuilder()
        .addQueryParameter("method", "artist.getinfo")
        .addQueryParameter("artist", name)
        .addQueryParameter("lang", Locale.getDefault().language)
        .addQueryParameter("autocorrect", "1")
        .addQueryParameter("api_key", BuildConfig.LASTFM_API_KEY)
        .addQueryParameter("format", "json")
        .build().toString()
    val artist = fetch(url)?.let { runCatching { JSONObject(it) }.getOrNull() }
        ?.optJSONObject("artist") ?: return LastFmAbout()
    fun count(key: String) = artist.optJSONObject("stats")?.optString(key)?.toLongOrNull()
        ?.let { NumberFormat.getIntegerInstance().format(it) }
    fun names(group: String, item: String): List<String> {
        val a = artist.optJSONObject(group)?.optJSONArray(item) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
    }
    val bio = artist.optJSONObject("bio")?.optString("content")
        ?.substringBefore("<a href")
        ?.trim()
        ?.takeIf { it.isNotBlank() }
    return LastFmAbout(
        listeners = count("listeners"),
        scrobbles = count("playcount"),
        genres = names("tags", "tag"),
        bio = bio,
        similar = names("similar", "artist"),
    )
}

private fun number(value: String?) = value?.toLongOrNull()?.takeIf { it > 0 }
    ?.let { NumberFormat.getIntegerInstance().format(it) }

private fun json(url: String) = fetch(url)?.let { runCatching { JSONObject(it) }.getOrNull() }

/** Spotify, only when the person is signed in to it in JODX. */
private suspend fun spotify(name: String): Spotify.ArtistAbout? = runCatching {
    if (!SpotifySession.ensureToken()) return@runCatching null
    val artist = Spotify.search(name, types = listOf("artist"), limit = 5).getOrNull()
        ?.artists?.items?.firstOrNull { it.name.equals(name, ignoreCase = true) }
        ?: return@runCatching null
    Spotify.artistAbout(artist.id).getOrNull()
}.getOrNull()

/** Deezer needs no key or login: a picture and a fan count. */
private fun deezer(name: String): JSONObject? {
    val url = "https://api.deezer.com/search/artist".toHttpUrl().newBuilder()
        .addQueryParameter("q", name).build().toString()
    val list = json(url)?.optJSONArray("data") ?: return null
    return (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        .firstOrNull { it.optString("name").equals(name, ignoreCase = true) }
}

/** Wikipedia summary, accepted only when the page is clearly about a musician. */
private fun wikipedia(name: String): String? {
    val page = json("https://en.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(name.trim().replace(' ', '_')))
        ?: return null
    val about = page.optString("description").lowercase(Locale.ROOT)
    val music = listOf("singer", "musician", "band", "rapper", "composer", "music", "dj", "songwriter", "vocalist")
    if (music.none { about.contains(it) }) return null
    return page.optString("extract").takeIf { it.isNotBlank() }
}

private class BrainzInfo(val listens: String?, val listeners: String?, val genres: List<String>)

/** MusicBrainz names the artist and genres, ListenBrainz counts the plays. No login. */
private fun listenBrainz(name: String): BrainzInfo? = runCatching {
    val search = "https://musicbrainz.org/ws/2/artist".toHttpUrl().newBuilder()
        .addQueryParameter("query", "artist:\"${name.replace("\"", "")}\"")
        .addQueryParameter("fmt", "json")
        .build().toString()
    // MusicBrainz refuses requests that do not say which app is asking.
    val found = aboutHttp.newCall(
        Request.Builder().url(search)
            .header("User-Agent", "JODX/${BuildConfig.VERSION_NAME} (https://github.com/sauravbhowmik734/JODXAPP)")
            .build()
    ).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: return@runCatching null
    val list = JSONObject(found).optJSONArray("artists") ?: return@runCatching null
    val artist = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        .firstOrNull { it.optString("name").equals(name, ignoreCase = true) }
        ?: return@runCatching null
    val tags = artist.optJSONArray("tags")
    val genres = (0 until (tags?.length() ?: 0)).mapNotNull { tags?.optJSONObject(it) }
        .sortedByDescending { it.optInt("count") }
        .map { it.optString("name") }
        .filter { it.isNotBlank() }
        .take(6)
    val body = JSONObject().put("artist_mbids", org.json.JSONArray().put(artist.optString("id")))
        .toString().toRequestBody("application/json".toMediaType())
    val counts = aboutHttp.newCall(
        Request.Builder().url("https://api.listenbrainz.org/1/popularity/artist").post(body).build()
    ).execute().use { if (it.isSuccessful) it.body?.string() else null }
        ?.let { org.json.JSONArray(it).optJSONObject(0) }
    BrainzInfo(
        listens = number(counts?.optString("total_listen_count")),
        listeners = number(counts?.optString("total_user_count")),
        genres = genres,
    )
}.getOrNull()

/** Last.fm first; whatever it lacks is filled from the other providers. */
private suspend fun gather(name: String): LastFmAbout {
    val last = info(name).copy(photos = photos(name))
    val sp = spotify(name)
    val dz = deezer(name)
    val lb = listenBrainz(name)
    val wiki = if (last.bio == null && sp?.biography.isNullOrBlank()) wikipedia(name) else null
    val spotifyBio = sp?.biography?.replace(Regex("<[^>]+>"), "")?.takeIf { it.isNotBlank() }
    val dzPhoto = dz?.optString("picture_xl")?.takeIf { it.isNotBlank() }
    return last.copy(
        genres = last.genres.ifEmpty { lb?.genres.orEmpty() },
        photos = last.photos.ifEmpty { sp?.photos.orEmpty() }.ifEmpty { listOfNotNull(dzPhoto) },
        bio = last.bio ?: spotifyBio ?: wiki,
        similar = last.similar.ifEmpty { sp?.related.orEmpty().take(10) },
        extraStats = listOfNotNull(
            number(sp?.monthlyListeners)?.let { "Spotify monthly listeners" to it },
            number(sp?.followers)?.let { "Spotify followers" to it },
            number(dz?.optString("nb_fan"))?.let { "Deezer fans" to it },
            lb?.listeners?.let { "ListenBrainz listeners" to it },
            lb?.listens?.let { "ListenBrainz plays" to it },
        ),
        sources = listOfNotNull(
            "Last.fm".takeIf { last != LastFmAbout() },
            "Spotify".takeIf { sp != null },
            "Deezer".takeIf { dz != null },
            "Wikipedia".takeIf { wiki != null },
            "ListenBrainz / MusicBrainz".takeIf { lb != null },
        ),
    )
}

/** Full screen "About the artist", ported from Meld. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutArtistDialog(
    artistName: String,
    fallbackPhoto: String?,
    description: String?,
    monthlyAudience: String?,
    subscribers: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var data by remember(artistName) { mutableStateOf(aboutCache[artistName]) }
    var viewing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(artistName) {
        if (data == null) {
            val loaded = withContext(Dispatchers.IO) { gather(artistName) }
            // A failed load is not cached, so the next visit tries again.
            if (loaded != LastFmAbout()) aboutCache[artistName] = loaded
            data = loaded
        }
    }

    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }
    }

    fun share(link: String) = open(
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link),
            null,
        )
    )

    fun openLastFm(name: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(artistPageUrl(name))))

    Dialog(
        onDismissRequest = { if (viewing != null) viewing = null else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            val photo = viewing
            if (photo != null) {
                Box(Modifier.fillMaxSize().systemBarsPadding()) {
                    AsyncImage(photo, artistName, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    IconButton(onClick = { viewing = null }, modifier = Modifier.align(Alignment.TopStart)) {
                        Icon(Icons.Rounded.Close, "Close")
                    }
                    Row(Modifier.align(Alignment.TopEnd)) {
                        IconButton(onClick = {
                            scope.launch {
                                val saved = com.jodx.videomusic.ui.channel.downloadPhoto(context.applicationContext, photo)
                                android.widget.Toast.makeText(
                                    context,
                                    if (saved) "Saved to Pictures/JODX" else "Download failed",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }) {
                            Icon(Icons.Rounded.Download, "Download")
                        }
                        IconButton(onClick = { share(photo) }) {
                            Icon(Icons.Rounded.Share, "Share")
                        }
                    }
                }
                return@Surface
            }
            GlassTopScaffold(
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = {
                Row(modifier = Modifier.statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    Text(
                        artistName,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { share(artistPageUrl(artistName)) }) { Icon(Icons.Rounded.Share, "Share") }
                }
                }
            ) { glassPadding ->
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        top = glassPadding.calculateTopPadding(),
                        end = 20.dp,
                        bottom = glassPadding.calculateBottomPadding() + 32.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val about = data
                    val pictures = about?.photos.orEmpty().ifEmpty { listOfNotNull(fallbackPhoto) }
                    if (pictures.isNotEmpty()) {
                        item {
                            val pager = rememberPagerState { pictures.size }
                            HorizontalPager(pager, pageSpacing = 8.dp) { page ->
                                AsyncImage(
                                    pictures[page],
                                    artistName,
                                    Modifier.fillMaxWidth().aspectRatio(1f)
                                        .clip(RoundedCornerShape(28.dp))
                                        .clickable { viewing = pictures[page] },
                                    contentScale = ContentScale.Crop,
                                )
                            }
                            if (pictures.size > 1) {
                                Text(
                                    "${pager.currentPage + 1} / ${pictures.size}",
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                )
                            }
                        }
                    }
                    if (about == null) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                    val stats = listOfNotNull(
                        about?.listeners?.let { "Listeners" to it },
                        about?.scrobbles?.let { "Scrobbles" to it },
                        monthlyAudience?.let { "Audience" to it },
                    ) + about?.extraStats.orEmpty() + listOfNotNull(
                        subscribers?.let { "YouTube subscribers" to it },
                    )
                    if (stats.isNotEmpty()) {
                        item {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                stats.forEach { (label, value) ->
                                    Card {
                                        Column(Modifier.padding(16.dp)) {
                                            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                            Text(label, style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val genres = about?.genres.orEmpty()
                    if (genres.isNotEmpty()) {
                        item {
                            Heading("Genres")
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                genres.forEach { AssistChip(onClick = {}, label = { Text(it) }) }
                            }
                        }
                    }
                    about?.bio?.let { bio ->
                        item {
                            Heading("Biography")
                            Expandable(bio)
                            TextButton(onClick = { openLastFm(artistName) }) { Text("Open Last.fm") }
                        }
                    }
                    if (!description.isNullOrBlank()) {
                        item {
                            Heading("About")
                            Expandable(description)
                        }
                    }
                    val similar = about?.similar.orEmpty()
                    if (similar.isNotEmpty()) {
                        item {
                            Heading("Similar artists")
                            FlowRow {
                                similar.forEach { name -> TextButton(onClick = { openLastFm(name) }) { Text(name) } }
                            }
                        }
                    }
                    val sources = about?.sources.orEmpty()
                    if (sources.isNotEmpty()) {
                        item { Text("Sources: " + sources.joinToString(), style = MaterialTheme.typography.labelSmall) }
                    }
                    if (about == LastFmAbout() && description.isNullOrBlank()) {
                        item { Text("No information found for this artist.") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun Expandable(text: String) {
    var expanded by remember { mutableStateOf(false) }
    Text(
        text,
        maxLines = if (expanded) Int.MAX_VALUE else 6,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Show more") }
}
