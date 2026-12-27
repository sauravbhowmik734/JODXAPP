package com.jodx.videomusic.ui.spotify

import androidx.compose.material3.TopAppBarDefaults
import com.jodx.videomusic.ui.components.GlassTopScaffold
import com.jodx.videomusic.ui.theme.liquidGlass
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Intent
import android.widget.Toast
import coil.compose.AsyncImage
import com.jodx.videomusic.spotify.Spotify
import com.jodx.videomusic.spotify.SpotifyLoginActivity
import com.jodx.videomusic.spotify.SpotifySession
import com.jodx.videomusic.spotify.models.SpotifyPlaylist
import com.jodx.videomusic.spotify.models.SpotifyTrack
import com.jodx.videomusic.ui.home.HomeViewModel
import com.jodx.videomusic.ui.player.PlayerViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val LIKED_ID = "liked"

private fun SpotifyTrack.line() = artists.joinToString(", ") { it.name }

private fun SpotifyTrack.toMatchTrack() = com.jodx.videomusic.data.SpotifyTrack(
    title = name,
    artists = line(),
    durationMs = durationMs.toLong(),
)

/**
 * The user's Spotify library inside JODX: Liked Songs and playlists. A Spotify
 * song is looked up on YouTube Music when it is played, and plays in JODX's own
 * player like any other song.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyScreen(
    homeViewModel: HomeViewModel,
    playerViewModel: PlayerViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { SpotifySession.init(context.applicationContext) }
    val userName by SpotifySession.userName.collectAsState()

    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<Pair<String, String>?>(null) }
    var tracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var playing by remember { mutableStateOf(false) }
    var playJob by remember { mutableStateOf<Job?>(null) }


    // Fallback for logins Spotify or Google will not complete inside a WebView
    // (Google refuses embedded browsers outright): sign in on any browser, then
    // paste the sp_dc cookie value here.
    var showCookieDialog by remember { mutableStateOf(false) }
    val login = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == SpotifyLoginActivity.RESULT_PASTE_COOKIE) showCookieDialog = true
    }
    // Shown before every Spotify sign-in; the page only opens once it is accepted.
    var showLoginNotice by remember { mutableStateOf(false) }
    if (showLoginNotice) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showLoginNotice = false },
            title = { Text("Before you sign in") },
            text = {
                Text(
                    "You can't sign in with Google or email right now, it is under maintenance. " +
                        "Only phone number, Facebook and Apple (iOS) sign-in work. " +
                        "Tap \"I accept\" and you will be taken to the phone number sign-in."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showLoginNotice = false
                    login.launch(Intent(context, SpotifyLoginActivity::class.java))
                }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("I accept") }
            },
            dismissButton = { TextButton(onClick = { showLoginNotice = false }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Cancel") } }
        )
    }
    var cookieText by remember { mutableStateOf("") }
    var cookieBusy by remember { mutableStateOf(false) }
    if (showCookieDialog) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { if (!cookieBusy) showCookieDialog = false },
            title = { Text("Sign in with sp_dc cookie") },
            text = {
                Column {
                    Text(
                        "Log in at open.spotify.com in any browser (Google and Facebook login work there), " +
                            "open the site's cookies, copy the value of the cookie named sp_dc and paste it here.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = cookieText,
                        onValueChange = { cookieText = it },
                        label = { Text("sp_dc value") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !cookieBusy && cookieText.isNotBlank(),
                    onClick = {
                        // Accepts the bare value, "sp_dc=...", or a whole copied cookie header.
                        val pairs = cookieText.trim().split(";").map { it.trim() }
                        fun pick(name: String) = pairs.firstOrNull { it.startsWith("$name=") }?.substringAfter("=")?.trim()
                        val value = pick("sp_dc") ?: cookieText.trim().substringBefore(";").trim()
                        val key = pick("sp_key").orEmpty()
                        cookieBusy = true
                        scope.launch {
                            val result = SpotifySession.signIn(value, key)
                            cookieBusy = false
                            if (result.isSuccess) {
                                showCookieDialog = false; cookieText = ""
                            } else {
                                Toast.makeText(
                                    context,
                                    "Sign-in failed: " + result.exceptionOrNull()?.message.orEmpty().take(120),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)
                ) { Text(if (cookieBusy) "Checking…" else "Sign in") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        enabled = !cookieBusy,
                        onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cookieText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)
                    ) { Text("Paste") }
                    TextButton(enabled = !cookieBusy, onClick = { showCookieDialog = false }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Cancel") }
                }
            }
        )
    }

    suspend fun loadPlaylists() {
        loading = true; error = null
        if (!SpotifySession.ensureToken()) { error = "Could not reach Spotify. Sign in again."; loading = false; return }
        val all = mutableListOf<SpotifyPlaylist>()
        var offset = 0
        while (offset < 500) {
            val page = Spotify.myPlaylists(limit = 50, offset = offset).getOrElse { error = it.message; null } ?: break
            all += page.items
            offset += page.items.size.coerceAtLeast(1)
            if (page.items.isEmpty() || (page.total in 1..offset)) break
        }
        playlists = all
        loading = false
    }

    suspend fun loadTracks(id: String) {
        loading = true; error = null; tracks = emptyList()
        if (!SpotifySession.ensureToken()) { error = "Could not reach Spotify. Sign in again."; loading = false; return }
        val out = mutableListOf<SpotifyTrack>()
        var offset = 0
        while (offset < 1000) {
            if (id == LIKED_ID) {
                val page = Spotify.likedSongs(limit = 50, offset = offset).getOrElse { error = it.message; null } ?: break
                out += page.items.map { it.track }
                offset += page.items.size.coerceAtLeast(1)
                if (page.items.isEmpty() || (page.total in 1..offset)) break
            } else {
                val page = Spotify.playlistTracks(id, limit = 100, offset = offset).getOrElse { error = it.message; null } ?: break
                out += page.items.mapNotNull { it.track }.filter { !it.isLocal && it.name.isNotBlank() }
                offset += page.items.size.coerceAtLeast(1)
                if (page.items.isEmpty() || (page.total in 1..offset)) break
            }
        }
        tracks = out
        loading = false
    }

    LaunchedEffect(userName) { if (userName != null) loadPlaylists() }
    LaunchedEffect(open) { open?.let { loadTracks(it.first) } }
    BackHandler(enabled = open != null) { open = null; tracks = emptyList() }

    /** Plays the track at [index] now and queues the next ones behind it as they are found. */
    fun playFrom(index: Int) {
        playJob?.cancel()
        playJob = scope.launch {
            playing = true
            val first = homeViewModel.resolveSpotifyTrack(tracks[index].toMatchTrack())
            if (first == null) {
                Toast.makeText(context, "Couldn't find that song on YouTube Music", Toast.LENGTH_SHORT).show()
                playing = false
                return@launch
            }
            playerViewModel.playQueue(listOf(first), first)
            playing = false
            // The rest of the list follows, found one at a time so playback is not held up.
            for (next in tracks.drop(index + 1).take(40)) {
                val song = homeViewModel.resolveSpotifyTrack(next.toMatchTrack()) ?: continue
                playerViewModel.addToQueue(song)
            }
        }
    }

    GlassTopScaffold(
        topBar = {
            TopAppBar(colors = TopAppBarDefaults.topAppBarColors(containerColor = androidx.compose.ui.graphics.Color.Transparent, scrolledContainerColor = androidx.compose.ui.graphics.Color.Transparent), 
                title = { Text(open?.second ?: "Spotify") },
                navigationIcon = {
                    IconButton(onClick = { if (open != null) { open = null; tracks = emptyList() } else onBack() }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.CircleShape, 0.8f)) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (userName != null && open == null) {
                        TextButton(onClick = { SpotifySession.signOut(); playlists = emptyList() }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) { Text("Sign out") }
                    }
                },
    modifier = Modifier.liquidGlass(androidx.compose.ui.graphics.RectangleShape, 0.8f)
)
        }
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            when {
                userName == null -> Column(
                    Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Your Spotify songs, inside JODX", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Sign in to see your Liked Songs and playlists. Songs play through YouTube Music in JODX's player.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                    Button(onClick = { showLoginNotice = true },
    modifier = Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
) {
                        Text("Sign in with Spotify")
                    }
                    TextButton(onClick = { showCookieDialog = true }, modifier = androidx.compose.ui.Modifier.liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50), 0.8f)) {
                        Text("Sign in with a cookie instead")
                    }
                }

                open == null -> LazyColumn(contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 120.dp)) {
                    item {
                        Text(
                            "Signed in as $userName",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    item {
                        SpotifyRow(
                            title = "Liked Songs", subtitle = "Your saved tracks", image = null,
                            onClick = { open = LIKED_ID to "Liked Songs" }
                        )
                    }
                    items(playlists, key = { it.id }) { p ->
                        SpotifyRow(
                            title = p.name,
                            subtitle = listOfNotNull(
                                p.tracks?.total?.takeIf { it > 0 }?.let { "$it songs" },
                                p.owner?.displayName
                            ).joinToString(" • "),
                            image = p.images.firstOrNull()?.url,
                            onClick = { open = p.id to p.name }
                        )
                    }
                }

                else -> LazyColumn(contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 120.dp)) {
                    if (tracks.isNotEmpty()) item {
                        Button(
                            onClick = { playFrom(0) },
                            enabled = !playing,
                            modifier = (Modifier.fillMaxWidth().padding(16.dp)).liquidGlass(androidx.compose.foundation.shape.RoundedCornerShape(50))
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null)
                            Text("Play all", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    items(tracks.size) { i ->
                        val t = tracks[i]
                        SpotifyRow(
                            title = t.name, subtitle = t.line(),
                            image = t.album?.images?.lastOrNull()?.url,
                            onClick = { playFrom(i) }
                        )
                    }
                }
            }
            if (loading || playing) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(36.dp))
            }
            error?.let {
                Text(
                    it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
                )
            }
        }
    }
}

@Composable
private fun SpotifyRow(title: String, subtitle: String, image: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))
                .then(Modifier),
            contentAlignment = Alignment.Center
        ) {
            if (image != null) {
                AsyncImage(model = image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Rounded.Favorite, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(
                subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
}
