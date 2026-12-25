package com.jodx.videomusic.listentogether

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jodx.videomusic.data.YouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

class PreparedPhoto(val bytes: ByteArray, val thumb: String)

/** Shrinks a picked photo so it fits the chat broker (about 250 KB at most). */
internal suspend fun preparePhoto(context: Context, uri: Uri, keep: Boolean = false): PreparedPhoto? = withContext(Dispatchers.IO) {
    runCatching {
        // A GIF is sent as it is, so it keeps moving; only small ones fit the broker.
        val type = context.contentResolver.getType(uri)
        if (keep || type == "image/gif" || type == "image/webp") {
            val gif = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            if (gif.size <= MAX_GIF_BYTES) {
                val first = BitmapFactory.decodeByteArray(gif, 0, gif.size)!!
                val small = Bitmap.createScaledBitmap(first, 24, 24, true)
                val out = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 50, it) }
                return@runCatching PreparedPhoto(gif, Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
            }
        }
        // ImageDecoder (API 28+) applies the camera rotation; older phones use BitmapFactory.
        val source = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(max(1, max(info.size.width, info.size.height) / 1600))
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = BitmapFactory.Options().apply {
                inSampleSize = max(1, max(bounds.outWidth, bounds.outHeight) / 1600)
            }
            context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
        }
        fun scaled(edge: Int): Bitmap {
            val f = minOf(1f, edge.toFloat() / max(source.width, source.height))
            return Bitmap.createScaledBitmap(
                source, max(1, (source.width * f).toInt()), max(1, (source.height * f).toInt()), true,
            )
        }
        fun jpeg(b: Bitmap, quality: Int) =
            ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()

        var edge = 1600
        var bytes = jpeg(scaled(edge), 80)
        while (bytes.size > 250_000 && edge > 400) {
            edge = edge * 3 / 4
            bytes = jpeg(scaled(edge), 75)
        }
        PreparedPhoto(bytes, Base64.encodeToString(jpeg(scaled(24), 50), Base64.NO_WRAP))
    }.getOrNull()
}

private const val MAX_GIF_BYTES = 900_000

private fun isGif(b: ByteArray) = b.size > 4 && String(b, 0, 4) == "GIF8"

private fun isAnimatable(b: ByteArray) = isGif(b) || (b.size > 12 && String(b, 8, 4) == "WEBP")

private fun decode(bytes: ByteArray) =
    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()

/** Arrives in the background; stays blurred (privacy) until the person taps it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatPhoto(image: ChatImage, data: ByteArray?, revealed: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val showFull = revealed && data != null
    val bitmap = remember(image.id, showFull) {
        runCatching { decode(if (showFull) data!! else Base64.decode(image.thumb, Base64.DEFAULT)) }.getOrNull()
    }
    Box(
        Modifier.size(132.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        if (showFull && isAnimatable(data!!) && Build.VERSION.SDK_INT >= 28) AnimatedGif(data, Modifier.fillMaxSize())
        else bitmap?.let { Image(it, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (data == null) CircularProgressIndicator() // still arriving
        else if (!revealed) Surface(color = Color.Black.copy(alpha = 0.6f), shape = RoundedCornerShape(20.dp)) {
            Text("Tap to view • ${image.size / 1024} KB", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = Color.White)
        }
    }
}

@Composable
internal fun PhotoViewer(data: ByteArray, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = remember(data) { "jodx_${System.currentTimeMillis()}.jpg" }
    fun toast(ok: Boolean) =
        Toast.makeText(context, if (ok) "Saved" else "Could not save", Toast.LENGTH_SHORT).show()
    // Android 9 and older: the system "Save as" screen, which needs no permission.
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) toast(runCatching { context.contentResolver.openOutputStream(uri)!!.use { it.write(data) } }.isSuccess)
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            remember(data) { decode(data) }?.let {
                Image(it, "Photo", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
            IconButton(onDismiss, Modifier.statusBarsPadding()) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
            }
            Button(
                onClick = {
                    if (Build.VERSION.SDK_INT < 29) saveAs.launch(name)
                    else scope.launch { toast(saveToGallery(context, data, name)) }
                },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp),
            ) { Text("Download") }
        }
    }
}

private suspend fun saveToGallery(context: Context, data: ByteArray, name: String) = withContext(Dispatchers.IO) {
    val photos = com.jodx.videomusic.data.SaveCategory.PHOTOS
    if (com.jodx.videomusic.data.DeviceSave.folder(context, photos) != null) {
        return@withContext com.jodx.videomusic.data.DeviceSave.saveToFolder(context, photos, name, "image/jpeg", data)
    }
    if (Build.VERSION.SDK_INT < 29) return@withContext false
    val resolver = context.contentResolver
    var uri: Uri? = null
    runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/JODX")
        }
        uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        resolver.openOutputStream(uri!!)!!.use { it.write(data) }
    }.onFailure { uri?.let { u -> runCatching { resolver.delete(u, null, null) } } }.isSuccess
}

@Composable
internal fun SongRow(track: TrackInfo) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(
            track.thumbnail, null, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val time = "%d:%02d".format(track.duration / 60000, track.duration / 1000 % 60)
            Text(
                "${track.artist} • $time", style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Search for a song to suggest; tapping one returns to the chat without playing it. */
@Composable
internal fun SongSearch(onBack: () -> Unit, onPick: (TrackInfo) -> Unit) {
    val context = LocalContext.current
    val repository = remember(context) { YouTubeRepository(context) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(listOf<TrackInfo>()) }
    var status by remember { mutableStateOf("") }
    BackHandler(onBack = onBack)
    LaunchedEffect(query) {
        results = emptyList()
        status = ""
        if (query.isBlank()) return@LaunchedEffect
        delay(400)
        status = "Searching…"
        try {
            results = repository.search(query.trim()).map {
                TrackInfo(it.id, it.title, it.artist, it.album, it.duration, it.thumbnailUrl)
            }.distinctBy { it.id }
            status = if (results.isEmpty()) "No songs found" else ""
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = "Search failed. Check your internet."
        }
    }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            OutlinedTextField(
                query, { query = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("Search songs") }, shape = RoundedCornerShape(28.dp),
            )
        }
        if (status.isNotEmpty()) Text(status, Modifier.padding(12.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(results, key = { it.id }) {
                Box(Modifier.fillMaxWidth().clickable { onPick(it) }.padding(8.dp)) { SongRow(it) }
            }
        }
    }
}

@androidx.annotation.RequiresApi(28)
@Composable
private fun AnimatedGif(data: ByteArray, modifier: Modifier) {
    val drawable = remember(data) {
        runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data))) }.getOrNull()
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { android.widget.ImageView(it).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; isClickable = false } },
        update = {
            it.setImageDrawable(drawable)
            (drawable as? android.graphics.drawable.AnimatedImageDrawable)?.start()
        },
        modifier = modifier,
    )
}
